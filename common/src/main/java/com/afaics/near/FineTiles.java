package com.afaics.near;

import com.afaics.api.GroundKind;
import com.afaics.api.SurfaceTile;
import com.afaics.surface.Tile;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.jpountz.lz4.LZ4Factory;

/** One dimension's exact surface tiles of the finest level on disk ({@link com.afaics.api.FarLand#exact}): slow to make, so made once. */
public final class FineTiles {
   private static final int POINTS = SurfaceTile.CELLS * SurfaceTile.CELLS;
   private static final int ALL = SurfaceTile.SIDE * SurfaceTile.SIDE;
   private static final int NONE = 0xFFFF;
   private static final LZ4Factory LZ4 = LZ4Factory.fastestInstance();

   private record Made(int state, int side, int biome, byte what) {
   }

   /** Changes with how they are stored and with what is read from the columns. */
   private static final int FORMAT = 3;
   private final Store store;
   private final Names names;
   private final int version;
   private final Map<Made, GroundKind> kinds = new ConcurrentHashMap<>();

   /** version: what made them; others' are not read. */
   public FineTiles(Path folder, Names names, String version) throws IOException {
      this.store = new Store(folder, names);
      this.names = names;
      this.version = version.hashCode() * 31 + FORMAT;
   }

   private static int size(int kinds) {
      return 1 + kinds * 13 + ALL * 2 + POINTS * (2 + 1 + 2 + 2 * SurfaceTile.MIX);
   }

   /** Tile (x, z), or null. */
   public SurfaceTile read(int x, int z) {
      Store.Kept kept = this.store.read(x, z);
      if (kept == null || kept.version() != this.version) {
         return null;
      }

      ByteBuffer packed = ByteBuffer.wrap(kept.packed());
      ByteBuffer in = ByteBuffer.wrap(LZ4.fastDecompressor().decompress(kept.packed(), 4, packed.getInt()));
      int size = SurfaceTile.CELLS * 4;
      SurfaceTile tile = new SurfaceTile(4, x * size, z * size);
      tile.exact = true;
      int count = in.get() & 255;
      for (int k = 0; k < count; k++) {
         tile.kinds().add(this.kinds.computeIfAbsent(new Made(in.getInt(), in.getInt(), in.getInt(), in.get()), key -> {
            GroundKind kind = new GroundKind();
            kind.parts(List.of(new GroundKind.Part(this.names.state(key.state), this.names.state(key.side), this.names.biome(key.biome), key.what == 2 ? GroundKind.MOST_PLANTS : 1,
               key.what == 2 ? GroundKind.PLANTS : key.what)));
            return kind;
         }));
      }

      for (int i = 0; i < ALL; i++) {
         tile.ground[i] = height(in.getShort() & 0xFFFF);
      }

      for (int p = 0; p < POINTS; p++) {
         int water = in.getShort() & 0xFFFF;
         tile.water[p] = water == NONE ? Float.NaN : height(water);
         tile.liquids()[p] = in.get();
         float cover = (in.get() & 255) / 16.0F;
         tile.trees(p % SurfaceTile.CELLS, p / SurfaceTile.CELLS, cover, (in.get() & 255) / 4.0F);
      }

      in.get(tile.mix());
      in.get(tile.weights());
      return tile;
   }

   /** Keeps a tile whose kinds are of one block each. */
   public void write(int x, int z, SurfaceTile tile) {
      ByteBuffer out = ByteBuffer.allocate(size(tile.kinds().size()));
      out.put((byte)tile.kinds().size());
      for (GroundKind kind : tile.kinds()) {
         GroundKind.Part part = kind.parts().getFirst();
         out.putInt(this.names.of(part.top())).putInt(this.names.of(part.side())).putInt(this.names.of(part.biome())).put((byte)(part.tall() > 0 ? 1 : part.tall() < 0 ? 2 : 0));
      }

      for (float ground : tile.ground) {
         out.putShort((short)height(ground));
      }

      for (int p = 0; p < POINTS; p++) {
         out.putShort((short)(Float.isNaN(tile.water[p]) ? NONE : height(tile.water[p]))).put(tile.liquids()[p]);
         out.put((byte)Math.round(tile.cover() == null ? 0 : tile.cover()[p] * 16)).put((byte)Math.min(255, Math.round(tile.raise() == null ? 0 : tile.raise()[p] * 4)));
      }

      out.put(tile.mix()).put(tile.weights());
      byte[] packed = LZ4.fastCompressor().compress(out.array(), 0, out.position());
      byte[] all = ByteBuffer.allocate(4 + packed.length).putInt(out.position()).put(packed).array();
      this.store.write(x, z, new Store.Kept(all, Chunk.GENERATED, this.version));
   }

   private static int height(float y) {
      return Math.clamp(Math.round((y - Tile.LOWEST) * 16), 0, NONE - 1);
   }

   private static float height(int stored) {
      return stored / 16.0F + Tile.LOWEST;
   }

   /** Waits for the last of it to be written. */
   public void close() {
      this.store.close();
      try {
         this.store.join(20_000L);
      } catch (InterruptedException again) {
         Thread.currentThread().interrupt();
      }
   }
}
