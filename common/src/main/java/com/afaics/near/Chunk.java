package com.afaics.near;

import com.afaics.surface.Light;

/** A chunk of near land: its blocks, packed, and what they come to in squares of 4 x 4 for the surface. */
final class Chunk {
   static final byte GENERATED = 1;
   static final byte REAL = 2;
   final int x;
   final int z;
   final byte[] packed;
   final byte source;
   /** The game's light was missing when it was taken: what is open sky counts as solid. Not to be used. */
   final boolean dark;
   /** Per square (z * 4 + x): the ground's height, that of its water (NaN: dry). */
   final float[] ground = new float[16];
   final float[] water = new float[16];
   /** How much of it trees cover (0 to 1), and how high they stand over its ground, the open ground counted. */
   final float[] cover = new float[16];
   final float[] crown = new float[16];
   /** Its colours, 0xMMBBGGRR (M: material): its ground from above and from the side, its trees' (0: none), and the water's. */
   final int[] top = new int[16];
   final int[] side = new int[16];
   final int[] leaf = new int[16];
   final int[] wet = new int[16];

   Chunk(int x, int z, byte[] packed, byte source, Looks looks) {
      this.x = x;
      this.z = z;
      this.packed = packed;
      this.source = source;
      Packed.View view = new Packed.View(packed);
      this.dark = source == REAL && view.dark();
      for (int square = 0; square < 16; square++) {
         this.square(view, looks, square);
      }
   }

   /** From where down a column is land: under what floats there, like an island in the sky. Giant trees do not float. */
   private static int land(Packed.View view, Looks looks, int x, int z) {
      int from = view.top - 1;
      if (view.top - view.bottom <= Packed.GAP) {
         return from;
      }

      int last = Integer.MAX_VALUE;
      boolean tree = true;
      for (int y = from; y >= Math.max(view.bottom, looks.sea() - Packed.SHORE); y--) {
         int block = view.block(x, y, z);
         if (block == Names.AIR || block != Names.BURIED && looks.kind(block) == Looks.PLANT) {
            continue;
         }

         if (last != Integer.MAX_VALUE && last - y > (tree ? 2 * Packed.GAP : Packed.GAP)) {
            from = y;
            tree = true;
         }

         // (The inside of an island, or of a thick crown: what is over it says which.)
         tree &= block == Names.BURIED || looks.tree(block);
         last = y;
      }

      return from;
   }

   private void square(Packed.View view, Looks looks, int square) {
      float[] sums = new float[12];
      float[] plants = new float[4];
      float dry = 0;
      float floor = 0;
      float level = -Float.MAX_VALUE;
      int dries = 0;
      int wets = 0;
      int colours = 0;
      int material = 0;
      int trees = 0;
      float crowns = 0;
      for (int c = 0; c < 16; c++) {
         int x = (square & 3) * 4 + (c & 3);
         int z = (square >> 2) * 4 + (c >> 2);
         int shown = -1;
         int leaves = 0;
         int crown = -1;
         int ground = -1;
         int water = -1;
         float height = view.bottom;
         float surface = 0;
         for (int y = land(view, looks, x, z); y >= view.bottom; y--) {
            int block = view.block(x, y, z);
            if (block == Names.AIR) {
               continue;
            }

            if (block == Names.BURIED) {
               height = y + 1;
               break;
            }

            byte kind = looks.kind(block);
            if (kind == Looks.PLANT) {
               if (water < 0) {
                  float[] plant = looks.plant(block, view.biome(x, y, z));
                  for (int n = 0; n < 4; n++) {
                     plants[n] += plant[n];
                  }
               }

               continue;
            }

            int look = looks.look(block, view.biome(x, y, z), 0);
            if (kind == Looks.WATER) {
               if (water < 0) {
                  water = look;
                  surface = y + 0.89F;
               }

               continue;
            }

            shown = shown < 0 && water < 0 ? look : shown;
            // (Snow on a tree is its top.)
            if (looks.tree(block) || kind == Looks.PARTIAL && y > view.bottom && looks.tree(view.block(x, y - 1, z))) {
               leaves = leaves == 0 && water < 0 ? y + 1 : leaves;
               crown = crown < 0 && looks.tree(block) ? look : crown;
               continue;
            }

            ground = look;
            height = y + (kind == Looks.PARTIAL ? looks.height(block) : 1);
            break;
         }

         ground = ground < 0 ? shown : ground;
         shown = shown < 0 ? ground : shown;
         if (water >= 0) {
            wets++;
            floor += height;
            level = Math.max(level, surface);
            Light.add(sums, 6, looks.top(water), 1);
         } else {
            dries++;
            dry += height;
            if (leaves > height) {
               trees++;
               crowns += leaves - height;
               // (From afar as much of their sides is seen as of their tops.)
               Light.add(sums, 9, looks.top(shown), 0.5F);
               // (Snow over a tree block that counts as water: no crown of its own.)
               Light.add(sums, 9, looks.side(crown < 0 ? shown : crown), 0.5F);
            }
         }

         if (shown >= 0) {
            colours++;
            Light.add(sums, 0, looks.top(ground), 1);
            Light.add(sums, 3, looks.side(ground), 1);
            material = looks.top(ground) & 0xFF000000;
         }
      }

      boolean wet = wets >= dries;
      this.ground[square] = wet ? floor / wets : dry / dries;
      this.water[square] = wet ? level : Float.NaN;
      this.cover[square] = wet ? 0 : trees / (float)dries;
      this.crown[square] = wet ? 0 : crowns / dries;
      float all = Math.max(1, colours);
      for (int n = 0; n < 6; n++) {
         sums[n] /= all;
      }

      Looks.cover(sums, 0, plants, 0, dries);
      Looks.cover(sums, 3, plants, 0, dries);
      this.top[square] = (colours == 0 ? 0x02000000 : material) | Looks.hidden(plants, 0, dries) << 28 | Light.stored(sums[0], sums[1], sums[2]);
      this.side[square] = Light.stored(sums[3], sums[4], sums[5]);
      this.leaf[square] = trees == 0 ? 0 : 1 << 24 | Light.stored(sums[9] / trees, sums[10] / trees, sums[11] / trees);
      float waters = Math.max(1, wets);
      this.wet[square] = 190 << 24 | Light.stored(sums[6] / waters, sums[7] / waters, sums[8] / waters);
   }

   /** The same for the surface: nothing of it has to be made again. */
   boolean same(Chunk other) {
      return java.util.Arrays.equals(this.ground, other.ground) && java.util.Arrays.equals(this.water, other.water) && java.util.Arrays.equals(this.top, other.top)
         && java.util.Arrays.equals(this.crown, other.crown) && java.util.Arrays.equals(this.leaf, other.leaf) && java.util.Arrays.equals(this.cover, other.cover)
         && java.util.Arrays.equals(this.side, other.side) && java.util.Arrays.equals(this.wet, other.wet);
   }
}
