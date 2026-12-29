package com.afaics.near;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;

/** Finds the faces of a square of land that can be seen and joins those that look the same. One per thread. */
final class Mesher {
   private static final int CELL = Near.CELL;
   /** With one block more on every side. */
   private static final int WIDE = CELL + 2;
   private static final int LAYER = WIDE * WIDE;
   private static final int[] STEP = {-1, 1, -LAYER, LAYER, -WIDE, WIDE};
   private static final int LIT = 1 << 20;
   private int[] blocks = new int[0];
   private byte[] light = new byte[0];
   private byte[] kinds = new byte[0];
   private int[] biomes = new int[0];
   /** Per direction and layer the faces' looks and light, 0: none. */
   private final int[][] masks = new int[CellMesh.SIDES][CELL * CELL * CELL];
   private final int[] waterMask = new int[CELL * CELL * CELL];
   private final int[][] filled = new int[CellMesh.SIDES][CELL];
   private long[] faces = new long[1 << 14];
   private int count;
   private int bottom;
   /** Per level and square of 4 x 4 columns: the plants there ({@link Looks#plant}), how many columns end there, what both come to (-1: not asked). */
   private static final int SQUARES = CELL / 4;
   private float[] grown = new float[0];
   private int[] ends = new int[0];
   private int[] plants = new int[0];
   private int levels;
   /** Per kind of block: how often it is the ground here, and how often a plant stands on it. */
   private final Int2IntOpenHashMap grounds = new Int2IntOpenHashMap();
   private final Int2IntOpenHashMap planted = new Int2IntOpenHashMap();
   private boolean half;

   /**
    * around: the 4 x 4 chunks around cell (x, z)'s own 2 x 2, z * 4 + x, packed; null: not known, taken as solid. half: of
    * large blocks, whose land may end beside that of small ones, a little lower: the edge gets sides there.
    */
   CellMesh mesh(int x, int z, byte[][] around, Looks looks, boolean half) {
      this.half = half;
      int low = Integer.MAX_VALUE;
      int high = Integer.MIN_VALUE;
      Packed.View[] views = new Packed.View[16];
      boolean[] there = new boolean[4];
      for (int c = 0; c < 16; c++) {
         int cx = c & 3;
         int cz = c >> 2;
         boolean inside = cx > 0 && cx < 3 && cz > 0 && cz < 3;
         if (around[c] == null || !inside && (cx == 0 || cx == 3) && (cz == 0 || cz == 3)) {
            continue;
         }

         views[c] = new Packed.View(around[c]);
         if (inside) {
            there[(cz - 1) * 2 + cx - 1] = true;
            low = Math.min(low, views[c].bottom);
            high = Math.max(high, views[c].top);
         }
      }

      int[] lows = new int[4];
      int[] highs = new int[4];
      Arrays.fill(lows, Integer.MAX_VALUE);
      Arrays.fill(highs, Integer.MIN_VALUE);
      List<CellMesh.Section> sections = new ArrayList<>();
      if (low < high) {
         int first = Math.floorDiv(low, CELL);
         int last = Math.floorDiv(high - 1, CELL);
         this.read(views, first * CELL - 1, (last + 1) * CELL + 1, looks);
         this.grow(looks);
         for (int y = first; y <= last; y++) {
            this.section(sections, y, looks, lows, highs);
         }
      }

      return new CellMesh(half, x, z, sections, there, lows, highs);
   }

   private void read(Packed.View[] views, int from, int to, Looks looks) {
      this.bottom = from;
      this.levels = to - from;
      int size = (to - from) * LAYER;
      if (this.blocks.length < size) {
         this.blocks = new int[size];
         this.light = new byte[size];
         this.kinds = new byte[size];
         this.biomes = new int[size];
      }

      for (int z = 0; z < WIDE; z++) {
         int cz = z + 15 >> 4;
         for (int x = 0; x < WIDE; x++) {
            int cx = x + 15 >> 4;
            Packed.View view = views[cz * 4 + cx];
            int i = z * WIDE + x;
            int bx = x + 15 & 15;
            int bz = z + 15 & 15;
            for (int y = from; y < to; y++, i += LAYER) {
               int block = view == null ? Names.BURIED : view.block(bx, y, bz);
               this.blocks[i] = block;
               this.kinds[i] = block == Names.AIR ? Looks.NOTHING : block == Names.BURIED ? Looks.FULL : looks.kind(block);
               if (block != Names.BURIED) {
                  this.light[i] = (byte)view.light(bx, y, bz);
                  this.biomes[i] = block == Names.AIR ? 0 : view.biome(bx, y, bz);
               }
            }
         }
      }
   }

   /** Takes the plants out of the blocks: they only colour the ground around them. */
   private void grow(Looks looks) {
      int squares = SQUARES * SQUARES;
      if (this.ends.length < this.levels * squares) {
         this.grown = new float[this.levels * squares * 4];
         this.ends = new int[this.levels * squares];
         this.plants = new int[this.levels * squares];
      }

      Arrays.fill(this.grown, 0, this.levels * squares * 4, 0);
      Arrays.fill(this.ends, 0, this.levels * squares, 0);
      Arrays.fill(this.plants, 0, this.levels * squares, -1);
      this.grounds.clear();
      this.planted.clear();
      for (int z = 0; z < WIDE; z++) {
         for (int x = 0; x < WIDE; x++) {
            boolean inside = x > 0 && z > 0 && x <= CELL && z <= CELL;
            int square = inside ? (z - 1 >> 2) * SQUARES + (x - 1 >> 2) : 0;
            int i = z * WIDE + x;
            boolean ground = false;
            for (int y = 0; y < this.levels; y++, i += LAYER) {
               byte kind = this.kinds[i];
               boolean plants = kind == Looks.PLANT;
               if (plants) {
                  if (inside) {
                     float[] plant = looks.plant(this.blocks[i], this.biomes[i]);
                     for (int n = 0; n < 4; n++) {
                        this.grown[(y * squares + square) * 4 + n] += plant[n];
                     }
                  }

                  this.blocks[i] = Names.AIR;
                  this.kinds[i] = kind = Looks.NOTHING;
               }

               if (inside && kind == Looks.NOTHING && ground) {
                  this.ends[(y - 1) * squares + square]++;
                  this.grounds.addTo(this.blocks[i - LAYER], 1);
                  if (plants) {
                     this.planted.addTo(this.blocks[i - LAYER], 1);
                  }
               }

               ground = (kind == Looks.FULL || kind == Looks.PARTIAL) && (this.blocks[i] == Names.BURIED || !looks.tree(this.blocks[i]));
            }
         }
      }
   }

   /** Ground that is mostly bare here, like sand beside a meadow: it does not take the colour of the plants around it. */
   private boolean bare(int block) {
      int all = this.grounds.get(block);
      return all > 0 && this.planted.get(block) * 4 < all;
   }

   /** The plants on the ground about this high in and around this square, as {@link Looks#look} wants them: in single squares they would look like tiles. */
   private int plants(int y, int square) {
      int squares = SQUARES * SQUARES;
      int at = y * squares + square;
      if (this.plants[at] < 0) {
         float[] sum = new float[4];
         int columns = 0;
         int sx = square % SQUARES;
         int sz = square / SQUARES;
         for (int z = Math.max(0, sz - 1); z <= Math.min(SQUARES - 1, sz + 1); z++) {
            for (int x = Math.max(0, sx - 1); x <= Math.min(SQUARES - 1, sx + 1); x++) {
               int other = z * SQUARES + x;
               int weight = other == square ? 2 : 1;
               for (int l = Math.max(0, y - 1); l <= Math.min(this.levels - 1, y + 3); l++) {
                  columns += l <= y + 1 ? this.ends[l * squares + other] * weight : 0;
                  for (int n = 0; n < 4 && l >= y; n++) {
                     sum[n] += this.grown[(l * squares + other) * 4 + n] * weight;
                  }
               }
            }
         }

         this.plants[at] = Looks.plants(sum, 0, columns);
      }

      return this.plants[at];
   }

   private void section(List<CellMesh.Section> into, int sectionY, Looks looks, int[] lows, int[] highs) {
      boolean any = false;
      int waters = 0;
      for (int ly = 0; ly < CELL; ly++) {
         int y = sectionY * CELL + ly;
         for (int lz = 0; lz < CELL; lz++) {
            int i = ((y - this.bottom) * WIDE + lz + 1) * WIDE + 1;
            for (int lx = 0; lx < CELL; lx++, i++) {
               int block = this.blocks[i];
               if (block <= Names.BURIED) {
                  continue;
               }

               byte kind = this.kinds[i];
               int look = -1;
               for (int d = 0; d < CellMesh.SIDES; d++) {
                  int n = i + STEP[d];
                  byte next = this.kinds[n];
                  boolean edge = false;
                  if (next == Looks.FULL) {
                     // (Small and large blocks change over between chunks.)
                     edge = this.half && d != 2 && d != 3 && kind == Looks.FULL && this.kinds[i + LAYER] != Looks.FULL
                        && (d == 0 ? (lx & 15) == 0 : d == 1 ? (lx & 15) == 15 : d == 4 ? (lz & 15) == 0 : (lz & 15) == 15);
                     if (!edge) {
                        continue;
                     }
                  }

                  int light;
                  if (edge) {
                     light = Math.max(this.light[i + LAYER], 1);
                  } else if (kind == Looks.WATER) {
                     // Its surface, and its sides over lower land; what stands in it hides nothing.
                     if (next != Looks.NOTHING || d == 2) {
                        continue;
                     }

                     light = this.light[n];
                  } else {
                     if (kind == Looks.PARTIAL && d != 3 && next == Looks.PARTIAL && looks.height(this.blocks[n]) >= looks.height(block)) {
                        continue;
                     }

                     light = next == Looks.WATER ? Math.max(1, this.light[n]) : next == Looks.PARTIAL ? Math.max(8, this.light[n]) : this.light[n];
                  }

                  if (light == 0) {
                     continue;
                  }

                  // A step's foot is darker: the game's smooth light does the same.
                  if (d == 3 && kind != Looks.WATER && light >= 13
                     && (this.kinds[n - 1] == Looks.FULL || this.kinds[n + 1] == Looks.FULL || this.kinds[n - WIDE] == Looks.FULL || this.kinds[n + WIDE] == Looks.FULL)) {
                     light = 11;
                  }

                  look = look < 0 ? looks.look(block, this.biomes[i], kind == Looks.WATER || looks.tree(block) || this.bare(block) ? 0 : this.plants(y - this.bottom, (lz >> 2) * SQUARES + (lx >> 2))) : look;
                  int face = LIT | even(light) << 16 | look;
                  int u = d < 2 ? lz : lx;
                  int v = d == 2 || d == 3 ? lz : ly;
                  int layer = d < 2 ? lx : d < 4 ? ly : lz;
                  if (kind == Looks.WATER && d == 3) {
                     this.waterMask[(layer * CELL + v) * CELL + u] = face;
                     waters++;
                  } else if (kind == Looks.WATER) {
                     this.water(lx, ly, lz, d, face);
                  } else {
                     this.masks[d][(layer * CELL + v) * CELL + u] = face;
                     this.filled[d][layer]++;
                     any = true;
                  }

                  int chunk = (lz >> 4) * 2 + (lx >> 4);
                  lows[chunk] = Math.min(lows[chunk], y >> 4);
                  highs[chunk] = Math.max(highs[chunk], y >> 4);
               }
            }
         }
      }

      // Water's sides were put first.
      int sides = this.count;
      if (waters > 0) {
         for (int layer = 0; layer < CELL; layer++) {
            this.join(this.waterMask, 3, layer, looks);
         }
      }

      long[] water = this.count == 0 ? null : Arrays.copyOf(this.faces, this.count);
      this.count = 0;
      if (!any && sides == 0 && waters == 0) {
         return;
      }

      int[] from = new int[CellMesh.SIDES + 1];
      for (int d = 0; d < CellMesh.SIDES; d++) {
         from[d] = this.count;
         for (int layer = 0; layer < CELL; layer++) {
            if (this.filled[d][layer] > 0) {
               this.filled[d][layer] = 0;
               this.join(this.masks[d], d, layer, looks);
            }
         }
      }

      from[CellMesh.SIDES] = this.count;
      into.add(new CellMesh.Section(sectionY, Arrays.copyOf(this.faces, this.count), from, water));
      this.count = 0;
   }

   /** Fewer kinds of light, so that more faces join. */
   private static int even(int light) {
      return light >= 13 ? 15 : light >= 9 ? 11 : light >= 5 ? 7 : 3;
   }

   private void water(int x, int y, int z, int d, int face) {
      this.put(x, y, z, d, 1, 1, face);
   }

   /** Joins a layer's equal faces into the largest rectangles, inside one chunk. */
   private void join(int[] mask, int d, int layer, Looks looks) {
      int base = layer * CELL * CELL;
      boolean flat = d == 2 || d == 3;
      for (int v = 0; v < CELL; v++) {
         for (int u = 0; u < CELL; u++) {
            int face = mask[base + v * CELL + u];
            if (face == 0) {
               continue;
            }

            int uMost = (u | 15) + 1;
            int vMost = flat ? (v | 15) + 1 : CELL;
            int w = 1;
            while (u + w < uMost && mask[base + v * CELL + u + w] == face) {
               w++;
            }

            int h = 1;
            // (A low block's side ends below its square: not joined upwards.)
            boolean low = !flat && looks.low(face & 0xFFFF);
            while (!low && v + h < vMost && same(mask, base + (v + h) * CELL + u, w, face)) {
               h++;
            }

            for (int j = 0; j < h; j++) {
               Arrays.fill(mask, base + (v + j) * CELL + u, base + (v + j) * CELL + u + w, 0);
            }

            if (d < 2) {
               this.put(layer, v, u, d, w, h, face);
            } else if (flat) {
               this.put(u, layer, v, d, w, h, face);
            } else {
               this.put(u, v, layer, d, w, h, face);
            }

            u += w - 1;
         }
      }
   }

   private static boolean same(int[] mask, int at, int w, int face) {
      for (int i = at; i < at + w; i++) {
         if (mask[i] != face) {
            return false;
         }
      }

      return true;
   }

   private void put(int x, int y, int z, int d, int w, int h, int face) {
      if (this.count == this.faces.length) {
         this.faces = Arrays.copyOf(this.faces, this.count * 2);
      }

      long low = x | y << 5 | z << 10 | d << 15 | w - 1 << 18 | (long)(h - 1) << 22 | (long)(face >> 16 & 15) << 27;
      this.faces[this.count++] = low | (long)(face & 0xFFFF) << 32;
   }
}
