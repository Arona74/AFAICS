package com.afaics.mixin;

import com.afaics.Afaics;
import com.afaics.iris.IrisLink;
import com.afaics.render.FarWorld;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.world.level.material.FogType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The game's fog hides the end of its chunks; with land beyond them there is nothing to hide. Packs do their own. */
@Mixin(FogRenderer.class)
public class FogRendererMixin {
   @Inject(method = "setupFog", at = @At("TAIL"))
   private static void afaics$noEdge(Camera camera, FogRenderer.FogMode mode, float distance, boolean near, float tick, CallbackInfo info) {
      Minecraft game = Minecraft.getInstance();
      if (Afaics.active() && mode == FogRenderer.FogMode.FOG_TERRAIN && !near && camera.getFluidInCamera() == FogType.NONE
         && game.level != null && FarWorld.present() && !game.level.dimensionType().hasCeiling() && !(Afaics.iris() && IrisLink.packInUse())) {
         RenderSystem.setShaderFogStart(100_000.0F);
         RenderSystem.setShaderFogEnd(200_000.0F);
      }
   }
}
