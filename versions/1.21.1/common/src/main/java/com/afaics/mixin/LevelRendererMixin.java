package com.afaics.mixin;

import com.afaics.render.FarRender;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The far land's two places in the frame. */
@Mixin(LevelRenderer.class)
public class LevelRendererMixin {
   @WrapOperation(method = "renderLevel",
      at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;renderSectionLayer(Lnet/minecraft/client/renderer/RenderType;DDDLorg/joml/Matrix4f;Lorg/joml/Matrix4f;)V"))
   private void afaics$draw(LevelRenderer self, RenderType type, double x, double y, double z, Matrix4f view, Matrix4f projection, Operation<Void> original) {
      if (type == RenderType.solid()) {
         FarRender.draw(false, view, projection, x, y, z);
      } else if (type == RenderType.translucent()) {
         FarRender.draw(true, view, projection, x, y, z);
      }

      original.call(self, type, x, y, z, view, projection);
      if (type == RenderType.translucent()) {
         FarRender.after();
      }
   }
}
