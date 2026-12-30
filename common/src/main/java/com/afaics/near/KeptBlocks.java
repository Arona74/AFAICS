package com.afaics.near;

import com.afaics.api.BlockTile;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Whole squares of chunks as a server sends them, on its disk. Each is kept with a stamp of when the world last saved the
 * chunks of its place: once one is saved again (somebody built there), the square is not given any more. Any thread.
 */
public final class KeptBlocks {
   private static final int HEADER = 8192;
   private static final int FORMAT = 1;
   private final Store store;
   private final Path regions;
   private final int version;

   /** version: what made them; biomes: a hash of their numbers. Others' are not read. */
   public KeptBlocks(Path folder, Names names, ServerLevel level, String version, int biomes) throws IOException {
      this.store = new Store(folder, names);
      this.regions = DimensionType.getStorageFolder(level.dimension(), level.getServer().getWorldPath(LevelResource.ROOT)).resolve("region");
      // Blocks go by the game's own numbers, which are others as soon as a mod with blocks comes or goes.
      int blocks = 0;
      for (Block block : BuiltInRegistries.BLOCK) {
         blocks = (blocks * 31 + BuiltInRegistries.BLOCK.getKey(block).hashCode()) * 31 + block.getStateDefinition().getPossibleStates().size();
      }

      this.version = ((version.hashCode() * 31 + blocks) * 31 + biomes) * 31 + FORMAT;
   }

   /** All of them in one store: their places lie side by side. */
   private static int column(int kind, int x) {
      return x + (kind << 24);
   }

   /** When the world last saved the chunks of square (x, z), as one number; taken before they are read. */
   public int stamp(int x, int z) {
      int firstX = x * BlockTile.SIZE;
      int firstZ = z * BlockTile.SIZE;
      Path file = this.regions.resolve("r." + (firstX >> 5) + "." + (firstZ >> 5) + ".mca");
      if (!Files.isRegularFile(file)) {
         return 0;
      }

      byte[] header = new byte[HEADER];
      try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
         if (in.length() < HEADER) {
            return 0;
         }

         in.readFully(header);
      } catch (IOException failure) {
         // (Never the same: not kept.)
         return (int)System.nanoTime();
      }

      // Where each is, and the second it was saved in.
      int stamp = 0;
      for (int c = 0; c < BlockTile.SIZE * BlockTile.SIZE; c++) {
         int at = (((firstZ + c / BlockTile.SIZE) & 31) * 32 + ((firstX + c % BlockTile.SIZE) & 31)) * 4;
         for (int b = 0; b < 4; b++) {
            stamp = (stamp * 31 + header[at + b]) * 31 + header[4096 + at + b];
         }
      }

      return stamp;
   }

   /** The square's bytes, or null: there are none, or they are of another time. */
   public byte[] read(int kind, int x, int z) {
      Store.Kept kept = this.store.read(column(kind, x), z);
      return kept == null || kept.version() != this.version * 31 + this.stamp(x, z) ? null : kept.packed();
   }

   public void write(int kind, int x, int z, int stamp, byte[] bytes) {
      this.store.write(column(kind, x), z, new Store.Kept(bytes, Chunk.GENERATED, this.version * 31 + stamp));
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
