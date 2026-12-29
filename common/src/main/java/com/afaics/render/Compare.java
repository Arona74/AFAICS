package com.afaics.render;

import com.afaics.Afaics;
import com.afaics.api.GroundKind;
import com.afaics.api.SurfaceTile;
import com.afaics.platform.Mc;
import com.afaics.surface.Light;
import com.afaics.surface.Tile;
import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Development only: where the blocks are known, the surface as it would be without them against what they come to. Maps of
 * both (a pixel a point, seen from above, lit from the north-west), and their differences by biome.
 */
public final class Compare {
   private static final class Sums {
      final double[] real = new double[3];
      final double[] made = new double[3];
      final List<Float> heights = new ArrayList<>();
      double realCover;
      double madeCover;
      double realCrown;
      double madeCrown;
      int realWet;
      int madeWet;
      int points;
      final Map<String, Integer> biomes = new java.util.HashMap<>();
   }

   private Compare() {
   }

   public static void run(Path folder) {
      FarWorld world = FarWorld.current();
      if (world == null || world.surface() == null) {
         return;
      }

      int cells = SurfaceTile.CELLS;
      List<SurfaceTile> tiles = new ArrayList<>();
      List<Tile.Real> reals = new ArrayList<>();
      int x0 = Integer.MAX_VALUE;
      int z0 = Integer.MAX_VALUE;
      int x1 = Integer.MIN_VALUE;
      int z1 = Integer.MIN_VALUE;
      for (int n = 0; n < 256; n++) {
         SurfaceTile tile = new SurfaceTile(4, ((n & 15) - 8) * 128, ((n >> 4) - 8) * 128);
         Tile.Real real = world.near.real(tile);
         if (real != null && whole(real)) {
            tiles.add(tile);
            reals.add(real);
            x0 = Math.min(x0, tile.x / 4);
            z0 = Math.min(z0, tile.z / 4);
            x1 = Math.max(x1, tile.x / 4 + cells);
            z1 = Math.max(z1, tile.z / 4 + cells);
         }
      }

      Map<String, Sums> biomes = new TreeMap<>();
      try (NativeImage realMap = new NativeImage(x1 - x0, z1 - z0, true); NativeImage madeMap = new NativeImage(x1 - x0, z1 - z0, true);
         NativeImage heightMap = new NativeImage(x1 - x0, z1 - z0, true)) {
         // "exact" or, anything else, as first made; on some threads of their own.
         boolean exact = "exact".equals(System.getProperty("afaics.compare"));
         java.util.concurrent.ConcurrentHashMap<Integer, SurfaceTile> fresh = new java.util.concurrent.ConcurrentHashMap<>();
         java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();
         Thread[] threads = new Thread[6];
         long start = System.nanoTime();
         for (int n = 0; n < threads.length; n++) {
            threads[n] = new Thread(() -> {
               for (int t; (t = next.getAndIncrement()) < tiles.size();) {
                  SurfaceTile tile = new SurfaceTile(4, tiles.get(t).x, tiles.get(t).z);
                  if (!exact || !world.land().exact(tile)) {
                     world.land().make(tile);
                  }

                  fresh.put(t, tile);
               }
            }, "AFAICS compare " + n);
            threads[n].start();
         }

         for (Thread thread : threads) {
            try {
               thread.join();
            } catch (InterruptedException stopped) {
               Thread.currentThread().interrupt();
            }
         }

         Afaics.LOG.info("TEST compare: {} tiles made in {} ms, {}", tiles.size(), (System.nanoTime() - start) / 1_000_000, world.land().report());
         for (int t = 0; t < tiles.size(); t++) {
            SurfaceTile tile = fresh.get(t);
            Tile.Real real = reals.get(t);
            Tile made = new Tile(0, tile.x / 128, tile.z / 128, tile, null);
            made.paint(FarWorld.colours(), 0);
            Tile known = new Tile(0, tile.x / 128, tile.z / 128, tile, real);
            known.paint(FarWorld.colours(), 0);
            for (int j = 0; j < cells; j++) {
               for (int i = 0; i < cells; i++) {
                  int at = SurfaceTile.at(i, j);
                  int p = j * cells + i;
                  if (real.weight[at] < 0.999F) {
                     continue;
                  }

                  boolean madeWet = tile.water[p] > tile.ground[at];
                  boolean realWet = real.water[at] > real.ground[at];
                  GroundKind kind = tile.kinds().get(tile.mix()[p * SurfaceTile.MIX] & 255);
                  Sums sums = biomes.computeIfAbsent(kind.parts().isEmpty() ? "?" : kind.parts().getFirst().biome().getRegisteredName(), name -> new Sums());
                  sums.points++;
                  if ((i & 7) == 0 && (j & 7) == 0) {
                     sums.biomes.merge(String.valueOf(world.near.biome(tile.x + i * 4, tile.z + j * 4)), 1, Integer::sum);
                  }

                  sums.realWet += realWet ? 1 : 0;
                  sums.madeWet += madeWet ? 1 : 0;
                  int realColour = realWet ? known.waters[p] : known.colours[p];
                  int madeColour = madeWet ? made.waters[p] : made.colours[p];
                  if (!realWet && !madeWet) {
                     for (int c = 0; c < 3; c++) {
                        sums.real[c] += Light.of(realColour >> c * 8);
                        sums.made[c] += Light.of(madeColour >> c * 8);
                     }

                     sums.heights.add(tile.ground[at] - real.ground[at]);
                     sums.realCover += real.cover[at];
                     sums.madeCover += (made.crowns[p] & 255) / 255.0;
                     sums.realCrown += real.crown[at];
                     float raised = (made.heights[p] & 0xFFFF) / 16.0F + Tile.LOWEST - tile.ground[at];
                     sums.madeCrown += (made.crowns[p] & 255) > 0 ? raised : 0;
                  }

                  int mx = tile.x / 4 - x0 + i;
                  int mz = tile.z / 4 - z0 + j;
                  Mc.pixel(realMap, mx, mz, lit(realColour, realWet ? 0 : slope(real.ground, real.crown, at)));
                  Mc.pixel(madeMap, mx, mz, lit(madeColour, madeWet ? 0 : slope(made.slopes[p])));
                  int apart = Math.clamp(Math.round((tile.ground[at] - real.ground[at]) * 8) + 128, 0, 255);
                  Mc.pixel(heightMap, mx, mz, 0xFF000000 | apart << 16 | 128 << 8 | 255 - apart);
               }
            }
         }

         Files.createDirectories(folder);
         realMap.writeToFile(folder.resolve("real.png"));
         madeMap.writeToFile(folder.resolve("made.png"));
         heightMap.writeToFile(folder.resolve("heights.png"));
      } catch (IOException failure) {
         Afaics.LOG.error("The maps could not be written", failure);
      }

      List<Map.Entry<String, Sums>> all = new ArrayList<>(biomes.entrySet());
      all.sort(java.util.Comparator.comparingInt(entry -> -entry.getValue().points));
      for (Map.Entry<String, Sums> entry : all) {
         Sums s = entry.getValue();
         s.heights.sort(null);
         int n = Math.max(1, s.heights.size());
         Afaics.LOG.info("TEST compare {}: {} points; colour real {} made {}; height made - real: 5% {} half {} 95% {}; trees cover real {} made {}, raise {} made {}; wet real {}% made {}%; really {}",
            entry.getKey(), s.points, colour(s.real, n), colour(s.made, n), part(s.heights, 0.05), part(s.heights, 0.5), part(s.heights, 0.95), two(s.realCover / n), two(s.madeCover / n),
            two(s.realCrown / n), two(s.madeCrown / n), 100 * s.realWet / s.points, 100 * s.madeWet / s.points,
            s.biomes.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(4).map(e -> e.getKey().replace("minecraft:", "") + " " + e.getValue()).toList());
      }
   }

   private static boolean whole(Tile.Real real) {
      for (float weight : real.weight) {
         if (weight < 0.999F) {
            return false;
         }
      }

      return true;
   }

   private static String two(double value) {
      return String.format(Locale.ROOT, "%.2f", value);
   }

   private static String part(List<Float> sorted, double at) {
      return sorted.isEmpty() ? "-" : String.format(Locale.ROOT, "%.1f", sorted.get((int)((sorted.size() - 1) * at)));
   }

   private static String colour(double[] light, int n) {
      return Light.stored((float)(light[0] / n)) + "," + Light.stored((float)(light[1] / n)) + "," + Light.stored((float)(light[2] / n));
   }

   /** How much the land there leans to the light, from the heights around it. */
   private static float slope(float[] ground, float[] crown, int at) {
      float dx = ground[at + 1] + crown[at + 1] * 0.5F - ground[at - 1] - crown[at - 1] * 0.5F;
      float dz = ground[at + SurfaceTile.SIDE] + crown[at + SurfaceTile.SIDE] * 0.5F - ground[at - SurfaceTile.SIDE] - crown[at - SurfaceTile.SIDE] * 0.5F;
      dx /= 8;
      dz /= 8;
      return (dx + dz) / (float)Math.sqrt(1 + dx * dx + dz * dz);
   }

   private static float slope(int packed) {
      return -((short)packed + (short)(packed >> 16)) / 32767.0F;
   }

   private static int lit(int colour, float lean) {
      float light = Math.clamp(1 + lean * 0.4F, 0.4F, 1.6F);
      return 0xFF000000 | Light.stored(Light.of(colour) * light, Light.of(colour >> 8) * light, Light.of(colour >> 16) * light);
   }
}
