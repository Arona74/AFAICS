package com.afaics.land;

/**
 * A made-up landscape around (0, 0), to see what shader packs make of distant land (step 1): blocks in steps out to
 * {@link #NEAR}, with trees, then the same hills as a smooth surface out to about 49,000 blocks. Flat at {@link #GROUND}
 * under the game's own chunks, for a superflat test world of that height.
 */
public final class TestLand {
   public static final int GROUND = 64;
   public static final int NEAR = 768;
   private static final float SEA = 62.875F;
   /** The steps begin here: the game's chunks cover the rest. */
   private static final int HOLE = 96;
   private static final int GRID = 512;
   private static final int RINGS = 6;
   /** How far down the walls between the steps and the smooth land go. */
   private static final int SKIRT = 3;

   // Distant Horizons' material numbers, which the packs know.
   private static final int LEAVES = 1;
   private static final int STONE = 2;
   private static final int WOOD = 3;
   private static final int SNOW = 8;
   private static final int SAND = 9;
   private static final int WATER = 12;
   private static final int GRASS = 13;

   public final Mesh land = new Mesh();
   public final Mesh water = new Mesh();

   public TestLand() {
      this.steps();
      this.trees();
      float half = NEAR;
      for (int ring = 0; ring < RINGS; ring++) {
         this.ring(half, half * 2);
         half *= 2;
      }
   }

   private static float smooth(float from, float to, float x) {
      float t = Math.clamp((x - from) / (to - from), 0.0F, 1.0F);
      return t * t * (3 - 2 * t);
   }

   private static float hash(int x, int z) {
      int h = x * 0x27D4EB2D ^ z * 0x165667B1;
      h = (h ^ h >>> 15) * 0x85EBCA6B;
      return ((h ^ h >>> 13) & 0xFFFF) / 65535.0F;
   }

   private static float noise(float x, float z) {
      int ix = (int)Math.floor(x);
      int iz = (int)Math.floor(z);
      float fx = x - ix;
      float fz = z - iz;
      fx = fx * fx * (3 - 2 * fx);
      fz = fz * fz * (3 - 2 * fz);
      float a = hash(ix, iz) + (hash(ix + 1, iz) - hash(ix, iz)) * fx;
      float b = hash(ix, iz + 1) + (hash(ix + 1, iz + 1) - hash(ix, iz + 1)) * fx;
      return a + (b - a) * fz;
   }

   /** The ground's height at (x, z), under the game's limit of 320: BSL hides what is far above it, taking it for clouds. */
   static float height(float x, float z) {
      float r = (float)Math.sqrt(x * x + z * z);
      float hills = (noise(x / 220, z / 220) - 0.42F) * 70 + (noise(x / 60, z / 60) - 0.5F) * 10;
      float far = noise(x / 5200 + 7, z / 5200 - 3);
      float ridge = 1 - Math.abs(noise(x / 1900 - 11, z / 1900 + 5) * 2 - 1);
      float mountains = smooth(0.5F, 0.85F, far) * (60 + 150 * ridge * ridge + (noise(x / 420, z / 420) - 0.5F) * 60);
      float sea = smooth(0.42F, 0.25F, far) * -60;
      return GROUND + smooth(180, 420, r) * hills + smooth(1200, 5000, r) * (mountains + sea);
   }

   private static int colour(int r, int g, int b, int a) {
      return a << 24 | b << 16 | g << 8 | r;
   }

   /** The material at a height and steepness (the normal's upward part). */
   private static int material(float y, float up) {
      return y < SEA + 1 ? SAND : up < 0.72F ? STONE : y > 170 ? SNOW : GRASS;
   }

   private static int colour(int material, boolean side) {
      return switch (material) {
         case SAND -> colour(219, 207, 163, 255);
         case STONE -> colour(125, 125, 125, 255);
         case SNOW -> colour(249, 254, 254, 255);
         case LEAVES -> colour(65, 100, 38, 255);
         case WOOD -> colour(109, 85, 50, 255);
         default -> side ? colour(134, 104, 66, 255) : colour(108, 151, 66, 255);
      };
   }

   /** The slope at a corner of the steps' cells, as one normal: what single steps turn into far away. */
   private int corner(float x, float y, float z, int colour, int material, int sky, int nx, int ny, int nz, float[] heights, int cx, int cz) {
      int size = NEAR * 2 + 2;
      int west = Math.max(cx - 3, 0);
      int east = Math.min(cx + 2, size - 1);
      int north = Math.max(cz - 3, 0);
      int south = Math.min(cz + 2, size - 1);
      cx = Math.min(cx, size - 1);
      cz = Math.min(cz, size - 1);
      float sx = (heights[cz * size + west] - heights[cz * size + east]) / (east - west);
      float sz = (heights[north * size + cx] - heights[south * size + cx]) / (south - north);
      float length = (float)Math.sqrt(sx * sx + 1 + sz * sz);
      return this.land.vertex(x, y, z, colour, material, sky, nx, ny, nz, colour(material, false), sx / length, 1 / length, sz / length);
   }

   /** A face of the steps: {@link #face} with the slope of the ground at its corners. */
   private void step(float x0, float y0, float z0, float x1, float y1, float z1, int nx, int ny, int nz, int colour, int material, int sky, float[] heights) {
      int cx0 = (int)x0 + NEAR + 1;
      int cz0 = (int)z0 + NEAR + 1;
      int cx1 = (int)x1 + NEAR + 1;
      int cz1 = (int)z1 + NEAR + 1;
      if (ny != 0) {
         // Joined faces of different lengths meet along an edge without sharing its corners, and the sky shows through in
         // single pixels: tops reach a little under their neighbours. Water cannot, see lakes().
         float over = 0.04F;
         this.land.quad(this.corner(x0 - over, y1, z0 - over, colour, material, sky, nx, ny, nz, heights, cx0, cz0),
            this.corner(x0 - over, y1, z1 + over, colour, material, sky, nx, ny, nz, heights, cx0, cz1),
            this.corner(x1 + over, y1, z1 + over, colour, material, sky, nx, ny, nz, heights, cx1, cz1),
            this.corner(x1 + over, y1, z0 - over, colour, material, sky, nx, ny, nz, heights, cx1, cz0));
      } else {
         this.land.quad(this.corner(x0, y0, z0, colour, material, sky, nx, ny, nz, heights, cx0, cz0),
            this.corner(x1, y0, z1, colour, material, sky, nx, ny, nz, heights, cx1, cz1),
            this.corner(x1, y1, z1, colour, material, sky, nx, ny, nz, heights, cx1, cz1),
            this.corner(x0, y1, z0, colour, material, sky, nx, ny, nz, heights, cx0, cz0));
      }
   }

   private void face(Mesh mesh, float x0, float y0, float z0, float x1, float y1, float z1, int nx, int ny, int nz, int colour, int material, int sky) {
      int a;
      int b;
      int c;
      int d;
      if (ny != 0) {
         a = mesh.vertex(x0, y1, z0, colour, material, sky, nx, ny, nz);
         b = mesh.vertex(x0, y1, z1, colour, material, sky, nx, ny, nz);
         c = mesh.vertex(x1, y1, z1, colour, material, sky, nx, ny, nz);
         d = mesh.vertex(x1, y1, z0, colour, material, sky, nx, ny, nz);
      } else {
         a = mesh.vertex(x0, y0, z0, colour, material, sky, nx, ny, nz);
         b = mesh.vertex(x1, y0, z1, colour, material, sky, nx, ny, nz);
         c = mesh.vertex(x1, y1, z1, colour, material, sky, nx, ny, nz);
         d = mesh.vertex(x0, y1, z0, colour, material, sky, nx, ny, nz);
      }

      mesh.quad(a, b, c, d);
   }

   private void steps() {
      int size = NEAR * 2 + 2;
      int[] tops = new int[size * size];
      float[] heights = new float[size * size];
      for (int z = 0; z < size; z++) {
         for (int x = 0; x < size; x++) {
            heights[z * size + x] = height(x - NEAR - 0.5F, z - NEAR - 0.5F);
            tops[z * size + x] = Math.round(heights[z * size + x]);
         }
      }

      this.lakes(tops, size);
      for (int z = 1; z < size - 1; z++) {
         int wz = z - NEAR - 1;
         for (int x = 1; x < size - 1; x++) {
            int wx = x - NEAR - 1;
            if (Math.abs(wx) < HOLE && Math.abs(wz) < HOLE) {
               continue;
            }

            int top = tops[z * size + x];
            int material = material(top, 1);
            // A run of the same height along x is one face, up to 16 blocks: its look changes from corner to corner.
            if (x == 1 || (x & 15) == 0 || tops[z * size + x - 1] != top || Math.abs(wx - 1) < HOLE && Math.abs(wz) < HOLE) {
               int end = x + 1;
               while (end < size - 1 && (end & 15) != 0 && tops[z * size + end] == top && !(Math.abs(end - NEAR - 1) < HOLE && Math.abs(wz) < HOLE)) {
                  end++;
               }

               this.step(wx, top, wz, end - NEAR - 1, top, wz + 1, 0, 1, 0, colour(material, false), material, top < SEA ? 8 : 15, heights);
            }

            int sides = colour(material, true);
            int light = top < SEA ? 8 : 15;
            // At the outer edge the walls go down past the smooth land, whose heights are not whole blocks.
            int west = x == 1 ? top - SKIRT : tops[z * size + x - 1];
            int east = x == size - 2 ? top - SKIRT : tops[z * size + x + 1];
            int north = z == 1 ? top - SKIRT : tops[(z - 1) * size + x];
            int south = z == size - 2 ? top - SKIRT : tops[(z + 1) * size + x];
            if (west < top) {
               this.step(wx, west, wz, wx, top, wz + 1, -1, 0, 0, sides, material, light, heights);
            }

            if (east < top) {
               this.step(wx + 1, east, wz, wx + 1, top, wz + 1, 1, 0, 0, sides, material, light, heights);
            }

            if (north < top) {
               this.step(wx, north, wz, wx + 1, top, wz, 0, 0, -1, sides, material, light, heights);
            }

            if (south < top) {
               this.step(wx, south, wz + 1, wx + 1, top, wz + 1, 0, 0, 1, sides, material, light, heights);
            }
         }
      }
   }

   /**
    * The water among the steps: one grid with shared corners, reaching under the shores. Overlapping faces would show, as
    * water is transparent. Its cells are those of the first ring, so the two meet corner to corner.
    */
   private void lakes(int[] tops, int size) {
      int cell = NEAR * 4 / GRID;
      int cells = NEAR * 2 / cell;
      int[] ids = new int[(cells + 1) * (cells + 1)];
      java.util.Arrays.fill(ids, -1);
      for (int j = 0; j < cells; j++) {
         for (int i = 0; i < cells; i++) {
            int lowest = Integer.MAX_VALUE;
            for (int z = 0; z < cell; z++) {
               for (int x = 0; x < cell; x++) {
                  lowest = Math.min(lowest, tops[(j * cell + z + 1) * size + i * cell + x + 1]);
               }
            }

            if (lowest < SEA) {
               this.water.quad(this.wet(ids, cells + 1, i, j, cell, NEAR), this.wet(ids, cells + 1, i, j + 1, cell, NEAR),
                  this.wet(ids, cells + 1, i + 1, j + 1, cell, NEAR), this.wet(ids, cells + 1, i + 1, j, cell, NEAR));
            }
         }
      }
   }

   private void box(int x0, int y0, int z0, int x1, int y1, int z1, int material) {
      int colour = colour(material, false);
      this.face(this.land, x0, y1, z0, x1, y1, z1, 0, 1, 0, colour, material, 15);
      this.face(this.land, x0, y0, z0, x0, y1, z1, -1, 0, 0, colour, material, 15);
      this.face(this.land, x1, y0, z0, x1, y1, z1, 1, 0, 0, colour, material, 15);
      this.face(this.land, x0, y0, z0, x1, y1, z0, 0, 0, -1, colour, material, 15);
      this.face(this.land, x0, y0, z1, x1, y1, z1, 0, 0, 1, colour, material, 15);
   }

   private void trees() {
      for (int z = -NEAR; z < NEAR; z += 9) {
         for (int x = -NEAR; x < NEAR; x += 9) {
            int tx = x + (int)(hash(x, z + 1) * 6);
            int tz = z + (int)(hash(x + 1, z) * 6);
            if (Math.abs(tx) < HOLE + 40 && Math.abs(tz) < HOLE + 40 || noise(tx / 130.0F + 40, tz / 130.0F) < 0.55F) {
               continue;
            }

            int ground = Math.round(height(tx + 0.5F, tz + 0.5F));
            if (ground < SEA + 2) {
               continue;
            }

            this.box(tx, ground, tz, tx + 1, ground + 3, tz + 1, WOOD);
            this.box(tx - 2, ground + 3, tz - 2, tx + 3, ground + 5, tz + 3, LEAVES);
            this.box(tx - 1, ground + 5, tz - 1, tx + 2, ground + 7, tz + 2, LEAVES);
         }
      }
   }

   /** The smooth land between the squares of half sides inner and outer. */
   private void ring(float inner, float outer) {
      float cell = outer * 2 / GRID;
      int side = GRID + 1;
      int[] ids = new int[side * side];
      int[] waters = new int[side * side];
      float[] ys = new float[side * side];
      java.util.Arrays.fill(ids, -1);
      java.util.Arrays.fill(waters, -1);
      for (int j = 0; j < side; j++) {
         for (int i = 0; i < side; i++) {
            float x = i * cell - outer;
            float z = j * cell - outer;
            float y = height(x, z);
            // The next ring's points are twice as far apart: no gap between the two.
            if ((j == 0 || j == GRID) && (i & 1) == 1) {
               y = (height(x - cell, z) + height(x + cell, z)) / 2;
            } else if ((i == 0 || i == GRID) && (j & 1) == 1) {
               y = (height(x, z - cell) + height(x, z + cell)) / 2;
            }

            ys[j * side + i] = y;
         }
      }

      for (int j = 0; j < GRID; j++) {
         for (int i = 0; i < GRID; i++) {
            float x = (i + 0.5F) * cell - outer;
            float z = (j + 0.5F) * cell - outer;
            if (Math.abs(x) < inner && Math.abs(z) < inner) {
               continue;
            }

            int a = this.point(ids, ys, side, i, j, cell, outer);
            int b = this.point(ids, ys, side, i, j + 1, cell, outer);
            int c = this.point(ids, ys, side, i + 1, j + 1, cell, outer);
            int d = this.point(ids, ys, side, i + 1, j, cell, outer);
            this.land.quad(a, b, c, d);
            if (inner == NEAR) {
               // Where the smooth land is the higher one, its own edge hangs down to the steps.
               if (x - cell / 2 == inner) {
                  this.hang(a, b, i, j, i, j + 1, ys, side, cell, outer);
               } else if (x + cell / 2 == -inner) {
                  this.hang(d, c, i + 1, j, i + 1, j + 1, ys, side, cell, outer);
               }

               if (z - cell / 2 == inner) {
                  this.hang(a, d, i, j, i + 1, j, ys, side, cell, outer);
               } else if (z + cell / 2 == -inner) {
                  this.hang(b, c, i, j + 1, i + 1, j + 1, ys, side, cell, outer);
               }
            }

            int at = j * side + i;
            if (Math.min(Math.min(ys[at], ys[at + 1]), Math.min(ys[at + side], ys[at + side + 1])) < SEA) {
               this.water.quad(this.wet(waters, side, i, j, cell, outer), this.wet(waters, side, i, j + 1, cell, outer),
                  this.wet(waters, side, i + 1, j + 1, cell, outer), this.wet(waters, side, i + 1, j, cell, outer));
            }
         }
      }
   }

   /** A wall down from the edge between the points p (i0, j0) and q (i1, j1). */
   private void hang(int p, int q, int i0, int j0, int i1, int j1, float[] ys, int side, float cell, float outer) {
      this.land.quad(p, q, this.low(i1, j1, ys, side, cell, outer), this.low(i0, j0, ys, side, cell, outer));
   }

   private int low(int i, int j, float[] ys, int side, float cell, float outer) {
      float y = ys[j * side + i];
      int material = material(y, 1);
      return this.land.vertex(i * cell - outer, y - SKIRT, j * cell - outer, colour(material, false), material, y < SEA ? 8 : 15, 0, 1, 0);
   }

   private int wet(int[] ids, int side, int i, int j, float cell, float outer) {
      int at = j * side + i;
      if (ids[at] < 0) {
         ids[at] = this.water.vertex(i * cell - outer, SEA, j * cell - outer, colour(63, 118, 228, 170), WATER, 15, 0, 1, 0);
      }

      return ids[at];
   }

   private int point(int[] ids, float[] ys, int side, int i, int j, float cell, float outer) {
      int at = j * side + i;
      if (ids[at] >= 0) {
         return ids[at];
      }

      float x = i * cell - outer;
      float z = j * cell - outer;
      float nx = height(x - cell, z) - height(x + cell, z);
      float nz = height(x, z - cell) - height(x, z + cell);
      float ny = 2 * cell;
      float length = (float)Math.sqrt(nx * nx + ny * ny + nz * nz);
      float y = ys[at];
      int material = material(y, ny / length);
      return ids[at] = this.land.vertex(x, y, z, colour(material, false), material, y < SEA ? 8 : 15, nx / length, ny / length, nz / length);
   }
}
