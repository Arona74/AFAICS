package com.afaics.mixin.iris;

import com.afaics.Afaics;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.irisshaders.iris.gl.shader.StandardMacros;
import net.irisshaders.iris.platform.IrisPlatformHelpers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Tells packs there is distant land: Iris announces DISTANT_HORIZONS when it thinks that mod is there. */
@Pseudo
@Mixin(value = StandardMacros.class, remap = false)
public class StandardMacrosMixin {
   @WrapOperation(method = "createStandardEnvironmentDefines",
      at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/platform/IrisPlatformHelpers;isModLoaded(Ljava/lang/String;)Z"))
   private static boolean afaics$announce(IrisPlatformHelpers platform, String mod, Operation<Boolean> original) {
      Afaics.start(platform::isModLoaded, platform.getConfigDir());
      return "distanthorizons".equals(mod) && Afaics.active() || original.call(platform, mod);
   }
}
