package com.afaics.near;

import com.afaics.api.BlockTile;
import com.afaics.Afaics;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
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
import net.minecraft.world.level.block.state.BlockState;

/**
 * Blocks twice as large ({@link Halver}) between those around the player ({@link Near}) and the smooth surface: crowns,
 * trunks and the layers of a cliff keep their shape there when the player zooms in. They come from the chunks around the
 * player, from disk, or from the run that makes the surface's exact tiles ({@link com.afaics.api.FarLand#exact}).
 */
public final class Halves {
   /** Chunks of ours a side of a tile, and their size in blocks. */
   private static final int SIZE = BlockTile.SIZE / 2;
   private static final int CHUNK = 32;
   private static final int TILE = SIZE * CHUNK;
   private static final int CELL = Near.CELL * 2;
   /** Up to here the blocks are the player's own; from here on ours, where there are any. */
   public static final int START = 800;
   /** None is drawn further away. */
   public static final int END = 1660;
   /** Tiles with nothing further away than this are not needed yet. */
   private static final int INNER = START - 40;
   private static final int FORGET = END + 3 * TILE;
   private static final long PLAN = 60_000_000L;
   /** Changes with how blocks are joined. */
   private static final int FORMAT = 4;

   private final Near near;
   private final Names names;
   private final Looks looks;
   private final Store store;
   private final int water;
   private final int version;
   private final Map<Long, byte[]> chunks = new ConcurrentHashMap<>();
   /** Tiles whose chunks are here; those that only {@link com.afaics.api.FarLand#exact} can give. */
   private final Set<Long> settled = ConcurrentHashMap.newKeySet();
   private final Set<Long> lacking = ConcurrentHashMap.newKeySet();
   /** Whose blocks could not be made: the surface alone. */
   private final Set<Long> gone = ConcurrentHashMap.newKeySet();
   private final Set<Long> busy = ConcurrentHashMap.newKeySet();
   private final Set<Long> dirty = ConcurrentHashMap.newKeySet();
   private final Set<Long> cellsBusy = ConcurrentHashMap.newKeySet();
   private final ConcurrentLinkedQueue<CellMesh> made = new ConcurrentLinkedQueue<>();
   private volatile List<long[]> tiles = List.of();
   private volatile AtomicInteger nextTile = new AtomicInteger();
   private volatile List<long[]> cells = List.of();
   private volatile AtomicInteger nextCell = new AtomicInteger();
   private volatile double cameraX;
   private volatile double cameraZ;
   private volatile boolean placed;
   private volatile int left = -1;
   /** The land gives no blocks with its exact tiles. */
   private volatile boolean off;
   private long planned;
   private final Object planning = new Object();
   private final ThreadLocal<Mesher> meshers = ThreadLocal.withInitial(Mesher::new);
   private final ThreadLocal<Packed.Maker> makers = ThreadLocal.withInitial(Packed.Maker::new);
   private final ThreadLocal<Halver> halvers = ThreadLocal.withInitial(Halver::new);
   private final LongAdder halved = new LongAdder();
   private final LongAdder halfNanos = new LongAdder();
   private final LongAdder meshes = new LongAdder();
   private final LongAdder meshNanos = new LongAdder();

   public Halves(Path folder, Near near, Names names, Looks looks, String version) throws IOException {
      this.store = new Store(folder, names);
      this.near = near;
      this.names = names;
      this.looks = looks;
      this.water = names.of(net.minecraft.world.level.block.Blocks.WATER.defaultBlockState());
      this.version = version.hashCode() * 31 + FORMAT;
      near.halves(this);
   }

   private static int x(long key) {
      return (int)(key >> 32);
   }

   private static int z(long key) {
      return (int)key;
   }

   /** Blocks from the camera to the nearest point of the square (x, z) of this size, or to its furthest. */
   private double distance(int x, int z, int size, boolean furthest) {
      double toX = Math.max((double)x * size - this.cameraX, this.cameraX - (double)(x + 1) * size);
      double toZ = Math.max((double)z * size - this.cameraZ, this.cameraZ - (double)(z + 1) * size);
      double dx = furthest ? Math.max(Math.abs(x * (double)size - this.cameraX), Math.abs((x + 1) * (double)size - this.cameraX)) : Math.max(toX, 0);
      double dz = furthest ? Math.max(Math.abs(z * (double)size - this.cameraZ), Math.abs((z + 1) * (double)size - this.cameraZ)) : Math.max(toZ, 0);
      return Math.sqrt(dx * dx + dz * dz);
   }

   // ---- the render thread ----

   public void camera(double x, double z) {
      this.cameraX = x;
      this.cameraZ = z;
      this.placed = true;
   }

   public CellMesh poll() {
      return this.made.poll();
   }

   /** The render thread let go of the cell's faces. */
   public void dropped(int x, int z) {
      this.dirty.add(Near.key(x, z));
   }

   /** Pieces of work left that need no exact tile; -1: not known yet. */
   public int missing() {
      return this.off ? 0 : this.left;
   }

   public String report() {
      long bytes = 0;
      for (byte[] chunk : this.chunks.values()) {
         bytes += chunk.length;
      }

      return String.format(Locale.ROOT, "%,d chunks of large blocks (%d MB packed): %,d tiles joined (%.1f ms of thread time each), %,d cells of faces (%.2f ms)", this.chunks.size(), bytes >> 20,
         this.halved.sum(), this.halfNanos.sum() / 1e6 / Math.max(1, this.halved.sum()), this.meshes.sum(), this.meshNanos.sum() / 1e6 / Math.max(1, this.meshes.sum()));
   }

   /** New colours: the faces only name them, but blocks may join otherwise. */
   public void repaint() {
      this.settled.forEach(this::touch);
   }

   // ---- any thread ----

   /** Whether this tile's blocks can only come with its exact surface. */
   public boolean lacks(int x, int z) {
      return !this.off && this.lacking.contains(Near.key(x, z));
   }

   public void off() {
      this.off = true;
   }

   public boolean isOff() {
      return this.off;
   }

   /** A chunk around the player changed: its tile is joined again when it is needed. */
   void changed(int chunkX, int chunkZ) {
      this.settled.remove(Near.key(Math.floorDiv(chunkX, BlockTile.SIZE), Math.floorDiv(chunkZ, BlockTile.SIZE)));
   }

   /** Joins blocks or finds faces; false: nothing to do now. */
   public boolean run() {
      if (this.off || !this.placed) {
         return false;
      }

      for (int pass = 0; pass < 2; pass++) {
         List<long[]> cells = this.cells;
         AtomicInteger next = this.nextCell;
         for (int i; (i = next.getAndIncrement()) < cells.size();) {
            long key = cells.get(i)[0];
            if (this.cellsBusy.add(key)) {
               try {
                  if (this.dirty.remove(key)) {
                     this.mesh(key);
                     return true;
                  }
               } finally {
                  this.cellsBusy.remove(key);
               }
            }
         }

         List<long[]> tiles = this.tiles;
         next = this.nextTile;
         for (int i; (i = next.getAndIncrement()) < tiles.size();) {
            long key = tiles.get(i)[0];
            if (!this.settled.contains(key) && this.busy.add(key)) {
               try {
                  this.tile(key);
               } finally {
                  this.busy.remove(key);
               }

               return true;
            }
         }

         if (pass == 0 && !this.plan()) {
            return false;
         }
      }

      return false;
   }

   private void mesh(long key) {
      long start = System.nanoTime();
      byte[][] around = new byte[16][];
      int cx = x(key) * 2 - 1;
      int cz = z(key) * 2 - 1;
      for (int c = 0; c < 16; c++) {
         around[c] = this.chunks.get(Near.key(cx + (c & 3), cz + (c >> 2)));
      }

      this.made.add(this.meshers.get().mesh(x(key), z(key), around, this.looks, true));
      this.meshes.increment();
      this.meshNanos.add(System.nanoTime() - start);
   }

   private void tile(long key) {
      int x = x(key);
      int z = z(key);
      // (Marked first: a chunk that changes meanwhile takes the mark away.)
      this.settled.add(key);
      Chunk[] whole = this.near.whole(x, z);
      if (whole != null) {
         byte[][] packed = new byte[whole.length][];
         boolean real = false;
         for (int c = 0; c < packed.length; c++) {
            packed[c] = whole[c].packed;
            real |= whole[c].source == Chunk.REAL;
         }

         this.join(x, z, packed, real);
         return;
      }

      byte[][] kept = new byte[SIZE * SIZE][];
      for (int c = 0; c < kept.length; c++) {
         Store.Kept chunk = this.store.read(x * SIZE + c % SIZE, z * SIZE + c / SIZE);
         if (chunk == null || chunk.source() != Chunk.REAL && chunk.version() != this.version) {
            this.settled.remove(key);
            this.lacking.add(key);
            return;
         }

         kept[c] = chunk.packed();
      }

      this.put(key, kept);
   }

   /** The tile's 8 x 8 chunks, z * 8 + x. */
   private void join(int x, int z, byte[][] packed, boolean real) {
      long start = System.nanoTime();
      Halver halver = this.halvers.get();
      Packed.Maker maker = this.makers.get();
      byte[][] halves = new byte[SIZE * SIZE][];
      Packed.View[] four = new Packed.View[4];
      for (int c = 0; c < halves.length; c++) {
         for (int n = 0; n < 4; n++) {
            four[n] = new Packed.View(packed[(c / SIZE * 2 + (n >> 1)) * BlockTile.SIZE + c % SIZE * 2 + (n & 1)]);
         }

         halves[c] = halver.half(four, maker, this.looks, this.names, this.water);
         if (halves[c] == null) {
            this.gone.add(Near.key(x, z));
            return;
         }

         this.store.write(x * SIZE + c % SIZE, z * SIZE + c / SIZE, new Store.Kept(halves[c], real ? Chunk.REAL : Chunk.GENERATED, this.version));
      }

      this.halved.increment();
      this.halfNanos.add(System.nanoTime() - start);
      this.put(Near.key(x, z), halves);
   }

   private void put(long key, byte[][] halves) {
      boolean changed = false;
      for (int c = 0; c < halves.length; c++) {
         byte[] old = this.chunks.put(Near.key(x(key) * SIZE + c % SIZE, z(key) * SIZE + c / SIZE), halves[c]);
         changed |= !Arrays.equals(old, halves[c]);
      }

      this.lacking.remove(key);
      if (changed) {
         this.touch(key);
      }
   }

   /** The cells whose faces look at the tile: its own, and those beside it. */
   private void touch(long key) {
      int cells = SIZE / 2;
      for (int x = x(key) * cells - 1; x <= (x(key) + 1) * cells; x++) {
         for (int z = z(key) * cells - 1; z <= (z(key) + 1) * cells; z++) {
            this.dirty.add(Near.key(x, z));
         }
      }
   }

   private boolean plan() {
      synchronized (this.planning) {
         long now = System.nanoTime();
         if (now - this.planned < PLAN) {
            return false;
         }

         this.planned = now;
         List<long[]> tiles = new ArrayList<>();
         int reach = END / TILE + 2;
         int middleX = (int)Math.floor(this.cameraX / TILE);
         int middleZ = (int)Math.floor(this.cameraZ / TILE);
         for (int x = middleX - reach; x <= middleX + reach; x++) {
            for (int z = middleZ - reach; z <= middleZ + reach; z++) {
               long key = Near.key(x, z);
               if (this.needed(x, z) && !this.settled.contains(key) && !this.busy.contains(key) && (!this.lacking.contains(key) || this.near.whole(x, z) != null)) {
                  tiles.add(new long[]{key, (long)this.distance(x, z, TILE, false)});
               }
            }
         }

         List<long[]> cells = new ArrayList<>();
         int waiting = 0;
         for (long key : this.dirty) {
            int x = x(key);
            int z = z(key);
            double distance = this.distance(x, z, CELL, false);
            if (distance < END && this.distance(x, z, CELL, true) > INNER) {
               boolean ready = this.ready(x, z);
               waiting += ready ? 1 : 0;
               if (ready && !this.cellsBusy.contains(key)) {
                  cells.add(new long[]{key, (long)distance});
               }
            }
         }

         tiles.sort(Comparator.comparingLong(tile -> tile[1]));
         cells.sort(Comparator.comparingLong(cell -> cell[1]));
         this.tiles = tiles;
         this.nextTile = new AtomicInteger();
         this.cells = cells;
         this.nextCell = new AtomicInteger();
         this.left = tiles.size() + this.busy.size() + waiting + this.cellsBusy.size() + this.made.size();
         this.chunks.keySet().removeIf(key -> this.distance(x(key), z(key), CHUNK, false) > FORGET);
         this.settled.removeIf(key -> this.distance(x(key), z(key), TILE, false) > FORGET - TILE * 2);
         this.lacking.removeIf(key -> this.distance(x(key), z(key), TILE, false) > FORGET - TILE * 2);
         this.dirty.removeIf(key -> this.distance(x(key), z(key), CELL, false) > FORGET);
         return !tiles.isEmpty() || !cells.isEmpty();
      }
   }

   private boolean needed(int x, int z) {
      return this.distance(x, z, TILE, false) < END + CELL && this.distance(x, z, TILE, true) > INNER;
   }

   /** Its own chunks are there, and of those beside it all that need no exact tile. */
   private boolean ready(int x, int z) {
      for (int c = 0; c < 16; c++) {
         int cx = x * 2 - 1 + (c & 3);
         int cz = z * 2 - 1 + (c >> 2);
         if (!this.chunks.containsKey(Near.key(cx, cz))) {
            boolean own = (c & 3) % 3 != 0 && (c >> 2) % 3 != 0;
            int tx = Math.floorDiv(cx, SIZE);
            int tz = Math.floorDiv(cz, SIZE);
            if (own || !this.lacking.contains(Near.key(tx, tz)) && !this.gone.contains(Near.key(tx, tz)) && this.needed(tx, tz)) {
               return false;
            }
         }
      }

      return true;
   }

   // ---- with an exact tile ----

   /** What the run that makes the exact tile (x, z) fills with its blocks; {@link Taking#keep} after. */
   public Taking taking(int x, int z) {
      return new Taking(x, z);
   }

   public final class Taking implements BlockTile {
      private final int x;
      private final int z;
      private final byte[][] packed = new byte[BlockTile.SIZE * BlockTile.SIZE][];
      private final Packed.Maker maker = Halves.this.makers.get();
      private long current = Long.MIN_VALUE;
      private int count;
      private boolean real;

      private Taking(int x, int z) {
         this.x = x;
         this.z = z;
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
         int dx = chunkX - this.x * BlockTile.SIZE;
         int dz = chunkZ - this.z * BlockTile.SIZE;
         return dx < 0 || dz < 0 || dx >= BlockTile.SIZE || dz >= BlockTile.SIZE ? -1 : dz * BlockTile.SIZE + dx;
      }

      @Override
      public boolean wanted(int chunkX, int chunkZ) {
         int at = this.at(chunkX, chunkZ);
         return at >= 0 && this.packed[at] == null;
      }

      @Override
      public int block(BlockState state) {
         return Halves.this.names.of(state);
      }

      @Override
      public int biome(Holder<Biome> biome) {
         return Halves.this.names.of(biome);
      }

      @Override
      public void section(int chunkX, int sectionY, int chunkZ, int[] blocks, byte[] sky, int[] biomes) {
         long key = Near.key(chunkX, chunkZ);
         if (key != this.current) {
            this.current = key;
            this.maker.begin();
         }

         this.maker.section(sectionY, blocks, sky, biomes);
      }

      @Override
      public void done(int chunkX, int chunkZ, boolean real) {
         int at = this.at(chunkX, chunkZ);
         byte[] made = this.current == Near.key(chunkX, chunkZ) ? this.maker.pack(Halves.this.looks, Halves.this.water) : null;
         this.current = Long.MIN_VALUE;
         if (made != null && at >= 0 && this.packed[at] == null) {
            this.packed[at] = made;
            this.count++;
            this.real |= real;
         }
      }

      /** False: chunks are missing. */
      public boolean keep() {
         if (this.count < this.packed.length) {
            // (Not asked for again.)
            Halves.this.gone.add(Near.key(this.x, this.z));
            Halves.this.settled.add(Near.key(this.x, this.z));
            Halves.this.lacking.remove(Near.key(this.x, this.z));
            return false;
         }

         Halves.this.settled.add(Near.key(this.x, this.z));
         Halves.this.join(this.x, this.z, this.packed, this.real);
         return true;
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

      if (this.halved.sum() > 0) {
         Afaics.LOG.info("{}", this.report());
      }
   }
}
