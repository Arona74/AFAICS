package com.afaics.mixin;

import net.minecraft.world.level.biome.BiomeManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BiomeManager.class)
public interface BiomeManagerAccessor {
   /** The hash of the world's seed that the server sends. */
   @Accessor("biomeZoomSeed")
   long afaics$seed();
}
