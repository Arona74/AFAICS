package com.afaics.neoforge;

import com.afaics.Afaics;
import com.afaics.net.Link;
import com.afaics.render.FarWorld;
import com.afaics.render.Progress;
import com.afaics.render.SettingsPage;
import com.afaics.test.LandTest;
import com.afaics.test.SetupTest;
import com.afaics.test.ShaderTest;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.GameShuttingDownEvent;

@Mod(value = Afaics.ID, dist = Dist.CLIENT)
public final class AfaicsNeoForge {
   /** Without a key at first: the page is also behind this mod's button in the list of mods. */
   private static final KeyMapping PAGE = new KeyMapping("key.afaics.settings", InputConstants.UNKNOWN.getValue(), "key.categories.afaics");

   public AfaicsNeoForge(IEventBus bus, ModContainer mod) {
      Afaics.start(ModList.get()::isLoaded, FMLPaths.CONFIGDIR.get());
      mod.registerExtensionPoint(IConfigScreenFactory.class, (container, before) -> new SettingsPage(before));
      bus.addListener(RegisterKeyMappingsEvent.class, event -> event.register(PAGE));
      NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> {
         while (PAGE.consumeClick()) {
            Minecraft.getInstance().setScreen(new SettingsPage(null));
         }
      });
      bus.addListener(RegisterGuiLayersEvent.class, event -> event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(Afaics.ID, "progress"), (graphics, time) -> {
         Component line = Progress.line();
         if (line != null) {
            graphics.drawString(Minecraft.getInstance().font, line, 4, 4, 0xFFFFFFFF);
         }
      }));
      NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> FarWorld.tick());
      NeoForge.EVENT_BUS.addListener(GameShuttingDownEvent.class, event -> FarWorld.over());
      Link.toServer(data -> {
         var connection = Minecraft.getInstance().getConnection();
         if (connection == null || !connection.hasChannel(AfaicsLink.Payload.TYPE)) {
            return false;
         }

         connection.send(new AfaicsLink.Payload(data));
         return true;
      });
      bus.addListener(RegisterClientReloadListenersEvent.class, event -> event.registerReloadListener(
         (barrier, resources, preparing, applying, prepare, apply) -> FarWorld.texturesGo(prepare).thenCompose(barrier::wait).thenRunAsync(FarWorld::repaint, apply)));

      // The test needs Iris's classes.
      if (System.getProperty("afaics.test") != null) {
         if (SetupTest.WANTED) {
            NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> SetupTest.tick(Minecraft.getInstance()));
         } else if (LandTest.wanted()) {
            NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> LandTest.tick(Minecraft.getInstance()));
            NeoForge.EVENT_BUS.addListener(RenderFrameEvent.Pre.class, event -> LandTest.before(Minecraft.getInstance()));
            NeoForge.EVENT_BUS.addListener(RenderFrameEvent.Post.class, event -> LandTest.after(Minecraft.getInstance()));
         } else {
            NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> ShaderTest.tick(Minecraft.getInstance()));
         }
      }
   }
}
