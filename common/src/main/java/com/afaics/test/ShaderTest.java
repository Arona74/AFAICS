package com.afaics.test;

import com.afaics.Afaics;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import net.irisshaders.iris.Iris;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerPlayer;
import org.lwjgl.glfw.GLFW;

/**
 * -Dafaics.test="none;Pack.zip;...": opens a flat world, looks at the test land with each pack from a few places and times
 * of day, saves pictures in afaics-test/ and closes the game. The window stays hidden. Development only.
 */
public final class ShaderTest {
   private record Scene(String name, double x, double y, double z, float yaw, float pitch, int time, boolean rain, float turn) {
   }

   private static final String ASKED = System.getProperty("afaics.test");
   /** The first characters of the scenes wanted, "78"; empty: all. */
   private static final String WANTED = System.getProperty("afaics.scenes", "");
   private static final List<Scene> SCENES = Stream.of(
      new Scene("1-ground-day", 0, 66, 0, 20, 0, 3000, false, 0),
      new Scene("2-high-day", 0, 260, 0, 200, 12, 6000, false, 0),
      new Scene("3-high-sunset", 0, 260, 0, 90, 5, 12400, false, 0),
      new Scene("4-high-night", 0, 260, 0, 200, 8, 18000, false, 0),
      new Scene("5-high-rain", 0, 200, 0, 200, 8, 6000, true, 0),
      new Scene("6-turning", 0, 260, 0, 200, 12, 6000, false, 2),
      // The same hills from two places less than a block apart: what differs would flicker on the way.
      new Scene("7-moire", 0, 180, 0, 215, 8, 6000, false, 0),
      new Scene("8-moire-next", 0.6, 180.1, 0, 215, 8, 6000, false, 0)).filter(scene -> WANTED.isEmpty() || WANTED.indexOf(scene.name.charAt(0)) >= 0).toList();
   private static int stage;
   private static int wait;
   private static int pack;
   private static int scene;
   private static int day;

   private ShaderTest() {
   }

   /** Every client tick. */
   public static void tick(Minecraft game) {
      if (ASKED == null) {
         return;
      }

      if (stage == 0) {
         GLFW.glfwHideWindow(TestGame.window(game));
         if (game.getOverlay() != null) {
            return;
         }

         game.options.pauseOnLostFocus = false;
         game.options.hideGui = true;
         game.options.renderDistance().set(12);
         game.options.framerateLimit().set(Integer.getInteger("afaics.fps", 60));
         TestGame.flat(game);
         stage = 1;
         wait = 80;
      } else if (stage == 1) {
         if (game.level == null || game.player == null || --wait > 0) {
            return;
         }

         stage = 2;
      } else if (stage == 2) {
         String[] packs = ASKED.split(";");
         if (pack == packs.length) {
            Afaics.LOG.info("TEST done");
            stage = 4;
            game.stop();
            return;
         }

         use(packs[pack]);
         scene = 0;
         stage = 3;
         place(game, SCENES.getFirst());
         wait = 80;
      } else if (stage == 3) {
         Scene now = SCENES.get(scene);
         if (now.turn != 0 && wait < 12) {
            game.player.setYRot(game.player.getYRot() + now.turn);
         }

         if (--wait > 0) {
            return;
         }

         shoot(game, ASKED.split(";")[pack], now.name);
         if (++scene == SCENES.size()) {
            pack++;
            stage = 2;
         } else {
            place(game, SCENES.get(scene));
            wait = 45;
         }
      }
   }

   /** "Pack.zip", or "Pack.zip@5" for the game's day 5: some packs draw another weather each day. */
   private static void use(String asked) {
      String name = asked.replaceFirst("@\\d+$", "");
      day = name.equals(asked) ? 0 : Integer.parseInt(asked.substring(name.length() + 1));
      try {
         boolean none = name.equals("none");
         Iris.getIrisConfig().setShadersEnabled(!none);
         if (!none) {
            Iris.getIrisConfig().setShaderPackName(name);
         }

         Iris.getIrisConfig().save();
         Iris.reload();
         Afaics.LOG.info("TEST pack {}: in use {}", name, Iris.isPackInUseQuick());
      } catch (IOException failure) {
         throw new IllegalStateException(failure);
      }
   }

   private static void place(Minecraft game, Scene scene) {
      var server = game.getSingleplayerServer();
      var id = game.player.getUUID();
      server.execute(() -> {
         ServerPlayer player = server.getPlayerList().getPlayer(id);
         TestGame.still(server);
         TestGame.sky(server, day * 24000L + scene.time, scene.rain);
         player.getAbilities().flying = true;
         player.onUpdateAbilities();
         TestGame.move(player, scene.x, scene.y, scene.z, scene.yaw, scene.pitch);
      });
   }

   private static void shoot(Minecraft game, String pack, String scene) {
      Path folder = game.gameDirectory.toPath().resolve("afaics-test");
      try {
         Files.createDirectories(folder);
         String file = (Afaics.active() ? "" : "off-") + pack.replaceAll("[^A-Za-z0-9]+", "_") + "-" + scene + ".png";
         TestGame.picture(game, folder.resolve(file));
         Afaics.LOG.info("TEST picture {} at {} fps", file, game.getFps());
      } catch (IOException failure) {
         throw new IllegalStateException(failure);
      }
   }
}
