package com.afaics.iris;

import com.afaics.platform.McIris;
import com.afaics.render.Pass;
import net.irisshaders.iris.gl.framebuffer.GlFramebuffer;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import org.joml.Matrix4fc;

/** A pack's own programs for distant land, and its buffers they write to. */
public final class PackPass implements Pass {
   private final PackProgram land;
   private final GlFramebuffer landTarget;
   private final PackProgram water;
   private final GlFramebuffer waterTarget;
   private PackProgram current;

   PackPass(IrisRenderingPipeline pipeline) {
      var land = pipeline.getDHTerrainShader().orElseThrow();
      // Iris gives the land's program when the pack has none for water.
      var water = pipeline.getDHWaterShader().orElse(land);
      this.land = new PackProgram(pipeline, land, false);
      this.landTarget = pipeline.createDHFramebuffer(land, false);
      this.water = new PackProgram(pipeline, water, true);
      this.waterTarget = pipeline.createDHFramebuffer(water, true);
   }

   @Override
   public boolean begin(boolean water, int depth, Matrix4fc view, Matrix4fc projection, float x, float y, float z) {
      this.current = water ? this.water : this.land;
      GlFramebuffer target = water ? this.waterTarget : this.landTarget;
      McIris.depth(target, depth);
      target.bind();
      this.current.use(view, projection, x, y, z);
      return true;
   }

   @Override
   public void end() {
      if (this.current != null) {
         this.current.done();
         this.current = null;
      }
   }

   /** The framebuffers belong to Iris, which frees them with its pipeline. */
   public void free() {
      this.land.free();
      this.water.free();
   }
}
