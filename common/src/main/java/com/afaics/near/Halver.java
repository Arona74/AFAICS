package com.afaics.near;

import java.util.Arrays;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Two by two chunks as one of blocks twice as large. A large block stands where half of it was filled, so land is never
 * lower than it was, and at most a block higher; a thin trunk keeps standing. Water is left out: the surface has it, at its
 * true height. One per thread.
 */
final class Halver {
   private final int[] ids = new int[8];
   private final float[] weights = new float[8];
   private int[] blocks = new int[0];
   private byte[] light = new byte[0];
   private int[] biomes = new int[0];
   /** Per column, what lies thinly on the large block just made, and on how many of its four places. */
   private final int[] caps = new int[256];
   private final int[] thins = new int[256];
   /** Per column, a plant on the ground hidden in the large block just made, and how many there were. */
   private final int[] grown = new int[256];
   private final int[] grownCount = new int[256];

   /** chunks: x, then z. */
   byte[] half(Packed.View[] chunks, Packed.Maker maker, Looks looks, Names names, int water) {
      int bottom = Integer.MAX_VALUE;
      int top = Integer.MIN_VALUE;
      for (Packed.View chunk : chunks) {
         bottom = Math.min(bottom, chunk.bottom);
         top = Math.max(top, chunk.top);
      }

      int first = Math.floorDiv(bottom, 32);
      int sections = Math.floorDiv(top - 1, 32) - first + 1;
      if (this.blocks.length < sections * 4096) {
         this.blocks = new int[sections * 4096];
         this.light = new byte[sections * 4096];
         this.biomes = new int[sections * 64];
      }

      Arrays.fill(this.caps, 0);
      Arrays.fill(this.grown, 0);
      for (int i = 0; i < sections * 4096; i++) {
         this.block(chunks, looks, names, i, first * 32);
      }

      // What nothing saw may be seen now: it is of the block over it.
      for (int column = 0; column < 256; column++) {
         int last = Names.BURIED;
         for (int i = (sections - 1) * 4096 + 15 * 256 + column; i >= 0; i -= 256) {
            int block = this.blocks[i];
            if (block == Names.BURIED) {
               this.blocks[i] = last;
            } else if (block != Names.AIR && looks.kind(block) == Looks.FULL && !looks.tree(block)) {
               last = block;
            }
         }
      }

      maker.begin();
      int[] blocks = new int[4096];
      byte[] light = new byte[4096];
      int[] biomes = new int[64];
      for (int s = 0; s < sections; s++) {
         System.arraycopy(this.blocks, s * 4096, blocks, 0, 4096);
         System.arraycopy(this.light, s * 4096, light, 0, 4096);
         for (int c = 0; c < 64; c++) {
            biomes[c] = this.biome(chunks, (first + s) * 32 + (c >> 4) * 8, (c >> 2 & 3) * 8, (c & 3) * 8);
         }

         maker.section(first + s, blocks, light, biomes);
      }

      return maker.pack(looks, water, 2);
   }

   /** One large block, from its upper four and its lower four. */
   private void block(Packed.View[] chunks, Looks looks, Names names, int i, int bottom) {
      int y = bottom + (i >> 8) * 2;
      int column = i & 255;
      int x = (i & 15) * 2;
      int z = (i >> 4 & 15) * 2;
      Packed.View chunk = chunks[(z >> 4) * 2 + (x >> 4)];
      int bx = x & 15;
      int bz = z & 15;
      int kinds = 0;
      float filled = 0;
      int logs = 0;
      int light = 0;
      int cap = 0;
      int thin = 0;
      int plant = 0;
      int plants = 0;
      for (int n = 7; n >= 0; n--) {
         int by = y + (n >> 2);
         int px = bx + (n & 1);
         int pz = bz + (n >> 1 & 1);
         int block = chunk.block(px, by, pz);
         if (block == Names.BURIED) {
            filled++;
            continue;
         }

         light = Math.max(light, chunk.light(px, by, pz));
         byte kind = block == Names.AIR ? Looks.NOTHING : looks.kind(block);
         if (kind == Looks.PLANT) {
            plant = block;
            plants++;
            continue;
         }

         if (kind == Looks.NOTHING || kind == Looks.WATER) {
            continue;
         }

         if (kind == Looks.PARTIAL) {
            filled += looks.height(block);
            cap = block;
            thin++;
            continue;
         }

         filled++;
         logs += looks.log(block) ? 1 : 0;
         // The upper ones are what is seen of it.
         float weight = n > 3 ? 3 : 2;
         int k = 0;
         while (k < kinds && this.ids[k] != block) {
            k++;
         }

         if (k == kinds) {
            this.ids[kinds] = block;
            this.weights[kinds++] = 0;
         }

         this.weights[k] += weight;
      }

      boolean solid = filled > 3.9F || logs > 1;
      int below = this.caps[column];
      int places = thin + (below == 0 ? 0 : this.thins[column]);
      this.caps[column] = 0;
      int under = this.grown[column];
      plants += under == 0 ? 0 : this.grownCount[column];
      plant = plant == 0 ? under : plant;
      this.grown[column] = solid ? plant : 0;
      this.grownCount[column] = plants;
      if (!solid) {
         // Snow and other thin covers lie on the large block under them.
         int cover = places < 3 ? 0 : cap != 0 ? cap : below;
         boolean lies = cover != 0 && (i < 256 || this.blocks[i - 256] != Names.AIR && looks.kind(this.blocks[i - 256]) != Looks.PARTIAL);
         // (One large plant for four small ones, by chance where there are fewer.)
         boolean grows = plants > 0 && (i * 0x9E3779B1 >>> 16 & 3) < plants;
         this.blocks[i] = lies ? thin(cover, names) : grows ? plant : Names.AIR;
         this.light[i] = (byte)light;
         return;
      }

      int most = Names.BURIED;
      float weight = 0;
      for (int k = 0; k < kinds; k++) {
         if (this.weights[k] > weight) {
            weight = this.weights[k];
            most = this.ids[k];
         }
      }

      // (On a slope some of it lies beside the next one: counted together.)
      this.caps[column] = cap;
      this.thins[column] = thin;
      this.blocks[i] = most == Names.BURIED && cap != 0 && kinds == 0 && filled < 7.9F ? cap : most;
      this.light[i] = 0;
   }

   /** Deep snow less deep: twice as large it would stand too high. */
   private static int thin(int cover, Names names) {
      BlockState state = names.state(cover);
      return state.getBlock() instanceof SnowLayerBlock ? names.of(state.setValue(SnowLayerBlock.LAYERS, state.getValue(SnowLayerBlock.LAYERS) > 2 ? 4 : 1)) : cover;
   }

   private int biome(Packed.View[] chunks, int y, int z, int x) {
      Packed.View chunk = chunks[(z >> 4) * 2 + (x >> 4)];
      for (int n = 0; n < 8; n += 4) {
         int biome = chunk.biome(x & 15, y + n, z & 15);
         if (biome != 0) {
            return biome;
         }
      }

      return 0;
   }
}
