package com.afaics.near;

import java.util.List;

/**
 * The faces of a square of {@link Near#CELL} x {@link Near#CELL} blocks, all heights, in sections as high. A face is 8 bytes:
 * from the lowest bit x, y, z in its section (5 each), its direction (3), its width and height less one (4, 5), the sky's
 * light (4), then its look (16); the last 16 are left for the section's number on the graphics card.
 */
public final class CellMesh {
   /** Directions: towards lower and higher x, y, z. */
   public static final int SIDES = 6;

   /** y: the section's, in {@link Near#CELL}s. from: where each direction begins in faces, and the end. */
   public record Section(int y, long[] faces, int[] from, long[] water) {
   }

   /** Its blocks, and it, are twice as large ({@link Halves}). */
   public final boolean half;
   public final int x;
   public final int z;
   public final List<Section> sections;
   /** Which of its 2 x 2 chunks there are, z * 2 + x. */
   public final boolean[] chunks;
   /** For each of them, the lowest and highest section (16 blocks) with faces; higher than the highest: none. */
   public final int[] low;
   public final int[] high;

   CellMesh(boolean half, int x, int z, List<Section> sections, boolean[] chunks, int[] low, int[] high) {
      this.half = half;
      this.x = x;
      this.z = z;
      this.sections = sections;
      this.chunks = chunks;
      this.low = low;
      this.high = high;
   }
}
