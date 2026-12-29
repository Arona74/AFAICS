package com.afaics.render;

import com.mojang.blaze3d.platform.GlStateManager;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL30C;

/** The far land's own depth, forwards (1 is the sky): what packs read as Distant Horizons' depth. */
final class DepthTexture {
   final int id = GlStateManager._genTexture();
   private int width;
   private int height;

   /** Whether it was made anew: its contents are then unset. */
   void size(int width, int height) {
      if (width == this.width && height == this.height) {
         return;
      }

      this.width = width;
      this.height = height;
      int bound = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
      GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, this.id);
      GL11C.nglTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_DEPTH_COMPONENT32F, width, height, 0, GL11C.GL_DEPTH_COMPONENT, GL11C.GL_FLOAT, 0L);
      GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
      GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
      GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
      GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
      GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, bound);
   }
}
