package com.afaics.platform;

import net.irisshaders.iris.gl.framebuffer.GlFramebuffer;

/** What Iris's versions name differently: Minecraft 26.1.2's. */
public final class McIris {
   private McIris() {
   }

   public static void depth(GlFramebuffer target, int texture) {
      target.addDepthAttachmentBypass(texture);
   }
}
