package com.afaics.neoforge;

import com.afaics.Afaics;
import com.afaics.render.FarWorld;
import com.afaics.test.LandTest;
import com.afaics.test.ShaderTest;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = Afaics.ID, dist = Dist.CLIENT)
public final class AfaicsNeoForge {
   public AfaicsNeoForge(IEventBus bus) {
      Afaics.start(ModList.get()::isLoaded);
      if (Afaics.active()) {
         NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> FarWorld.tick());
         bus.addListener(RegisterClientReloadListenersEvent.class, event -> event.registerReloadListener((ResourceManagerReloadListener)resources -> FarWorld.repaint()));
      }

      // The test needs Iris's classes.
      if (System.getProperty("afaics.test") != null) {
         if (LandTest.wanted()) {
            NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> LandTest.tick(Minecraft.getInstance()));
            NeoForge.EVENT_BUS.addListener(RenderFrameEvent.Pre.class, event -> LandTest.before(Minecraft.getInstance()));
            NeoForge.EVENT_BUS.addListener(RenderFrameEvent.Post.class, event -> LandTest.after(Minecraft.getInstance()));
         } else {
            NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> ShaderTest.tick(Minecraft.getInstance()));
         }
      }
   }
}
