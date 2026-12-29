package com.afaics.fabric;

import com.afaics.Afaics;
import com.afaics.render.FarWorld;
import com.afaics.test.LandTest;
import com.afaics.test.ShaderTest;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.fabricmc.fabric.api.resource.v1.reloader.ResourceReloaderKeys;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;

public final class AfaicsFabric implements ClientModInitializer {
   @Override
   public void onInitializeClient() {
      Afaics.start(FabricLoader.getInstance()::isModLoaded);
      if (Afaics.active()) {
         ClientTickEvents.END_CLIENT_TICK.register(game -> FarWorld.tick());
         Identifier colours = Identifier.fromNamespaceAndPath(Afaics.ID, "colours");
         ResourceLoader resources = ResourceLoader.get(PackType.CLIENT_RESOURCES);
         resources.registerReloadListener(colours, (ResourceManagerReloadListener)manager -> FarWorld.repaint());
         resources.addListenerOrdering(ResourceReloaderKeys.AFTER_VANILLA, colours);
      }

      // The test needs Iris's classes; LandTest's frames come from MinecraftMixin.
      if (System.getProperty("afaics.test") != null) {
         ClientTickEvents.END_CLIENT_TICK.register(LandTest.wanted() ? LandTest::tick : ShaderTest::tick);
      }
   }
}
