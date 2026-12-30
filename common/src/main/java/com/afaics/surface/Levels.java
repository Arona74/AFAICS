package com.afaics.surface;

import com.afaics.api.SurfaceTile;

/**
 * The surface's levels: squares of points around the camera, each twice as wide and twice as rough as the one before. All
 * tiles of a level are {@link SurfaceTile#CELLS} of its points a side; positions are in tiles.
 */
public final class Levels {
   /** The most there can be ({@link com.afaics.Quality#levels}). */
   public static final int MOST = 7;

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
}
