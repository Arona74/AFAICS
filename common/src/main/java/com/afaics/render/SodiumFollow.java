package com.afaics.render;

import com.afaics.Afaics;
import com.afaics.platform.Mc;
import net.caffeinemc.mods.sodium.client.config.ConfigManager;
import net.caffeinemc.mods.sodium.client.config.structure.StatefulOption;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * On Sodium's page the quality and the three settings it stands for follow each other at once, before they are applied. Its
 * interface for mods has nothing for that, so this looks at the values not applied yet every tick while a screen is open.
 */
final class SodiumFollow {
   private static boolean off;
   private static Screen screen;
   private static Shape shown;

   private SodiumFollow() {
   }

   static void tick() {
      Screen now = Minecraft.getInstance().screen;
      if (off || now == null || !Afaics.sodium()) {
         screen = null;
         return;
      }

      try {
         // (A page just opened shows what is set.)
         Shape before = now == screen ? shown : null;
         screen = now;
         shown = Values.follow(before);
      } catch (LinkageError | RuntimeException other) {
         off = true;
         Afaics.LOG.info("This Sodium's settings are made differently: on its page the quality's values show only once applied ({})", other.toString());
      }
   }

   /** Apart, for Sodium's classes. */
   private static final class Values {
      static Shape follow(Shape before) {
         var quality = option("quality");
         var near = option("near");
         var large = option("large");
         var surface = option("surface");
         if (quality == null || near == null || large == null || surface == null) {
            return null;
         }

         Shape now = new Shape(quality.getValidatedValue(), near.getValidatedValue(), large.getValidatedValue(), surface.getValidatedValue());
         Shape next = before == null ? now : now.after(before);
         if (!next.equals(now)) {
            quality.modifyValue(next.quality());
            near.modifyValue(next.near());
            large.modifyValue(next.large());
            surface.modifyValue(next.surface());
         }

         return next;
      }

      @SuppressWarnings("unchecked")
      private static StatefulOption<Integer> option(String name) {
         return ConfigManager.CONFIG == null ? null : (StatefulOption<Integer>)ConfigManager.CONFIG.getOption(Mc.id("afaics", name));
      }
   }
}
