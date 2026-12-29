package com.afaics.mixin;

import com.afaics.Afaics;
import com.afaics.iris.IrisLink;
import com.afaics.render.FarWorld;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.world.level.material.FogType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The game's fog hides the end of its chunks; with land beyond them there is nothing to hide. Its haze of the air goes
 * too: it is thick within 1,000 blocks, and the far land has a thinner one. Packs do their own. Before the other mods that
 * read what the game decided (Sodium).
 */
@Mixin(value = FogRenderer.class, priority = 500)
public class FogRendererMixin {
   @Inject(method = "setupFog", at = @At("RETURN"))
   private void afaics$noEdge(Camera camera, int distance, DeltaTracker time, float dark, ClientLevel level, CallbackInfoReturnable<FogData> info) {
      Minecraft game = Minecraft.getInstance();
      if (Afaics.active() && camera.getFluidInCamera() == FogType.NONE && FarWorld.present() && !level.dimensionType().hasCeiling()
         && !(Afaics.iris() && IrisLink.packInUse()) && !game.gui.getBossOverlay().shouldCreateWorldFog()) {
         FogData fog = info.getReturnValue();
         // (Blindness and darkness come close: they stay.)
         if (fog.environmentalEnd >= 96) {
            fog.environmentalStart = 100_000;
            fog.environmentalEnd = 200_000;
            fog.renderDistanceStart = 100_000;
            fog.renderDistanceEnd = 200_000;
         }
      }
   }
}
