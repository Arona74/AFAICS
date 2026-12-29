package com.afaics.fabric;

import com.afaics.render.SettingsPage;
import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/** The settings in Mod Menu, which is the only one to load this class. */
public final class AfaicsModMenu implements ModMenuApi {
   @Override
   public ConfigScreenFactory<?> getModConfigScreenFactory() {
      return SettingsPage::new;
   }
}
