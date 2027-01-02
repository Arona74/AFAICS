package com.afaics.test;

import com.afaics.Afaics;
import com.afaics.render.FarRender;
import com.afaics.render.FarView;
import com.mojang.blaze3d.pipeline.RenderTarget;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import net.irisshaders.iris.Iris;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.BackupConfirmScreen;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.MemoryUtil;

/**
 * -Dafaics.world=ftf -Dafaics.test="none;Pack.zip": a FreeTerraForged world with seed 0, its far land waited for, then with
 * each pack: pictures, how much the land past 1,000 blocks changes from one frame to the next while the camera moves by
 * exact steps, and the frame's time on the graphics card; last, how fast a changed block and a far place show. The same for Voxy in our place, when it is installed. Development
 * only; the window stays hidden.
 */
public final class LandTest {
   private static final String[] PACKS = System.getProperty("afaics.test", "").split(";");
   /** Seconds before the first picture when it is not ours to know the land is complete. */
   private static final int WAIT = Integer.getInteger("afaics.wait", 60);
   /** Seconds after which the pictures are taken however much is missing. */
   private static final int LIMIT = Integer.getInteger("afaics.limit", 200);
   private static final String LABEL = System.getProperty("afaics.label", "");
   /** Only pictures as through a spyglass, where the blocks end. */
   private static final boolean ZOOM = System.getProperty("afaics.zoom") != null;
   /** "x,z": only the ground around that place, first as the game draws it, then as we do. */
   private static final String GRASS = System.getProperty("afaics.grass");
   /** "x,z": the edge of the game's chunks from that place, without and with real grass past it, and what that costs. */
   private static final String BORDER = System.getProperty("afaics.border");
   /** "x,y,z,yaw,pitch": where HUD's pictures are taken from. */
   private static final String AT = System.getProperty("afaics.at");
   /** From a low sun to a high one. */
   private static final long[] GRASS_TIMES = {1200, 4000, 7500};
   private static final double HIGH = 400;
   private static final float[] TURNS = {45, 135, 225, 315};
   private static final int STEPS = 40;
   private static final double STEP = 0.55;
   private static final int TIMED = 240;
   private static int stage;
   private static int pack;
   private static int count;
   private static int shown = -1;
   /** Which frame is being timed at the border. */
   /** Only pictures of the lines in the corner (ours or another mod's), every 3 s until the land is there and for a while after. */
   private static final boolean HUD = Boolean.getBoolean("afaics.hud");
   private static double nextHud = 1;
   private static int timed = -1;
   private static int changedY;
   private static Screen answered;
   private static volatile long asked;
   private static long since;
   private static double x = 0.5;
   private static double y = HIGH;
   private static double z = 0.5;
   private static float yaw = 45;
   private static float pitch;
   // Two frames kept, of brightness.
   private static byte[] before;
   private static byte[] last;
   /** Past 1,000 blocks, then nearer. */
   private static final double[] changed = new double[2];
   private static final double[] flicker = new double[2];
   private static final double[] flashes = new double[2];
   private static long measured;
   private static final int[] QUERIES = new int[TIMED * 2];
   private static final long[] CPU = new long[TIMED + 1];

   private LandTest() {
   }

   public static boolean wanted() {
      return "ftf".equals(System.getProperty("afaics.world"));
   }

   /** Every client tick: opens the world and makes the player fly. */
   public static void tick(Minecraft game) {
      if (stage == 0) {
         GLFW.glfwHideWindow(TestGame.window(game));
         // (Some mods open the window in another size than asked.)
         int width = Integer.getInteger("afaics.width", 0);
         if (width > 0 && game.getWindow().getWidth() != width) {
            GLFW.glfwSetWindowSize(TestGame.window(game), width, Integer.getInteger("afaics.height", 1440));
         }

         if (game.getOverlay() != null) {
            return;
         }

         game.options.pauseOnLostFocus = false;
         game.options.hideGui = !HUD;
         game.options.renderDistance().set(Integer.getInteger("afaics.distance", 12));
         game.options.cloudStatus().set(CloudStatus.OFF);
         game.options.bobView().set(false);
         game.options.enableVsync().set(false);
         game.options.framerateLimit().set(Integer.getInteger("afaics.fps", 60));
         stage = 1;
         String name = "afaics-ftf" + LABEL;
         // FreeTerraForged's worlds need the settings its own screen writes: one made before, its chunks left out, is copied there.
         if (!game.getLevelSource().levelExists(name)) {
            throw new IllegalStateException("no world " + name + " in saves");
         }

         since = System.nanoTime();
         game.createWorldOpenFlows().openWorld(name, () -> { });
      } else if (stage == 1 && (game.screen instanceof ConfirmScreen || game.screen instanceof BackupConfirmScreen)) {
         answer(game.screen);
      } else if (stage == 1 && game.level == null && seconds() > 40) {
         Afaics.LOG.error("TEST stuck at {}", game.screen);
         stage = 20;
         game.stop();
      } else if (stage == 11) {
         TestGame.leave(game);
         game.createWorldOpenFlows().openWorld("afaics-ftf" + LABEL, () -> { });
         stage = 13;
         since = System.nanoTime();
      } else if (stage == 13 && (game.screen instanceof ConfirmScreen || game.screen instanceof BackupConfirmScreen)) {
         answer(game.screen);
      } else if (stage == 13 && game.level != null && game.player != null && game.screen == null) {
         stage = 12;
         since = System.nanoTime();
      } else if (stage == 1 && game.level != null && game.player != null && game.screen == null) {
         var id = game.player.getUUID();
         var server = game.getSingleplayerServer();
         server.execute(() -> {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            TestGame.still(server);
            TestGame.sky(server, 4000, false);
            player.setGameMode(GameType.CREATIVE);
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
            if (BORDER != null) {
               x = Integer.parseInt(BORDER.split(",")[0]) + 0.5;
               z = Integer.parseInt(BORDER.split(",")[1]) + 0.5;
            }

            if (GRASS != null) {
               x = Integer.parseInt(GRASS.split(",")[0]) + 0.5;
               z = Integer.parseInt(GRASS.split(",")[1]) + 0.5;
            }

            if (AT != null) {
               String[] at = AT.split(",");
               x = Double.parseDouble(at[0]);
               y = Double.parseDouble(at[1]);
               z = Double.parseDouble(at[2]);
               yaw = Float.parseFloat(at[3]);
               pitch = Float.parseFloat(at[4]);
            }

            TestGame.move(player, x, y, z, yaw, pitch);
         });
         stage = 2;
         since = System.nanoTime();
      }
   }

   /** The questions about experimental settings and older versions, which nobody sees: yes, without a backup. */
   private static void answer(Screen screen) {
      // (It may stay for a while after its answer.)
      if (screen == answered) {
         return;
      }

      answered = screen;
      Button last = null;
      Button first = null;
      for (GuiEventListener child : screen.children()) {
         if (child instanceof Button button) {
            first = first == null ? button : first;
            last = last == null || !(screen instanceof BackupConfirmScreen) || last == first ? button : last;
         }
      }

      TestGame.press(screen instanceof BackupConfirmScreen ? last : first);
   }

   private static double seconds() {
      return (System.nanoTime() - since) / 1e9;
   }

   /** Before every frame: the camera exactly where the test wants it. */
   public static void before(Minecraft game) {
      if (stage < 2 || game.player == null) {
         return;
      }

      if (stage == 5 && count > 0) {
         x += Math.cos(Math.toRadians(yaw + 60)) * STEP;
         z += Math.sin(Math.toRadians(yaw + 60)) * STEP;
      }

      game.player.setPos(x, y, z);
      game.player.xo = game.player.xOld = x;
      game.player.yo = game.player.yOld = y;
      game.player.zo = game.player.zOld = z;
      game.player.setDeltaMovement(0, 0, 0);
      game.player.setYRot(yaw);
      game.player.setXRot(pitch);
      game.player.yRotO = yaw;
      game.player.xRotO = pitch;
      if (stage == 6 && count < TIMED) {
         stamp(count * 2);
         CPU[count] = System.nanoTime();
      } else if (stage == 17 && timed >= 0) {
         stamp(timed * 2);
         CPU[timed] = System.nanoTime();
      }
   }

   private static void stamp(int at) {
      if (QUERIES[at] == 0) {
         QUERIES[at] = GL15C.glGenQueries();
      }

      GL33C.glQueryCounter(QUERIES[at], GL33C.GL_TIMESTAMP);
   }

   /** After every frame. */
   public static void after(Minecraft game) {
      if (HUD && (stage == 2 || stage == 21) && seconds() >= nextHud) {
         shoot(game, String.format(Locale.ROOT, "hud%s-%03d", stage == 2 ? "" : "-after", (int)seconds()));
         nextHud = seconds() + 3;
      }

      if (stage == 21) {
         if (seconds() > 16) {
            done(game);
         }

         return;
      }

      if (stage == 2 && Afaics.active() && FarRender.missing() < 0 && seconds() < 60) {
         // (The land is not opened yet.)
         return;
      }

      if (stage == 2) {
         // Ours says when it is complete; another mod's gets its time.
         int missing = System.getProperty("afaics.compare") != null ? FarRender.nearMissing() < 0 ? 1 : FarRender.nearMissing() : Math.max(FarRender.missing(), FarRender.nearMissing());
         if (count++ % 60 == 0 && seconds() > 1 && missing > 0 && (int)seconds() / 10 != shown) {
            shown = (int)seconds() / 10;
            Afaics.LOG.info("TEST {} s: surface {} left, blocks {} left", (int)seconds(), FarRender.missing(), FarRender.nearMissing());
         }

         if (missing == 0 && System.getProperty("afaics.compare") == null && FarRender.rough() != 0 && seconds() < LIMIT) {
            if (count % 600 == 0 && (int)seconds() / 10 != shown) {
               shown = (int)seconds() / 10;
               Afaics.LOG.info("TEST {} s: {} tiles still rough", (int)seconds(), FarRender.rough());
            }

            return;
         }

         if (seconds() > (Afaics.active() ? 5 : WAIT) && missing <= 0 || seconds() > LIMIT) {
            Afaics.LOG.info("TEST land after {} s: {}", String.format(Locale.ROOT, "%.1f", seconds()), FarRender.report() + "; " + FarRender.nearReport());
            if (System.getProperty("afaics.compare") != null) {
               com.afaics.render.Compare.run(game.gameDirectory.toPath().resolve("afaics-test").resolve("compare"));
               use(PACKS[0]);
               next(14);
               return;
            }

            FarRender.list(game.gameDirectory.toPath().resolve("afaics-test").resolve("looks.txt"));
            if (HUD) {
               nextHud = 1;
               next(21);
               return;
            }

            next(BORDER != null ? 17 : GRASS != null ? 16 : ZOOM ? 15 : 3);
         }
      } else if (stage == 3) {
         if (pack == PACKS.length) {
            // (The places only once: packs change nothing there.)
            if (Afaics.active() && PACKS[0].equals("none")) {
               next(7);
            } else {
               done(game);
            }

            return;
         }

         use(PACKS[pack]);
         view(0, HIGH, 0);
         next(4);
      } else if (stage == 4 && (seconds() > 3 || count > 0 && seconds() > (count == 4 ? 3 : 0.5))) {
         // The pictures: four directions from above, then a lower look and one down onto the land.
         if (count == 0) {
            Afaics.LOG.info("TEST {}: {}", PACKS[pack], FarRender.report());
         }

         shoot(game, "view" + count);
         count++;
         if (count == 9) {
            view(0, HIGH, 0);
            next(5);
         } else {
            int shown = count;
            view(shown % 4, shown == 4 ? 230 : HIGH, shown == 5 ? 25 : 0);
            if (shown >= 6) {
               // From a walker's eyes, from a hill's top, and straight at the edge of the game's own chunks.
               int ground = game.level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, 0, 0);
               y = ground + (shown == 6 ? 2 : shown == 7 ? 40 : 90);
               pitch = shown == 8 ? 25 : 5;
            }

            since = System.nanoTime();
         }
      } else if (stage == 5 && seconds() > 0.5) {
         motion(game);
      } else if (stage == 6) {
         if (count < TIMED) {
            stamp(count * 2 + 1);
         }

         if (++count == TIMED + 1) {
            times();
            pack++;
            next(3);
         }
      } else if (stage == 15) {
         if (count > 0 && seconds() > (count % 8 == 1 ? 3 : 1.2)) {
            shoot(game, "zoom" + (count - 1) % 8);
            if (count % 8 == 0) {
               Afaics.LOG.info("TEST {}: {}", PACKS[pack], FarRender.report());
               pack++;
            }
         } else if (count > 0) {
            return;
         }

         if (pack == PACKS.length) {
            game.options.fov().set(70);
            done(game);
            return;
         }

         if (count % 8 == 0) {
            use(PACKS[pack]);
            game.options.fov().set(30);
         }

         view(count % 4, HIGH, count % 8 < 4 ? 21 : 12);
         count++;
         since = System.nanoTime();
      } else if (stage == 16) {
         grass(game);
      } else if (stage == 17) {
         border(game);
      } else if (stage == 14) {
         // The same places as blocks and as the surface, in four directions.
         if (count > 0 && seconds() > 1.2) {
            shoot(game, "same" + (count - 1) / 2 + (count % 2 == 1 ? "-blocks" : "-surface"));
         } else if (count > 0) {
            return;
         }

         if (count == 8) {
            done(game);
            return;
         }

         boolean blocks = count % 2 == 0;
         int end = com.afaics.Settings.quality().near();
         com.afaics.render.Shaders.moved = blocks ? new float[]{end - 1, end} : new float[]{0, 1};
         view(count / 2, HIGH, 22);
         count++;
         since = System.nanoTime();
      } else if (stage >= 7 && stage <= 9) {
         places(game);
      } else if (stage == 10) {
         if (seconds() > 1 && FarRender.missing() <= 0 && FarRender.nearMissing() == 0 && game.getOverlay() == null || seconds() > 60) {
            again(game, "textures loaded again");
            Afaics.LOG.info("TEST leaving the world");
            stage = 11;
         }
      } else if (stage == 12) {
         if (seconds() > 3 && FarRender.missing() <= 0 && FarRender.nearMissing() == 0 || seconds() > 60) {
            again(game, "joined again");
            done(game);
         }
      }
   }

   /** A block changed on the server; then a place 5,000 blocks away, and back. */
   private static void places(Minecraft game) {
      var server = game.getSingleplayerServer();
      if (stage == 7) {
         if (count == 0 && seconds() > 2) {
            count = 1;
            asked = 0;
            server.execute(() -> {
               var pos = new net.minecraft.core.BlockPos(40, server.overworld().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, 40, 40) + 3, 40);
               server.overworld().setBlockAndUpdate(pos, net.minecraft.world.level.block.Blocks.GOLD_BLOCK.defaultBlockState());
               asked = System.nanoTime();
            });
         } else if (count == 1 && asked != 0 && (FarRender.since(40, 40) > asked || seconds() > 10)) {
            Afaics.LOG.info("TEST a changed block: {} ms until its faces are there", (FarRender.since(40, 40) - asked) / 1_000_000);
            far(game, 5000.5, 8);
         }
      } else if (seconds() > 2 && FarRender.missing() <= 0 && FarRender.nearMissing() == 0 || seconds() > 60) {
         Afaics.LOG.info("TEST place at {}: complete after {} s (surface {} left, blocks {} left); {}", x, String.format(Locale.ROOT, "%.1f", seconds()), FarRender.missing(),
            FarRender.nearMissing(), FarRender.nearReport());
         shoot(game, "place" + (int)x);
         if (stage == 8) {
            far(game, 0.5, 9);
         } else {
            game.reloadResourcePacks();
            next(10);
         }
      }
   }

   private static void again(Minecraft game, String what) {
      Afaics.LOG.info("TEST {}: complete after {} s (surface {} left, blocks {} left); {}; {}", what, String.format(Locale.ROOT, "%.1f", seconds()), FarRender.missing(), FarRender.nearMissing(),
         FarRender.nearReport(), FarRender.report());
      shoot(game, what.replace(' ', '-'));
   }

   private static void far(Minecraft game, double to, int next) {
      next(next);
      pack = 0;
      x = to;
      z = 0.5;
      y = HIGH;
      yaw = TURNS[0];
      pitch = 15;
      var id = game.player.getUUID();
      var server = game.getSingleplayerServer();
      server.execute(() -> TestGame.move(server.getPlayerList().getPlayer(id), to, HIGH, 0.5, yaw, pitch));
   }

   /** Each pack: with the game's own chunks, then with ours in their place: two directions at three times of day. */
   private static void grass(Minecraft game) {
      int all = GRASS_TIMES.length * 2;
      int step = count % (all * 2);
      if (count > 0 && seconds() < ((count - 1) % all == 0 ? 7 : (count - 1) % 2 == 0 ? 3 : 1.2)) {
         return;
      }

      if (count > 0) {
         int shot = (count - 1) % (all * 2);
         shoot(game, "grass" + shot % all + (shot < all ? "-game" : "-ours"));
         var sun = com.afaics.render.Shaders.sun;
         Afaics.LOG.info("TEST grass {} {} {} yaw {} pitch {} sun {} {} {}", PACKS[pack].replaceAll("[^A-Za-z0-9]+", "_"), shot % all, shot < all ? "game" : "ours", yaw, pitch, sun.x, sun.y, sun.z);
         if (step == 0) {
            pack++;
         }
      }

      if (pack == PACKS.length) {
         done(game);
         return;
      }

      if (step == 0) {
         use(PACKS[pack]);
      }

      if (step % all == 0) {
         game.options.renderDistance().set(step == 0 ? 16 : 2);
      }

      if (step % 2 == 0) {
         long time = GRASS_TIMES[step % all / 2];
         var server = game.getSingleplayerServer();
         server.execute(() -> TestGame.sky(server, time, false));
      }

      y = game.level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, (int)x, (int)z) + 70;
      yaw = TURNS[2 + step % 2];
      pitch = 35;
      count++;
      since = System.nanoTime();
   }

   /** The colours the game gives plants near by, and those that ours get. */
   private static void tints(Minecraft game) {
      java.util.Map<String, int[]> all = new java.util.TreeMap<>();
      var random = net.minecraft.util.RandomSource.create(1);
      for (int i = 0; i < 6000; i++) {
         int px = (int)x + random.nextInt(200) - 100;
         int pz = (int)z + random.nextInt(200) - 100;
         int py = game.level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, px, pz);
         var pos = new net.minecraft.core.BlockPos.MutableBlockPos(px, py, pz);
         for (int d = 0; d < 4; d++, pos.move(0, -1, 0)) {
            var state = game.level.getBlockState(pos);
            if (state.isAir() || state.isCollisionShapeFullBlock(game.level, pos)) {
               continue;
            }

            var biome = game.level.getBiome(pos);
            for (var leaf : com.afaics.platform.Mc.leaves(state, pos)) {
               int real = leaf.tint() < 0 ? 0xFFFFFF : com.afaics.platform.Mc.tint(state, game.level, pos, leaf.tint());
               int ours = leaf.tint() < 0 ? 0xFFFFFF : com.afaics.platform.Mc.tint(state, biome.value(), pos, leaf.tint());
               int[] sum = all.computeIfAbsent(state.getBlock() + " " + leaf.tint() + " shade " + leaf.shade() + (leaf.corners() ? " corners " : " ") + biome.unwrapKey().orElseThrow().toString().replaceAll(".*/ ", ""), key -> new int[7]);
               sum[0]++;
               for (int c = 0; c < 3; c++) {
                  sum[1 + c] += real >> 16 - c * 8 & 255;
                  sum[4 + c] += ours >> 16 - c * 8 & 255;
               }
            }
         }
      }

      all.entrySet().stream().sorted((a, b) -> b.getValue()[0] - a.getValue()[0]).limit(40).forEach(entry -> {
         int[] sum = entry.getValue();
         Afaics.LOG.info("TEST tint {}: {} faces, game {} {} {}, ours {} {} {}", entry.getKey(), sum[0], sum[1] / sum[0], sum[2] / sum[0], sum[3] / sum[0], sum[4] / sum[0], sum[5] / sum[0], sum[6] / sum[0]);
      });
   }

   /** Each pack: four views, each without and with the real grass, then the frame's time for both. */
   private static void border(Minecraft game) {
      if (count > 8) {
         int frame = (count - 9) % (TIMED + 30) - 30;
         if (frame >= 0) {
            stamp(frame * 2 + 1);
         }

         count++;
         if (frame == TIMED - 1) {
            times();
            Afaics.LOG.info("TEST {}: that was {} real grass", PACKS[pack], FarRender.grass ? "with" : "without");
            FarRender.grass = !FarRender.grass;
         }

         timed = frame + 1 < TIMED ? frame + 1 : -1;

         if (count == 9 + 2 * (TIMED + 30)) {
            count = 0;
            timed = -1;
            pack++;
         }

         return;
      }

      if (count > 0 && seconds() < (count == 1 ? 7 : count % 2 == 1 ? 3 : 1.5)) {
         return;
      }

      if (count > 0) {
         shoot(game, "border" + (count - 1) / 2 + (count % 2 == 1 ? "-bare" : "-grass"));
      }

      if (pack == PACKS.length) {
         done(game);
         return;
      }

      if (count == 0) {
         use(PACKS[pack]);
         game.options.fov().set(45);
         if (pack == 0) {
            tints(game);
         }
      }

      if (count == 8) {
         Afaics.LOG.info("TEST {}: {}", PACKS[pack], FarRender.report());
         count++;
         return;
      }

      long time = count < 4 ? 1500 : 5000;
      var server = game.getSingleplayerServer();
      server.execute(() -> TestGame.sky(server, time, false));
      FarRender.grass = count % 2 == 1;
      y = game.level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, (int)x, (int)z) + 45;
      yaw = TURNS[2 + count / 2 % 2];
      pitch = 12;
      count++;
      since = System.nanoTime();
   }

   private static void done(Minecraft game) {
      Afaics.LOG.info("TEST done");
      stage = 20;
      game.stop();
   }

   private static void next(int to) {
      FarView.haze = true;
      stage = to;
      count = 0;
      since = System.nanoTime();
   }

   private static void view(int turn, double high, float down) {
      x = 0.5;
      z = 0.5;
      y = high;
      yaw = TURNS[turn];
      pitch = down;
   }

   /** One frame of the camera's way: land past 1,000 blocks, from the skyline down. */
   private static void motion(Minecraft game) {
      RenderTarget target = game.getMainRenderTarget();
      // About 300 blocks over the land: 1,000 blocks away is 0.3 under the middle.
      double half = target.height / 2.0 / Math.tan(Math.toRadians(game.options.fov().get() / 2.0));
      int bottom = 0;
      int split = (int)(target.height / 2.0 - half * 0.28) * target.width;
      int rows = (int)(target.height * 0.58);
      FarView.haze = false;
      byte[] now = new byte[target.width * rows];
      ByteBuffer pixels = MemoryUtil.memAlloc(target.width * rows * 4);
      TestGame.read(game);
      GL11C.glPixelStorei(GL11C.GL_PACK_ALIGNMENT, 4);
      GL11C.glReadPixels(0, bottom, target.width, rows, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);
      TestGame.readDone();
      for (int i = 0; i < now.length; i++) {
         now[i] = (byte)(((pixels.get(i * 4) & 255) * 54 + (pixels.get(i * 4 + 1) & 255) * 183 + (pixels.get(i * 4 + 2) & 255) * 19) >> 8);
      }

      MemoryUtil.memFree(pixels);
      int step = count % (STEPS + 1);
      if (step >= 2) {
         for (int band = 0; band < 2; band++) {
            long one = 0;
            long two = 0;
            long flash = 0;
            int from = band == 0 ? split : 0;
            int to = band == 0 ? now.length : split;
            for (int i = from; i < to; i++) {
               int c = now[i] & 255;
               int b = last[i] & 255;
               int a = before[i] & 255;
               one += Math.abs(c - b);
               // There and back: what flickers, not what glides past.
               int back = a - 2 * b + c;
               two += Math.abs(back);
               flash += Math.abs(back) > 24 ? 1 : 0;
            }

            changed[band] += one / (double)(to - from);
            flicker[band] += two / (double)(to - from);
            flashes[band] += flash * 100.0 / (to - from);
         }

         measured++;
      }

      before = last;
      last = now;
      count++;
      if (count % (STEPS + 1) == 0) {
         int turn = count / (STEPS + 1);
         if (turn == TURNS.length) {
            for (int band = 0; band < 2; band++) {
               Afaics.LOG.info("TEST {} at {}x{}, {}: change from frame to frame {} of 255, flicker {}, pixels flashing {} %", PACKS[pack], target.width, target.height,
                  band == 0 ? "past 1,000 blocks" : "430 to 1,000 blocks", String.format(Locale.ROOT, "%.3f", changed[band] / measured),
                  String.format(Locale.ROOT, "%.3f", flicker[band] / measured), String.format(Locale.ROOT, "%.3f", flashes[band] / measured));
               changed[band] = flicker[band] = flashes[band] = 0;
            }

            measured = 0;
            before = last = null;
            view(0, HIGH, 0);
            next(6);
         } else {
            view(turn, HIGH, 0);
         }
      }
   }

   private static void times() {
      double[] gpu = new double[TIMED];
      double[] cpu = new double[TIMED - 1];
      for (int i = 0; i < TIMED; i++) {
         gpu[i] = (GL33C.glGetQueryObjecti64(QUERIES[i * 2 + 1], GL15C.GL_QUERY_RESULT) - GL33C.glGetQueryObjecti64(QUERIES[i * 2], GL15C.GL_QUERY_RESULT)) / 1e6;
         if (i > 0) {
            cpu[i - 1] = (CPU[i] - CPU[i - 1]) / 1e6;
         }
      }

      Arrays.sort(gpu);
      Arrays.sort(cpu);
      Afaics.LOG.info("TEST {}: the frame takes the graphics card {} ms (middle of {}; from one frame to the next {} ms); {}", PACKS[pack],
         String.format(Locale.ROOT, "%.2f", gpu[TIMED / 2]), TIMED, String.format(Locale.ROOT, "%.2f", cpu[cpu.length / 2]), FarRender.report());
   }

   private static void use(String name) {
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

   private static void shoot(Minecraft game, String view) {
      Path folder = game.gameDirectory.toPath().resolve("afaics-test").resolve((Afaics.active() || !LABEL.isEmpty() ? "land" : "none") + LABEL);
      try {
         Files.createDirectories(folder);
         TestGame.picture(game, folder.resolve(PACKS[pack].replaceAll("[^A-Za-z0-9]+", "_") + "-" + view + ".png"));
      } catch (IOException failure) {
         throw new IllegalStateException(failure);
      }
   }
}
