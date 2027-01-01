package com.afaics.render;

import com.afaics.Afaics;
import com.afaics.api.FarProgress;
import com.afaics.iris.IrisLink;
import com.afaics.land.TestLand;
import com.afaics.platform.Mc;
import com.afaics.surface.Surface;
import com.mojang.blaze3d.pipeline.RenderTarget;
import java.util.List;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL43C;

/**
 * The far land in the game's frame: the solid land before the game's first terrain, the water before its translucent
 * terrain. It has its own depth, so everything the game draws goes over it.
 */
public final class FarRender {
   /** What a mixin gives the game's renderer where the projection is not handed on (26.1.2). */
   public interface Projected {
      Matrix4fc afaics$projection();
   }

   /** Tests only: the plants past the game's chunks. */
   public static boolean grass = true;
   /** Tests only: the surface's water is left out where there is other water. */
   public static boolean cut = true;
   private static final boolean TEST_LAND = "land".equals(System.getProperty("afaics.world"));
   private static final OwnPass OWN = new OwnPass();
   private static DepthTexture depth;
   private static DepthTexture solidDepth;
   private static GpuMesh land;
   private static GpuMesh water;
   private static SurfaceGpu surfaceGpu;
   private static boolean failed;
   private static final Hidden HIDDEN = new Hidden();
   /** Whether our own shader drew far land in this frame. */
   private static boolean drawn;

   private FarRender() {
   }

   /** Whether far land is in use where the player is. */
   public static boolean shown() {
      return !failed && Afaics.active() && FarWorld.present();
   }

   /** The depth of all the far land. */
   public static int depth() {
      size();
      return depth.id;
   }

   /** The depth of the solid far land only. */
   public static int solidDepth() {
      size();
      return solidDepth.id;
   }

   private static void size() {
      if (depth == null) {
         depth = new DepthTexture();
         solidDepth = new DepthTexture();
      }

      RenderTarget target = Minecraft.getInstance().getMainRenderTarget();
      depth.size(target.width, target.height);
      solidDepth.size(target.width, target.height);
   }

   /** The pack's programs, our own shader, or null: a pack without far land. */
   private static Pass pass() {
      return packed() ? IrisLink.pass() : OWN;
   }

   /** Whether a pack draws the far land. */
   static boolean packed() {
      return Afaics.iris() && IrisLink.packInUse();
   }

   /** The test land is drawn instead of the world's own ({@link com.afaics.test.ShaderTest}). */
   static boolean testing() {
      return TEST_LAND;
   }

   /** Tiles of the surface still to come; -1: not known. */
   public static int missing() {
      FarWorld world = FarWorld.current();
      return world == null || world.surface() == null ? -1 : world.surface().missing();
   }

   /** Tiles of the surface that will still get better, and work left for the larger blocks; -1: not known. */
   public static int rough() {
      FarWorld world = FarWorld.current();
      if (world == null || world.surface() == null) {
         return -1;
      }

      int rough = world.surface().rough();
      int halves = world.halves == null ? 0 : world.halves.missing();
      return rough < 0 || halves < 0 ? -1 : rough + halves;
   }

   /** The part of the surface that is there, 0 to 1; -1: there is none in this world, or not yet. */
   public static float there() {
      FarWorld world = FarWorld.current();
      return world == null || world.surface() == null ? -1 : world.surface().there();
   }

   /** See {@link com.afaics.api.FarProgress}. */
   public static List<FarProgress.Part> parts() {
      FarWorld world = failed || TEST_LAND ? null : FarWorld.current();
      return world == null ? List.of() : world.parts();
   }

   public static boolean waiting() {
      FarWorld world = failed || TEST_LAND ? null : FarWorld.current();
      return world != null && world.waiting();
   }

   /** Whether the shader pack in use has no place for far land. */
   static boolean unsupported() {
      return packed() && IrisLink.pass() == null;
   }

   /** Whether it could not be drawn and is off until the game is started again. */
   public static boolean failed() {
      return failed;
   }

   /** Pieces of work left for the blocks near by; -1: not known. */
   public static int nearMissing() {
      FarWorld world = FarWorld.current();
      return world == null ? -1 : world.near.missing();
   }

   /** When the blocks shown at this place came, in System.nanoTime(); 0: there are none. */
   public static long since(int blockX, int blockZ) {
      FarWorld world = FarWorld.current();
      return world == null || world.nearGpu == null ? 0 : world.nearGpu.since(blockX, blockZ);
   }

   /** Development only: writes down how every block met looks. */
   public static void list(java.nio.file.Path file) {
      FarWorld world = FarWorld.current();
      if (world != null) {
         try {
            java.nio.file.Files.createDirectories(file.getParent());
            java.nio.file.Files.write(file, world.looks.list());
         } catch (java.io.IOException failure) {
            Afaics.LOG.error("The blocks' looks could not be written", failure);
         }
      }
   }

   /** For the log: what the near land's threads did. */
   public static String nearReport() {
      FarWorld world = FarWorld.current();
      return world == null ? "" : world.near.report() + (world.halves == null ? "" : "; " + world.halves.report());
   }

   /** For the log: triangles in the last picture, tiles still missing. */
   public static String report() {
      FarWorld world = FarWorld.current();
      return surfaceGpu == null ? "no surface" : (world == null || world.nearGpu == null ? "" : world.nearGpu.report() + "; " + (world.meadow == null ? "" : world.meadow.report() + "; ")) + String.format(java.util.Locale.ROOT, "%,d triangles, %d tiles missing, %d MB of graphics memory", surfaceGpu.triangles(),
         missing(), surfaceGpu.megabytes());
   }

   /**
    * After the game's translucent terrain: what it still draws (clouds, rain) must not show through far land, whose depth it
    * does not know. Packs do that themselves.
    */
   public static void after() {
      if (drawn) {
         drawn = false;
         HIDDEN.put(depth.id);
      }
   }

   /** view: the camera's rotation; projection: the game's. */
   public static void draw(boolean wet, Matrix4fc view, Matrix4fc projection, double x, double y, double z) {
      Minecraft game = Minecraft.getInstance();
      if (failed || !Afaics.active() || game.level == null || game.level.dimensionType().hasCeiling() || Afaics.iris() && IrisLink.shadows()) {
         return;
      }

      Pass pass = pass();
      if (pass == null) {
         return;
      }

      try {
         draw(pass, wet, view, projection, x, y, z);
      } catch (RuntimeException failure) {
         failed = true;
         Afaics.LOG.error("The far land could not be drawn; off for this session", failure);
         Afaics.say("afaics.say.failed");
      }
   }

   private static void draw(Pass pass, boolean wet, Matrix4fc view, Matrix4fc game, double x, double y, double z) {
      Mc.Bound before = Mc.bound();
      FarWorld world = null;
      Surface surface = null;
      if (TEST_LAND) {
         testLand();
      } else {
         world = FarWorld.current();
         if (world == null && wet) {
            return;
         }

         // Without land the depth is still cleared: packs read it.
         Surface there = world == null ? null : world.surface();
         if (surfaceGpu != null && there != null && (surfaceGpu.levels != there.levels || surfaceGpu.side != there.quality.points())) {
            surfaceGpu.free();
            surfaceGpu = null;
         }

         if (world != null && surfaceGpu == null) {
            surfaceGpu = there == null ? new SurfaceGpu(com.afaics.Quality.LOW.points(), 1) : new SurfaceGpu(there.quality.points(), there.levels);
         }

         if (world != null && world.nearGpu == null) {
            world.nearGpu = new NearGpu(world);
         }

         if (world != null) {
            Shaders.quality = world.quality;
         }

         surface = there;
      }

      Matrix4f projection = pass == OWN ? FarView.projection(game) : IrisLink.projection();
      Shaders.frame(projection);
      if (surface != null && !wet) {
         surface.update(x, z, -view.m02(), -view.m22());
         surfaceGpu.send(surface);
         surfaceGpu.look(surface, view, projection, x, y, z);
      }

      if (world != null && !wet) {
         world.near.camera(x, z);
         if (world.halves != null) {
            world.halves.camera(x, z);
         }

         world.nearGpu.send(surface, x, y, z);
         world.nearGpu.look(view, projection, x, y, z);
      }

      // With the game's fog at the end of its chunks, land behind would only show how white that is.
      if (world != null && pass == OWN && !FarWorld.present()) {
         Mc.restore(before);
         return;
      }

      size();
      RenderTarget target = Minecraft.getInstance().getMainRenderTarget();
      if (wet) {
         GL43C.glCopyImageSubData(depth.id, GL11C.GL_TEXTURE_2D, 0, 0, 0, 0, solidDepth.id, GL11C.GL_TEXTURE_2D, 0, 0, 0, 0, target.width, target.height, 1);
      }

      Mc.state(wet, target.width, target.height);

      try {
         // The land's places are seen from the camera already (exact far from the world's middle), but for the height.
         if (pass.begin(wet, depth.id, view, projection, world == null ? (float)-x : 0, (float)-y, world == null ? (float)-z : 0)) {
            if (!wet) {
               Mc.clearDepth();
            }

            if (TEST_LAND) {
               (wet ? water : land).draw();
            } else if (world != null) {
               surfaceGpu.bind();
               world.nearGpu.bindMap();
               world.nearGpu.draw(wet, x, z);
               if (surface != null) {
                  surfaceGpu.draw(wet, world.nearGpu);
               }
            }
         }
      } finally {
         pass.end();
         Mc.restore(before);
      }

      drawn = wet && pass == OWN;
      Meadow meadow = wet || !grass || world == null ? null : world.meadow();
      if (meadow != null) {
         meadow.draw(world.nearGpu, view, game, x, y, z, depth.id);
      }
   }

   private static void testLand() {
      if (land == null) {
         long start = System.nanoTime();
         TestLand made = new TestLand();
         land = new GpuMesh(made.land);
         water = new GpuMesh(made.water);
         Afaics.LOG.info("Test land: {} triangles, {} of water, {} ms", made.land.indexCount() / 3, made.water.indexCount() / 3, (System.nanoTime() - start) / 1_000_000);
      }
   }
}
