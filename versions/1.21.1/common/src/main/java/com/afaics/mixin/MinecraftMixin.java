package com.afaics.mixin;

import com.afaics.test.LandTest;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.At.Shift;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Development only: before and after every frame, for the test. */
@Mixin(Minecraft.class)
public class MinecraftMixin {
   @Unique
   private static final boolean TEST = System.getProperty("afaics.test") != null && "ftf".equals(System.getProperty("afaics.world"));

   @Inject(method = "runTick",
      at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;render(Lnet/minecraft/client/DeltaTracker;Z)V"))
   private void afaics$before(boolean draws, CallbackInfo info) {
      if (TEST) {
         LandTest.before((Minecraft)(Object)this);
      }
   }

   @Inject(method = "runTick",
      at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;render(Lnet/minecraft/client/DeltaTracker;Z)V", shift = Shift.AFTER))
   private void afaics$after(boolean draws, CallbackInfo info) {
      if (TEST) {
         LandTest.after((Minecraft)(Object)this);
      }
   }
}
