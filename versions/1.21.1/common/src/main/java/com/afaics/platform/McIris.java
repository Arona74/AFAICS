package com.afaics.platform;

import net.irisshaders.iris.gl.framebuffer.GlFramebuffer;

/** What Iris's versions name differently: Minecraft 1.21.1's. */
public final class McIris {
   private McIris() {
   }

   public static void depth(GlFramebuffer target, int texture) {
      target.addDepthAttachment(texture);
   }
}
