package com.afaics.surface;

import com.afaics.api.SurfaceTile;

/**
 * The surface's levels: squares of points around the camera, each twice as wide and twice as rough as the one before. All
 * tiles of a level are {@link SurfaceTile#CELLS} of its points a side; positions are in tiles.
 */
public final class Levels {
   /** The most there can be; {@link com.afaics.Settings#levels}: those a world has. */
   public static final int MOST = 6;
   /** Points a side kept per level (a power of two: a point's place is its position, wrapped). */
   public static final int POINTS = 1024;
   public static final int KEPT = POINTS / SurfaceTile.CELLS;
   /** Tiles a side drawn: two fewer, so that every one has its far edge, and an even number, to line up with the next level. */
   static final int DRAWN = KEPT - 2;
   /** Points from the camera to where a level has taken the next one's shape, however the camera stands in its square. */
   public static final int REACH = (DRAWN / 2 - 1) * SurfaceTile.CELLS;
   /** Points from the camera to where it begins to. */
   public static final int BLEND = 288;
   /** The same for the finest one: large blocks lie on it until about here ({@link com.afaics.near.Halves#END}). */
   public static final int BLEND_FINEST = 404;

   private Levels() {
   }

   /** Blocks between a level's points. */
   public static int spacing(int level) {
      return 4 << level;
   }

   /** Blocks a side of a level's tile. */
   public static int size(int level) {
      return spacing(level) * SurfaceTile.CELLS;
   }

   /** The first tile drawn of a level with the camera at this block: always even. */
   public static int first(int level, double camera) {
      return 2 * ((int)Math.floor(camera / (2 * size(level))) - DRAWN / 4);
   }

   /** How far the last level reaches, in blocks. */
   public static int reach(int levels) {
      return REACH * spacing(levels - 1);
   }
}
