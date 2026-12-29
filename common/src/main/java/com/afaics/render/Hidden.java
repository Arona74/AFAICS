package com.afaics.render;

import com.afaics.platform.Mc;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL43C;

/**
 * The far land's depth inside the game's own, while something of the game's kind is drawn among the far land. Packs tell the
 * two apart by the game's depth being empty, so it is taken out again afterwards, where nothing was drawn over it.
 */
final class Hidden {
   private static final String VERTEX = """
      #version 330 core
      void main() {
          gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0);
      }
      """;
   private static final String FRAGMENT = """
      #version 330 core
      uniform sampler2D farDepth;
      uniform sampler2D gameDepth;
      uniform bool remove;
      uniform vec4 limits;
      void main() {
          ivec2 at = ivec2(gl_FragCoord.xy);
          float d = texelFetch(farDepth, at, 0).r;
          if (d >= 1.0) {
              discard;
          }
          // Blocks from the camera, by the far view's limits (zw), then in the game's (xy); a little behind, for what stands on it.
          float away = 2.0 * limits.w * limits.z / (limits.w + limits.z - (2.0 * d - 1.0) * (limits.w - limits.z)) + 0.2;
          float depth = away >= limits.y ? 1.0 : ((limits.y + limits.x) / (limits.y - limits.x) - 2.0 * limits.y * limits.x / ((limits.y - limits.x) * away)) * 0.5 + 0.5;
          if (remove) {
              if (texelFetch(gameDepth, at, 0).r < depth - 1.5e-7) {
                  discard;
              }
              depth = 1.0;
          }
          gl_FragDepth = depth;
      }
      """;
   private int program;
   private int framebuffer;
   private int array;
   private int copy;
   private int width;
   private int height;
   private int format;

   void put(int farDepth) {
      this.draw(farDepth, false);
   }

   void remove(int farDepth) {
      this.draw(farDepth, true);
   }

   private void draw(int farDepth, boolean remove) {
      Mc.Bound before = Mc.bound();
      RenderTarget target = Minecraft.getInstance().getMainRenderTarget();
      if (this.program == 0) {
         this.program = Shaders.link("hidden", VERTEX, null, null, null, FRAGMENT);
         this.framebuffer = GL30C.glGenFramebuffers();
         this.array = GL30C.glGenVertexArrays();
         this.copy = Mc.newTexture();
      }

      if (remove) {
         this.copy(target.width, target.height);
      }

      Mc.state(false, target.width, target.height);
      GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, this.framebuffer);
      GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, Mc.depth(), 0);
      GL11C.glDrawBuffer(GL11C.GL_NONE);
      GL11C.glDepthFunc(GL11C.GL_ALWAYS);
      GL20C.glUseProgram(this.program);
      Units.bind(Units.FAR_DEPTH, GL11C.GL_TEXTURE_2D, farDepth);
      Units.bind(Units.GAME_DEPTH, GL11C.GL_TEXTURE_2D, remove ? this.copy : 0);
      Units.tell(this.program);
      GL20C.glUniform1i(GL20C.glGetUniformLocation(this.program, "remove"), remove ? 1 : 0);
      GL20C.glUniform4f(GL20C.glGetUniformLocation(this.program, "limits"), 0.05F, Mc.depthFar(), FarView.near(), FarView.far());
      GL30C.glBindVertexArray(this.array);
      GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
      GL11C.glDepthFunc(GL11C.GL_LEQUAL);
      Mc.restore(before);
   }

   /** The game's depth as it is now: it cannot be read while it is written. */
   private void copy(int width, int height) {
      int bound = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
      GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, Mc.depth());
      int format = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_INTERNAL_FORMAT);
      GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, this.copy);
      if (width != this.width || height != this.height || format != this.format) {
         this.width = width;
         this.height = height;
         this.format = format;
         boolean stencil = format == GL30C.GL_DEPTH24_STENCIL8 || format == GL30C.GL_DEPTH32F_STENCIL8;
         GL11C.nglTexImage2D(GL11C.GL_TEXTURE_2D, 0, format, width, height, 0, stencil ? GL30C.GL_DEPTH_STENCIL : GL11C.GL_DEPTH_COMPONENT,
            format == GL30C.GL_DEPTH24_STENCIL8 ? GL30C.GL_UNSIGNED_INT_24_8 : stencil ? GL30C.GL_FLOAT_32_UNSIGNED_INT_24_8_REV : GL11C.GL_FLOAT, 0L);
         GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
         GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
         GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, org.lwjgl.opengl.GL12C.GL_TEXTURE_MAX_LEVEL, 0);
      }

      GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, bound);
      GL43C.glCopyImageSubData(Mc.depth(), GL11C.GL_TEXTURE_2D, 0, 0, 0, 0, this.copy, GL11C.GL_TEXTURE_2D, 0, 0, 0, 0, width, height, 1);
   }

   void free() {
      if (this.program != 0) {
         GL20C.glDeleteProgram(this.program);
         GL30C.glDeleteFramebuffers(this.framebuffer);
         GL30C.glDeleteVertexArrays(this.array);
         GL11C.glDeleteTextures(this.copy);
         this.program = 0;
      }
   }
}
