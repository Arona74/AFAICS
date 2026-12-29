package com.afaics.test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.flat.FlatLayerInfo;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.lwjgl.opengl.GL30C;

/** Development only: what the tests ask of the game, as 1.21.1 has it. */
final class TestGame {
   private TestGame() {
   }

   static long window(Minecraft game) {
      return game.getWindow().getWindow();
   }

   static void press(Button button) {
      button.onPress();
   }

   static void leave(Minecraft game) {
      game.level.disconnect();
      game.disconnect(new TitleScreen());
   }

   static void picture(Minecraft game, Path file) throws IOException {
      try (var image = Screenshot.takeScreenshot(game.getMainRenderTarget())) {
         image.writeToFile(file);
      }
   }

   /** The game's picture for glReadPixels. */
   static void read(Minecraft game) {
      GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, game.getMainRenderTarget().frameBufferId);
   }

   static void readDone() {
   }

   /** No change of time or weather, no animals. The server's thread. */
   static void still(MinecraftServer server) {
      server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
      server.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
      server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
   }

   static void sky(MinecraftServer server, long time, boolean rain) {
      server.overworld().setDayTime(time);
      server.overworld().setWeatherParameters(rain ? 0 : 1_000_000, rain ? 1_000_000 : 0, rain, false);
   }

   static void move(ServerPlayer player, double x, double y, double z, float yaw, float pitch) {
      player.teleportTo(player.getServer().overworld(), x, y, z, yaw, pitch);
   }

   static void go(ServerPlayer player, net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> to, double x, double y, double z, float yaw, float pitch) {
      player.teleportTo(player.getServer().getLevel(to), x, y, z, yaw, pitch);
   }

   /** The game's own kind of world, seed 0. */
   static void normal(Minecraft game, String name) {
      LevelSettings settings = new LevelSettings(name, GameType.CREATIVE, false, Difficulty.PEACEFUL, true, new GameRules(), WorldDataConfiguration.DEFAULT);
      game.createWorldOpenFlows().createFreshLevel(name, settings, new WorldOptions(0L, true, false), WorldPresets::createNormalWorldDimensions, new TitleScreen());
   }

   static void flat(Minecraft game) {
      LevelSettings settings = new LevelSettings("afaics-test", GameType.CREATIVE, false, Difficulty.PEACEFUL, true, new GameRules(), WorldDataConfiguration.DEFAULT);
      game.createWorldOpenFlows().createFreshLevel("afaics-test-" + System.currentTimeMillis(), settings, new WorldOptions(0L, false, false), registries -> {
         FlatLevelGeneratorSettings flat = new FlatLevelGeneratorSettings(Optional.empty(), registries.registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.PLAINS), List.of());
         flat.getLayersInfo().add(new FlatLayerInfo(125, Blocks.STONE));
         flat.getLayersInfo().add(new FlatLayerInfo(2, Blocks.DIRT));
         flat.getLayersInfo().add(new FlatLayerInfo(1, Blocks.GRASS_BLOCK));
         flat.updateLayers();
         return registries.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions()
            .replaceOverworldGenerator(registries, new FlatLevelSource(flat));
      }, new TitleScreen());
   }
}
