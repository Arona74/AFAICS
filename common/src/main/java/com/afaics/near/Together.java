package com.afaics.near;

/**
 * The order of slow work on tiles of 8 x 8 chunks: in bands some tiles wide around the player, from the innermost out, each
 * once around from where the player looks. A generator needs the land around a tile as well, and keeps some of what it made
 * last: strictly by distance the threads were all around the player at once, and each tile had its surroundings made again.
 */
public final class Together {
   /** How many tiles wide. (-Dafaics.together=0: by distance, to compare.) */
   private static final int WIDE = Integer.getInteger("afaics.together", 4);
   private static final int TILE = 128;

   private Together() {
   }

   /** Smaller: sooner. distance: the tile's own, which decides next to the player; look: the direction the camera looks in, or zeros. */
   public static double order(int x, int z, double distance, double cameraX, double cameraZ, double lookX, double lookZ) {
      if (WIDE < 1) {
         return distance;
      }

      int size = WIDE * TILE;
      int band = Math.max(Math.abs(Math.floorDiv(x, WIDE) - (int)Math.floor(cameraX / size)), Math.abs(Math.floorDiv(z, WIDE) - (int)Math.floor(cameraZ / size)));
      if (band == 0) {
         return Math.min(distance, 9999);
      }

      // From a quarter turn left of the middle of the view, so that all of it comes in one go. (In steps, for a camera that sways.)
      double from = lookX == 0 && lookZ == 0 ? 0 : Math.round(Math.atan2(lookZ, lookX) / Math.PI * 4 - 1.5) * Math.PI / 4;
      double turn = Math.atan2((z + 0.5) * TILE - cameraZ, (x + 0.5) * TILE - cameraX) - from;
      turn -= Math.floor(turn / (2 * Math.PI)) * 2 * Math.PI;
      return band * 10_000 + turn * 1000;
   }
}
