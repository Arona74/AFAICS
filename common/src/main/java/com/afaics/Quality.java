package com.afaics;

import com.afaics.api.SurfaceTile;
import com.afaics.surface.Levels;

/**
 * How finely the far land is shaped. A world keeps the one it was opened with.
 *
 * @param points of the surface kept a level and side (a power of two: a point's place is its position, wrapped)
 * @param near blocks up to which there are single blocks
 * @param large blocks up to which there are those twice as large; 0: none
 */
public record Quality(int points, int near, int large) {
   public static final Quality LOW = new Quality(512, 450, 0);
   public static final Quality MEDIUM = new Quality(1024, 640, 1200);
   public static final Quality HIGH = new Quality(1024, 880, 1660);
   public static final Quality ULTRA = new Quality(2048, 1200, 3000);
   private static final Quality[] ALL = {LOW, MEDIUM, HIGH, ULTRA};
   /** The place in the settings of one that is none of those. */
   public static final int CUSTOM = ALL.length;
   private static final String[] NAMES = {"low", "medium", "high", "ultra", "custom"};
   /** What the pages let one choose. */
   public static final int[] NEARS = {320, 450, 640, 880, 1200, 1600};
   public static final int[] LARGES = {0, 1200, 1660, 2200, 3000};
   /** Large blocks are worth it from this many past the single ones. */
   private static final int WORTH = 240;

   /** 0 to 3. */
   public static Quality preset(int which) {
      return ALL[which];
   }

   /** Which of the presets it is, or {@link #CUSTOM}. */
   public int which() {
      for (int i = 0; i < ALL.length; i++) {
         if (ALL[i].equals(this)) {
            return i;
         }
      }

      return CUSTOM;
   }

   public static String name(int which) {
      return NAMES[which];
   }

   /** The place of this name, or usual. */
   public static int named(String name, int usual) {
      for (int i = 0; i < NAMES.length; i++) {
         if (NAMES[i].equalsIgnoreCase(name == null ? "" : name.trim())) {
            return i;
         }
      }

      return usual;
   }

   /** As it can be: blocks lie on the surface's finest level, so none go further than that. */
   public Quality possible() {
      int most = this.reach() * Levels.spacing(0) - 132;
      int near = Math.min(this.near, most);
      int large = Math.min(this.large, most);
      return new Quality(this.points, near, large < near + WORTH ? 0 : large);
   }

   /** The same, or less where the other has less. */
   public Quality within(Quality most) {
      return new Quality(Math.min(this.points, most.points), Math.min(this.near, most.near), Math.min(this.large, most.large)).possible();
   }

   public Quality withoutLarge() {
      return new Quality(this.points, this.near, 0);
   }

   // ---- the surface ----

   /** Tiles a side kept per level. */
   public int kept() {
      return this.points / SurfaceTile.CELLS;
   }

   /** Tiles a side drawn: two fewer, so that every one has its far edge, and an even number, to line up with the next level. */
   public int drawn() {
      return this.kept() - 2;
   }

   /** Points from the camera to where a level has taken the next one's shape, however the camera stands in its square. */
   public int reach() {
      return (this.drawn() / 2 - 1) * SurfaceTile.CELLS;
   }

   /** Points from the camera to where it begins to. */
   public int blend() {
      return this.reach() * 9 / 14;
   }

   /** The same for the finest one, on which blocks lie until about here. */
   public int blendFinest() {
      return this.reach() - 44;
   }

   /** How many levels go this far ({@link Settings#distance}): with half the points one more. */
   public int levels(int distance) {
      return distance + Integer.numberOfTrailingZeros(1024) - Integer.numberOfTrailingZeros(this.points);
   }

   /** How far the last of so many levels reaches, in blocks. */
   public int blocks(int levels) {
      return this.reach() * Levels.spacing(levels - 1);
   }

   /** The first tile drawn of a level with the camera at this block: always even. */
   public int first(int level, double camera) {
      return 2 * ((int)Math.floor(camera / (2 * Levels.size(level))) - this.drawn() / 4);
   }

   // ---- the blocks ----

   /** From here to {@link #near} the single blocks turn into the surface, where there are no large ones. */
   public int sinks() {
      return this.near * 8 / 11;
   }

   /** Up to here the blocks are the single ones; from here on the large, where there are any. */
   public int change() {
      return this.near - 80;
   }

   /** Tiles nearer than this need not be exact: the blocks say more. */
   public int covered() {
      return this.near - 120;
   }
}
