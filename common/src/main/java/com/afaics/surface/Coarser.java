package com.afaics.surface;

import com.afaics.api.GroundKind;
import com.afaics.api.SurfaceTile;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** A tile from the four of the next finer level that lie on it: what is seen near by stays the same further away. */
final class Coarser {
   private static final int CELLS = SurfaceTile.CELLS;
   private static final int FINE = CELLS * 2;

   private Coarser() {
   }

   /** old: the tile as it was; fine: x, then z. */
   static SurfaceTile of(SurfaceTile old, SurfaceTile[] fine) {
      SurfaceTile tile = new SurfaceTile(old.spacing, old.x, old.z);
      tile.exact = true;
      Map<GroundKind, Float> ground = new IdentityHashMap<>();
      Map<GroundKind, Float> crowns = new IdentityHashMap<>();
      Map<GroundKind, Float> plants = new IdentityHashMap<>();
      for (int j = 0; j < CELLS; j++) {
         for (int i = 0; i < CELLS; i++) {
            ground.clear();
            crowns.clear();
            plants.clear();
            float cover = 0;
            float raise = 0;
            for (int n = 0; n < 9; n++) {
               int fi = Math.clamp(i * 2 + n % 3 - 1, 0, FINE - 1);
               int fj = Math.clamp(j * 2 + n / 3 - 1, 0, FINE - 1);
               float near = (n % 3 == 1 ? 2 : 1) * (n / 3 == 1 ? 2 : 1) / 16.0F;
               SurfaceTile from = fine[fj / CELLS * 2 + fi / CELLS];
               int p = fj % CELLS * CELLS + fi % CELLS;
               if (from.cover() != null) {
                  cover += near * from.cover()[p];
                  raise += near * from.raise()[p];
               }

               for (int m = p * SurfaceTile.MIX; m < (p + 1) * SurfaceTile.MIX && from.weights()[m] != 0; m++) {
                  GroundKind kind = from.kinds().get(from.mix()[m] & 255);
                  boolean tall = !kind.parts().isEmpty() && kind.parts().getFirst().tall() > 0;
                  if (!kind.parts().isEmpty() && kind.parts().getFirst().tall() < 0) {
                     plants.merge(kind, near * (from.weights()[m] & 255) / 255, Float::sum);
                     continue;
                  }

                  float weight = near * (from.weights()[m] & 255) / 255 * (tall ? from.cover()[p] : 1);
                  (tall ? crowns : ground).merge(kind, weight, Float::sum);
               }
            }

            int left = add(tile, i, j, ground, SurfaceTile.MIX - (crowns.isEmpty() ? 0 : 1) - (plants.isEmpty() ? 0 : 1));
            add(tile, i, j, crowns, left == SurfaceTile.MIX ? 0 : 1);
            if (!plants.isEmpty()) {
               // The commonest stands for all of them.
               GroundKind most = plants.entrySet().stream().max(Map.Entry.comparingByValue()).get().getKey();
               float all = 0;
               for (float one : plants.values()) {
                  all += one;
               }

               tile.add(i, j, most, Math.min(1, Math.max(0.004F, all)));
            }

            tile.trees(i, j, cover, raise);
            SurfaceTile from = fine[j / (CELLS / 2) * 2 + i / (CELLS / 2)];
            int fi = i * 2 % CELLS;
            int fj = j * 2 % CELLS;
            tile.ground[SurfaceTile.at(i, j)] = from.ground[SurfaceTile.at(fi, fj)];
            int p = j * CELLS + i;
            tile.water[p] = from.water[fj * CELLS + fi];
            int liquid = from.liquids()[fj * CELLS + fi] & 255;
            if (liquid != 255) {
               tile.liquid(i, j, from.kinds().get(liquid));
            }
         }
      }

      for (int j = -1; j <= CELLS; j++) {
         for (int i = -1; i <= CELLS; i++) {
            if (i < 0 || j < 0 || i == CELLS || j == CELLS) {
               int inside = SurfaceTile.at(Math.clamp(i, 0, CELLS - 1), Math.clamp(j, 0, CELLS - 1));
               int at = SurfaceTile.at(i, j);
               tile.ground[at] = old.ground[at] + tile.ground[inside] - old.ground[inside];
            }
         }
      }

      return tile;
   }

   /** The heaviest of them, at most so many, all together 1; returns how many. */
   private static int add(SurfaceTile tile, int i, int j, Map<GroundKind, Float> kinds, int most) {
      List<Map.Entry<GroundKind, Float>> heaviest = kinds.entrySet().stream().sorted(Map.Entry.<GroundKind, Float>comparingByValue(Comparator.reverseOrder())).limit(most).toList();
      float total = 0;
      for (var kind : heaviest) {
         total += kind.getValue();
      }

      for (var kind : heaviest) {
         tile.add(i, j, kind.getKey(), Math.max(0.004F, kind.getValue() / total));
      }

      return heaviest.size();
   }
}
