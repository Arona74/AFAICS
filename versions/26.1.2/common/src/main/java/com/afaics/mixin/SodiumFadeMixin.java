package com.afaics.mixin;

import com.afaics.render.FarRender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** As {@link LevelRendererMixin}'s for the game: with Sodium, too, chunks come at once where there is far land. */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager", remap = false)
public class SodiumFadeMixin {
   /** When the section came; below 0 its shader takes it as there for long. */
   @ModifyVariable(method = "writeMeshTimes", require = 0, at = @At("HEAD"), argsOnly = true, ordinal = 2)
   private int afaics$atOnce(int time) {
      return FarRender.shown() ? -1 : time;
   }
}
