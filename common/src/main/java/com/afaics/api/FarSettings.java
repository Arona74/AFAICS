package com.afaics.api;

import net.minecraft.client.Minecraft;

/** Our settings page, for a mod with a button to it. The render thread's. */
public final class FarSettings {
   private FarSettings() {
   }

   /** Opens it; the screen open now comes back after it. */
   public static void open() {
      Minecraft game = Minecraft.getInstance();
      game.setScreen(new com.afaics.render.SettingsPage(game.screen));
   }
}
