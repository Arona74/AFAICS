package com.afaics.near;

/** What the player's game knows of blocks and biomes, by their numbers in {@link Names}. Any thread. */
public interface Looks {
   byte NOTHING = 0;
   /** Hides what is behind it. */
   byte FULL = 1;
   /** Covers the ground, but is lower than a block. */
   byte PARTIAL = 2;
   byte WATER = 3;

   byte kind(int state);

   /** A {@link #PARTIAL} block's height, 0 to 1. */
   float height(int state);

   /** Part of a tree: not the ground. */
   boolean tree(int state);

   /** Part of a trunk or a branch. */
   boolean log(int state);

   /** The number of this block's colours in this biome; the same one for biomes that do not change it. */
   int look(int state, int biome);

   /** A look of a {@link #PARTIAL} block. */
   boolean low(int look);

   /** A look's colour from above and from the side, 0xMMBBGGRR (M: the material's number). */
   int top(int look);

   int side(int look);
}
