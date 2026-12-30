package com.afaics.fabric;

import com.afaics.Afaics;
import com.afaics.net.Link;
import com.afaics.net.RemoteLand;
import com.afaics.render.FarWorld;
import com.afaics.render.Progress;
import com.afaics.render.SettingsPage;
import com.afaics.test.LandTest;
import com.afaics.test.SetupTest;
import com.afaics.test.ShaderTest;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.fabricmc.fabric.api.resource.v1.reloader.ResourceReloaderKeys;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;

public final class AfaicsFabric implements ClientModInitializer {
   @Override
   public void onInitializeClient() {
      Afaics.start(FabricLoader.getInstance()::isModLoaded, FabricLoader.getInstance().getConfigDir());
      // Without a key at first; the page is also in Mod Menu.
      KeyMapping page = KeyMappingHelper.registerKeyMapping(
         new KeyMapping("key.afaics.settings", InputConstants.UNKNOWN.getValue(), KeyMapping.Category.register(Identifier.fromNamespaceAndPath(Afaics.ID, "keys"))));
      ClientTickEvents.END_CLIENT_TICK.register(game -> {
         FarWorld.tick();
         while (page.consumeClick()) {
            game.setScreen(new SettingsPage(null));
         }
      });
      ClientLifecycleEvents.CLIENT_STOPPING.register(game -> FarWorld.over());
      HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(Afaics.ID, "progress"), (graphics, time) -> {
         Component line = Progress.line();
         if (line != null) {
            graphics.text(Minecraft.getInstance().font, line, 4, 4, 0xFFFFFFFF);
         }
      });
      ClientPlayNetworking.registerGlobalReceiver(AfaicsLink.Payload.TYPE, (payload, context) -> RemoteLand.receive(payload.data()));
      Link.toServer(data -> {
         if (!ClientPlayNetworking.canSend(AfaicsLink.Payload.TYPE)) {
            return false;
         }

         ClientPlayNetworking.send(new AfaicsLink.Payload(data));
         return true;
      });
      Identifier colours = Identifier.fromNamespaceAndPath(Afaics.ID, "colours");
      ResourceLoader resources = ResourceLoader.get(PackType.CLIENT_RESOURCES);
      resources.registerReloadListener(colours, (shared, prepare, barrier, apply) -> FarWorld.texturesGo(prepare)
         .thenCompose(barrier::wait).thenRunAsync(FarWorld::repaint, apply));
      resources.addListenerOrdering(ResourceReloaderKeys.AFTER_VANILLA, colours);

      // The test needs Iris's classes; LandTest's frames come from MinecraftMixin.
      if (System.getProperty("afaics.test") != null) {
         ClientTickEvents.END_CLIENT_TICK.register(SetupTest.WANTED ? SetupTest::tick : LandTest.wanted() ? LandTest::tick : ShaderTest::tick);
      }
   }
}
