package com.afaics.render;

import com.afaics.Afaics;
import com.afaics.iris.IrisLink;
import com.afaics.land.TestLand;
import com.afaics.surface.Surface;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL43C;

/**
 * The far land in the game's frame: the solid land before the game's first terrain, the water before its translucent
 * terrain. It has its own depth, so everything the game draws goes over it.
 */
public final class FarRender {
   private static final boolean TEST_LAND = "land".equals(System.getProperty("afaics.world"));
   private static final OwnPass OWN = new OwnPass();
   private static DepthTexture depth;
   private static DepthTexture solidDepth;
   private static GpuMesh land;
   private static GpuMesh water;
   private static SurfaceGpu surfaceGpu;
   private static boolean failed;

   private FarRender() {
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

   /** Tiles of the surface that will still get better; -1: not known. */
   public static int rough() {
      FarWorld world = FarWorld.current();
      return world == null || world.surface() == null ? -1 : world.surface().rough();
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

   /** For the log: what the near land's threads did. */
   public static String nearReport() {
      FarWorld world = FarWorld.current();
      return world == null ? "" : world.near.report();
   }

   /** For the log: triangles in the last picture, tiles still missing. */
   public static String report() {
      FarWorld world = FarWorld.current();
      return surfaceGpu == null ? "no surface" : (world == null || world.nearGpu == null ? "" : world.nearGpu.report() + "; ") + String.format(java.util.Locale.ROOT, "%,d triangles, %d tiles missing, %d MB of graphics memory", surfaceGpu.triangles(),
         missing(), SurfaceGpu.megabytes());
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
      }
   }

   private static void draw(Pass pass, boolean wet, Matrix4fc view, Matrix4fc game, double x, double y, double z) {
      RenderSystem.assertOnRenderThread();
      int program = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM);
      int framebuffer = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
      int array = GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING);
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
         if (world != null && surfaceGpu == null) {
            surfaceGpu = new SurfaceGpu();
         }

         if (world != null && world.nearGpu == null) {
            world.nearGpu = new NearGpu(world.near, world.looks);
         }

         surface = world == null ? null : world.surface();
      }

      Matrix4f projection = pass == OWN ? FarView.projection(game) : IrisLink.projection();
      if (surface != null && !wet) {
         surface.update(x, z, -view.m02(), -view.m22());
         surfaceGpu.send(surface);
         surfaceGpu.look(surface, view, projection, x, y, z);
      }

      if (world != null && !wet) {
         world.near.camera(x, z);
         world.nearGpu.send(surface, x, z);
         world.nearGpu.look(view, projection, x, y, z);
      }

      size();
      RenderTarget target = Minecraft.getInstance().getMainRenderTarget();
      if (wet) {
         GL43C.glCopyImageSubData(depth.id, GL11C.GL_TEXTURE_2D, 0, 0, 0, 0, solidDepth.id, GL11C.GL_TEXTURE_2D, 0, 0, 0, 0, target.width, target.height, 1);
      }

      RenderSystem.enableDepthTest();
      RenderSystem.depthFunc(GL11C.GL_LEQUAL);
      RenderSystem.depthMask(true);
      RenderSystem.colorMask(true, true, true, true);
      RenderSystem.disableCull();
      if (wet) {
         RenderSystem.enableBlend();
         RenderSystem.defaultBlendFunc();
      } else {
         RenderSystem.disableBlend();
      }

      try {
         // The land's places are seen from the camera already (exact far from the world's middle), but for the height.
         if (pass.begin(wet, depth.id, view, projection, world == null ? (float)-x : 0, (float)-y, world == null ? (float)-z : 0)) {
            if (!wet) {
               RenderSystem.clearDepth(1.0);
               RenderSystem.clear(GL11C.GL_DEPTH_BUFFER_BIT, false);
            }

            if (TEST_LAND) {
               (wet ? water : land).draw();
            } else if (world != null) {
               surfaceGpu.bind();
               world.nearGpu.bindMap();
               world.nearGpu.draw(wet, x, z);
               if (surface != null) {
                  surfaceGpu.draw(wet);
               }
            }
         }
      } finally {
         pass.end();
         GL20C.glUseProgram(program);
         GL30C.glBindVertexArray(array);
         GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
         RenderSystem.enableCull();
         RenderSystem.disableBlend();
         GlStateManager._activeTexture(GL20C.GL_TEXTURE0);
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
