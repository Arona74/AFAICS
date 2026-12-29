package com.afaics.render;

import com.afaics.api.GroundKind;
import com.afaics.api.SurfaceTile;
import com.afaics.mixin.SpriteContentsAccessor;
import com.afaics.surface.Light;
import com.afaics.surface.Tile;
import com.mojang.blaze3d.platform.NativeImage;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;

/** Kinds of ground as colours: the average of the player's own block textures, tinted by the biome. Averages are of light, not of stored numbers. */
final class Colours implements Tile.Painter {
   /** How much of the light between its leaves a wood swallows, seen from afar. */
   private static final float LEAVES = 0.75F;

   private record Look(BlockState state, Biome biome, boolean side) {
   }

   /** The light of a kind of ground, from above and from the side, and its commonest material; that of its trees, times how much they cover. */
   private record Paint(float[] top, float[] side, int material, float[] crown, float cover, boolean ground) {
   }

   private final Map<Look, float[]> looks = new ConcurrentHashMap<>();
   private final Map<List<GroundKind.Part>, Paint> paints = new ConcurrentHashMap<>();

   /** The textures changed. */
   void forget() {
      this.looks.clear();
      this.paints.clear();
   }

   @Override
   public void paint(Tile tile, List<List<GroundKind.Part>> parts, int[] colours, int[] leaves, int[] waters) {
      Paint[] paints = new Paint[parts.size()];
      for (int k = 0; k < paints.length; k++) {
         paints[k] = this.paints.computeIfAbsent(parts.get(k), this::paint);
      }

      int[] liquids = new int[paints.length];
      for (int point = 0; point < colours.length; point++) {
         float side = (tile.steep[point] & 255) / 255.0F;
         float r = 0;
         float g = 0;
         float b = 0;
         float total = 0;
         float most = 0;
         int material = 2;
         float leafR = 0;
         float leafG = 0;
         float leafB = 0;
         float cover = 0;
         for (int m = point * SurfaceTile.MIX; m < (point + 1) * SurfaceTile.MIX; m++) {
            float weight = tile.weights[m] & 255;
            if (weight == 0) {
               break;
            }

            Paint paint = paints[tile.mix[m] & 255];
            leafR += weight * paint.crown[0];
            leafG += weight * paint.crown[1];
            leafB += weight * paint.crown[2];
            cover += weight * paint.cover;
            if (!paint.ground) {
               continue;
            }

            r += weight * (paint.top[0] + (paint.side[0] - paint.top[0]) * side);
            g += weight * (paint.top[1] + (paint.side[1] - paint.top[1]) * side);
            b += weight * (paint.top[2] + (paint.side[2] - paint.top[2]) * side);
            total += weight;
            if (weight > most) {
               most = weight;
               material = paint.material;
            }
         }

         leaves[point] = cover == 0 ? 0 : 1 << 24 | Light.stored(leafR / cover, leafG / cover, leafB / cover);

         colours[point] = total == 0 ? material << 24 | 0x808080 : material << 24 | Light.stored(r / total, g / total, b / total);
         int liquid = tile.liquids[point] & 255;
         if (liquid != 255) {
            if (liquids[liquid] == 0) {
               liquids[liquid] = liquid(parts.get(liquid), paints[liquid]);
            }

            waters[point] = liquids[liquid];
         }
      }
   }

   private static int liquid(List<GroundKind.Part> parts, Paint paint) {
      boolean water = !parts.isEmpty() && parts.getFirst().top().getBlock() instanceof LiquidBlock;
      return (water ? 190 : 250) << 24 | Light.stored(paint.top[0], paint.top[1], paint.top[2]);
   }

   private Paint paint(List<GroundKind.Part> parts) {
      float[] top = new float[3];
      float[] side = new float[3];
      float[] crown = new float[3];
      float cover = 0;
      float total = 0;
      float most = 0;
      int material = 2;
      for (GroundKind.Part part : parts) {
         float[] above = this.look(part.top(), part.biome().value(), false);
         float[] beside = this.look(part.side(), part.biome().value(), true);
         if (part.tall() > 0) {
            for (int c = 0; c < 3; c++) {
               crown[c] += (above[c] + beside[c]) / 2 * part.share();
            }

            cover += part.share();
            continue;
         }

         for (int c = 0; c < 3; c++) {
            top[c] += above[c] * part.share();
            side[c] += beside[c] * part.share();
         }

         total += part.share();
         if (part.share() > most) {
            most = part.share();
            material = material(part.top());
         }
      }

      for (int c = 0; c < 3; c++) {
         top[c] = total == 0 ? 0.2F : top[c] / total;
         side[c] = total == 0 ? 0.2F : side[c] / total;
      }

      return new Paint(top, side, material, crown, cover, total > 0);
   }

   /** The average light of a block's top or sides, red, green, blue. */
   float[] look(BlockState state, Biome biome, boolean side) {
      return this.looks.computeIfAbsent(new Look(state, biome, side), Colours::average);
   }

   /** The average light of a block's face, its transparent parts left out. */
   private static float[] average(Look look) {
      Minecraft game = Minecraft.getInstance();
      BlockAndTintGetter place = new Place(look.biome);
      boolean liquid = look.state.getBlock() instanceof LiquidBlock;
      BakedModel model = game.getBlockRenderer().getBlockModel(look.state);
      float[] sum = new float[4];
      if (!liquid) {
         Direction[] faces = look.side ? new Direction[]{Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST} : new Direction[]{Direction.UP};
         for (Direction face : faces) {
            for (BakedQuad quad : model.getQuads(look.state, face, RandomSource.create(42L))) {
               add(sum, quad.getSprite(), quad.isTinted() ? game.getBlockColors().getColor(look.state, place, BlockPos.ZERO, quad.getTintIndex()) : -1);
            }
         }

         if (sum[3] == 0) {
            for (BakedQuad quad : model.getQuads(look.state, null, RandomSource.create(42L))) {
               if (quad.getDirection() == Direction.UP || look.side) {
                  add(sum, quad.getSprite(), quad.isTinted() ? game.getBlockColors().getColor(look.state, place, BlockPos.ZERO, quad.getTintIndex()) : -1);
               }
            }
         }
      }

      if (sum[3] == 0) {
         add(sum, model.getParticleIcon(), look.state.is(Blocks.WATER) ? look.biome.getWaterColor() : -1);
      }

      float dark = look.state.getBlock() instanceof LeavesBlock ? LEAVES : 1;
      float all = Math.max(1.0E-3F, sum[3]);
      return new float[]{sum[0] / all * dark, sum[1] / all * dark, sum[2] / all * dark};
   }

   /** One frame of a texture, added by how solid each pixel is. */
   private static void add(float[] sum, TextureAtlasSprite sprite, int tint) {
      NativeImage image = ((SpriteContentsAccessor)(Object)sprite.contents()).afaics$image();
      int width = Math.min(image.getWidth(), sprite.contents().width());
      int height = Math.min(image.getHeight(), sprite.contents().height());
      float red = tint == -1 ? 1 : Light.of(tint >> 16);
      float green = tint == -1 ? 1 : Light.of(tint >> 8);
      float blue = tint == -1 ? 1 : Light.of(tint);
      // Large textures by every few pixels.
      int step = Math.max(1, width / 32);
      for (int y = 0; y < height; y += step) {
         for (int x = 0; x < width; x += step) {
            int abgr = image.getPixelRGBA(x, y);
            float alpha = (abgr >>> 24) / 255.0F;
            sum[0] += Light.of(abgr) * red * alpha;
            sum[1] += Light.of(abgr >> 8) * green * alpha;
            sum[2] += Light.of(abgr >> 16) * blue * alpha;
            sum[3] += alpha;
         }
      }
   }

   /** Distant Horizons' number for a block, which packs know. */
   static int material(BlockState state) {
      if (state.getBlock() instanceof LiquidBlock) {
         return state.is(Blocks.LAVA) ? 6 : 12;
      }

      if (state.is(BlockTags.LEAVES)) {
         return 1;
      }

      if (state.is(BlockTags.SNOW)) {
         return 8;
      }

      if (state.getLightEmission() > 8) {
         return 15;
      }

      if (state.is(BlockTags.SAND)) {
         return 9;
      }

      if (state.is(BlockTags.TERRACOTTA)) {
         return 10;
      }

      SoundType sound = state.getSoundType();
      if (state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.MOSS_BLOCK)) {
         return 13;
      }

      return state.is(BlockTags.DIRT) || sound == SoundType.GRAVEL ? 5 : sound == SoundType.WOOD ? 3 : sound == SoundType.DEEPSLATE ? 7 : sound == SoundType.GRASS ? 13 : 2;
   }

   /** A place all of one biome, for the blocks that take their colour from it. */
   private record Place(Biome biome) implements BlockAndTintGetter {
      @Override
      public int getBlockTint(BlockPos pos, ColorResolver resolver) {
         return resolver.getColor(this.biome, 0, 0);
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
