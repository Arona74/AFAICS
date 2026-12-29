package com.afaics.render;

import org.joml.Matrix4fc;

/** One way to draw the far land: our own shader, or a pack's programs. */
public interface Pass {
   /**
    * Binds program and framebuffer (with this depth texture) for the solid land or the water; false: nothing to draw.
    * offset: the land's origin seen from the camera.
    */
   boolean begin(boolean water, int depth, Matrix4fc view, Matrix4fc projection, float offsetX, float offsetY, float offsetZ);

   void end();
}
