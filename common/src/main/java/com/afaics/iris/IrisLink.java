package com.afaics.iris;

import com.afaics.Afaics;
import com.afaics.render.FarView;
import com.afaics.render.Pass;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.WorldRenderingPhase;
import net.irisshaders.iris.shadows.ShadowRenderingState;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/** Everything the rest of the mod asks of Iris; only touched with Iris installed. */
public final class IrisLink {
   /** What our mixin gives Iris's DHCompat: the pack's far programs of one pipeline. */
   public interface Holder {
      PackPass afaics$pass();
   }

   private IrisLink() {
   }

   public static boolean packInUse() {
      return Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline;
   }

   /** The pack anew: it reads some of what we tell it only then. */
   public static void reload() {
      if (packInUse()) {
         try {
            Iris.reload();
         } catch (java.io.IOException failure) {
            Afaics.LOG.error("The shader pack could not be loaded again", failure);
         }
      }
   }

   public static boolean shadows() {
      return ShadowRenderingState.areShadowsCurrentlyBeingRendered();
   }

   public static Pass pass() {
      if (Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline pipeline) {
         return held(pipeline.getDHCompat());
      }

      return null;
   }

   /** Object: our mixin's interface is not known to the compiler, nor to Architectury's development runtime. */
   private static Pass held(Object compat) {
      return compat instanceof Holder holder ? holder.afaics$pass() : null;
   }

   /** The game's view with our limits, as packs get it (dhProjection). Iris keeps view bobbing out of its projection. */
   public static Matrix4f projection() {
      Matrix4fc game = CapturedRenderingState.INSTANCE.getGbufferProjection();
      return new Matrix4f().setPerspective(game.perspectiveFov(), game.m11() / game.m00(), FarView.near(), FarView.far());
   }

   /** The numbers the pack gives blocks, or null: another object for another pack. */
   public static Object blocks() {
      return packInUse() ? net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings.INSTANCE.getBlockStateIds() : null;
   }

   /** How the game lights faces beside the pack's own light. */
   public static com.afaics.render.Meadow.Light light() {
      var settings = net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings.INSTANCE;
      return packInUse() ? new com.afaics.render.Meadow.Light(!settings.shouldDisableDirectionalShading(), settings.getAmbientOcclusionLevel(), settings.shouldUseSeparateAo())
         : new com.afaics.render.Meadow.Light(true, 1, false);
   }

   /** Runs it as part of the game's leaves and grass. */
   public static void cutout(Runnable work) {
      if (!(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline pipeline)) {
         work.run();
         return;
      }

      WorldRenderingPhase before = pipeline.getPhase();
      pipeline.setPhase(WorldRenderingPhase.TERRAIN_CUTOUT);
      try {
         work.run();
      } finally {
         pipeline.setPhase(before);
      }
   }

   /** The pack's far programs for a new pipeline, or null when it has none or they do not compile. */
   public static PackPass make(IrisRenderingPipeline pipeline) {
      if (pipeline.getDHTerrainShader().isEmpty()) {
         Afaics.LOG.warn("This shader pack has no support for distant land: none is drawn with it");
         Afaics.say("afaics.say.pack");
         return null;
      }

      try {
         PackPass pass = new PackPass(pipeline);
         Afaics.LOG.info("Far land uses the shader pack's programs");
         return pass;
      } catch (RuntimeException failure) {
         Afaics.LOG.error("The shader pack's programs for distant land do not work: none is drawn with it", failure);
         Afaics.say("afaics.say.pack");
         return null;
      }
   }
}
