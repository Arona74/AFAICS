package com.afaics.test;

import com.afaics.Afaics;
import com.afaics.platform.Mc;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.flat.FlatLayerInfo;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/** Development only: what the tests ask of the game, as 26.1.2 has it. */
final class TestGame {
   private static int framebuffer;
   private static int before;

   private TestGame() {
   }

   static long window(Minecraft game) {
      return game.getWindow().handle();
   }

   static void press(Button button) {
      InputWithModifiers enter = new KeyEvent(257, 28, 0);
      button.onPress(enter);
   }

   static void leave(Minecraft game) {
      game.level.disconnect(Component.literal("AFAICS test"));
      game.disconnect(new TitleScreen(), false);
   }

   /** The picture is taken now and written some frames later. */
   static void picture(Minecraft game, Path file) {
      Screenshot.takeScreenshot(game.getMainRenderTarget(), image -> {
         try (image) {
            image.writeToFile(file);
         } catch (IOException failure) {
            Afaics.LOG.error("The picture could not be written", failure);
         }
      });
   }

   /** The game's picture for glReadPixels. */
   static void read(Minecraft game) {
      before = GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING);
      if (framebuffer == 0) {
         framebuffer = GL30C.glGenFramebuffers();
      }

      GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, framebuffer);
      GL30C.glFramebufferTexture2D(GL30C.GL_READ_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, Mc.colour(), 0);
   }

   static void readDone() {
      GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, before);
   }

   /** No change of time or weather, no animals. The server's thread. */
   static void still(MinecraftServer server) {
      server.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
      server.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
      server.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
   }

   static void sky(MinecraftServer server, long time, boolean rain) {
      server.clockManager().setTotalTicks(server.registryAccess().getOrThrow(WorldClocks.OVERWORLD), time);
      server.setWeatherParameters(rain ? 0 : 1_000_000, rain ? 1_000_000 : 0, rain, false);
   }

   static void move(ServerPlayer player, double x, double y, double z, float yaw, float pitch) {
      player.teleportTo(player.level().getServer().overworld(), x, y, z, Set.of(), yaw, pitch, false);
   }

   static void go(ServerPlayer player, net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> to, double x, double y, double z, float yaw, float pitch) {
      player.teleportTo(player.level().getServer().getLevel(to), x, y, z, Set.of(), yaw, pitch, false);
   }

   /** The game's own kind of world, seed 0. */
   static void normal(Minecraft game, String name) {
      LevelSettings settings = new LevelSettings(name, GameType.CREATIVE, new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false), true, WorldDataConfiguration.DEFAULT);
      game.createWorldOpenFlows().createFreshLevel(name, settings, new WorldOptions(0L, true, false), WorldPresets::createNormalWorldDimensions, new TitleScreen());
   }

   static void flat(Minecraft game) {
      LevelSettings settings = new LevelSettings("afaics-test", GameType.CREATIVE, new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false), true, WorldDataConfiguration.DEFAULT);
      game.createWorldOpenFlows().createFreshLevel("afaics-test-" + System.currentTimeMillis(), settings, new WorldOptions(0L, false, false), registries -> {
         FlatLevelGeneratorSettings flat = new FlatLevelGeneratorSettings(Optional.empty(), registries.lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS), List.of());
         flat.getLayersInfo().add(new FlatLayerInfo(125, Blocks.STONE));
         flat.getLayersInfo().add(new FlatLayerInfo(2, Blocks.DIRT));
         flat.getLayersInfo().add(new FlatLayerInfo(1, Blocks.GRASS_BLOCK));
         flat.updateLayers();
         return registries.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).value().createWorldDimensions()
            .replaceOverworldGenerator(registries, new FlatLevelSource(flat));
      }, new TitleScreen());
   }
}
