package com.afaics.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** A block texture's pixels, for its average colour. */
@Mixin(SpriteContents.class)
public interface SpriteContentsAccessor {
   @Accessor("originalImage")
   NativeImage afaics$image();
}
