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
      STEPS.add(new Step(name, seconds, before));
   }

   private static void steps(Minecraft game) {
      if (SERVER != null) {
         step("server", 12, () -> { });
         step("server-again", 12, () -> {
            TestGame.leave(game);
            open(game);
         });
         return;
      }

      if (EXPLORE) {
         for (int i = 0; i < 5; i++) {
            int x = i * 250;
            step("explore" + x, 9, () -> go(game, Level.OVERWORLD, x, 200, 0));
         }

         step("explore-end", 9, () -> go(game, Level.END, 0, 120, 0));
         return;
      }

      step("start", 14, () -> go(game, Level.OVERWORLD, 0, 200, 0));
      step("small", 2, () -> GLFW.glfwSetWindowSize(TestGame.window(game), 900, 600));
      step("large", 2, () -> GLFW.glfwSetWindowSize(TestGame.window(game), 1920, 1080));
      step("nether", 6, () -> go(game, Level.NETHER, 0, 80, 0));
      step("end", 8, () -> go(game, Level.END, 0, 120, 0));
      step("back", 8, () -> go(game, Level.OVERWORLD, 0, 200, 0));
      if (Afaics.iris()) {
         String pack = System.getProperty("afaics.test");
         step("pack", 10, () -> Packs.use(pack));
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
      step("near", 7, () -> {
         game.setScreen(null);
         change(() -> {
            Settings.levels = 3;
            Settings.grass = 0;
         });
      });
      step("off", 2, () -> change(() -> Settings.on = false));
      step("on", 8, () -> change(() -> {
         Settings.on = true;
         Settings.levels = 6;
         Settings.grass = 256;
      }));
      step("again", 14, () -> {
         TestGame.leave(game);
         open(game);
      });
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

      if (game.screen != null && !(game.screen instanceof SettingsPage)) {
         // (Between two worlds.)
         since = System.nanoTime();
         return;
      }

      if (at >= 0) {
         Step step = STEPS.get(at);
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

   private static void go(Minecraft game, ResourceKey<Level> to, double x, double y, double z) {
      var server = game.getSingleplayerServer();
      var id = game.player.getUUID();
      server.execute(() -> {
         ServerPlayer player = server.getPlayerList().getPlayer(id);
         TestGame.still(server);
         TestGame.sky(server, 4000, false);
         player.setGameMode(GameType.CREATIVE);
         player.getAbilities().flying = true;
         TestGame.go(player, to, x, y, z, 270, 12);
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
