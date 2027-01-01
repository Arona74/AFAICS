package com.afaics;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** What the player chose: config/afaics.properties. (The -Dafaics... properties win over it: tests.) */
public final class Settings {
   /** How far the land goes, {@link #NEAREST} to {@link #FURTHEST}: each step doubles it. */
   public static volatile int distance = 6;
   public static final int NEAREST = 3;
   public static final int FURTHEST = 6;
   /** The preset, or {@link Quality#CUSTOM}. The three after it are always its own. */
   public static volatile int quality = 2;
   /** Blocks up to which there are single blocks, and those of 2 (0: none). */
   public static volatile int near = Quality.HIGH.near();
   public static volatile int large = Quality.HIGH.large();
   /** The surface's points: 0 half as many a side, 1 the usual, 2 twice. */
   public static volatile int surface = 1;
   public static volatile boolean on = true;
   /** Width of the ring of real grass past the game's chunks, in blocks; 0: none. */
   public static volatile int grass = 128;
   /** 0: half of the processor's. */
   public static volatile int threads;
   /** Whether the screen says how much of the far land is there while it comes. */
   public static volatile boolean progress = true;
   /** Without a shader pack: blocks to where land has all but melted into the sky; 0: no haze. */
   public static volatile int haze = 80_000;
   /** How the far land bends down with distance, in percent of the Earth's curve; 0: flat. */
   public static volatile int curve;
   /** What the pages let one choose of those two (they say chunks: 10,000 down to 32). */
   public static final int[] HAZES = {0, 160_000, 80_000, 48_000, 32_000, 24_000, 16_000, 12_000, 8_000, 6_400, 4_800, 3_200, 2_400, 1_600, 1_024, 512};
   public static final int[] CURVES = {0, 100, 200, 300, 500, 750, 1_000, 1_500, 2_000, 3_000, 5_000, 10_000};
   private static Path file;
   /** As they are in the file. */
   private static State kept;

   /** All of them at one time. */
   public record State(boolean on, int distance, int quality, int near, int large, int surface, int grass, int threads, boolean progress, int haze, int curve) {
      public static State now() {
         return new State(Settings.on, Settings.distance, Settings.quality, Settings.near, Settings.large, Settings.surface, Settings.grass, Settings.threads, Settings.progress, Settings.haze, Settings.curve);
      }

      private boolean shaped(State other) {
         return this.near == other.near && this.large == other.large && this.surface == other.surface;
      }
   }

   private Settings() {
   }

   static void load(Path folder) {
      file = folder.resolve("afaics.properties");
      Properties all = new Properties();
      if (Files.exists(file)) {
         try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            all.load(in);
         } catch (IOException | IllegalArgumentException failure) {
            Afaics.LOG.warn("The settings could not be read: they are as at first", failure);
            all.clear();
         }
      }

      on = !"false".equals(all.getProperty("on"));
      progress = !"false".equals(all.getProperty("progress"));
      distance = number(all, "distance", FURTHEST, NEAREST, FURTHEST);
      quality = Quality.named(System.getProperty("afaics.quality", all.getProperty("quality")), 2);
      near = number(all, "blocks", Quality.HIGH.near(), 320, 1600);
      large = number(all, "largeBlocks", Quality.HIGH.large(), 0, 3000);
      surface = number(all, "surface", 1, 0, 2);
      if ("false".equals(all.getProperty("largeBlocks"))) {
         // (Before there were presets there was only this one.)
         quality = Quality.CUSTOM;
         large = 0;
      }

      shape();
      grass = number(all, "grass", 128, 0, 256);
      threads = number(all, "threads", 0, 0, 64);
      haze = number(all, "haze", 80_000, 0, 1_000_000);
      curve = number(all, "curve", 0, 0, 10_000);
      kept = State.now();
   }

   /** The preset's own values. */
   private static void shape() {
      if (quality != Quality.CUSTOM) {
         Quality preset = Quality.preset(quality);
         near = preset.near();
         large = preset.large();
         surface = Integer.numberOfTrailingZeros(preset.points()) - 9;
      }
   }

   /** After a page changed some: a preset brings its values, and other values make it {@link Quality#CUSTOM}. */
   public static void settle() {
      State now = State.now();
      if (now.quality == kept().quality && !now.shaped(kept())) {
         quality = new Quality(512 << surface, near, large).which();
      }

      shape();
   }

   /** What the player wants. */
   public static Quality quality() {
      return new Quality(512 << surface, near, "false".equals(System.getProperty("afaics.halves")) ? 0 : large).possible();
   }

   /** How far the land goes, in blocks. */
   public static int reach() {
      return reach(State.now());
   }

   public static int reach(State state) {
      Quality quality = new Quality(512 << state.surface, state.near, state.large);
      return quality.blocks(quality.levels(state.distance));
   }

   /** Which of the choices is nearest to what is set. */
   public static int nearest(int[] choices, int value) {
      int best = 0;
      for (int i = 0; i < choices.length; i++) {
         // (0 is off: never near anything.)
         best = value > 0 && choices[i] > 0 && (choices[best] == 0 || Math.abs(choices[i] - value) < Math.abs(choices[best] - value)) ? i : best;
      }

      return best;
   }

   private static int number(Properties all, String name, int usual, int least, int most) {
      try {
         return Math.clamp(Integer.parseInt(all.getProperty(name, String.valueOf(usual)).trim()), least, most);
      } catch (NumberFormatException wrong) {
         return usual;
      }
   }

   /** As they were when last saved or read. */
   public static State kept() {
      return kept == null ? State.now() : kept;
   }

   public static void save() {
      kept = State.now();
      if (file == null) {
         return;
      }

      Properties all = new Properties();
      all.setProperty("on", String.valueOf(on));
      all.setProperty("quality", Quality.name(quality));
      all.setProperty("blocks", String.valueOf(near));
      all.setProperty("largeBlocks", String.valueOf(large));
      all.setProperty("surface", String.valueOf(surface));
      all.setProperty("progress", String.valueOf(progress));
      all.setProperty("distance", String.valueOf(distance));
      all.setProperty("grass", String.valueOf(grass));
      all.setProperty("threads", String.valueOf(threads));
      all.setProperty("haze", String.valueOf(haze));
      all.setProperty("curve", String.valueOf(curve));
      try {
         Files.createDirectories(file.getParent());
         try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            all.store(out, "AFAICS. All lengths here are in blocks (the settings page says chunks, of 16). distance: 3 (7,000 blocks) to 6 (57,000); quality: low, medium, high, ultra or custom, only custom uses the next three; blocks: up to where there are single blocks, 320 to 1600; largeBlocks: the same for blocks of 2, 0 = none; surface: points of the smooth land, 0 to 2; grass: blocks, 0 to 256; threads: 0 = half of the processor's; haze: blocks to where land melts into the sky, 0 = none; curve: percent of the Earth's, 0 to 10000");
         }
      } catch (IOException failure) {
         Afaics.LOG.error("The settings could not be saved", failure);
      }
   }

   public static int crew() {
      int half = Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 8);
      return Integer.getInteger("afaics.threads", threads > 0 ? threads : half);
   }

   public static int meadow() {
      return Integer.getInteger("afaics.meadow", grass);
   }
}
