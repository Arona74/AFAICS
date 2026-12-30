package com.afaics.render;

import com.afaics.Afaics;
import com.afaics.Settings;
import com.afaics.platform.Mc;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ChunkTrackingView;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/** How far the far land goes and the projection it is drawn with. */
public final class FarView {
   private static final float FAR = 80_000.0F;
   private static final double EARTH = 6_371_000;
   /** Our own haze (packs have theirs); off to measure the land itself. */
   public static boolean haze = true;

   private FarView() {
   }

   /** The distance told to packs, in blocks: their haze is set by it. */
   public static int distance() {
      return Math.min(30_000, reach());
   }

   /** Where the last land is. */
   static int reach() {
      return Settings.reach();
   }

   /** The nearest far land drawn: well inside the game's own chunks, and as far out as that allows (depth precision). */
   public static float near() {
      return Math.max(8.0F, Minecraft.getInstance().options.getEffectiveRenderDistance() * 16 * 0.2F);
   }

   /** How far the game draws its own chunks, in blocks. */
   static float game() {
      return Minecraft.getInstance().options.getEffectiveRenderDistance() * 16;
   }

   /**
    * How far the game's chunks are whole with a pack, in blocks, across as well as up: packs thin them out towards the edge
    * of the view, for the far land behind to show. (Packs also hide the far land where they do not want it yet.)
    */
   private static float whole() {
      return game() * 0.62F;
   }

   /**
    * Whether the game draws this chunk, by its own rule or Sodium's, if it has it; with a pack: whether it is whole. Exactly
    * these: where both draw water one looks through two layers, where neither does into a hole.
    */
   static boolean drawn(int chunkX, int chunkZ, double cameraX, double cameraZ) {
      if (!FarRender.packed() && !Afaics.sodium()) {
         return ChunkTrackingView.isInViewDistance((int)Math.floor(cameraX / 16), (int)Math.floor(cameraZ / 16), Minecraft.getInstance().options.getEffectiveRenderDistance(), chunkX, chunkZ);
      }

      // A pack's whole chunk has to be inside, not only its nearest corner. Sodium takes chunks as a block larger all around.
      double more = FarRender.packed() ? 16 : -1;
      double most = FarRender.packed() ? whole() : game();
      double x = Math.max(Math.max(chunkX * 16.0 + more - cameraX, cameraX - (chunkX + 1) * 16.0 + more), 0);
      double z = Math.max(Math.max(chunkZ * 16.0 + more - cameraZ, cameraZ - (chunkZ + 1) * 16.0 + more), 0);
      return x * x + z * z < most * most;
   }

   /** The lowest section it draws of its chunks, or the highest. */
   static int section(boolean highest, double cameraY) {
      if (FarRender.packed()) {
         return highest ? (int)Math.floor((cameraY + whole()) / 16) - 1 : (int)Math.ceil((cameraY - whole()) / 16);
      }

      if (!Afaics.sodium()) {
         int reach = Minecraft.getInstance().options.getEffectiveRenderDistance();
         return (int)Math.floor(cameraY / 16) + (highest ? reach : -reach);
      }

      return highest ? (int)Math.ceil((cameraY + game() + 1) / 16) - 1 : (int)Math.floor((cameraY - game() - 1) / 16);
   }

   /** Blocks around the camera where the game's own chunks are. */
   static float hole() {
      return Math.max(0, game() - 24);
   }

   // ---- the curve ----

   /** Blocks to where the land begins to bend: past the game's chunks and the real plants, which stay flat. */
   static float flat() {
      return game() + Settings.meadow();
   }

   /** How far it has gone down where the square of the distance is one more than {@link #flat}'s. */
   static double bend() {
      return Settings.curve / 100.0 / (2 * EARTH);
   }

   /** How far the land has gone down this many blocks away. */
   static double drop(double blocks) {
      double flat = flat();
      return Math.max(0, blocks * blocks - flat * flat) * bend();
   }

   /** The same for the nearest point of a box seen from the camera. */
   static double least(double x0, double z0, double x1, double z1) {
      return Settings.curve == 0 ? 0 : drop(Math.hypot(Math.max(Math.max(x0, -x1), 0), Math.max(Math.max(z0, -z1), 0)));
   }

   /** And for its farthest. */
   static double most(double x0, double z0, double x1, double z1) {
      return Settings.curve == 0 ? 0 : drop(Math.hypot(Math.max(Math.abs(x0), Math.abs(x1)), Math.max(Math.abs(z0), Math.abs(z1))));
   }

   public static float far() {
      return FAR;
   }

   /** The game's projection with our near and far limits: the same view, and view bobbing where it is in it. */
   static Matrix4f projection(Matrix4fc game) {
      float n = 0.05F;
      float f = Mc.depthFar();
      float a = -(f + n) / (f - n);
      float b = -2 * f * n / (f - n);
      float n2 = near();
      float a2 = -(FAR + n2) / (FAR - n2);
      float b2 = -2 * FAR * n2 / (FAR - n2);
      // z' = a2 * ze + b2, with ze = -w and 1 = (z + a * w) / b read back from the game's z and w.
      Matrix4f change = new Matrix4f().m22(b2 / b).m32(b2 / b * a - a2);
      return change.mul(game);
   }
}
