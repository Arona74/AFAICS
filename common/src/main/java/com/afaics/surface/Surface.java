package com.afaics.surface;

import com.afaics.Afaics;
import com.afaics.Quality;
import com.afaics.api.FarLand;
import com.afaics.api.SurfaceTile;
import com.afaics.near.FarTiles;
import com.afaics.near.FineTiles;
import com.afaics.near.Halves;
import com.afaics.near.Near;
import com.afaics.near.Together;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * One dimension's surface tiles: which are wanted around the camera, their making on the {@link Crew}'s threads, and which
 * are on the graphics card. All but the crew's part belongs to the render thread.
 */
public final class Surface {
   /** Between two looks at which tiles are missing, and at which need new colours. */
   private static final long LOOK = 200_000_000L;
   private static final long REPAINT = 500_000_000L;

   /** old: made again in its place; fine: made of these. */
   private record Wanted(int level, int x, int z, double order, SurfaceTile old, SurfaceTile[] fine) {
      Wanted(int level, int x, int z, double order) {
         this(level, x, z, order, null, null);
      }
   }

   private final Tile.Painter painter;
   /** How many levels this world has. */
   public final int levels;
   public final Quality quality;
   /** Tiles a side of a level: kept, and drawn. */
   private final int side;
   private final int drawn;
   private final Tile[] shown;
   /** Being made, or made and not yet taken. */
   private final Set<Long> busy = ConcurrentHashMap.newKeySet();
   private final Set<Long> failed = ConcurrentHashMap.newKeySet();
   private final ConcurrentLinkedQueue<Tile> made = new ConcurrentLinkedQueue<>();
   private final ConcurrentLinkedQueue<Tile> stale = new ConcurrentLinkedQueue<>();
   private final int[] firstX = new int[Levels.MOST];
   private final int[] firstZ = new int[Levels.MOST];
   private volatile List<Wanted> wanted = List.of();
   private volatile AtomicInteger next = new AtomicInteger();
   private final FarLand land;
   /** The blocks around the player: where there are any, the finest tiles follow them. */
   private final Near near;
   /** The exact tiles kept, or null. */
   private final FineTiles kept;
   /** All levels as they were made, or null. */
   private final FarTiles far;
   /** Looked for on disk and not found. */
   private final Set<Long> absent = ConcurrentHashMap.newKeySet();
   private volatile AtomicInteger nextRead = new AtomicInteger();
   private int outdated;
   /** The larger blocks around those, which come with the exact tiles; or null. */
   private final Halves halves;
   /** With {@link FarLand#sweep}: from here on tiles come in rings this wide, one direction after the other. */
   private static final double SWEPT = 8000;
   private static final double RING = 16384;
   private static final double SWEEP_ORDER = 1.0e6;
   /** Land of another version, there but to be made again: after all that is missing. */
   private static final double AGAIN = 1.0e7;
   private volatile List<Wanted> finer = List.of();
   private volatile AtomicInteger nextFiner = new AtomicInteger();
   private volatile boolean noFiner;
   private final AtomicInteger refining = new AtomicInteger();
   private int rough = -1;
   /** Finest tiles past the blocks, and those of them that are exact. */
   private int exactWanted;
   private int exactThere;
   private long refined;
   private volatile boolean closed;
   private volatile int paint;
   private long looked;
   private long repainted;
   private final long opened = System.nanoTime();
   private long first;
   private final long[] complete = new long[Levels.MOST];
   private int missing = -1;
   /** The most missing since all were there. */
   private int most;

   public Surface(FarLand land, Near near, Halves halves, FineTiles kept, FarTiles far, Tile.Painter painter, Quality quality, int levels) {
      this.quality = quality;
      this.levels = levels;
      this.side = quality.kept();
      this.drawn = quality.drawn();
      this.shown = new Tile[levels * this.side * this.side];
      this.kept = kept;
      this.far = far;
      this.halves = halves;
      this.land = land;
      this.near = near;
      this.painter = painter;
      Arrays.fill(this.firstX, Integer.MIN_VALUE);
   }

   /** What still fails from here on is because the world is closing. */
   public void close() {
      this.closed = true;
   }

   private static long key(int level, int x, int z) {
      return (long)level << 58 | (x & 0x1FFFFFFFL) << 29 | z & 0x1FFFFFFFL;
   }

   private int slot(int level, int x, int z) {
      return (level * this.side + (z & this.side - 1)) * this.side + (x & this.side - 1);
   }

   // ---- the crew's threads ----

   /** New colours, or the blocks' heights, for one tile that is shown; false: none waits for them. */
   public boolean renew() {
      Tile old = this.stale.poll();
      if (old == null) {
         return false;
      }

      Tile tile = new Tile(old.level, old.x, old.z, old.made, old.level == 0 ? this.near.real(old.made) : null);
      tile.paint(this.painter, this.paint);
      this.made.add(tile);
      return true;
   }

   /** Makes the next tile, if it is of this level or a rougher one; swept: also those only asked for one direction after the other. */
   public boolean make(int finest, boolean swept) {
      List<Wanted> list = this.wanted;
      AtomicInteger next = this.next;
      for (int i; (i = next.get()) < list.size() && list.get(i).level >= finest && (swept || list.get(i).order < SWEEP_ORDER);) {
         Wanted tile = list.get(i);
         if (next.compareAndSet(i, i + 1) && this.busy.add(key(tile.level, tile.x, tile.z))) {
            this.make(tile, list, i);
            return true;
         }
      }

      return false;
   }

   /** Tells the land of the next tile that may lie in another piece of country. */
   private void ahead(List<Wanted> list, int from) {
      Wanted here = list.get(from);
      double x = (here.x + 0.5) * Levels.size(here.level);
      double z = (here.z + 0.5) * Levels.size(here.level);
      for (int i = from + 1; i < list.size(); i++) {
         Wanted next = list.get(i);
         if (next.old == null && !this.absent(key(next.level, next.x, next.z))) {
            continue;
         }

         double nextX = (next.x + 0.5) * Levels.size(next.level);
         double nextZ = (next.z + 0.5) * Levels.size(next.level);
         if (Math.hypot(nextX - x, nextZ - z) > SWEPT) {
            try {
               this.land.ahead((int)nextX, (int)nextZ);
            } catch (java.util.concurrent.CancellationException closing) {
               // The tile itself says so.
            }

            return;
         }
      }
   }

   /** Whether it is known not to be on disk. */
   private boolean absent(long key) {
      return this.kept == null && this.far == null || this.absent.contains(key);
   }

   private SurfaceTile read(Wanted at, long key) {
      if (this.absent(key)) {
         return null;
      }

      SurfaceTile tile = at.level == 0 && this.kept != null ? this.kept.read(at.x, at.z) : null;
      tile = tile == null && this.far != null ? this.far.read(at.level, at.x, at.z) : tile;
      if (tile == null) {
         this.absent.add(key);
      }

      return tile;
   }

   /** Reads the next tile that is on disk; false: all that are wanted have been looked for. */
   public boolean load() {
      List<Wanted> list = this.wanted;
      AtomicInteger next = this.nextRead;
      for (int i; (i = next.getAndIncrement()) < list.size();) {
         Wanted at = list.get(i);
         long key = key(at.level, at.x, at.z);
         if (at.old != null || this.absent(key) || !this.busy.add(key)) {
            continue;
         }

         SurfaceTile tile = this.read(at, key);
         if (tile == null) {
            this.busy.remove(key);
            continue;
         }

         this.show(at, tile);
         return true;
      }

      return false;
   }

   private void show(Wanted at, SurfaceTile tile) {
      Tile made = new Tile(at.level, at.x, at.z, tile, at.level == 0 ? this.near.real(tile) : null);
      made.paint(this.painter, this.paint);
      this.made.add(made);
   }

   private void make(Wanted at, List<Wanted> list, int i) {
      long key = key(at.level, at.x, at.z);
      try {
         int size = Levels.size(at.level);
         SurfaceTile tile = at.old != null ? null : this.read(at, key);
         if (tile == null) {
            if (at.order >= SWEEP_ORDER && this.land.sweep()) {
               this.ahead(list, i);
            }

            tile = new SurfaceTile(Levels.spacing(at.level), at.x * size, at.z * size);
            this.land.make(tile);
            if (this.far != null) {
               this.far.write(at.level, at.x, at.z, tile);
               this.absent.remove(key);
            }
         }

         this.show(at, tile);
      } catch (java.util.concurrent.CancellationException closing) {
         this.busy.remove(key);
      } catch (RuntimeException | LinkageError failure) {
         if (!this.closed && this.failed.isEmpty()) {
            Afaics.LOG.error("Far land at {} {} (every {} blocks) could not be made; more of these are not logged", at.x * Levels.size(at.level),
               at.z * Levels.size(at.level), Levels.spacing(at.level), failure);
         }

         this.failed.add(key);
         this.busy.remove(key);
      }
   }

   /** As {@link #refine()}, by this many threads at once at most. */
   public boolean refine(int most) {
      try {
         return this.refining.incrementAndGet() <= most && this.refine();
      } finally {
         this.refining.decrementAndGet();
      }
   }

   /** Makes one tile that is there better: from its exact columns, or from the four finer ones on it. */
   public boolean refine() {
      List<Wanted> list = this.finer;
      AtomicInteger next = this.nextFiner;
      for (int i; !this.noFiner && (i = next.getAndIncrement()) < list.size();) {
         Wanted at = list.get(i);
         long key = key(at.level, at.x, at.z);
         if (this.busy.add(key)) {
            try {
               SurfaceTile tile;
               if (at.level == 0) {
                  int size = Levels.size(0);
                  tile = new SurfaceTile(Levels.spacing(0), at.x * size, at.z * size);
                  if (!this.exact(at, tile)) {
                     this.noFiner = true;
                     this.busy.remove(key);
                     return false;
                  }

                  tile.exact = true;
                  if (this.kept != null) {
                     this.kept.write(at.x, at.z, tile);
                     this.absent.remove(key);
                  }
               } else {
                  tile = Coarser.of(at.old, at.fine);
                  if (this.far != null) {
                     this.far.write(at.level, at.x, at.z, tile);
                     this.absent.remove(key);
                  }
               }

               this.show(at, tile);
            } catch (java.util.concurrent.CancellationException closing) {
               this.busy.remove(key);
            } catch (RuntimeException | LinkageError failure) {
               this.busy.remove(key);
               if (!this.closed && !this.noFiner) {
                  this.noFiner = true;
                  Afaics.LOG.error("Far land at {} {} could not be made better: it stays as it is", at.x * Levels.size(at.level), at.z * Levels.size(at.level), failure);
               }
            }

            return true;
         }
      }

      return false;
   }

   private boolean exact(Wanted at, SurfaceTile tile) {
      if (this.halves != null && !this.halves.isOff()) {
         Halves.Taking blocks = this.halves.taking(at.x, at.z);
         if (this.land.exact(tile, blocks)) {
            blocks.keep();
            return true;
         }

         this.halves.off();
      }

      return this.land.exact(tile);
   }

   // ---- the render thread ----

   /** Follows the camera (look: the direction it looks in, flat). */
   public void update(double cameraX, double cameraZ, double lookX, double lookZ) {
      boolean moved = false;
      for (int level = 0; level < this.levels; level++) {
         int x = this.quality.first(level, cameraX);
         int z = this.quality.first(level, cameraZ);
         moved |= x != this.firstX[level] || z != this.firstZ[level];
         this.firstX[level] = x;
         this.firstZ[level] = z;
      }

      long now = System.nanoTime();
      if (moved || now - this.looked > LOOK && (this.missing != 0 || this.outdated != 0)) {
         this.looked = now;
         this.look(cameraX, cameraZ, lookX, lookZ, now);
      }

      if (now - this.refined > REPAINT && !this.noFiner) {
         this.refined = now;
         this.lookFiner(cameraX, cameraZ, lookX, lookZ);
      }

      if (now - this.repainted > REPAINT) {
         this.repainted = now;
         for (Tile tile : this.shown) {
            if (tile != null && !tile.repainting && (tile.level == 0 && this.near.touched(tile.x, tile.z) || tile.stale(this.paint))) {
               tile.repainting = true;
               this.stale.add(tile);
            }
         }
      }
   }

   private void look(double cameraX, double cameraZ, double lookX, double lookZ, long now) {
      List<Wanted> list = new ArrayList<>();
      int missing = 0;
      int outdated = 0;
      boolean sweep = this.land.sweep();
      for (int level = this.levels - 1; level >= 0; level--) {
         int size = Levels.size(level);
         int here = 0;
         for (int dz = 0; dz < this.side; dz++) {
            for (int dx = 0; dx < this.side; dx++) {
               int x = this.firstX[level] + dx;
               int z = this.firstZ[level] + dz;
               Tile tile = this.shown[slot(level, x, z)];
               long key = key(level, x, z);
               boolean there = tile != null && tile.x == x && tile.z == z;
               if (there && !tile.made.outdated || this.failed.contains(key)) {
                  continue;
               }

               here += there ? 0 : 1;
               outdated += there ? 1 : 0;
               if (this.busy.contains(key)) {
                  continue;
               }

               double offX = (x + 0.5) * size - cameraX;
               double offZ = (z + 0.5) * size - cameraZ;
               double distance = Math.sqrt(offX * offX + offZ * offZ) / size;
               // Rough land everywhere first, then the nearest and what is looked at.
               boolean seen = distance < 3 || offX * lookX + offZ * lookZ > 0.5 * distance * size;
               double order = (this.levels - level) * 1000 + (seen ? distance : distance * 3);
               if (sweep && level > 2 && distance * size > SWEPT) {
                  order = SWEEP_ORDER + Math.floor((distance * size - SWEPT) / RING) * 10 + Math.atan2(offZ, offX);
               }

               list.add(there ? new Wanted(level, x, z, AGAIN + order, tile.made, null) : new Wanted(level, x, z, order));
            }
         }

         missing += here;
         if (here == 0 && this.complete[level] == 0) {
            this.complete[level] = now;
         }
      }

      list.sort(java.util.Comparator.comparingDouble(Wanted::order));
      this.wanted = list;
      this.next = new AtomicInteger();
      this.nextRead = new AtomicInteger();
      if (this.outdated != 0 && outdated == 0) {
         Afaics.LOG.info("All far land of another version made again {} s after opening", String.format(java.util.Locale.ROOT, "%.1f", (now - this.opened) / 1e9));
      }

      this.outdated = outdated;
      this.most = Math.max(this.most, missing);
      if (missing == 0 && this.most < 1000) {
         this.most = 0;
      } else if (missing == 0) {
         this.most = 0;
         StringBuilder times = new StringBuilder();
         for (int level = this.levels - 1; level >= 0; level--) {
            times.append(String.format(java.util.Locale.ROOT, " %.1f", (this.complete[level] - this.first) / 1e9));
         }

         Afaics.LOG.info("Far land complete out to {} blocks; seconds to each level, roughest first, since the first tile:{} (first tile {} s after opening); {}", this.quality.blocks(this.levels),
            times, String.format(java.util.Locale.ROOT, "%.1f", (this.first - this.opened) / 1e9), this.land.report() + (this.far == null ? "" : "; " + this.far.report()));
         Arrays.fill(this.complete, 0);
         this.first = now;
      }

      this.missing = missing;
   }

   /** Which tiles can be made better now, the nearest first. */
   private void lookFiner(double cameraX, double cameraZ, double lookX, double lookZ) {
      List<Wanted> list = new ArrayList<>();
      int rough = 0;
      int exactWanted = 0;
      int exactThere = 0;
      for (int level = 0; level < this.levels; level++) {
         int size = Levels.size(level);
         for (int dz = 0; dz < this.side; dz++) {
            for (int dx = 0; dx < this.side; dx++) {
               int x = this.firstX[level] + dx;
               int z = this.firstZ[level] + dz;
               Tile tile = this.shown(level, x, z);
               if (level == 0 && this.furthest(x, z, size, cameraX, cameraZ) > this.quality.covered()) {
                  exactWanted++;
                  exactThere += tile != null && tile.made.exact && (this.halves == null || !this.halves.lacks(x, z)) ? 1 : 0;
               }

               if (tile == null || tile.made.outdated && level > 0 || tile.made.exact && (level > 0 || this.halves == null || !this.halves.lacks(x, z))) {
                  continue;
               }

               double furthest = this.furthest(x, z, size, cameraX, cameraZ);
               if (level == 0) {
                  if (furthest > this.quality.covered()) {
                     rough++;
                     list.add(new Wanted(0, x, z, Together.order(x, z, furthest, cameraX, cameraZ, lookX, lookZ)));
                  }

                  continue;
               }

               SurfaceTile[] fine = new SurfaceTile[4];
               boolean all = true;
               for (int c = 0; c < 4 && all; c++) {
                  Tile child = this.shown(level - 1, x * 2 + (c & 1), z * 2 + (c >> 1));
                  all = child != null && child.made.exact && !child.made.outdated;
                  fine[c] = all ? child.made : null;
               }

               if (all) {
                  rough++;
                  list.add(new Wanted(level, x, z, -1, tile.made, fine));
               }
            }
         }
      }

      list.sort(java.util.Comparator.comparingDouble(Wanted::order));
      this.finer = list;
      this.nextFiner = new AtomicInteger();
      if (rough == 0 && this.rough > 100) {
         Afaics.LOG.info("Far land as exact as it gets {} s after opening; {}", String.format(java.util.Locale.ROOT, "%.1f", (System.nanoTime() - this.opened) / 1e9), this.land.report());
      }

      this.rough = rough;
      this.exactWanted = exactWanted;
      this.exactThere = exactThere;
   }

   /** Blocks from the camera to the tile's furthest corner. */
   private double furthest(int x, int z, int size, double cameraX, double cameraZ) {
      double offX = Math.abs((x + 0.5) * size - cameraX) + size / 2.0;
      double offZ = Math.abs((z + 0.5) * size - cameraZ) + size / 2.0;
      return Math.sqrt(offX * offX + offZ * offZ);
   }

   /** 0: this land has no exact tiles, or it is not known yet. */
   public int exactWanted() {
      return this.noFiner ? 0 : this.exactWanted;
   }

   public int exactThere() {
      return this.exactThere;
   }

   /** Tiles of all levels together. */
   public int all() {
      return this.levels * this.side * this.side;
   }

   /** Tiles that will still get better; -1: not known. */
   public int rough() {
      return this.noFiner ? 0 : this.rough;
   }

   /** A tile to send to the graphics card, or null; {@link #sent} once it is. */
   public Tile poll() {
      for (Tile tile; (tile = this.made.poll()) != null;) {
         this.busy.remove(key(tile.level, tile.x, tile.z));
         int dx = tile.x - this.firstX[tile.level];
         int dz = tile.z - this.firstZ[tile.level];
         if (dx >= 0 && dx < this.side && dz >= 0 && dz < this.side) {
            return tile;
         }
      }

      return null;
   }

   public void sent(Tile tile) {
      if (this.first == 0) {
         this.first = System.nanoTime();
      }

      tile.heights = null;
      tile.slopes = null;
      tile.colours = null;
      tile.waters = null;
      tile.repainting = false;
      this.shown[slot(tile.level, tile.x, tile.z)] = tile;
   }

   /** The player's textures changed: every tile gets its colours again. */
   public void repaint() {
      this.paint++;
   }

   /** Tiles not there yet; -1: not known. */
   public int missing() {
      return this.missing;
   }

   /** The part of all tiles that is there, 0 to 1. */
   public float there() {
      return this.missing < 0 ? 0 : 1 - this.missing / (float)(this.levels * this.side * this.side);
   }

   /** What the finest tiles that are there were made from. */
   public List<SurfaceTile> finest() {
      List<SurfaceTile> all = new ArrayList<>();
      for (int i = 0; i < this.side * this.side; i++) {
         if (this.shown[i] != null) {
            all.add(this.shown[i].made);
         }
      }

      return all;
   }

   private Tile shown(int level, int x, int z) {
      Tile tile = this.shown[slot(level, x, z)];
      return tile != null && tile.x == x && tile.z == z ? tile : null;
   }

   /** Whether the finest tile that holds this block is there. */
   public boolean finest(int blockX, int blockZ) {
      return this.shown(0, Math.floorDiv(blockX, Levels.size(0)), Math.floorDiv(blockZ, Levels.size(0))) != null;
   }

   private boolean drawable(int level, int x, int z) {
      return this.shown(level, x, z) != null && this.shown(level, x + 1, z) != null && this.shown(level, x, z + 1) != null && this.shown(level, x + 1, z + 1) != null;
   }

   /** Takes the tiles to draw. */
   public interface Sink {
      /** Whether any of the box can be seen; if not, nothing in it is offered. */
      boolean seen(double x0, double low, double z0, double x1, double high, double z1);

      void draw(Tile tile);
   }

   /**
    * Offers what is to be drawn now: every place once, as fine as its tiles allow. reach: points from the camera to where a
    * level has taken the next one's shape: from there on that one is drawn, with a quarter of the triangles.
    */
   public void draw(Sink sink, double cameraX, double cameraZ, float reach) {
      this.eyeX = cameraX;
      this.eyeZ = cameraZ;
      this.eyeReach = reach + 1;
      int top = this.levels - 1;
      for (int dz = 0; dz < this.drawn; dz++) {
         for (int dx = 0; dx < this.drawn; dx++) {
            int x = this.firstX[top] + dx;
            int z = this.firstZ[top] + dz;
            if (this.drawable(top, x, z)) {
               this.draw(sink, top, x, z);
            }
         }
      }
   }

   private double eyeX;
   private double eyeZ;
   private double eyeReach;

   /** Whether any of this tile is nearer than where the level below has become this one. */
   private boolean near(int level, int x, int z) {
      double size = Levels.size(level);
      double dx = Math.max(Math.max(x * size - this.eyeX, this.eyeX - (x + 1) * size), 0);
      double dz = Math.max(Math.max(z * size - this.eyeZ, this.eyeZ - (z + 1) * size), 0);
      double most = this.eyeReach * Levels.spacing(level - 1);
      return dx * dx + dz * dz < most * most;
   }

   private void draw(Sink sink, int level, int x, int z) {
      Tile tile = this.shown(level, x, z);
      int size = Levels.size(level);
      // Finer points may stand higher and lower than the rough ones between which they are.
      double spare = level == 0 ? 1 : size / 8.0;
      if (!sink.seen((double)x * size, tile.low - spare, (double)z * size, (double)(x + 1) * size, tile.high + spare, (double)(z + 1) * size)) {
         return;
      }

      if (level > 0 && this.near(level, x, z)) {
         int fine = level - 1;
         int dx = x * 2 - this.firstX[fine];
         int dz = z * 2 - this.firstZ[fine];
         if (dx >= 0 && dx < this.drawn && dz >= 0 && dz < this.drawn && this.drawable(fine, x * 2, z * 2) && this.drawable(fine, x * 2 + 1, z * 2)
            && this.drawable(fine, x * 2, z * 2 + 1) && this.drawable(fine, x * 2 + 1, z * 2 + 1)) {
            for (int c = 0; c < 4; c++) {
               this.draw(sink, fine, x * 2 + (c & 1), z * 2 + (c >> 1));
            }

            return;
         }
      }

      sink.draw(tile);
   }
}
