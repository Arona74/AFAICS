package com.afaics.mixin;

import com.afaics.render.FarWorld;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A chunk's light, which comes after its blocks. */
@Mixin(ClientChunkCache.class)
public class ClientChunkCacheMixin {
   @Shadow
   @Final
   ClientLevel level;

   @Inject(method = "onLightUpdate", at = @At("TAIL"))
   private void afaics$lit(LightLayer layer, SectionPos pos, CallbackInfo info) {
      if (layer == LightLayer.SKY) {
         FarWorld.changed(this.level, pos.x(), pos.z());
      }
   }
}
