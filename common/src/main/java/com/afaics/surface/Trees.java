package com.afaics.surface;

/**
 * Where the surface's trees stand: chosen by place alone, so that they never move. A point of the finest level is a crown
 * or open ground; those of rougher levels hold several trees, and differ less from one another the more they hold.
 */
final class Trees {
   private Trees() {
   }

   /** How much of point (x, z), counted in the level's points, is trees (0 to 1), where they cover this much of the land. */
   static float at(int level, int x, int z, float cover) {
      float random = random(x, z, level * 2);
      if (level == 0) {
         return random < cover ? 1 : 0;
      }

      float spread = (float)Math.sqrt(3 * cover * (1 - cover)) * 1.1F / (1 << level);
      return Math.clamp(cover + (random * 2 - 1) * spread, 0, 1);
   }

   /** How high the trees of a point are against the others of their kind. */
   static float high(int level, int x, int z) {
      return 1 + (random(x, z, level * 2 + 1) - 0.5F) * 0.7F / (1 << level);
   }

   private static float random(int x, int z, int salt) {
      int h = x * 0x9E3779B1 + z * 0x85EBCA77 + salt * 0xC2B2AE35;
      h = (h ^ h >>> 15) * 0x2C1B3C6D;
      h = (h ^ h >>> 12) * 0x297A2D39;
      return ((h ^ h >>> 15) >>> 8) / (float)(1 << 24);
   }
}
