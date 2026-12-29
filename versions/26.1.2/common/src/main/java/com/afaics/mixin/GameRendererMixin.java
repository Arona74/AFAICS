package com.afaics.mixin;

import com.afaics.render.FarRender;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ProjectionMatrixBuffer;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** The world's projection, view bobbing and all: the game only gives it to the graphics card. */
@Mixin(GameRenderer.class)
public class GameRendererMixin implements FarRender.Projected {
   @Unique
   private final Matrix4f afaics$projection = new Matrix4f();

   @WrapOperation(method = "renderLevel",
      at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ProjectionMatrixBuffer;getBuffer(Lorg/joml/Matrix4f;)Lcom/mojang/blaze3d/buffers/GpuBufferSlice;"))
   private GpuBufferSlice afaics$keep(ProjectionMatrixBuffer buffer, Matrix4f projection, Operation<GpuBufferSlice> original) {
      this.afaics$projection.set(projection);
      return original.call(buffer, projection);
   }

   @Override
   public Matrix4fc afaics$projection() {
      return this.afaics$projection;
   }
}
