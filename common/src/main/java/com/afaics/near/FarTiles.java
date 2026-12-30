package com.afaics.near;

import com.afaics.Afaics;
import com.afaics.api.GroundKind;
import com.afaics.api.SurfaceTile;
import com.afaics.surface.Levels;
import com.afaics.surface.Tile;
import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.LongAdder;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * One dimension's surface tiles of every level on disk, as the land made them. Their kinds of ground are kept apart, in one
 * table: a kind learns more after tiles with it were made, and they all follow. Any thread.
 */
public final class FarTiles {
   private static final int CELLS = SurfaceTile.CELLS;
   private static final int POINTS = CELLS * CELLS;
   private static final int ALL = SurfaceTile.SIDE * SurfaceTile.SIDE;
   private static final int NONE = 0xFFFF;
   private static final int FORMAT = 2;
   /** Between two looks at whether a kind has changed. */
   private static final long LOOK = 5_000_000_000L;
   /** Every tile read back as soon as it is packed, and compared. */
   private static final boolean CHECKED = Boolean.getBoolean("afaics.checked");

   private final Store store;
   private final Names names;
   private final int version;
   private final Path file;
   /** Kinds, their numbers (by chance: one lost in a crash is never another's) and what they were made of when last looked at. */
   private final List<GroundKind> kinds = new ArrayList<>();
   private final List<Integer> ids = new ArrayList<>();
   private final Map<Integer, GroundKind> byId = new HashMap<>();
   private final List<List<GroundKind.Part>> parts = new ArrayList<>();
   private final Map<GroundKind, Integer> numbers = new IdentityHashMap<>();
   /** Kinds that change no more. */
   private final Map<List<GroundKind.Part>, Integer> fixed = new HashMap<>();
   private boolean changed;
   private long looked = System.nanoTime();
   private boolean failed;
   private final LongAdder read = new LongAdder();
   private final LongAdder readNanos = new LongAdder();
   private final LongAdder written = new LongAdder();
   private final LongAdder bytes = new LongAdder();
   private final LongAdder wrong = new LongAdder();

   /** version: what makes them; others' are read too, and marked. */
   public FarTiles(Path folder, Names names, String version) throws IOException {
      this.store = new Store(folder, names);
      this.names = names;
      // (-Dafaics.landversion: tests act as if the land's mod had changed.)
      this.version = (version + System.getProperty("afaics.landversion", "")).hashCode() * 31 + FORMAT;
      this.file = folder.resolve("kinds");
      this.open();
   }

   /** All levels in one store: their places lie side by side. */
   private static int column(int level, int x) {
      return x + (level << 20);
   }

   // ---- the kinds ----

   private void open() {
      if (!Files.exists(this.file)) {
         return;
      }

      try {
         ByteBuffer in = ByteBuffer.wrap(Files.readAllBytes(this.file));
         int crc = in.getInt();
         if (crc != crc(in.array(), 4) || in.getInt() != FORMAT) {
            Afaics.LOG.warn("The far land's kinds of ground cannot be read: it is made again");
            return;
         }

         int count = in.getInt();
         for (int k = 0; k < count; k++) {
            int id = in.getInt();
            List<GroundKind.Part> parts = new ArrayList<>();
            for (int left = in.getShort() & 0xFFFF; left > 0; left--) {
               parts.add(new GroundKind.Part(this.names.state(in.getInt()), this.names.state(in.getInt()), this.names.biome(in.getInt()), in.getFloat(), in.getFloat()));
            }

            // (What looks the same is painted once.)
            Integer same = this.fixed.putIfAbsent(parts, id);
            GroundKind kind = same == null ? new GroundKind() : this.byId.get(same);
            if (same == null) {
               kind.parts(parts);
            }

            this.add(kind, id);
         }
      } catch (IOException | BufferUnderflowException | IndexOutOfBoundsException failure) {
         Afaics.LOG.warn("The far land's kinds of ground cannot be read: it is made again", failure);
         this.kinds.clear();
         this.ids.clear();
         this.byId.clear();
         this.parts.clear();
         this.numbers.clear();
         this.fixed.clear();
      }
   }

   private void add(GroundKind kind, int id) {
      this.kinds.add(kind);
      this.ids.add(id);
      this.byId.put(id, kind);
      this.parts.add(kind.parts());
      this.numbers.putIfAbsent(kind, id);
   }

   private static int crc(byte[] data, int from) {
      CRC32 crc = new CRC32();
      crc.update(data, from, data.length - from);
      return (int)crc.getValue();
   }

   private synchronized int[] numbers(List<GroundKind> of, boolean exact) {
      int[] numbers = new int[of.size()];
      for (int k = 0; k < numbers.length; k++) {
         GroundKind kind = of.get(k);
         Integer known = this.numbers.get(kind);
         if (known == null && exact) {
            known = this.fixed.get(kind.parts());
         }

         if (known == null) {
            do {
               known = ThreadLocalRandom.current().nextInt();
            } while (this.byId.containsKey(known));

            this.add(kind, known);
            if (exact) {
               this.fixed.put(kind.parts(), known);
            }

            this.changed = true;
         }

         numbers[k] = known;
      }

      return numbers;
   }

   private synchronized GroundKind kind(int number) {
      return this.byId.get(number);
   }

   /** Writes the kinds down if any is new or has learnt something; now and then, or at once. */
   public void save(boolean now) {
      byte[] all;
      synchronized (this) {
         if (!now && System.nanoTime() - this.looked < LOOK) {
            return;
         }

         this.looked = System.nanoTime();
         int size = 12;
         for (int k = 0; k < this.kinds.size(); k++) {
            List<GroundKind.Part> parts = this.kinds.get(k).parts();
            this.changed |= parts != this.parts.get(k);
            this.parts.set(k, parts);
            size += 6 + parts.size() * 20;
         }

         if (!this.changed) {
            return;
         }

         ByteBuffer out = ByteBuffer.allocate(size).putInt(0).putInt(FORMAT).putInt(this.parts.size());
         for (int k = 0; k < this.parts.size(); k++) {
            List<GroundKind.Part> parts = this.parts.get(k);
            out.putInt(this.ids.get(k)).putShort((short)parts.size());
            for (GroundKind.Part part : parts) {
               out.putInt(this.names.of(part.top())).putInt(this.names.of(part.side())).putInt(this.names.of(part.biome())).putFloat(part.share()).putFloat(part.tall());
            }
         }

         all = out.array();
         out.putInt(0, crc(all, 4));
         this.changed = false;
         try {
            this.names.save();
            Path made = this.file.resolveSibling("kinds.new");
            // (Not Files.write: an interrupted thread cannot.)
            try (var file = new java.io.FileOutputStream(made.toFile())) {
               file.write(all);
            }

            Files.move(made, this.file, StandardCopyOption.REPLACE_EXISTING);
         } catch (IOException failure) {
            this.changed = true;
            if (!this.failed) {
               this.failed = true;
               Afaics.LOG.error("The far land's kinds of ground cannot be written", failure);
            }
         }
      }
   }

   // ---- the tiles ----

   /** The tile kept, or null; {@link SurfaceTile#outdated}: another version of the land's. */
   public SurfaceTile read(int level, int x, int z) {
      long start = System.nanoTime();
      Store.Kept kept = this.store.read(column(level, x), z);
      if (kept == null) {
         if (CHECKED) {
            Afaics.LOG.info("CHECK no tile {} {} of level {} on disk", x, z, level);
         }

         return null;
      }

      SurfaceTile tile = unpack(kept.packed(), level, x, z, this::kind);
      if (CHECKED && tile == null) {
         Afaics.LOG.error("CHECK tile {} {} of level {} cannot be read", x, z, level);
      }

      if (tile != null) {
         tile.outdated = kept.version() != this.version;
         this.read.increment();
         this.readNanos.add(System.nanoTime() - start);
      }

      return tile;
   }

   public void write(int level, int x, int z, SurfaceTile tile) {
      byte[] packed = pack(tile, this.numbers(tile.kinds(), tile.exact));
      if (CHECKED) {
         this.check(tile, unpack(packed, level, x, z, this::kind));
      }

      this.store.write(column(level, x), z, new Store.Kept(packed, Chunk.GENERATED, this.version));
      this.written.increment();
      this.bytes.add(packed.length);
      this.save(false);
   }

   /** kinds: the number of each of its kinds. */
   public static byte[] pack(SurfaceTile tile, int[] kinds) {
      boolean trees = tile.cover() != null;
      ByteBuffer out = ByteBuffer.allocate(2 + kinds.length * 4 + ALL * 2 + POINTS * (2 + 1 + 2 * SurfaceTile.MIX + 2));
      out.put((byte)((tile.exact ? 1 : 0) | (trees ? 2 : 0))).put((byte)kinds.length);
      for (int kind : kinds) {
         out.putInt(kind);
      }

      // Each the difference from what its neighbours say, high bytes apart from low ones: small numbers pack well.
      int[] heights = new int[ALL];
      for (int i = 0; i < ALL; i++) {
         heights[i] = height(tile.ground[i]);
      }

      int[] apart = new int[ALL];
      for (int i = 0; i < ALL; i++) {
         apart[i] = zig(heights[i] - guess(heights, i));
      }

      split(out, apart);
      int[] waters = new int[POINTS];
      for (int p = 0; p < POINTS; p++) {
         int water = Float.isNaN(tile.water[p]) ? NONE : height(tile.water[p]);
         waters[p] = water;
      }

      for (int p = POINTS - 1; p > 0; p--) {
         waters[p] = waters[p] - waters[p - 1] & 0xFFFF;
      }

      split(out, waters);
      out.put(tile.liquids());
      for (int m = 0; m < SurfaceTile.MIX; m++) {
         for (int p = 0; p < POINTS; p++) {
            out.put(tile.mix()[p * SurfaceTile.MIX + m]);
         }
      }

      for (int m = 0; m < SurfaceTile.MIX; m++) {
         for (int p = 0; p < POINTS; p++) {
            out.put(tile.weights()[p * SurfaceTile.MIX + m]);
         }
      }

      for (int p = 0; trees && p < POINTS; p++) {
         out.put((byte)Math.round(tile.cover()[p] * 255));
      }

      for (int p = 0; trees && p < POINTS; p++) {
         out.put((byte)Math.min(255, Math.round(tile.raise()[p] * 4)));
      }

      Deflater deflater = new Deflater(3, true);
      try {
         deflater.setInput(out.array(), 0, out.position());
         deflater.finish();
         byte[] packed = new byte[out.position() + 256];
         int length = deflater.deflate(packed);
         return ByteBuffer.allocate(4 + length).putInt(out.position()).put(packed, 0, length).array();
      } finally {
         deflater.end();
      }
   }

   /** Null: it cannot be read, or one of its kinds is not known. */
   public static SurfaceTile unpack(byte[] packed, int level, int x, int z, java.util.function.IntFunction<GroundKind> kinds) {
      Inflater inflater = new Inflater(true);
      try {
         byte[] data = new byte[ByteBuffer.wrap(packed).getInt()];
         inflater.setInput(packed, 4, packed.length - 4);
         if (inflater.inflate(data) != data.length) {
            return null;
         }

         ByteBuffer in = ByteBuffer.wrap(data);
         int size = Levels.size(level);
         SurfaceTile tile = new SurfaceTile(Levels.spacing(level), x * size, z * size);
         int flags = in.get();
         tile.exact = (flags & 1) != 0;
         int count = in.get() & 255;
         for (int k = 0; k < count; k++) {
            GroundKind kind = kinds.apply(in.getInt());
            if (kind == null) {
               // (The game stopped before the kinds were written.)
               return null;
            }

            tile.kinds().add(kind);
         }

         int[] apart = join(in, ALL);
         int[] heights = new int[ALL];
         for (int i = 0; i < ALL; i++) {
            heights[i] = guess(heights, i) + (apart[i] >>> 1 ^ -(apart[i] & 1)) & 0xFFFF;
            tile.ground[i] = height(heights[i]);
         }

         int[] waters = join(in, POINTS);
         for (int p = 0; p < POINTS; p++) {
            waters[p] = p == 0 ? waters[0] : waters[p] + waters[p - 1] & 0xFFFF;
            tile.water[p] = waters[p] == NONE ? Float.NaN : height(waters[p]);
         }

         in.get(tile.liquids());
         for (int m = 0; m < SurfaceTile.MIX; m++) {
            for (int p = 0; p < POINTS; p++) {
               tile.mix()[p * SurfaceTile.MIX + m] = in.get();
            }
         }

         for (int m = 0; m < SurfaceTile.MIX; m++) {
            for (int p = 0; p < POINTS; p++) {
               tile.weights()[p * SurfaceTile.MIX + m] = in.get();
            }
         }

         if ((flags & 2) != 0) {
            int from = in.position();
            for (int p = 0; p < POINTS; p++) {
               tile.trees(p % CELLS, p / CELLS, (in.get(from + p) & 255) / 255.0F, (in.get(from + POINTS + p) & 255) / 4.0F);
            }
         }

         return tile;
      } catch (DataFormatException | BufferUnderflowException | IndexOutOfBoundsException broken) {
         return null;
      } finally {
         inflater.end();
      }
   }

   /** What a height is likely to be, from those before it. */
   private static int guess(int[] heights, int i) {
      int x = i % SurfaceTile.SIDE;
      int up = i - SurfaceTile.SIDE;
      return x == 0 ? up < 0 ? 0 : heights[up] : up < 0 ? heights[i - 1] : heights[i - 1] + heights[up] - heights[up - 1];
   }

   private static int zig(int apart) {
      // (Heights are 16 bits, and so is what is added to them.)
      apart = (short)apart;
      return (apart << 1 ^ apart >> 31) & 0xFFFF;
   }

   private static void split(ByteBuffer out, int[] all) {
      for (int one : all) {
         out.put((byte)(one >> 8));
      }

      for (int one : all) {
         out.put((byte)one);
      }
   }

   private static int[] join(ByteBuffer in, int count) {
      int[] all = new int[count];
      for (int i = 0; i < count; i++) {
         all[i] = (in.get() & 255) << 8;
      }

      for (int i = 0; i < count; i++) {
         all[i] |= in.get() & 255;
      }

      return all;
   }

   private static int height(float y) {
      return Math.clamp(Math.round((y - Tile.LOWEST) * 16), 0, NONE - 1);
   }

   private static float height(int stored) {
      return stored / 16.0F + Tile.LOWEST;
   }

   private void check(SurfaceTile made, SurfaceTile kept) {
      String wrong = kept == null ? "nothing" : made.exact != kept.exact ? "exact" : !java.util.Arrays.equals(made.mix(), kept.mix()) || !java.util.Arrays.equals(made.weights(), kept.weights()) ? "mix"
         : !java.util.Arrays.equals(made.liquids(), kept.liquids()) ? "liquids" : made.kinds().size() != kept.kinds().size() ? "kinds" : null;
      for (int k = 0; wrong == null && k < made.kinds().size(); k++) {
         wrong = made.kinds().get(k).parts().equals(kept.kinds().get(k).parts()) ? null : "a kind";
      }

      for (int i = 0; wrong == null && i < ALL; i++) {
         wrong = Math.abs(made.ground[i] - kept.ground[i]) > 0.04F ? "height" : null;
      }

      for (int p = 0; wrong == null && p < POINTS; p++) {
         wrong = Float.isNaN(made.water[p]) != Float.isNaN(kept.water[p]) || Math.abs(made.water[p] - kept.water[p]) > 0.04F ? "water"
            : made.cover() != null && (Math.abs(made.cover()[p] - kept.cover()[p]) > 0.003F || Math.abs(made.raise()[p] - kept.raise()[p]) > 0.13F) ? "trees" : null;
      }

      if (wrong != null) {
         this.wrong.increment();
         Afaics.LOG.error("CHECK far tile at {} {}, every {}: {} differs on disk", made.x, made.z, made.spacing, wrong);
      }
   }

   /** For the log. */
   public String report() {
      long written = Math.max(1, this.written.sum());
      return String.format(java.util.Locale.ROOT, "%,d far tiles read from disk (%.2f ms of thread time each), %,d kept (%.1f KB each)%s, %,d kinds", this.read.sum(),
         this.readNanos.sum() / 1e6 / Math.max(1, this.read.sum()), this.written.sum(), this.bytes.sum() / 1024.0 / written, CHECKED ? ", " + this.wrong.sum() + " of them wrong" : "", this.count());
   }

   private synchronized int count() {
      return this.kinds.size();
   }

   /** Waits for the last of it to be written. */
   public void close() {
      this.save(true);
      this.store.close();
      try {
         this.store.join(20_000L);
      } catch (InterruptedException again) {
         Thread.currentThread().interrupt();
      }
   }
}
