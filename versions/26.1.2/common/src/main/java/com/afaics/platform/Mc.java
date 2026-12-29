package com.afaics.platform;

import com.afaics.mixin.SpriteContentsAccessor;
import com.mojang.blaze3d.opengl.GlSampler;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.MemoryStack;

/** What Minecraft's versions name or do differently: 26.1.2. */
public final class Mc {
   /** One face of a block's model: its texture, and the colour the biome gives it (-1: none). */
   public record Face(Direction direction, NativeImage image, int width, int height, int tint, float area) {
   }

   /**
    * What was bound and set before we drew. The game remembers the program and the pipeline of its last draw and sets
    * neither again when the next one has the same: everything we change has to be put back.
    */
   public record Bound(int program, int read, int draw, int array, boolean depthTest, int depthFunc, boolean depthMask, boolean blend, int[] blends, boolean cull,
      boolean scissor, int colours, int[] viewport) {
   }

   /** One face of a plant: its four corners in the block, their places in the atlas, which of the biome's colours it takes (-1: none), how much of the light the game gives it, and whether it is darker in corners. */
   public record Leaf(float[] at, float[] uv, int tint, float shade, boolean corners) {
   }

   public static Identifier id(String mod, String name) {
      return Identifier.fromNamespaceAndPath(mod, name);
   }

   private static float shade(boolean any, Direction to) {
      return !any || to == Direction.UP ? 1 : to == Direction.DOWN ? 0.5F : to.getAxis() == Direction.Axis.Z ? 0.8F : 0.6F;
   }

   /** Four corners in one place: draws nothing, but the game sets everything up for it. */
   private static com.mojang.blaze3d.buffers.GpuBuffer nothing;

   private Mc() {
   }

   /** The faces the game would draw for this block here. */
   public static List<Leaf> leaves(BlockState state, BlockPos pos) {
      List<BlockStateModelPart> parts = new ArrayList<>();
      model(state).collectParts(RandomSource.create(state.getSeed(pos)), parts);
      List<Leaf> leaves = new ArrayList<>();
      for (BlockStateModelPart part : parts) {
         for (int d = -1; d < 6; d++) {
            for (BakedQuad quad : part.getQuads(d < 0 ? null : Direction.from3DDataValue(d))) {
               float[] at = new float[12];
               float[] uv = new float[8];
               for (int c = 0; c < 4; c++) {
                  at[c * 3] = quad.position(c).x();
                  at[c * 3 + 1] = quad.position(c).y();
                  at[c * 3 + 2] = quad.position(c).z();
                  uv[c * 2] = net.minecraft.client.model.geom.builders.UVPair.unpackU(quad.packedUV(c));
                  uv[c * 2 + 1] = net.minecraft.client.model.geom.builders.UVPair.unpackV(quad.packedUV(c));
               }

               leaves.add(new Leaf(at, uv, quad.materialInfo().isTinted() ? quad.materialInfo().tintIndex() : -1, shade(quad.materialInfo().shade(), quad.direction()), part.useAmbientOcclusion()));
            }
         }
      }

      return leaves;
   }

   /** 0xRRGGBB. */
   public static int tint(BlockState state, Biome biome, BlockPos pos, int index) {
      var source = Minecraft.getInstance().getBlockColors().getTintSource(state, index);
      return source == null ? 0xFFFFFF : source.colorInWorld(state, new Place(biome), pos);
   }

   /** As the game draws it there. */
   public static int tint(BlockState state, net.minecraft.client.multiplayer.ClientLevel level, BlockPos pos, int index) {
      var source = Minecraft.getInstance().getBlockColors().getTintSource(state, index);
      return source == null ? 0xFFFFFF : source.colorInWorld(state, level, pos);
   }

   public static net.minecraft.world.phys.Vec3 offset(BlockState state, BlockPos pos) {
      return state.getOffset(pos);
   }

   /** Runs it with the game's program and state for leaves and grass (or the pack's), seen by this view. */
   public static void cutout(org.joml.Matrix4fc view, org.joml.Matrix4fc projection, Runnable draw) {
      Minecraft game = Minecraft.getInstance();
      if (nothing == null) {
         nothing = RenderSystem.getDevice().createBuffer(() -> "afaics nothing", com.mojang.blaze3d.buffers.GpuBuffer.USAGE_VERTEX, 256L);
      }

      var indices = RenderSystem.getSequentialBuffer(com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS);
      var stack = RenderSystem.getModelViewStack();
      stack.pushMatrix().set(view);
      var transforms = RenderSystem.getDynamicUniforms().writeTransform(view, new org.joml.Vector4f(1), new org.joml.Vector3f(), new org.joml.Matrix4f());
      Runnable work = () -> {
         var target = game.getMainRenderTarget();
         try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "far grass", target.getColorTextureView(), java.util.OptionalInt.empty(), target.getDepthTextureView(),
            java.util.OptionalDouble.empty())) {
            RenderSystem.bindDefaultUniforms(pass);
            pass.setPipeline(net.minecraft.client.renderer.RenderPipelines.CUTOUT_BLOCK);
            pass.setUniform("DynamicTransforms", transforms);
            pass.bindTexture("Sampler0", game.getTextureManager().getTexture(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS).getTextureView(),
               RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true));
            pass.bindTexture("Sampler2", game.gameRenderer.lightmap(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            pass.setVertexBuffer(0, nothing);
            pass.setIndexBuffer(indices.getBuffer(6), indices.type());
            pass.drawIndexed(0, 0, 6, 1);
            draw.run();
         }
      };
      try {
         if (com.afaics.Afaics.iris()) {
            com.afaics.iris.IrisLink.cutout(work);
         } else {
            work.run();
         }
      } finally {
         stack.popMatrix();
      }
   }

   public static ResourceKey<Biome> biome(String name) {
      return ResourceKey.create(Registries.BIOME, Identifier.parse(name));
   }

   /** In the player's chat. */
   public static void say(net.minecraft.network.chat.Component line) {
      Minecraft.getInstance().gui.getChat().addClientSystemMessage(line);
   }

   /** Empty: it is no text. */
   public static String text(net.minecraft.nbt.Tag tag) {
      return tag instanceof net.minecraft.nbt.StringTag ? tag.asString().orElse("") : "";
   }

   /** 0: it is no number. */
   public static int number(net.minecraft.nbt.Tag tag) {
      return tag instanceof net.minecraft.nbt.NumericTag number ? number.intValue() : 0;
   }

   /** "minecraft:plains". */
   public static String name(ResourceKey<?> key) {
      return key.identifier().toString();
   }

   /** The game's picture. */
   public static int colour() {
      return ((GlTexture)Minecraft.getInstance().getMainRenderTarget().getColorTexture()).glId();
   }

   public static int depth() {
      return ((GlTexture)Minecraft.getInstance().getMainRenderTarget().getDepthTexture()).glId();
   }

   /** Whether the game shows this section of a chunk. */
   public static boolean shown(BlockPos pos) {
      return Minecraft.getInstance().levelRenderer.isSectionCompiledAndVisible(pos);
   }

   /** Soon, on the render thread; here that is the only thread that asks. */
   public static void later(Runnable work) {
      RenderSystem.assertOnRenderThread();
      work.run();
   }

   /** The sky's light by the time of day, 0.2 to 1. */
   public static float daylight() {
      return Math.clamp(Minecraft.getInstance().gameRenderer.getMainCamera().attributeProbe().getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, 1.0F), 0.2F, 1.0F);
   }

   public static float[] fogColour() {
      var colour = Minecraft.getInstance().gameRenderer.getGameRenderState().levelRenderState.cameraRenderState.fogData.color;
      return new float[]{colour.x, colour.y, colour.z};
   }

   /** The far limit of the game's own view. */
   public static float depthFar() {
      return Minecraft.getInstance().gameRenderer.getGameRenderState().levelRenderState.cameraRenderState.depthFar;
   }

   /** The texture of the light's colours, ready to be read. */
   public static int lightmap() {
      GL33C.glBindSampler(2, ((GlSampler)RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)).getId());
      return ((GlTexture)Minecraft.getInstance().gameRenderer.lightmap().texture()).glId();
   }

   public static Bound bound() {
      try (MemoryStack stack = MemoryStack.stackPush()) {
         var mask = stack.malloc(4);
         GL11C.glGetBooleanv(GL11C.GL_COLOR_WRITEMASK, mask);
         int colours = 0;
         for (int i = 0; i < 4; i++) {
            colours |= mask.get(i) != 0 ? 1 << i : 0;
         }

         int[] viewport = new int[4];
         GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, viewport);
         return new Bound(GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM), GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING), GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING),
            GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING), GL11C.glIsEnabled(GL11C.GL_DEPTH_TEST), GL11C.glGetInteger(GL11C.GL_DEPTH_FUNC),
            GL11C.glGetBoolean(GL11C.GL_DEPTH_WRITEMASK), GL11C.glIsEnabled(GL11C.GL_BLEND),
            new int[]{GL11C.glGetInteger(GL14C.GL_BLEND_SRC_RGB), GL11C.glGetInteger(GL14C.GL_BLEND_DST_RGB), GL11C.glGetInteger(GL14C.GL_BLEND_SRC_ALPHA), GL11C.glGetInteger(GL14C.GL_BLEND_DST_ALPHA)},
            GL11C.glIsEnabled(GL11C.GL_CULL_FACE), GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST), colours, viewport);
      }
   }

   /** The state the far land is drawn with. */
   public static void state(boolean blend, int width, int height) {
      GlStateManager._enableDepthTest();
      GlStateManager._depthFunc(GL11C.GL_LEQUAL);
      GlStateManager._depthMask(true);
      GlStateManager._colorMask(15);
      GlStateManager._disableCull();
      GlStateManager._disableScissorTest();
      GlStateManager._viewport(0, 0, width, height);
      if (blend) {
         GlStateManager._enableBlend();
         GlStateManager._blendFuncSeparate(GL11C.GL_SRC_ALPHA, GL11C.GL_ONE_MINUS_SRC_ALPHA, GL11C.GL_ONE, GL11C.GL_ZERO);
      } else {
         GlStateManager._disableBlend();
      }
   }

   public static void clearDepth() {
      GL11C.glClearDepth(1.0);
      GL11C.glClear(GL11C.GL_DEPTH_BUFFER_BIT);
   }

   public static void restore(Bound before) {
      GlStateManager._glUseProgram(before.program);
      GlStateManager._glBindVertexArray(before.array);
      // Bound for certain, and the same as the game remembers.
      GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, before.read);
      GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, before.draw);
      GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, before.read);
      GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, before.draw);
      GlStateManager._viewport(before.viewport[0], before.viewport[1], before.viewport[2], before.viewport[3]);
      GlStateManager._depthFunc(before.depthFunc);
      GlStateManager._depthMask(before.depthMask);
      GlStateManager._colorMask(before.colours);
      GlStateManager._blendFuncSeparate(before.blends[0], before.blends[1], before.blends[2], before.blends[3]);
      if (before.depthTest) {
         GlStateManager._enableDepthTest();
      } else {
         GlStateManager._disableDepthTest();
      }

      if (before.blend) {
         GlStateManager._enableBlend();
      } else {
         GlStateManager._disableBlend();
      }

      if (before.cull) {
         GlStateManager._enableCull();
      } else {
         GlStateManager._disableCull();
      }

      if (before.scissor) {
         GlStateManager._enableScissorTest();
      } else {
         GlStateManager._disableScissorTest();
      }

      GlStateManager._activeTexture(GL20C.GL_TEXTURE0);
   }

   public static int newTexture() {
      return GlStateManager._genTexture();
   }

   /** Red in the lowest eight bits. */
   public static int pixel(NativeImage image, int x, int y) {
      int argb = image.getPixel(x, y);
      return argb & 0xFF00FF00 | argb >> 16 & 255 | (argb & 255) << 16;
   }

   public static void pixel(NativeImage image, int x, int y, int colour) {
      image.setPixelABGR(x, y, colour);
   }

   private static List<BlockStateModelPart> parts(BlockState state) {
      List<BlockStateModelPart> parts = new ArrayList<>();
      model(state).collectParts(RandomSource.create(42L), parts);
      return parts;
   }

   private static BlockStateModel model(BlockState state) {
      return Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(state);
   }

   /** The faces of a block that lie on this side of it, or (null) on none. */
   public static List<Face> faces(BlockState state, Biome biome, Direction side) {
      List<Face> faces = new ArrayList<>();
      for (BlockStateModelPart part : parts(state)) {
         for (BakedQuad quad : part.getQuads(side)) {
            BakedQuad.MaterialInfo material = quad.materialInfo();
            var source = material.isTinted() ? Minecraft.getInstance().getBlockColors().getTintSource(state, material.tintIndex()) : null;
            faces.add(face(quad.direction(), material.sprite(), source == null ? -1 : source.colorInWorld(state, new Place(biome), BlockPos.ZERO), area(quad)));
         }
      }

      return faces;
   }

   /** Water's colour at the sea's height: packs may give it their own by biome and height. */
   public static int water(Biome biome) {
      BlockState water = Blocks.WATER.defaultBlockState();
      Minecraft game = Minecraft.getInstance();
      var source = game.getModelManager().getFluidStateModelSet().get(water.getFluidState()).tintSource();
      return source == null ? -1 : source.colorInWorld(water, new Place(biome), new BlockPos(0, game.level == null ? 62 : game.level.getSeaLevel() - 1, 0));
   }

   public static Face particle(BlockState state, int tint) {
      return face(Direction.UP, model(state).particleMaterial().sprite(), tint, 1);
   }

   /** In blocks: half of its two diagonals' cross product. */
   private static float area(BakedQuad quad) {
      return new org.joml.Vector3f(quad.position(2)).sub(quad.position(0)).cross(new org.joml.Vector3f(quad.position(3)).sub(quad.position(1))).length() / 2;
   }

   private static Face face(Direction direction, TextureAtlasSprite sprite, int tint, float area) {
      return new Face(direction, ((SpriteContentsAccessor)(Object)sprite.contents()).afaics$image(), sprite.contents().width(), sprite.contents().height(), tint, area);
   }

   /** Whether the biome colours any of its faces. */
   public static boolean tinted(BlockState state) {
      for (BlockStateModelPart part : parts(state)) {
         for (int d = -1; d < 6; d++) {
            for (BakedQuad quad : part.getQuads(d < 0 ? null : Direction.from3DDataValue(d))) {
               if (quad.materialInfo().isTinted()) {
                  return true;
               }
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
      public CardinalLighting cardinalLighting() {
         return CardinalLighting.DEFAULT;
      }

      @Override
      public LevelLightEngine getLightEngine() {
         return LevelLightEngine.EMPTY;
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
      public int getMinY() {
         return -2048;
      }
   }
}
