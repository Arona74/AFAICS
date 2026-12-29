package com.afaics.platform;

import com.afaics.mixin.SpriteContentsAccessor;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;

/** What Minecraft's versions name or do differently: 1.21.1. */
public final class Mc {
   /** One face of a block's model: its texture, and the colour the biome gives it (-1: none). */
   public record Face(Direction direction, NativeImage image, int width, int height, int tint, float area) {
   }

   /** What was bound before we drew. */
   public record Bound(int program, int framebuffer, int array) {
   }

   /** One face of a plant: its four corners in the block, their places in the atlas, which of the biome's colours it takes (-1: none), how much of the light the game gives it, and whether it is darker in corners. */
   public record Leaf(float[] at, float[] uv, int tint, float shade, boolean corners) {
   }

   public static ResourceLocation id(String mod, String name) {
      return ResourceLocation.fromNamespaceAndPath(mod, name);
   }

   private static float shade(boolean any, Direction to) {
      return !any || to == Direction.UP ? 1 : to == Direction.DOWN ? 0.5F : to.getAxis() == Direction.Axis.Z ? 0.8F : 0.6F;
   }

   private Mc() {
   }

   /** The faces the game would draw for this block here. */
   public static List<Leaf> leaves(BlockState state, BlockPos pos) {
      var model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
      RandomSource random = RandomSource.create();
      long seed = state.getSeed(pos);
      List<Leaf> leaves = new ArrayList<>();
      for (int d = -1; d < 6; d++) {
         random.setSeed(seed);
         for (BakedQuad quad : model.getQuads(state, d < 0 ? null : Direction.from3DDataValue(d), random)) {
            int[] corners = quad.getVertices();
            int size = corners.length / 4;
            float[] at = new float[12];
            float[] uv = new float[8];
            for (int c = 0; c < 4; c++) {
               for (int n = 0; n < 3; n++) {
                  at[c * 3 + n] = Float.intBitsToFloat(corners[c * size + n]);
               }

               uv[c * 2] = Float.intBitsToFloat(corners[c * size + 4]);
               uv[c * 2 + 1] = Float.intBitsToFloat(corners[c * size + 5]);
            }

            leaves.add(new Leaf(at, uv, quad.getTintIndex(), shade(quad.isShade(), quad.getDirection()), model.useAmbientOcclusion()));
         }
      }

      return leaves;
   }

   /** 0xRRGGBB. */
   public static int tint(BlockState state, Biome biome, BlockPos pos, int index) {
      return Minecraft.getInstance().getBlockColors().getColor(state, new Place(biome), pos, index);
   }

   /** As the game draws it there. */
   public static int tint(BlockState state, net.minecraft.client.multiplayer.ClientLevel level, BlockPos pos, int index) {
      return Minecraft.getInstance().getBlockColors().getColor(state, level, pos, index);
   }

   public static net.minecraft.world.phys.Vec3 offset(BlockState state, BlockPos pos) {
      return state.getOffset(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, pos);
   }

   /** Runs it with the game's program and state for leaves and grass (or the pack's), seen by this view. */
   public static void cutout(org.joml.Matrix4fc view, org.joml.Matrix4fc projection, Runnable draw) {
      Runnable work = () -> {
         var type = net.minecraft.client.renderer.RenderType.cutout();
         type.setupRenderState();
         var shader = RenderSystem.getShader();
         shader.setDefaultUniforms(com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS, new org.joml.Matrix4f(view), new org.joml.Matrix4f(projection), Minecraft.getInstance().getWindow());
         if (shader.CHUNK_OFFSET != null) {
            shader.CHUNK_OFFSET.set(0.0F, 0.0F, 0.0F);
         }

         shader.apply();
         try {
            draw.run();
         } finally {
            shader.clear();
            type.clearRenderState();
         }
      };
      if (com.afaics.Afaics.iris()) {
         com.afaics.iris.IrisLink.cutout(work);
      } else {
         work.run();
      }
   }

   public static ResourceKey<Biome> biome(String name) {
      return ResourceKey.create(Registries.BIOME, ResourceLocation.parse(name));
   }

   /** In the player's chat. */
   public static void say(net.minecraft.network.chat.Component line) {
      Minecraft.getInstance().gui.getChat().addMessage(line);
   }

   /** Empty: it is no text. */
   public static String text(net.minecraft.nbt.Tag tag) {
      return tag instanceof net.minecraft.nbt.StringTag ? tag.getAsString() : "";
   }

   /** 0: it is no number. */
   public static int number(net.minecraft.nbt.Tag tag) {
      return tag instanceof net.minecraft.nbt.NumericTag number ? number.getAsInt() : 0;
   }

   /** "minecraft:plains". */
   public static String name(ResourceKey<?> key) {
      return key.location().toString();
   }

   /** The game's picture. */
   public static int colour() {
      return Minecraft.getInstance().getMainRenderTarget().getColorTextureId();
   }

   public static int depth() {
      return Minecraft.getInstance().getMainRenderTarget().getDepthTextureId();
   }

   /** Whether the game shows this section of a chunk. */
   public static boolean shown(BlockPos pos) {
      return Minecraft.getInstance().levelRenderer.isSectionCompiled(pos);
   }

   /** Soon, on the render thread. */
   public static void later(Runnable work) {
      RenderSystem.recordRenderCall(work::run);
   }

   /** The sky's light by the time of day, 0.2 to 1. */
   public static float daylight() {
      Minecraft game = Minecraft.getInstance();
      return game.level == null ? 1 : game.level.getSkyDarken(1.0F);
   }

   public static float[] fogColour() {
      return RenderSystem.getShaderFogColor();
   }

   /** The far limit of the game's own view. */
   public static float depthFar() {
      return Minecraft.getInstance().gameRenderer.getDepthFar();
   }

   /** The texture of the light's colours, ready to be read. */
   public static int lightmap() {
      Minecraft.getInstance().gameRenderer.lightTexture().turnOnLightLayer();
      return RenderSystem.getShaderTexture(2);
   }

   public static Bound bound() {
      return new Bound(GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM), GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING), GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING));
   }

   /** The state the far land is drawn with. */
   public static void state(boolean blend, int width, int height) {
      RenderSystem.enableDepthTest();
      RenderSystem.depthFunc(GL11C.GL_LEQUAL);
      RenderSystem.depthMask(true);
      RenderSystem.colorMask(true, true, true, true);
      RenderSystem.disableCull();
      if (blend) {
         RenderSystem.enableBlend();
         RenderSystem.defaultBlendFunc();
      } else {
         RenderSystem.disableBlend();
      }
   }

   public static void clearDepth() {
      RenderSystem.clearDepth(1.0);
      RenderSystem.clear(GL11C.GL_DEPTH_BUFFER_BIT, false);
   }

   public static void restore(Bound before) {
      GL20C.glUseProgram(before.program);
      GL30C.glBindVertexArray(before.array);
      GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, before.framebuffer);
      RenderSystem.enableCull();
      RenderSystem.disableBlend();
      GlStateManager._activeTexture(GL20C.GL_TEXTURE0);
   }

   public static int newTexture() {
      return GlStateManager._genTexture();
   }

   /** Red in the lowest eight bits. */
   public static int pixel(NativeImage image, int x, int y) {
      return image.getPixelRGBA(x, y);
   }

   public static void pixel(NativeImage image, int x, int y, int colour) {
      image.setPixelRGBA(x, y, colour);
   }

   /** The faces of a block that lie on this side of it, or (null) on none. */
   public static List<Face> faces(BlockState state, Biome biome, Direction side) {
      Minecraft game = Minecraft.getInstance();
      List<Face> faces = new ArrayList<>();
      for (BakedQuad quad : game.getBlockRenderer().getBlockModel(state).getQuads(state, side, RandomSource.create(42L))) {
         faces.add(face(quad.getDirection(), quad.getSprite(), quad.isTinted() ? game.getBlockColors().getColor(state, new Place(biome), BlockPos.ZERO, quad.getTintIndex()) : -1, area(quad)));
      }

      return faces;
   }

   public static int water(Biome biome) {
      return biome.getWaterColor();
   }

   public static Face particle(BlockState state, int tint) {
      return face(Direction.UP, Minecraft.getInstance().getBlockRenderer().getBlockModel(state).getParticleIcon(), tint, 1);
   }

   /** In blocks: half of its two diagonals' cross product. */
   private static float area(BakedQuad quad) {
      int[] corners = quad.getVertices();
      int size = corners.length / 4;
      float[] d = new float[6];
      for (int c = 0; c < 6; c++) {
         int from = c < 3 ? 0 : 1;
         d[c] = Float.intBitsToFloat(corners[(from + 2) * size + c % 3]) - Float.intBitsToFloat(corners[from * size + c % 3]);
      }

      return new org.joml.Vector3f(d[0], d[1], d[2]).cross(d[3], d[4], d[5]).length() / 2;
   }

   private static Face face(Direction direction, TextureAtlasSprite sprite, int tint, float area) {
      return new Face(direction, ((SpriteContentsAccessor)(Object)sprite.contents()).afaics$image(), sprite.contents().width(), sprite.contents().height(), tint, area);
   }

   /** Whether the biome colours any of its faces. */
   public static boolean tinted(BlockState state) {
      var model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
      for (int d = -1; d < 6; d++) {
         for (BakedQuad quad : model.getQuads(state, d < 0 ? null : Direction.from3DDataValue(d), RandomSource.create(42L))) {
            if (quad.isTinted()) {
               return true;
            }
         }
      }

      return false;
   }

   /** A place all of one biome, for the blocks that take their colour from it. */
   private record Place(Biome biome) implements BlockAndTintGetter {
      @Override
      public int getBlockTint(BlockPos pos, ColorResolver resolver) {
         return resolver.getColor(this.biome, pos.getX(), pos.getZ());
      }

      @Override
      public float getShade(Direction direction, boolean shaded) {
         return 1;
      }

      @Override
      public LevelLightEngine getLightEngine() {
         throw new UnsupportedOperationException();
      }

      @Override
      public int getBrightness(LightLayer layer, BlockPos pos) {
         return 15;
      }

      @Override
      public BlockEntity getBlockEntity(BlockPos pos) {
         return null;
      }

      @Override
      public BlockState getBlockState(BlockPos pos) {
         return Blocks.AIR.defaultBlockState();
      }

      @Override
      public FluidState getFluidState(BlockPos pos) {
         return Blocks.AIR.defaultBlockState().getFluidState();
      }

      @Override
      public int getHeight() {
         return 4096;
      }

      @Override
      public int getMinBuildHeight() {
         return -2048;
      }
   }
}
