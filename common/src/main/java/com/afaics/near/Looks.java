package com.afaics.near;

/** What the player's game knows of blocks and biomes, by their numbers in {@link Names}. Any thread. */
public interface Looks {
   byte NOTHING = 0;
   /** Hides what is behind it. */
   byte FULL = 1;
   /** Covers the ground, but is lower than a block. */
   byte PARTIAL = 2;
   byte WATER = 3;
   /** Grass, flowers, small bushes: hides some of the ground under it and nothing else. */
   byte PLANT = 4;
   /** How well blades hide the ground: less than their area, as they stand at all angles. */
   float HIDING = 0.6F;

   byte kind(int state);

   /** A {@link #PARTIAL} block's height, 0 to 1. */
   float height(int state);

   /** Part of a tree: not the ground. */
   boolean tree(int state);

   /** Part of a trunk or a branch. */
   boolean log(int state);

   /** The number of this block's colours in this biome, under these plants ({@link #plants}); the same one for biomes that do not change it. */
   int look(int state, int biome, int plants);

   /** A {@link #PLANT}'s light, red, green, blue, times how much of it there is; and that: the area of its leaves in blocks. */
   float[] plant(int state, int biome);

   /** A look of a {@link #PARTIAL} block. */
   boolean low(int look);

   /** A look's colour from above and from the side, 0xHMBBGGRR (H: {@link #hidden}, M: the material's number). */
   int top(int look);

   int side(int look);

   /** How much of the ground plants hide, in eighths, 0 to 7: goes with its colour, over the material (0xHMBBGGRR). */
   static int hidden(float[] sum, int at, float columns) {
      return columns <= 0 || sum[at + 3] <= 0 ? 0 : Math.min(7, Math.round((1 - (float)Math.exp(-HIDING * sum[at + 3] / columns)) * 8));
   }

   /** Plants over some columns, summed ({@link #plant}), as one number: how much they hide (3 bits) and their colour (5 bits each). 0: none. */
   static int plants(float[] sum, int at, float columns) {
      int part = hidden(sum, at, columns);
      if (part == 0) {
         return 0;
      }

      int colour = com.afaics.surface.Light.stored(sum[at] / sum[at + 3], sum[at + 1] / sum[at + 3], sum[at + 2] / sum[at + 3]);
      return part << 15 | (colour >> 19 & 31) << 10 | (colour >> 11 & 31) << 5 | colour >> 3 & 31;
   }

   /** The ground's light (three numbers) with these plants over it. */
   static void cover(float[] light, int plants) {
      float hidden = (plants >> 15) / 8.0F;
      for (int c = 0; c < 3; c++) {
         float plant = com.afaics.surface.Light.of((plants >> c * 5 & 31) << 3 | 4);
         light[c] += (plant - light[c]) * hidden;
      }
   }

   /** The same without the steps: sum as in {@link #plants}, over so many columns. */
   static void cover(float[] light, int first, float[] sum, int at, float columns) {
      if (columns <= 0 || sum[at + 3] <= 0) {
         return;
      }

      float hidden = 1 - (float)Math.exp(-HIDING * sum[at + 3] / columns);
      for (int c = 0; c < 3; c++) {
         light[first + c] += (sum[at + c] / sum[at + 3] - light[first + c]) * hidden;
      }
   }

   /** The y of the sea's surface. */
   default int sea() {
      return 63;
   }
}
