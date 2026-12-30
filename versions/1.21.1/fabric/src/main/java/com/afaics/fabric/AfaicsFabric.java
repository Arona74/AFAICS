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
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.resource.IdentifiableResourceReloadListener;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.ResourceReloadListenerKeys;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;

public final class AfaicsFabric implements ClientModInitializer {
   @Override
   public void onInitializeClient() {
      Afaics.start(FabricLoader.getInstance()::isModLoaded, FabricLoader.getInstance().getConfigDir());
      // Without a key at first; the page is also in Mod Menu.
      KeyMapping page = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.afaics.settings", InputConstants.UNKNOWN.getValue(), "key.categories.afaics"));
      ClientTickEvents.END_CLIENT_TICK.register(game -> {
         FarWorld.tick();
         while (page.consumeClick()) {
            game.setScreen(new SettingsPage(null));
         }
      });
      ClientLifecycleEvents.CLIENT_STOPPING.register(game -> FarWorld.over());
      HudRenderCallback.EVENT.register((graphics, time) -> {
         Component line = Progress.line();
         if (line != null) {
            graphics.drawString(Minecraft.getInstance().font, line, 4, 4, 0xFFFFFFFF);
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
      ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(new Textures());

      // The test needs Iris's classes; LandTest's frames come from MinecraftMixin.
      if (System.getProperty("afaics.test") != null) {
         ClientTickEvents.END_CLIENT_TICK.register(SetupTest.WANTED ? SetupTest::tick : LandTest.wanted() ? LandTest::tick : ShaderTest::tick);
      }
   }

   /** After the game's own textures and models. */
   private static final class Textures implements IdentifiableResourceReloadListener {
      @Override
      public ResourceLocation getFabricId() {
         return ResourceLocation.fromNamespaceAndPath(Afaics.ID, "colours");
      }

      @Override
      public Collection<ResourceLocation> getFabricDependencies() {
         return List.of(ResourceReloadListenerKeys.TEXTURES, ResourceReloadListenerKeys.MODELS);
      }

      @Override
      public CompletableFuture<Void> reload(PreparationBarrier barrier, ResourceManager resources, ProfilerFiller preparing, ProfilerFiller applying, Executor prepare, Executor apply) {
         return FarWorld.texturesGo(prepare).thenCompose(barrier::wait).thenRunAsync(FarWorld::repaint, apply);
      }
   }
}
