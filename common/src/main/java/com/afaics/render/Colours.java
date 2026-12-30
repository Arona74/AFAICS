package com.afaics.render;

import com.afaics.api.GroundKind;
import com.afaics.api.SurfaceTile;
import com.afaics.near.Looks;
import com.afaics.platform.Mc;
import com.afaics.surface.Light;
import com.afaics.surface.Tile;
import com.mojang.blaze3d.platform.NativeImage;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;

/** Kinds of ground as colours: the average of the player's own block textures, tinted by the biome. Averages are of light, not of stored numbers. */
final class Colours implements Tile.Painter {
   /** How much of the light between its leaves a wood swallows, seen from afar. */
   private static final float LEAVES = 0.75F;
   /** How much of a block's side is hidden by grass that hangs over it or stands on the next step below (extra planes in the block's model). */
   private static final float HANGING = 0.75F;

   private record Look(BlockState state, Biome biome, boolean side) {
   }

   /** The light of a kind of ground, from above and from the side, and its commonest material; that of its trees, times how much they cover; its small plants ({@link Looks#plant}). */
   private record Paint(float[] top, float[] side, int material, float[] crown, float cover, boolean ground, float[] plants) {
   }

   private final Map<Look, float[]> looks = new ConcurrentHashMap<>();
   private final Map<Look, float[]> plants = new ConcurrentHashMap<>();
   private final Map<List<GroundKind.Part>, Paint> paints = new ConcurrentHashMap<>();

   private final Object gate = new Object();
   private boolean shut;
   private int reading;

   /** The game is about to free its textures: threads wait before they read one, until {@link #forget}. Returns when none reads any more. */
   void shut() {
      synchronized (this.gate) {
         this.shut = true;
         while (this.reading > 0) {
            this.await();
         }
      }
   }

   /** (The game's own thread frees them: it never reads in between.) */
   private void enter() {
      synchronized (this.gate) {
         while (this.shut && !Minecraft.getInstance().isSameThread()) {
            this.await();
         }

         this.reading++;
      }
   }

   private void leave() {
      synchronized (this.gate) {
         this.reading--;
         this.gate.notifyAll();
      }
   }

   private void await() {
      try {
         this.gate.wait();
      } catch (InterruptedException closing) {
         Thread.currentThread().interrupt();
         throw new CancellationException("The far land is closed");
      }
   }

   /** The new textures are there. */
   void forget() {
      // (First: a thread that waits holds locks the maps need below.)
      synchronized (this.gate) {
         this.shut = false;
         this.gate.notifyAll();
      }

      this.looks.clear();
      this.plants.clear();
      this.paints.clear();
   }

   @Override
   public void paint(Tile tile, List<List<GroundKind.Part>> parts, int[] colours, int[] leaves, int[] waters) {
      Paint[] paints = new Paint[parts.size()];
      for (int k = 0; k < paints.length; k++) {
         paints[k] = this.paints.computeIfAbsent(parts.get(k), this::paint);
      }

      float[] plants = new float[4];
      float[] ground = new float[3];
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
         java.util.Arrays.fill(plants, 0);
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
            for (int c = 0; c < 4; c++) {
               plants[c] += weight / 255 * paint.plants[c];
            }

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

         if (total == 0) {
            colours[point] = material << 24 | 0x808080;
         } else {
            ground[0] = r / total;
            ground[1] = g / total;
            ground[2] = b / total;
            Looks.cover(ground, 0, plants, 0, 1);
            colours[point] = Looks.hidden(plants, 0, 1) << 28 | material << 24 | Light.stored(ground[0], ground[1], ground[2]);
         }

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
      float[] plants = new float[4];
      float cover = 0;
      float total = 0;
      float most = 0;
      int material = 2;
      for (GroundKind.Part part : parts) {
         if (part.tall() < 0) {
            float[] plant = this.plant(part.top(), part.biome().value());
            for (int c = 0; c < 4; c++) {
               plants[c] += plant[c] * part.share();
            }

            continue;
         }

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

      return new Paint(top, side, material, crown, cover, total > 0, plants);
   }

   /** The average light of a block's top or sides, red, green, blue. */
   float[] look(BlockState state, Biome biome, boolean side) {
      Look wanted = new Look(state, biome, side);
      float[] known = this.looks.get(wanted);
      if (known != null) {
         return known;
      }

      this.enter();
      try {
         return this.looks.computeIfAbsent(wanted, Colours::average);
      } finally {
         this.leave();
      }
   }

   /** {@link Looks#plant}. */
   float[] plant(BlockState state, Biome biome) {
      Look wanted = new Look(state, biome, false);
      float[] known = this.plants.get(wanted);
      if (known != null) {
         return known;
      }

      this.enter();
      try {
         return this.plants.computeIfAbsent(wanted, Colours::blades);
      } finally {
         this.leave();
      }
   }

   private static float[] blades(Look look) {
      float[] all = new float[4];
      for (int d = -1; d < 6; d++) {
         for (Mc.Face face : Mc.faces(look.state, look.biome, d < 0 ? null : Direction.from3DDataValue(d))) {
            float[] one = new float[4];
            int pixels = add(one, face);
            for (int c = 0; c < 4; c++) {
               // (Each blade has two faces.)
               all[c] += one[c] / pixels * face.area() / 2;
            }
         }
      }

      return all;
   }

   /** The average light of a block's face, its transparent parts left out. */
   private static float[] average(Look look) {
      float[] sum = new float[4];
      boolean hanging = false;
      if (!(look.state.getBlock() instanceof LiquidBlock)) {
         Direction[] sides = look.side ? new Direction[]{Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST} : new Direction[]{Direction.UP};
         for (Direction side : sides) {
            for (Mc.Face face : Mc.faces(look.state, look.biome, side)) {
               add(sum, face);
               hanging |= look.side && face.direction() != side;
            }
         }

         if (sum[3] == 0) {
            for (Mc.Face face : Mc.faces(look.state, look.biome, null)) {
               if (face.direction() == Direction.UP || look.side) {
                  add(sum, face);
               }
            }
         }
      }

      if (sum[3] == 0) {
         add(sum, Mc.particle(look.state, look.state.is(Blocks.WATER) ? Mc.water(look.biome) : -1));
      }

      float dark = look.state.getBlock() instanceof LeavesBlock ? LEAVES : 1;
      float all = Math.max(1.0E-3F, sum[3]);
      float[] light = {sum[0] / all * dark, sum[1] / all * dark, sum[2] / all * dark};
      if (look.side && !hanging && !(look.state.getBlock() instanceof LiquidBlock)) {
         for (Mc.Face face : Mc.faces(look.state, look.biome, Direction.UP)) {
            hanging |= face.direction() != Direction.UP;
         }
      }

      if (hanging) {
         float[] top = average(new Look(look.state, look.biome, false));
         for (int c = 0; c < 3; c++) {
            light[c] += (top[c] - light[c]) * HANGING;
         }
      }

      return light;
   }

   /** One frame of a texture, added by how solid each pixel is; returns how many pixels were looked at. */
   private static int add(float[] sum, Mc.Face face) {
      NativeImage image = face.image();
      int tint = face.tint();
      int width = Math.min(image.getWidth(), face.width());
      int height = Math.min(image.getHeight(), face.height());
      float red = tint == -1 ? 1 : Light.of(tint >> 16);
      float green = tint == -1 ? 1 : Light.of(tint >> 8);
      float blue = tint == -1 ? 1 : Light.of(tint);
      // Large textures by every few pixels.
      int step = Math.max(1, width / 32);
      int pixels = 0;
      for (int y = 0; y < height; y += step) {
         for (int x = 0; x < width; x += step) {
            int abgr = Mc.pixel(image, x, y);
            float alpha = (abgr >>> 24) / 255.0F;
            sum[0] += Light.of(abgr) * red * alpha;
            sum[1] += Light.of(abgr >> 8) * green * alpha;
            sum[2] += Light.of(abgr >> 16) * blue * alpha;
            sum[3] += alpha;
            pixels++;
         }
      }

      return Math.max(1, pixels);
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
}
