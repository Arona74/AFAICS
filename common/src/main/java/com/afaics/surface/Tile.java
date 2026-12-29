package com.afaics.surface;

import com.afaics.api.GroundKind;
import com.afaics.api.SurfaceTile;
import java.util.ArrayList;
import java.util.List;

/** A tile as the graphics card wants it, and what it is painted from, kept to paint it again. */
public final class Tile {
   private static final int CELLS = SurfaceTile.CELLS;

   /**
    * What the blocks known there come to, for the points (as in {@link SurfaceTile#ground}) of a tile of the finest level.
    * weight: 0, nothing known, to 1.
    */
   public static final class Real {
      private static final int ALL = SurfaceTile.SIDE * SurfaceTile.SIDE;
      public final float[] weight = new float[ALL];
      public final float[] ground = new float[ALL];
      /** NaN: no water. */
      public final float[] water = new float[ALL];
      /** How much trees cover, and how far they raise the land on average. */
      public final float[] cover = new float[ALL];
      public final float[] crown = new float[ALL];
      /** The ground's, 0xMMBBGGRR (M: material); the trees', 0: none; and the water's with a real alpha, 0: none. */
      public final int[] top = new int[ALL];
      public final int[] side = new int[ALL];
      public final int[] leaf = new int[ALL];
      public final int[] wet = new int[ALL];
   }

   /** How much of the crowns' slope light sees. */
   private static final float ROUND = 0.5F;
   /** The light of trees, whose shaded sides are seen from afar, against that of their leaves. */
   private static final float SHADED = 0.6F;
   /** Seen from afar the land is seen at a slant: trees around a point hide this much of its ground, times how much they cover. */
   private static final float HIDDEN = 0.8F;
   /** How much darker blocks on a slope are than a smooth one: their shaded sides, times how much of them is seen. */
   private static final float STEPS = 0.35F;
   /** How far a lone tree still raises its point, in blocks. */
   private static final float LONE = 3;
   /** Heights are sent as 16ths of a block over this. */
   public static final int LOWEST = -2048;
   public final int level;
   public final int x;
   public final int z;
   /** Ground (low 16 bits) and water of each point; null once sent. */
   public int[] heights;
   /** The slope's normal, x and z, 16 bits each; null once sent. */
   public int[] slopes;
   /** The ground's colour, its material in the alpha; and the water's colour. Null once sent. */
   public int[] colours;
   public int[] waters;
   public final float low;
   public final float high;
   /** Some of its water is above the ground. */
   public final boolean wet;
   public final byte[] mix;
   public final byte[] weights;
   public final byte[] liquids;
   /** How much of each point's look is the sides of its blocks: 0 to 255. */
   public final byte[] steep = new byte[CELLS * CELLS];
   /** How much of each point's look is trees: 0 to 255. */
   public final byte[] crowns = new byte[CELLS * CELLS];
   public final GroundKind[] kinds;
   /** The kinds' blocks it was painted with. */
   private final List<List<GroundKind.Part>> painted = new ArrayList<>();
   private int paint = -1;
   /** What it was made from, to be made again when more is known there. */
   final SurfaceTile made;
   private Real real;
   /** New colours are on their way (the render thread's). */
   boolean repainting;

   /** real: null, no blocks are known there. */
   public Tile(int level, int x, int z, SurfaceTile made, Real real) {
      this.level = level;
      this.x = x;
      this.z = z;
      this.made = made;
      this.real = real;
      this.mix = made.mix();
      this.weights = made.weights();
      this.liquids = made.liquids();
      this.kinds = made.kinds().toArray(new GroundKind[0]);
      for (GroundKind kind : this.kinds) {
         this.painted.add(kind.parts());
      }

      this.heights = new int[CELLS * CELLS];
      this.slopes = new int[CELLS * CELLS];
      float low = Float.MAX_VALUE;
      float high = -Float.MAX_VALUE;
      boolean wet = false;
      float[] grounds = made.ground;
      if (real != null) {
         grounds = grounds.clone();
         for (int p = 0; p < grounds.length; p++) {
            grounds[p] = real.weight[p] > 0 ? real.ground[p] : grounds[p];
         }
      }

      float[] crowns = this.crowns(grounds);

      // One point further: the tile's last squares reach the next one's first points.
      for (int j = 0; j <= CELLS; j++) {
         for (int i = 0; i <= CELLS; i++) {
            int at = SurfaceTile.at(i, j);
            float ground = grounds[at];
            if (i < CELLS && j < CELLS) {
               // (Averages of blocks are smooth already.)
               ground += (smooth(grounds, at) - ground) * (real == null ? 1 : 1 - real.weight[at]);
            }

            ground += crowns[at];

            float water = made.water[Math.min(j, CELLS - 1) * CELLS + Math.min(i, CELLS - 1)];
            if (real != null && real.weight[at] > 0.9F && !Float.isNaN(real.water[at])) {
               water = real.water[at];
            }

            low = Math.min(low, ground);
            high = Math.max(high, ground);
            if (water > ground) {
               wet = true;
               high = Math.max(high, water);
            }

            if (i == CELLS || j == CELLS) {
               continue;
            }

            int p = j * CELLS + i;
            float dx = across(grounds, at, 1, SurfaceTile.SIDE) / (8 * made.spacing);
            float dz = across(grounds, at, SurfaceTile.SIDE, 1) / (8 * made.spacing);
            float slope = (float)Math.sqrt(dx * dx + dz * dz);
            this.steep[p] = (byte)Math.round(255 * 0.6F * slope / (1 + slope));
            // Crowns are rounder than the points between which they are drawn.
            dx += across(crowns, at, 1, SurfaceTile.SIDE) / (8 * made.spacing) * ROUND;
            dz += across(crowns, at, SurfaceTile.SIDE, 1) / (8 * made.spacing) * ROUND;
            float up = 1 / (float)Math.sqrt(1 + dx * dx + dz * dz);
            this.heights[p] = height(ground) | height(Float.isNaN(water) ? LOWEST : water) << 16;
            this.slopes[p] = Math.round(-dx * up * 32767) & 0xFFFF | Math.round(-dz * up * 32767) << 16;
         }
      }

      this.low = low;
      this.high = high;
      this.wet = wet;
   }

   /** How far trees raise each point; fills {@link #crowns} too. */
   private float[] crowns(float[] grounds) {
      float[] cover = new float[this.kinds.length];
      float[] tall = new float[this.kinds.length];
      boolean any = this.real != null;
      for (int k = 0; k < cover.length; k++) {
         for (GroundKind.Part part : this.painted.get(k)) {
            if (part.tall() > 0) {
               cover[k] += part.share();
               tall[k] += part.share() * part.tall();
               any = true;
            }
         }
      }

      float[] raised = new float[SurfaceTile.SIDE * SurfaceTile.SIDE];
      if (!any) {
         return raised;
      }

      for (int j = -1; j <= CELLS; j++) {
         for (int i = -1; i <= CELLS; i++) {
            int at = SurfaceTile.at(i, j);
            // (Past the edge, only for the slopes: the kinds of the edge.)
            int p = Math.clamp(j, 0, CELLS - 1) * CELLS + Math.clamp(i, 0, CELLS - 1);
            float covered = 0;
            float high = 0;
            float total = 0;
            for (int m = p * SurfaceTile.MIX; m < (p + 1) * SurfaceTile.MIX && this.weights[m] != 0; m++) {
               int weight = this.weights[m] & 255;
               int kind = this.mix[m] & 255;
               covered += weight * cover[kind];
               high += weight * tall[kind];
               total += weight;
            }

            float shown = 0;
            if (this.made.cover() != null) {
               shown = this.made.cover()[p];
               raised[at] = this.made.raise()[p];
            } else if (covered > 0 && !(this.made.water[p] > grounds[at])) {
               high /= covered;
               shown = Trees.at(this.level, this.made.x / this.made.spacing + i, this.made.z / this.made.spacing + j, Math.min(1, covered / total));
               raised[at] = shown * high * Trees.high(this.level, this.made.x / this.made.spacing + i, this.made.z / this.made.spacing + j);
            }

            if (this.real != null) {
               raised[at] += (this.real.crown[at] - raised[at]) * this.real.weight[at];
               shown += (this.real.cover[at] - shown) * this.real.weight[at];
            }

            if (i >= 0 && j >= 0 && i < CELLS && j < CELLS) {
               this.crowns[p] = (byte)Math.round(255 * shown);
            }
         }
      }

      // A single tall tree would be a cone as wide as five points: crowns stand out of those around them only so far.
      float[] level = raised.clone();
      for (int j = 0; j < CELLS; j++) {
         for (int i = 0; i < CELLS; i++) {
            int at = SurfaceTile.at(i, j);
            float around = 0;
            for (int n = 0; n < 25; n++) {
               around += raised[SurfaceTile.at(Math.clamp(i + n % 5 - 2, -1, CELLS), Math.clamp(j + n / 5 - 2, -1, CELLS))];
            }

            level[at] = Math.min(raised[at], around / 25 * 1.3F + LONE);
         }
      }

      return level;
   }

   /**
    * A point's height softened by those around it: a cliff crossing the points is a row of teeth otherwise. Peaks keep
    * their own height.
    */
   private static float smooth(float[] heights, int at) {
      int side = SurfaceTile.SIDE;
      float own = heights[at];
      float next = heights[at - 1] + heights[at + 1] + heights[at - side] + heights[at + side];
      float corners = heights[at - side - 1] + heights[at - side + 1] + heights[at + side - 1] + heights[at + side + 1];
      float soft = (own * 4 + next * 2 + corners) / 16;
      boolean peak = own > heights[at - 1] && own > heights[at + 1] && own > heights[at - side] && own > heights[at + side];
      return peak ? own : soft;
   }

   /** Eight times the slope between the points on both sides (along), the rows beside them counted half. */
   private static float across(float[] heights, int at, int along, int beside) {
      return 2 * (heights[at + along] - heights[at - along]) + heights[at + along - beside] - heights[at - along - beside] + heights[at + along + beside]
         - heights[at - along + beside];
   }

   private static int height(float y) {
      return Math.clamp(Math.round((y - LOWEST) * 16), 0, 0xFFFF);
   }

   /** Whether its kinds' blocks, or the player's textures (paint), are others than it was painted with. */
   boolean stale(int paint) {
      if (this.paint != paint) {
         return true;
      }

      for (int k = 0; k < this.kinds.length; k++) {
         if (this.kinds[k].parts() != this.painted.get(k)) {
            return true;
         }
      }

      return false;
   }

   public void paint(Painter painter, int paint) {
      List<List<GroundKind.Part>> parts = this.painted;
      int[] colours = new int[CELLS * CELLS];
      int[] leaves = new int[CELLS * CELLS];
      int[] waters = new int[CELLS * CELLS];
      painter.paint(this, parts, colours, leaves, waters);
      if (this.real != null) {
         this.paint(this.real, colours, leaves, waters);
         this.real = null;
      }

      this.plant(colours, leaves);

      this.paint = paint;
      this.colours = colours;
      this.waters = waters;
   }

   private void paint(Real real, int[] colours, int[] leaves, int[] waters) {
      float[] sum = new float[3];
      for (int p = 0; p < colours.length; p++) {
         int at = SurfaceTile.at(p % CELLS, p / CELLS);
         float weight = real.weight[at];
         if (weight <= 0) {
            continue;
         }

         float side = (this.steep[p] & 255) / 255.0F;
         sum[0] = sum[1] = sum[2] = 0;
         Light.add(sum, 0, colours[p], 1 - weight);
         Light.add(sum, 0, real.top[at], weight * (1 - side));
         Light.add(sum, 0, real.side[at], weight * side);
         colours[p] = (weight > 0.5F ? real.top[at] : colours[p]) & 0xFF000000 | Light.stored(sum[0], sum[1], sum[2]);
         leaves[p] = real.leaf[at] != 0 && (weight > 0.5F || leaves[p] == 0) ? real.leaf[at] : leaves[p];
         waters[p] = real.wet[at] != 0 && (weight > 0.5F || waters[p] == 0) ? real.wet[at] : waters[p];
      }
   }

   /** Puts the trees on the painted ground, as they are seen from afar. */
   private void plant(int[] colours, int[] leaves) {
      // How far trees hide what is behind them, in points.
      int reach = this.level == 0 ? 2 : this.level == 1 ? 1 : 0;
      float[] sum = new float[3];
      for (int p = 0; p < colours.length; p++) {
         int x = p % CELLS;
         int z = p / CELLS;
         float around = 0;
         int points = 0;
         sum[0] = sum[1] = sum[2] = 0;
         for (int j = Math.max(0, z - reach); j <= Math.min(CELLS - 1, z + reach); j++) {
            for (int i = Math.max(0, x - reach); i <= Math.min(CELLS - 1, x + reach); i++) {
               int at = j * CELLS + i;
               points++;
               if (this.crowns[at] != 0 && leaves[at] != 0) {
                  // (Its own trees' colour above all.)
                  float cover = (this.crowns[at] & 255) / 255.0F;
                  float much = at == p ? cover * 8 : cover;
                  around += cover;
                  Light.add(sum, 0, leaves[at], much);
               }
            }
         }

         float step = 1 - STEPS * (this.steep[p] & 255) / 255.0F;
         if (around == 0) {
            sum[0] = sum[1] = sum[2] = 0;
            Light.add(sum, 0, colours[p], step);
            colours[p] = colours[p] & 0xFF000000 | Light.stored(sum[0], sum[1], sum[2]);
            continue;
         }

         float own = leaves[p] == 0 ? 0 : (this.crowns[p] & 255) / 255.0F;
         float trees = own + (1 - own) * around / points * HIDDEN;
         float light = SHADED * trees / (around + own * 7);
         for (int c = 0; c < 3; c++) {
            sum[c] *= light;
         }

         Light.add(sum, 0, colours[p], (1 - trees) * step);
         colours[p] = (own > 0.5F ? 1 << 24 : colours[p] & 0xFF000000) | Light.stored(sum[0], sum[1], sum[2]);
      }
   }

   /** Turns kinds of ground into colours: the player's game, from its textures. */
   public interface Painter {
      /** colours: the ground's, 0xAABBGGRR with the material as alpha; leaves: the trees', 0: none; waters: with a real alpha. */
      void paint(Tile tile, List<List<GroundKind.Part>> parts, int[] colours, int[] leaves, int[] waters);
   }
}
