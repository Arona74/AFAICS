package com.afaics.render;

import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL33C;

/**
 * Our textures' units: the last ones there are, away from the game's and the packs'. Every program gets all of them, used or
 * not: samplers of two types on one unit are an error.
 */
final class Units {
   static final int HEIGHTS = 0;
   static final int FACES = 4;
   static final int SECTIONS = 5;
   static final int LOOKS = 6;
   static final int MASK = 7;
   static final int GAME_DEPTH = 8;
   static final int FAR_DEPTH = 9;
   private static final String[] NAMES = {"afaicsHeights", "afaicsSlopes", "afaicsColours", "afaicsWaters", "afaicsFaces", "afaicsSections", "afaicsLooks", "afaicsMask", "gameDepth", "farDepth"};
   private static int first = -1;

   private Units() {
   }

   private static int of(int which) {
      if (first < 0) {
         first = GL11C.glGetInteger(GL20C.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS) - NAMES.length;
      }

      return first + which;
   }

   /** Tells the bound program where they are. */
   static void tell(int program) {
      for (int i = 0; i < NAMES.length; i++) {
         GL20C.glUniform1i(GL20C.glGetUniformLocation(program, NAMES[i]), of(i));
      }
   }

   static void bind(int which, int target, int texture) {
      int active = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
      GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + of(which));
      GL11C.glBindTexture(target, texture);
      GL33C.glBindSampler(of(which), 0);
      GL13C.glActiveTexture(active);
   }

   /** Makes the unit the active one and returns the one that was, to give to glActiveTexture after. */
   static int active(int which) {
      int active = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
      GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + of(which));
      return active;
   }
}
