package com.afaics.mixin.iris;

import com.afaics.Afaics;
import com.afaics.iris.IrisLink;
import com.afaics.iris.PackPass;
import com.afaics.render.FarRender;
import com.afaics.render.FarView;
import net.irisshaders.iris.compat.dh.DHCompat;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Iris asks this class of its own for everything about Distant Horizons, and it answers only with that mod installed.
 * Without it ours answers: packs then light, fog and reflect our land as they do Distant Horizons'.
 */
@Pseudo
@Mixin(value = DHCompat.class, remap = false)
public class DHCompatMixin implements IrisLink.Holder {
   @Unique
   private PackPass afaics$pass;

   @Override
   public PackPass afaics$pass() {
      return this.afaics$pass;
   }

   @Inject(method = "<init>", at = @At("TAIL"))
   private void afaics$make(IrisRenderingPipeline pipeline, boolean shadow, CallbackInfo info) {
      if (Afaics.active()) {
         this.afaics$pass = IrisLink.make(pipeline);
      }
   }

   @Inject(method = "clearPipeline", at = @At("HEAD"))
   private void afaics$free(CallbackInfo info) {
      if (this.afaics$pass != null) {
         this.afaics$pass.free();
         this.afaics$pass = null;
      }
   }

   @Inject(method = {"checkFrame", "hasRenderingEnabled"}, at = @At("HEAD"), cancellable = true)
   private static void afaics$enabled(CallbackInfoReturnable<Boolean> info) {
      if (Afaics.active()) {
         info.setReturnValue(true);
      }
   }

   @Inject(method = "getProjection", at = @At("HEAD"), cancellable = true)
   private static void afaics$projection(CallbackInfoReturnable<Matrix4f> info) {
      if (Afaics.active()) {
         info.setReturnValue(IrisLink.projection());
      }
   }

   @Inject(method = "getNearPlane", at = @At("HEAD"), cancellable = true)
   private static void afaics$near(CallbackInfoReturnable<Float> info) {
      if (Afaics.active()) {
         info.setReturnValue(FarView.near());
      }
   }

   @Inject(method = "getFarPlane", at = @At("HEAD"), cancellable = true)
   private static void afaics$far(CallbackInfoReturnable<Float> info) {
      if (Afaics.active()) {
         info.setReturnValue(FarView.far());
      }
   }

   @Inject(method = "getRenderDistance", at = @At("HEAD"), cancellable = true)
   private static void afaics$distance(CallbackInfoReturnable<Integer> info) {
      if (Afaics.active()) {
         info.setReturnValue(FarView.distance());
      }
   }

   @Inject(method = "getDepthTex", at = @At("HEAD"), cancellable = true)
   private void afaics$depth(CallbackInfoReturnable<Integer> info) {
      if (Afaics.active()) {
         info.setReturnValue(FarRender.depth());
      }
   }

   @Inject(method = "getDepthTexNoTranslucent", at = @At("HEAD"), cancellable = true)
   private void afaics$solidDepth(CallbackInfoReturnable<Integer> info) {
      if (Afaics.active()) {
         info.setReturnValue(FarRender.solidDepth());
      }
   }
}
