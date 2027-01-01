package com.afaics.near;

import com.afaics.Afaics;
import com.afaics.api.BlockLand;
import com.afaics.api.BlockTile;
import com.afaics.api.SurfaceTile;
import com.afaics.surface.Light;
import com.afaics.surface.Tile;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The blocks around the player, out to where one is hardly a pixel: chunks taken from the game as it shows them, read from
 * disk, or made by a generator, in that order of worth; and their faces. Its work is done by the {@link Crew}'s threads, the
 * faces are taken by the render thread.
 */
public final class Near {
   /** Blocks a side of what is drawn or left out as a whole. */
   public static final int CELL = 32;
   /** Every chunk up to here past the last blocks drawn is asked for, for the surface to follow the same heights. */
   private static final int SPARE = 64;
   private static final int SIZE = BlockTile.SIZE;
   private static final int TILE = SIZE * 16;
   /** Blocks over which the surface goes from the heights of the blocks to its own. */
   private static final float EDGE = 64;
   private static final long PLAN = 30_000_000L;

   /** Gives a chunk's sections to the maker. */
   @FunctionalInterface
   public interface Filler {
      void fill(Packed.Maker maker, Names names);
   }

   private record Taken(int x, int z, Filler filler, long since) {
   }

   private final Names names;
   private final Looks looks;
   private final int water;
   private final Store store;
   private final Map<Long, Chunk> chunks = new ConcurrentHashMap<>();
   /** Tiles whose chunks were read or made; those being so. */
   private final Set<Long> settled = ConcurrentHashMap.newKeySet();
   private final Set<Long> tilesBusy = ConcurrentHashMap.newKeySet();
   private final ConcurrentLinkedQueue<Taken> taken = new ConcurrentLinkedQueue<>();
   /** Cells whose faces are missing or old; those being worked out. */
   private final Set<Long> dirty = ConcurrentHashMap.newKeySet();
   private final Set<Long> cellsBusy = ConcurrentHashMap.newKeySet();
   private final ConcurrentLinkedQueue<CellMesh> made = new ConcurrentLinkedQueue<>();
   /** The surface's finest tiles (as large as ours) that lie on other heights or colours now. */
   private final Set<Long> touched = ConcurrentHashMap.newKeySet();
   private volatile BlockLand land;
   /** Up to where there are blocks. */
   private volatile int end;
   private volatile Halves halves;
   /** Changes with what is kept of a chunk. */
   private static final int FORMAT = 2;
   private volatile int version;
   private volatile boolean opened;
   private volatile double cameraX;
   private volatile double cameraZ;
   private volatile boolean placed;
   private volatile List<long[]> tiles = List.of();
   private volatile AtomicInteger nextTile = new AtomicInteger();
   private volatile List<long[]> cells = List.of();
   private volatile AtomicInteger nextCell = new AtomicInteger();
   private long planned;
   private long tilesPlanned;
   private final Object planning = new Object();
   private final ThreadLocal<Mesher> meshers = ThreadLocal.withInitial(Mesher::new);
   private final ThreadLocal<Packed.Maker> makers = ThreadLocal.withInitial(Packed.Maker::new);
   private final LongAdder read = new LongAdder();
   private final LongAdder generated = new LongAdder();
   private final LongAdder seen = new LongAdder();
   private final LongAdder bytes = new LongAdder();
   private final LongAdder meshes = new LongAdder();
   private final LongAdder readNanos = new LongAdder();
   private final LongAdder makeNanos = new LongAdder();
   private final LongAdder meshNanos = new LongAdder();
   private final long started = System.nanoTime();
   private volatile boolean complete;
   private volatile int left = -1;
   /** Tiles whose chunks are needed, and those of them read or made. */
   private volatile int tilesWanted;
   private volatile int tilesThere;
   /** Chunks the game shows from the player on; whether there is land past them. */
   private volatile int game;
   private volatile boolean wide;
   private static final long AGAIN = 5_000_000_000L;
   /** Tiles with unknown chunks, and the {@link BlockLand#stamp} they were made at; those to be made again. */
   private final Map<Long, Long> lacking = new ConcurrentHashMap<>();
   private final ConcurrentLinkedQueue<Long> again = new ConcurrentLinkedQueue<>();
   private long lookedAgain;
   private boolean failed;

   /** folder: where this dimension is kept; names: this world's. */
   public Near(Path folder, Names names, Looks looks, int end) throws IOException {
      this.end = end;
      this.names = names;
      this.looks = looks;
      this.water = names.of(Blocks.WATER.defaultBlockState());
      this.store = new Store(folder, names);
   }

   /** What makes the chunks nobody has seen, or null; until this is called none are made. end: up to where there are blocks. */
   public void open(BlockLand land, int end) {
      this.end = end;
      this.land = land;
      this.version = land == null ? 0 : land.version().hashCode() * 31 + FORMAT;
      this.opened = true;
   }

   void halves(Halves halves) {
      this.halves = halves;
   }

   /** The 8 x 8 chunks (z * 8 + x) of tile (x, z), or null if any is not known. */
   Chunk[] whole(int x, int z) {
      Chunk[] all = new Chunk[SIZE * SIZE];
      for (int c = 0; c < all.length; c++) {
         all[c] = this.chunks.get(key(x * SIZE + c % SIZE, z * SIZE + c / SIZE));
         if (all[c] == null) {
            return null;
         }
      }

      return all;
   }

   static long key(int x, int z) {
      return (long)x << 32 | z & 0xFFFFFFFFL;
   }

   private static int x(long key) {
      return (int)(key >> 32);
   }

   private static int z(long key) {
      return (int)key;
   }

   /** Blocks from the camera to the nearest corner or side of the square (x, z) of this size. */
   private double distance(int x, int z, int size) {
      double dx = Math.max(Math.max((double)x * size - this.cameraX, this.cameraX - (double)(x + 1) * size), 0);
      double dz = Math.max(Math.max((double)z * size - this.cameraZ, this.cameraZ - (double)(z + 1) * size), 0);
      return Math.sqrt(dx * dx + dz * dz);
   }

   // ---- the game's threads ----

   public void camera(double x, double z) {
      this.cameraX = x;
      this.cameraZ = z;
      this.placed = true;
   }

   /** The game shows this chunk, or it changed. The filler runs later on another thread. */
   public void take(int x, int z, Filler filler) {
      this.taken.add(new Taken(x, z, filler, System.nanoTime()));
   }

   /** What is known of this chunk, for a {@link Packed.View}: another array once it changes; or null. */
   public byte[] packed(int x, int z) {
      Chunk chunk = this.chunks.get(key(x, z));
      return chunk == null ? null : chunk.packed;
   }

   /** Faces to send to the graphics card in place of the cell's old ones, or null. */
   public CellMesh poll() {
      return this.made.poll();
   }

   /** The render thread let go of the cell's faces: they are made again when it is near. */
   public void dropped(int x, int z) {
      this.dirty.add(key(x, z));
   }

   /** Resource packs were loaded: every colour again. */
   public void repaint() {
      for (Chunk chunk : this.chunks.values()) {
         this.taken.add(new Taken(chunk.x, chunk.z, null, 0));
      }
   }

   /** Whether there is land worth showing past what the game itself shows, this many chunks far. */
   public boolean wide(int game) {
      this.game = game;
      return this.wide;
   }

   /** (Once shown it goes at far fewer: no coming and going while the player walks.) */
   private void look() {
      int edge = this.game + 2;
      int middleX = (int)Math.floor(this.cameraX / 16);
      int middleZ = (int)Math.floor(this.cameraZ / 16);
      int outside = 0;
      for (long key : this.chunks.keySet()) {
         outside += Math.max(Math.abs(x(key) - middleX), Math.abs(z(key) - middleZ)) > edge ? 1 : 0;
      }

      this.wide = outside > (this.wide ? 50 : 150);
   }

   /** Tiles with chunks still unknown whose land may have more by now, as a world's saved chunks do. */
   private void lookAgain(long now) {
      BlockLand land = this.land;
      if (land == null || now - this.lookedAgain < AGAIN) {
         return;
      }

      this.lookedAgain = now;
      for (Map.Entry<Long, Long> tile : this.lacking.entrySet()) {
         long key = tile.getKey();
         if (this.tilesBusy.contains(key)) {
            continue;
         }

         if (!this.settled.contains(key)) {
            this.lacking.remove(key);
         } else if (land.stamp(x(key), z(key)) != tile.getValue()) {
            this.lacking.remove(key);
            this.again.add(key);
         }
      }
   }

   /** Pieces of work left; -1: not known yet. */
   public int missing() {
      return this.left;
   }

   public int tilesWanted() {
      return this.tilesWanted;
   }

   public int tilesThere() {
      return this.tilesThere;
   }

   public String report() {
      double read = Math.max(1, this.read.sum()) * 1e6;
      double made = Math.max(1, this.generated.sum()) * 1e6;
      double meshes = Math.max(1, this.meshes.sum()) * 1e6;
      long bytes = 0;
      for (Chunk chunk : this.chunks.values()) {
         bytes += chunk.packed.length;
      }

      return String.format(Locale.ROOT, "%,d chunks known (%d MB packed): %,d read (%.2f ms of thread time each), %,d generated (%.2f ms), %,d from the game; %,d cells of faces (%.2f ms)",
         this.chunks.size(), bytes >> 20, this.read.sum(), this.readNanos.sum() / read, this.generated.sum(), this.makeNanos.sum() / made, this.seen.sum(), this.meshes.sum(),
         this.meshNanos.sum() / meshes);
   }

   // ---- the crew's threads ----

   /** Chunks the game showed, then faces. */
   public boolean quick() {
      Taken taken = this.taken.poll();
      if (taken != null) {
         this.take(taken);
         return true;
      }

      long[] cell = this.cell();
      if (cell == null) {
         return false;
      }

      long key = cell[0];
      long start = System.nanoTime();
      this.dirty.remove(key);
      try {
         byte[][] around = new byte[16][];
         int cx = x(key) * 2 - 1;
         int cz = z(key) * 2 - 1;
         for (int c = 0; c < 16; c++) {
            Chunk chunk = this.chunks.get(key(cx + (c & 3), cz + (c >> 2)));
            around[c] = chunk == null ? null : chunk.packed;
         }

         this.made.add(this.meshers.get().mesh(x(key), z(key), around, this.looks, false));
         this.meshes.increment();
         this.meshNanos.add(System.nanoTime() - start);
      } finally {
         this.cellsBusy.remove(key);
      }

      return true;
   }

   private void take(Taken taken) {
      if (taken.filler == null) {
         Chunk old = this.chunks.get(key(taken.x, taken.z));
         if (old != null) {
            this.put(new Chunk(old.x, old.z, old.packed, old.source, this.looks), true);
         }

         return;
      }

      Packed.Maker maker = this.makers.get();
      maker.begin();
      taken.filler.fill(maker, this.names);
      byte[] packed = maker.pack(this.looks, this.water);
      if (packed == null) {
         return;
      }

      Chunk old = this.chunks.get(key(taken.x, taken.z));
      if (old != null && old.source == Chunk.REAL && java.util.Arrays.equals(old.packed, packed)) {
         return;
      }

      this.seen.increment();
      this.keep(taken.x, taken.z, packed, Chunk.REAL);
   }

   private void keep(int x, int z, byte[] packed, byte source) {
      Chunk chunk = new Chunk(x, z, packed, source, this.looks);
      if (!chunk.dark && this.put(chunk, false)) {
         this.store.write(x, z, new Store.Kept(packed, source, source == Chunk.REAL ? 0 : this.version));
      }
   }

   /** False: a better one is there. */
   private boolean put(Chunk chunk, boolean again) {
      long key = key(chunk.x, chunk.z);
      Chunk[] before = new Chunk[1];
      Chunk now = this.chunks.compute(key, (k, old) -> {
         before[0] = old;
         return old != null && old.source > chunk.source || again && old == null ? old : chunk;
      });
      if (now != chunk) {
         return false;
      }

      // The cells whose faces look at it: its own, and those beside it.
      for (int d = 0; d < 5; d++) {
         int x = chunk.x + (d == 1 ? 1 : d == 2 ? -1 : 0);
         int z = chunk.z + (d == 3 ? 1 : d == 4 ? -1 : 0);
         this.dirty.add(key(x >> 1, z >> 1));
      }

      Halves halves = this.halves;
      if (halves != null && (before[0] == null || !java.util.Arrays.equals(before[0].packed, chunk.packed))) {
         halves.changed(chunk.x, chunk.z);
      }

      if (before[0] == null || !before[0].same(chunk)) {
         int reach = (int)EDGE / 16;
         for (int x = Math.floorDiv(chunk.x - reach, SIZE); x <= Math.floorDiv(chunk.x + reach, SIZE); x++) {
            for (int z = Math.floorDiv(chunk.z - reach, SIZE); z <= Math.floorDiv(chunk.z + reach, SIZE); z++) {
               this.touched.add(key(x, z));
            }
         }
      }

      return true;
   }

   /** The next cell to work out, taken; null: none now. */
   private long[] cell() {
      for (int pass = 0; pass < 2; pass++) {
         List<long[]> cells = this.cells;
         AtomicInteger next = this.nextCell;
         for (int i; (i = next.getAndIncrement()) < cells.size();) {
            if (this.dirty.contains(cells.get(i)[0]) && this.cellsBusy.add(cells.get(i)[0])) {
               return cells.get(i);
            }
         }

         if (pass == 0 && !this.plan()) {
            return null;
         }
      }

      return null;
   }

   /** Looks again at what is missing, at most every {@link #PLAN}. */
   private boolean plan() {
      synchronized (this.planning) {
         long now = System.nanoTime();
         if (!this.placed || now - this.planned < PLAN) {
            return false;
         }

         List<long[]> cells = new ArrayList<>();
         int waiting = 0;
         for (long key : this.dirty) {
            double distance = this.distance(x(key), z(key), CELL);
            if (distance < this.end) {
               waiting++;
               if (!this.cellsBusy.contains(key) && this.ready(key)) {
                  cells.add(new long[]{key, (long)distance});
               }
            }
         }

         cells.sort(Comparator.comparingLong(cell -> cell[1]));
         this.cells = cells;
         this.nextCell = new AtomicInteger();
         if (now - this.tilesPlanned > 5 * PLAN) {
            this.tilesPlanned = now;
            this.planTiles();
            this.look();
            this.lookAgain(now);
         }

         int left = this.opened ? waiting + this.cellsBusy.size() + this.tiles.size() + this.tilesBusy.size() + this.made.size() : -1;
         if (left == 0 && !this.complete) {
            this.complete = true;
            Afaics.LOG.info("Near land complete {} s after opening: {}", String.format(Locale.ROOT, "%.1f", (now - this.started) / 1e9), this.report());
         } else if (left > 500) {
            this.complete = false;
         }

         this.left = left;
         this.planned = now;
         return true;
      }
   }

   /** No chunk its faces depend on is still to come: a cell is worked out once, not once per neighbour. */
   private boolean ready(long cell) {
      for (int c = 0; c < 16; c++) {
         int x = x(cell) * 2 - 1 + (c & 3);
         int z = z(cell) * 2 - 1 + (c >> 2);
         if (!this.chunks.containsKey(key(x, z)) && !this.settled.contains(key(Math.floorDiv(x, SIZE), Math.floorDiv(z, SIZE)))) {
            return false;
         }
      }

      return true;
   }

   private void planTiles() {
      int known = this.end + SPARE;
      int forget = known + 2 * TILE;
      int reach = known / TILE + 1;
      int middleX = (int)Math.floor(this.cameraX / TILE);
      int middleZ = (int)Math.floor(this.cameraZ / TILE);
      List<long[]> tiles = new ArrayList<>();
      int wanted = 0;
      int there = 0;
      for (int x = middleX - reach; x <= middleX + reach; x++) {
         for (int z = middleZ - reach; z <= middleZ + reach; z++) {
            double distance = this.distance(x, z, TILE);
            long key = key(x, z);
            wanted += distance < known ? 1 : 0;
            there += distance < known && this.settled.contains(key) ? 1 : 0;
            if (distance < known && !this.settled.contains(key) && !this.tilesBusy.contains(key)) {
               tiles.add(new long[]{key, (long)Together.order(x, z, distance, this.cameraX, this.cameraZ, 0, 0)});
            }
         }
      }

      this.tilesThere = there;
      this.tilesWanted = wanted;
      tiles.sort(Comparator.comparingLong(tile -> tile[1]));
      this.tiles = this.opened ? tiles : List.of();
      this.nextTile = new AtomicInteger();
      // Behind the player.
      this.settled.removeIf(key -> this.distance(x(key), z(key), TILE) > forget);
      this.chunks.keySet().removeIf(key -> this.distance(Math.floorDiv(x(key), SIZE), Math.floorDiv(z(key), SIZE), TILE) > forget);
      this.dirty.removeIf(key -> this.distance(x(key), z(key), CELL) > forget + TILE);
      this.touched.removeIf(key -> this.distance(x(key), z(key), TILE) > forget + TILE);
   }

   /** Reads or makes one tile's chunks. ready: whether the generator can work yet. */
   public boolean tile(boolean ready) {
      if (!this.opened || !ready && this.land != null) {
         return false;
      }

      List<long[]> tiles = this.tiles;
      AtomicInteger next = this.nextTile;
      for (int i; (i = next.getAndIncrement()) < tiles.size();) {
         long key = tiles.get(i)[0];
         if (!this.settled.contains(key) && this.tilesBusy.add(key)) {
            try {
               this.tile(x(key), z(key));
               this.settled.add(key);
            } catch (java.util.concurrent.CancellationException closing) {
               return false;
            } catch (RuntimeException | LinkageError failure) {
               this.settled.add(key);
               if (!this.failed) {
                  this.failed = true;
                  Afaics.LOG.error("Near land at {} {} could not be made; more of these are not logged", x(key) * TILE, z(key) * TILE, failure);
               }
            } finally {
               this.tilesBusy.remove(key);
            }

            return true;
         }
      }

      Long key = this.again.poll();
      if (key != null && this.tilesBusy.add(key)) {
         try {
            this.tile(x(key), z(key));
         } catch (java.util.concurrent.CancellationException closing) {
            return false;
         } catch (RuntimeException | LinkageError failure) {
            // It stays as it is.
            if (!this.failed) {
               this.failed = true;
               Afaics.LOG.error("Near land at {} {} could not be made again; more of these are not logged", x(key) * TILE, z(key) * TILE, failure);
            }
         } finally {
            this.tilesBusy.remove(key);
         }

         return true;
      }

      return false;
   }

   private void tile(int tx, int tz) {
      long start = System.nanoTime();
      boolean[] wanted = new boolean[SIZE * SIZE];
      int missing = 0;
      int read = 0;
      for (int c = 0; c < SIZE * SIZE; c++) {
         int x = tx * SIZE + c % SIZE;
         int z = tz * SIZE + c / SIZE;
         if (this.chunks.containsKey(key(x, z))) {
            continue;
         }

         Store.Kept kept = this.store.read(x, z);
         if (kept != null && (kept.source() == Chunk.REAL || this.land == null || kept.version() == this.version)) {
            try {
               Chunk chunk = new Chunk(x, z, kept.packed(), kept.source(), this.looks);
               if (!chunk.dark) {
                  this.put(chunk, false);
                  read++;
                  continue;
               }
            } catch (RuntimeException broken) {
               // Made again.
            }
         }

         wanted[c] = true;
         missing++;
      }

      long made = System.nanoTime();
      this.read.add(read);
      this.readNanos.add(read == 0 ? 0 : made - start);
      if (missing > 0 && this.land != null) {
         Making tile = new Making(tx, tz, wanted);
         long stamp = this.land.stamp(tx, tz);
         this.land.make(tile);
         for (boolean lacks : wanted) {
            if (lacks && stamp != 0) {
               this.lacking.put(key(tx, tz), stamp);
               break;
            }
         }

         this.generated.add(tile.count);
         this.makeNanos.add(System.nanoTime() - made);
      }
   }

   private final class Making implements BlockTile {
      private final int x;
      private final int z;
      private final boolean[] wanted;
      private final Packed.Maker maker = Near.this.makers.get();
      private long current = Long.MIN_VALUE;
      private int count;

      Making(int x, int z, boolean[] wanted) {
         this.x = x;
         this.z = z;
         this.wanted = wanted;
      }

      @Override
      public int x() {
         return this.x;
      }

      @Override
      public int z() {
         return this.z;
      }

      private int at(int chunkX, int chunkZ) {
         int dx = chunkX - this.x * SIZE;
         int dz = chunkZ - this.z * SIZE;
         return dx < 0 || dz < 0 || dx >= SIZE || dz >= SIZE ? -1 : dz * SIZE + dx;
      }

      @Override
      public boolean wanted(int chunkX, int chunkZ) {
         int at = this.at(chunkX, chunkZ);
         return at >= 0 && this.wanted[at];
      }

      @Override
      public int block(BlockState state) {
         return Near.this.names.of(state);
      }

      @Override
      public int biome(Holder<Biome> biome) {
         return Near.this.names.of(biome);
      }

      @Override
      public void section(int chunkX, int sectionY, int chunkZ, int[] blocks, byte[] sky, int[] biomes) {
         long key = key(chunkX, chunkZ);
         if (key != this.current) {
            this.current = key;
            this.maker.begin();
         }

         this.maker.section(sectionY, blocks, sky, biomes);
      }

      @Override
      public void done(int chunkX, int chunkZ, boolean real) {
         int at = this.at(chunkX, chunkZ);
         byte[] packed = this.current == key(chunkX, chunkZ) ? this.maker.pack(Near.this.looks, Near.this.water) : null;
         this.current = Long.MIN_VALUE;
         if (packed != null && at >= 0) {
            this.count += this.wanted[at] ? 1 : 0;
            this.wanted[at] = false;
            Near.this.keep(chunkX, chunkZ, packed, real ? Chunk.REAL : Chunk.GENERATED);
         }
      }
   }

   /** The crew has stopped. */
   public void close() {
      this.store.close();
      try {
         this.store.join(20_000L);
      } catch (InterruptedException again) {
         Thread.currentThread().interrupt();
      }
   }

   // ---- for the surface ----

   /** Development: the biome on the ground of the blocks known there, or null. */
   public String biome(int blockX, int blockZ) {
      Chunk chunk = this.chunks.get(key(blockX >> 4, blockZ >> 4));
      if (chunk == null) {
         return null;
      }

      Packed.View view = new Packed.View(chunk.packed);
      for (int y = view.top - 1; y >= view.bottom; y--) {
         int block = view.block(blockX & 15, y, blockZ & 15);
         if (block != Names.AIR && !this.looks.tree(block) && (block == Names.BURIED || this.looks.kind(block) != Looks.PLANT)) {
            return this.names.biome(view.biome(blockX & 15, y, blockZ & 15)).getRegisteredName();
         }
      }

      return null;
   }

   /** Whether the surface's finest tile (x, z) should be made again; says so once. */
   public boolean touched(int x, int z) {
      return !this.touched.isEmpty() && this.touched.remove(key(x, z));
   }

   /** The heights and colours of the blocks at the points of one of the surface's finest tiles, or null: none known there. */
   public Tile.Real real(SurfaceTile tile) {
      int side = SurfaceTile.SIDE;
      int reach = (int)EDGE / 16;
      int wide = SIZE + 2 * reach + 2;
      int cx = (tile.x >> 4) - reach - 1;
      int cz = (tile.z >> 4) - reach - 1;
      Chunk[] around = new Chunk[wide * wide];
      List<int[]> unknown = new ArrayList<>();
      for (int c = 0; c < around.length; c++) {
         around[c] = this.chunks.get(key(cx + c % wide, cz + c / wide));
         if (around[c] == null) {
            unknown.add(new int[]{(cx + c % wide) * 16, (cz + c / wide) * 16});
         }
      }

      if (unknown.size() == around.length) {
         return null;
      }

      Tile.Real real = new Tile.Real();
      float[] sums = new float[12];
      boolean any = false;
      for (int p = 0; p < side * side; p++) {
         int x = tile.x + (p % side - 1) * tile.spacing;
         int z = tile.z + (p / side - 1) * tile.spacing;
         // How far the nearest unknown chunk is.
         float near = EDGE * EDGE;
         for (int[] corner : unknown) {
            float dx = Math.max(Math.max(corner[0] - x, x - corner[0] - 16), 0);
            float dz = Math.max(Math.max(corner[1] - z, z - corner[1] - 16), 0);
            near = Math.min(near, dx * dx + dz * dz);
         }

         if (near < 1) {
            continue;
         }

         // The four squares that meet in the point.
         java.util.Arrays.fill(sums, 0);
         float dry = 0;
         float floor = 0;
         float level = 0;
         float cover = 0;
         float crown = 0;
         int wets = 0;
         int material = 0;
         for (int q = 0; q < 4; q++) {
            int bx = x - ((q & 1) == 0 ? 4 : 0);
            int bz = z - (q < 2 ? 4 : 0);
            Chunk chunk = around[((bz >> 4) - cz) * wide + (bx >> 4) - cx];
            int square = (bz & 15) >> 2 << 2 | (bx & 15) >> 2;
            if (Float.isNaN(chunk.water[square])) {
               dry += chunk.ground[square];
            } else {
               wets++;
               floor += chunk.ground[square];
               level += chunk.water[square];
               Light.add(sums, 6, chunk.wet[square], 1);
            }

            cover += chunk.cover[square] * 0.25F;
            crown += chunk.crown[square] * 0.25F;
            Light.add(sums, 0, chunk.top[square], 0.25F);
            Light.add(sums, 3, chunk.side[square], 0.25F);
            Light.add(sums, 9, chunk.leaf[square], chunk.cover[square] * 0.25F);
            material = chunk.top[square] & 0xFF000000;
         }

         any = true;
         boolean wet = wets >= 2;
         float weight = (float)Math.sqrt(near) / EDGE;
         real.weight[p] = weight;
         real.ground[p] = tile.ground[p] + ((wet ? floor / wets : dry / (4 - wets)) - tile.ground[p]) * weight;
         real.cover[p] = cover;
         real.leaf[p] = cover == 0 ? 0 : 1 << 24 | Light.stored(sums[9] / cover, sums[10] / cover, sums[11] / cover);
         real.crown[p] = wet ? 0 : crown;
         real.water[p] = wets > 0 ? level / wets : Float.NaN;
         real.top[p] = material | Light.stored(sums[0], sums[1], sums[2]);
         real.side[p] = Light.stored(sums[3], sums[4], sums[5]);
         real.wet[p] = wets == 0 ? 0 : 190 << 24 | Light.stored(sums[6] / wets, sums[7] / wets, sums[8] / wets);
      }

      return any ? real : null;
   }
}
