package com.afaics.test;

import com.afaics.Afaics;
import com.afaics.Settings;
import com.afaics.render.FarRender;
import com.afaics.render.FarWorld;
import com.afaics.render.Progress;
import com.afaics.render.SettingsPage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.BackupConfirmScreen;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11C;

/**
 * -Dafaics.world=setup -Dafaics.test="Pack.zip": everything a player may do around the far land, one step after the other,
 * with whatever mods are there. Touches no other mod's classes but Iris's, and those only with Iris. Development only.
 */
public final class SetupTest {
   public static final boolean WANTED = "setup".equals(System.getProperty("afaics.world"));
   private static final String SAVE = System.getProperty("afaics.save", "afaics-setup");
   private static final boolean EXPLORE = Boolean.getBoolean("afaics.explore");
   /** "localhost:25599": joins that server instead, and only looks. */
   private static final String SERVER = System.getProperty("afaics.server");
   /** "end,pack-end": these steps are left out. */
   private static final List<String> SKIP = List.of(System.getProperty("afaics.skip", "").split(","));
   private static final String LABEL = System.getProperty("afaics.label", "");

   private record Step(String name, double seconds, Runnable before) {
   }

   private static final List<Step> STEPS = new ArrayList<>();
   private static int at = -2;
   private static long since;
   private static Screen answered;

   private SetupTest() {
   }

   private static void step(String name, double seconds, Runnable before) {
      if (!SKIP.contains(name)) {
         STEPS.add(new Step(name, seconds, before));
      }
   }

   private static void steps(Minecraft game) {
      if (SERVER != null) {
         // (LIMIT: this many seconds, a line and a picture every 10.)
         for (int i = 10; i < Integer.getInteger("afaics.limit", 0); i += 10) {
            step("server" + i, 10, () -> { });
         }

         step("server", 12, () -> { });
         step("server-again", 12, () -> {
            TestGame.leave(game);
            open(game);
         });
         return;
      }

      if (EXPLORE && Integer.getInteger("afaics.limit", 0) == 0) {
         for (int i = 0; i < 5; i++) {
            int x = i * 250;
            step("explore" + x, 9, () -> go(game, Level.OVERWORLD, x, 200, 0));
         }

         step("explore-end", 9, () -> go(game, Level.END, 0, 120, 0));
         return;
      }

      if (Boolean.getBoolean("afaics.explore") && Integer.getInteger("afaics.limit", 0) > 0) {
         // As the server's test, to compare: from the same place, a line and a picture every 10 seconds.
         step("start", 5, () -> go(game, Level.OVERWORLD, 0, 230, 0));
         for (int i = 10; i <= Integer.getInteger("afaics.limit"); i += 10) {
            step("alone" + i, 10, () -> {
               game.player.setYRot(0);
               game.player.setXRot(15);
            });
         }

         return;
      }

      if (Boolean.getBoolean("afaics.reloads")) {
         // Textures loaded again and again while the land is made: nothing may be missing at the end.
         step("start", 4, () -> go(game, Level.OVERWORLD, 0, 200, 0));
         for (int i = 1; i <= 6; i++) {
            step("reload" + i, 2, game::reloadResourcePacks);
         }

         step("settled", 45, () -> { });
         return;
      }

      if (System.getProperty("afaics.zoom") != null) {
         // Only how it looks from high above, and Sodium's page.
         step("high", 14, () -> {
            if (Afaics.iris()) {
               Packs.use("none");
            }

            go(game, Level.OVERWORLD, 0, 700, 0);
         });
         looks();
         if (Afaics.iris()) {
            step("pack", 10, () -> Packs.use(System.getProperty("afaics.test")));
            step("pack-curve", 2, () -> look(80_000, 3_000));
            step("pack-none", 6, () -> {
               look(80_000, 0);
               Packs.use("none");
            });
         }

         sodium(game);
         return;
      }

      step("start", 14, () -> go(game, Level.OVERWORLD, 0, 200, 0));
      // Time for the smooth land and the horizon, from the ground's height and from high above.
      step("land", 45, () -> { });
      step("high", 4, () -> go(game, Level.OVERWORLD, 0, 500, 0));
      // Down on the water at the game's last chunks: no strip along them.
      step("water-uncut", 10, () -> {
         FarRender.cut = false;
         game.options.renderDistance().set(4);
         game.options.broadcastOptions();
         go(game, Level.OVERWORLD, 90, 95, 40, 30);
      });
      step("water", 1, () -> FarRender.cut = true);
      // Over the land: chunks change from ours to the game's all the time.
      step("fly", 12, () -> { });
      step("fly-back", 10, () -> { });
      step("water-back", 1, () -> {
         game.options.renderDistance().set(Integer.getInteger("afaics.distance", 12));
         game.options.broadcastOptions();
      });
      // Blocks change all around: the game's own chunks must stay the game's ("taken back" in the log).
      step("changes", 6, () -> { });
      // A wall at the game's edge: clouds must not show through it.
      step("wall", 6, () -> {
         go(game, Level.OVERWORLD, 240, 170, 0);
         wall(game);
      });
      step("clouds", 8, () -> go(game, Level.OVERWORLD, 0, 170, 0));
      // Other render distances: the far land stays, whatever the game shows itself.
      for (int i : new int[]{5, 16, 24, 8, 12}) {
         step("distance" + i, i > 12 ? 10 : 6, () -> {
            game.options.renderDistance().set(i);
            game.options.broadcastOptions();
         });
      }

      // The game makes and saves chunks it never shows: they come by themselves.
      step("saved", 16, () -> {
         var server = game.getSingleplayerServer();
         server.execute(() -> {
            for (int c = 0; c < 64; c++) {
               server.overworld().getChunk(-40 + c % 8, 8 + c / 8);
            }

            server.saveEverything(true, true, true);
         });
      });
      // Chunky, if it is there: all chunks around, also those the game keeps in memory unsaved; then more around those.
      for (int i : new int[]{500, 1000}) {
         step("chunky" + i, 30, () -> {
            var server = game.getSingleplayerServer();
            server.execute(() -> {
               for (String line : new String[]{"chunky cancel", "chunky confirm", "chunky center 0 0", "chunky radius " + i, "chunky start"}) {
                  server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), line);
               }
            });
         });
      }

      step("small", 2, () -> GLFW.glfwSetWindowSize(TestGame.window(game), 900, 600));
      step("large", 2, () -> GLFW.glfwSetWindowSize(TestGame.window(game), 1920, 1080));
      step("nether", 6, () -> go(game, Level.NETHER, 0, 80, 0));
      step("end", 8, () -> go(game, Level.END, 0, 120, 0));
      step("back", 8, () -> go(game, Level.OVERWORLD, 0, 200, 0));
      looks();
      if (Afaics.iris()) {
         String pack = System.getProperty("afaics.test");
         step("pack", 10, () -> Packs.use(pack));
         step("pack-curve", 2, () -> look(80_000, 3_000));
         step("pack-flat", 2, () -> look(80_000, 0));
         step("pack-small", 3, () -> GLFW.glfwSetWindowSize(TestGame.window(game), 900, 600));
         step("pack-large", 3, () -> GLFW.glfwSetWindowSize(TestGame.window(game), 1920, 1080));
         step("pack-nether", 7, () -> go(game, Level.NETHER, 0, 80, 0));
         step("pack-end", 8, () -> go(game, Level.END, 0, 120, 0));
         step("pack-back", 8, () -> go(game, Level.OVERWORLD, 0, 200, 0));
         step("pack-off", 7, () -> change(() -> Settings.on = false));
         step("pack-on", 9, () -> change(() -> Settings.on = true));
         step("pack-none", 6, () -> Packs.use("none"));
      }

      step("textures", 7, game::reloadResourcePacks);
      step("page", 1.5, () -> game.setScreen(new SettingsPage(null)));
      sodium(game);
      step("near", 7, () -> {
         game.setScreen(null);
         change(() -> {
            Settings.distance = 3;
            Settings.grass = 0;
         });
      });
      step("off", 2, () -> change(() -> Settings.on = false));
      step("on", 8, () -> change(() -> {
         Settings.on = true;
         Settings.distance = 6;
         Settings.grass = 256;
      }));
      // The presets, one value changed (custom), and back.
      for (int i : new int[]{0, 3, 1}) {
         step("quality" + i, 9, () -> {
            Settings.quality = i;
            FarWorld.changed();
         });
      }

      step("quality-custom", 7, () -> {
         Settings.near = 450;
         FarWorld.changed();
         Afaics.LOG.info("TEST after one value: {}", Settings.kept());
      });
      step("quality-usual", 9, () -> {
         Settings.quality = 2;
         FarWorld.changed();
         Afaics.LOG.info("TEST the usual again: {}", Settings.kept());
      });
      step("again", 14, () -> {
         TestGame.leave(game);
         open(game);
      });
   }

   private static void looks() {
      step("curve", 2, () -> look(80_000, 300));
      step("curve-strong", 2, () -> look(80_000, 3_000));
      step("haze", 2, () -> look(24_000, 0));
      step("haze-low", 2, () -> look(3_200, 0));
      step("haze-least", 2, () -> look(512, 0));
      step("haze-none", 2, () -> look(0, 0));
      step("haze-usual", 1, () -> look(80_000, 0));
   }

   private static void sodium(Minecraft game) {
      if (SODIUM) {
         step("sodium", 2, () -> Sodium.open(game));
         step("sodium-set", 6, () -> {
            Sodium.set();
            game.setScreen(null);
         });
         // Back, by Sodium too.
         step("sodium-back", 4, Sodium::back);
      }
   }

   private static void look(int haze, int curve) {
      Settings.haze = haze;
      Settings.curve = curve;
      FarWorld.changed();
   }

   private static void change(Runnable change) {
      change.run();
      FarWorld.settings(true, true);
   }

   /** Every client tick. */
   public static void tick(Minecraft game) {
      if (at == 1000) {
         return;
      }

      if (at == -2) {
         GLFW.glfwHideWindow(TestGame.window(game));
         if (game.getOverlay() != null) {
            return;
         }

         game.options.pauseOnLostFocus = false;
         game.options.renderDistance().set(Integer.getInteger("afaics.distance", 12));
         game.options.framerateLimit().set(60);
         steps(game);
         open(game);
         at = -1;
         return;
      }

      if (game.screen instanceof ConfirmScreen || game.screen instanceof BackupConfirmScreen) {
         answer(game.screen);
      }

      if (game.level == null || game.player == null || game.getOverlay() != null) {
         return;
      }

      if (game.screen != null && !(game.screen instanceof SettingsPage) && !STEPS.get(Math.max(at, 0)).name.equals("sodium")) {
         // (Between two worlds.)
         since = System.nanoTime();
         return;
      }

      if (at >= 0) {
         Step step = STEPS.get(at);
         if (step.name.startsWith("fly")) {
            game.player.setPos(game.player.getX() + (step.name.equals("fly") ? 1 : -1), game.player.getY(), game.player.getZ());
         }

         if (step.name.equals("changes") && ++changes % 4 == 0) {
            change(game, changes / 4);
         }

         if ((System.nanoTime() - since) / 1e9 < step.seconds) {
            return;
         }

         int error = GL11C.glGetError();
         Afaics.LOG.info("TEST {}: {}; surface {} left, blocks {} left; {}; {}{}", step.name, Progress.state().getString(), FarRender.missing(), FarRender.nearMissing(), FarRender.report(), FarRender.nearReport(),
            error == 0 ? "" : "; FAILED: OpenGL error " + error);
         Path folder = game.gameDirectory.toPath().resolve("afaics-test").resolve("setup" + LABEL);
         try {
            Files.createDirectories(folder);
            TestGame.picture(game, folder.resolve(String.format(Locale.ROOT, "%02d-%s.png", at, step.name)));
         } catch (IOException failure) {
            throw new IllegalStateException(failure);
         }
      }

      if (++at == STEPS.size()) {
         Afaics.LOG.info("TEST done");
         at = 1000;
         game.stop();
         return;
      }

      STEPS.get(at).before.run();
      since = System.nanoTime();
   }

   private static void open(Minecraft game) {
      if (SERVER != null) {
         var data = new net.minecraft.client.multiplayer.ServerData("test", SERVER, net.minecraft.client.multiplayer.ServerData.Type.OTHER);
         net.minecraft.client.gui.screens.ConnectScreen.startConnecting(new net.minecraft.client.gui.screens.TitleScreen(), game,
            net.minecraft.client.multiplayer.resolver.ServerAddress.parseString(SERVER), data, false, null);
      } else if (game.getLevelSource().levelExists(SAVE)) {
         game.createWorldOpenFlows().openWorld(SAVE, () -> { });
      } else {
         TestGame.normal(game, SAVE);
      }
   }

   private static int changes;

   private static void change(Minecraft game, int number) {
      var level = game.getSingleplayerServer().overworld();
      int x = (int)game.player.getX() + number * 37 % 160 - 80;
      int z = (int)game.player.getZ() + number * 53 % 160 - 80;
      level.getServer().execute(() -> level.setBlockAndUpdate(
         new net.minecraft.core.BlockPos(x, level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z), z), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState()));
   }

   private static void wall(Minecraft game) {
      var level = game.getSingleplayerServer().overworld();
      level.getServer().execute(() -> {
         for (int i = 0; i < 40 * 90; i++) {
            level.setBlock(new net.minecraft.core.BlockPos(240, 160 + i / 40, i % 40 - 20), net.minecraft.world.level.block.Blocks.BRICKS.defaultBlockState(), 2);
         }
      });
   }

   private static void go(Minecraft game, ResourceKey<Level> to, double x, double y, double z) {
      go(game, to, x, y, z, 12);
   }

   private static void go(Minecraft game, ResourceKey<Level> to, double x, double y, double z, float down) {
      var server = game.getSingleplayerServer();
      var id = game.player.getUUID();
      server.execute(() -> {
         ServerPlayer player = server.getPlayerList().getPlayer(id);
         TestGame.still(server);
         TestGame.sky(server, 4000, false);
         player.setGameMode(GameType.CREATIVE);
         player.getAbilities().flying = true;
         TestGame.go(player, to, x, y, z, 270, down);
         player.getAbilities().flying = true;
         player.onUpdateAbilities();
      });
   }

   private static void answer(Screen screen) {
      if (screen == answered) {
         return;
      }

      answered = screen;
      List<Button> buttons = new ArrayList<>();
      for (GuiEventListener child : screen.children()) {
         if (child instanceof Button button) {
            buttons.add(button);
         }
      }

      TestGame.press(buttons.get(screen instanceof BackupConfirmScreen ? 1 : 0));
   }

   private static final boolean SODIUM = Afaics.sodium();

   /** Apart, for Sodium's classes: our page there, and values changed as its Apply button does. */
   private static final class Sodium {
      private static net.caffeinemc.mods.sodium.client.config.structure.Config config() {
         return net.caffeinemc.mods.sodium.client.config.ConfigManager.CONFIG;
      }

      static void open(Minecraft game) {
         var screen = net.caffeinemc.mods.sodium.client.gui.VideoSettingsScreen.createScreen(null);
         game.setScreen(screen);
         for (var mod : config().getModOptions()) {
            if (mod.configId().equals("afaics")) {
               ((net.caffeinemc.mods.sodium.client.gui.VideoSettingsScreen)screen).jumpToPage(mod.pages().get(0));
            }
         }
      }

      @SuppressWarnings("unchecked")
      private static <T> void value(String name, T value) {
         ((net.caffeinemc.mods.sodium.client.config.structure.StatefulOption<T>)config().getOption(com.afaics.platform.Mc.id("afaics", name))).modifyValue(value);
      }

      static void set() {
         value("quality", 0);
         value("distance", 4);
         value("haze", 6);
         value("curve", 9);
         config().applyAllOptions();
         said();
      }

      static void back() {
         value("distance", 6);
         value("haze", 2);
         value("curve", 0);
         config().applyAllOptions();
         said();
         value("quality", 2);
         config().applyAllOptions();
         said();
      }

      private static void said() {
         Afaics.LOG.info("TEST by Sodium's page: {}, kept {}", Settings.State.now(), Settings.kept());
      }
   }

   /** Apart, for Iris's classes. */
   private static final class Packs {
      static void use(String name) {
         try {
            var config = net.irisshaders.iris.Iris.getIrisConfig();
            config.setShadersEnabled(!name.equals("none"));
            if (!name.equals("none")) {
               config.setShaderPackName(name);
            }

            config.save();
            net.irisshaders.iris.Iris.reload();
         } catch (IOException failure) {
            throw new IllegalStateException(failure);
         }
      }
   }
}
