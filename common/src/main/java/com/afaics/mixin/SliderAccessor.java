package com.afaics.mixin;

import net.minecraft.client.gui.components.AbstractSliderButton;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** To move a slider whose option was changed by another one. */
@Mixin(AbstractSliderButton.class)
public interface SliderAccessor {
   @Accessor("value")
   void afaics$place(double place);

   @Invoker("updateMessage")
   void afaics$say();
}
