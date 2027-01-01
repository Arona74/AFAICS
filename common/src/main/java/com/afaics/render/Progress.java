package com.afaics.render;

import com.afaics.Afaics;
import com.afaics.Settings;
import com.afaics.api.FarProgress;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** What the player is told while the far land comes. The render thread's. */
public final class Progress {
   /** Less missing than this is the usual work of a player on the way. */
   private static final int MANY = 200;
   /** Land that comes within this time needs no words. */
   private static final long PATIENCE = 3_000_000_000L;
   private static long since;

   private Progress() {
   }

   /** The line for a corner of the screen, or null: nothing to say. */
   public static Component line() {
      if (!Settings.progress || !Afaics.active() || Minecraft.getInstance().options.hideGui || FarRender.failed() || FarProgress.shown()) {
         since = 0;
         return null;
      }

      int missing = FarRender.missing();
      long now = System.nanoTime();
      if (missing <= (since == 0 ? MANY : 0)) {
         since = 0;
         return null;
      }

      since = since == 0 ? now : since;
      return now - since < PATIENCE ? null : Component.translatable("afaics.progress", percent());
   }

   private static int percent() {
      return Math.min(99, (int)(FarRender.there() * 100));
   }

   /** How things stand, for the settings page. */
   public static Component state() {
      Minecraft game = Minecraft.getInstance();
      if (Afaics.other() != null) {
         return Component.translatable("afaics.state.other", Afaics.other());
      } else if (!Afaics.active()) {
         return Component.translatable("afaics.state.off");
      } else if (FarRender.failed()) {
         return Component.translatable("afaics.state.failed");
      } else if (Afaics.iris() && FarRender.unsupported()) {
         return Component.translatable("afaics.state.pack");
      } else if (game.level == null) {
         return Component.translatable("afaics.state.on");
      } else if (game.level.dimensionType().hasCeiling()) {
         return Component.translatable("afaics.state.ceiling");
      } else if (FarRender.there() < 0) {
         return Component.translatable("afaics.state.seen");
      } else if (FarRender.missing() > 0) {
         return Component.translatable("afaics.progress", percent());
      }

      return Component.translatable(FarRender.rough() != 0 ? "afaics.state.finer" : "afaics.state.done");
   }
}
