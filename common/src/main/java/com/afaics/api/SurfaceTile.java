package com.afaics.api;

import java.util.ArrayList;
import java.util.List;

/**
 * A square of far land, {@link #CELLS} points a side, {@link #spacing} blocks apart, the first at block ({@link #x},
 * {@link #z}). Points, not squares: every second point of a tile is one of the next coarser level, and must get the same
 * height there.
 */
public final class SurfaceTile {
   public static final int CELLS = 32;
   /** The heights have one point more on every side, for the slopes. */
   public static final int SIDE = CELLS + 2;
   /** Kinds of ground a point can mix. */
   public static final int MIX = 4;
   public final int spacing;
   public final int x;
   public final int z;
   /** Nothing better is to be had. */
   public boolean exact;
   /** Made by another version of the land: shown until it is made again. The far land's own. */
   public boolean outdated;
   /** Where the ground's top is (a full block at y 63: 64), at {@link #at}. */
   public final float[] ground = new float[SIDE * SIDE];
   /** Where water stands or, under dry land, would stand next to it: the same height as in the points around. NaN: no water near. */
   public final float[] water = new float[CELLS * CELLS];
   /** The number in {@link #kinds} of each point's water, 255: none. */
   private final byte[] liquid = new byte[CELLS * CELLS];
   /** How much of each point trees cover, and how far they raise it on average; null: as its kinds have them. */
   private float[] cover;
   private float[] raise;
   private final List<GroundKind> kinds = new ArrayList<>();
   private final byte[] kind = new byte[CELLS * CELLS * MIX];
   private final byte[] weight = new byte[CELLS * CELLS * MIX];

   public SurfaceTile(int spacing, int x, int z) {
      this.spacing = spacing;
      this.x = x;
      this.z = z;
      java.util.Arrays.fill(this.liquid, (byte)255);
   }

   /** The place of point (i, j) in {@link #ground}: -1 to {@link #CELLS} included. */
   public static int at(int i, int j) {
      return (j + 1) * SIDE + i + 1;
   }

   /** Gives point (i, j) some of a kind of ground: up to {@link #MIX} calls, weights 0 to 1. */
   public void add(int i, int j, GroundKind given, float weight) {
      int amount = Math.round(weight * 255);
      if (amount <= 0) {
         return;
      }

      int number = this.number(given);
      if (number == 255) {
         return;
      }

      int first = (j * CELLS + i) * MIX;
      for (int m = first; m < first + MIX; m++) {
         int here = this.weight[m] & 255;
         if (here == 0 || (this.kind[m] & 255) == number) {
            this.kind[m] = (byte)number;
            this.weight[m] = (byte)Math.min(255, here + amount);
            return;
         }
      }
   }

   /** What the water of point (i, j) is made of (water, ice, with their biome); not needed where the ground is above it. */
   public void liquid(int i, int j, GroundKind given) {
      this.liquid[j * CELLS + i] = (byte)this.number(given);
   }

   /**
    * The trees really there at point (i, j): how much of it they cover (0 to 1) and how far they raise the land on average,
    * the open ground counted. Given for one point, a point without this has none; its kinds then only say what they look like.
    */
   public void trees(int i, int j, float cover, float raise) {
      if (this.cover == null) {
         this.cover = new float[CELLS * CELLS];
         this.raise = new float[CELLS * CELLS];
      }

      this.cover[j * CELLS + i] = cover;
      this.raise[j * CELLS + i] = raise;
   }

   public float[] cover() {
      return this.cover;
   }

   public float[] raise() {
      return this.raise;
   }

   private int number(GroundKind given) {
      int number = this.kinds.indexOf(given);
      if (number < 0 && this.kinds.size() < 255) {
         number = this.kinds.size();
         this.kinds.add(given);
      }

      return number < 0 ? 255 : number;
   }

   public List<GroundKind> kinds() {
      return this.kinds;
   }

   /** For each point (j * CELLS + i) its {@link #MIX} numbers in {@link #kinds}. */
   public byte[] mix() {
      return this.kind;
   }

   /** The weights that go with {@link #mix}, 0 to 255. */
   public byte[] weights() {
      return this.weight;
   }

   public byte[] liquids() {
      return this.liquid;
   }
}
