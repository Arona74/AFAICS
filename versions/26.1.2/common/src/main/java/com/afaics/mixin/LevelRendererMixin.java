package com.afaics.mixin;

import com.afaics.render.FarRender;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.textures.GpuSampler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** The far land's two places in the frame. (The lambda's number: vanilla and Fabric 0, NeoForge 1.) */
@Mixin(LevelRenderer.class)
public class LevelRendererMixin {
   @Shadow
   @Final
   private LevelRenderState levelRenderState;

   @WrapOperation(method = {"lambda$addMainPass$0", "lambda$addMainPass$1"}, require = 2,
      at = @At(value = "INVOKE",
         target = "Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;renderGroup(Lnet/minecraft/client/renderer/chunk/ChunkSectionLayerGroup;Lcom/mojang/blaze3d/textures/GpuSampler;)V"))
   private void afaics$draw(ChunkSectionsToRender chunks, ChunkSectionLayerGroup group, GpuSampler sampler, Operation<Void> original) {
      CameraRenderState camera = this.levelRenderState.cameraRenderState;
      FarRender.draw(group == ChunkSectionLayerGroup.TRANSLUCENT, camera.viewRotationMatrix, ((FarRender.Projected)Minecraft.getInstance().gameRenderer).afaics$projection(),
         camera.pos.x, camera.pos.y, camera.pos.z);
      original.call(chunks, group, sampler);
   }
}
