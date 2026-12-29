package com.afaics;

import com.afaics.surface.Levels;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** What the player chose: config/afaics.properties. (The -Dafaics... properties win over it: tests.) */
public final class Settings {
   /** Levels of the surface, 3 to {@link Levels#MOST}: each one more doubles the distance. */
   public static volatile int levels = Levels.MOST;
   public static volatile boolean on = true;
   /** Blocks of 2 past the single ones. */
   public static volatile boolean large = true;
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
   /** What the pages let one choose of those two. */
   public static final int[] HAZES = {0, 160_000, 80_000, 48_000, 32_000, 24_000, 16_000, 12_000, 8_000};
   public static final int[] CURVES = {0, 100, 200, 300, 500, 750, 1_000, 1_500, 2_000, 3_000, 5_000, 10_000};
   private static Path file;
   /** As they are in the file. */
   private static State kept;

   /** All of them at one time. */
   public record State(boolean on, int levels, boolean large, int grass, int threads, boolean progress, int haze, int curve) {
      public static State now() {
         return new State(Settings.on, Settings.levels, Settings.large, Settings.grass, Settings.threads, Settings.progress, Settings.haze, Settings.curve);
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
      large = !"false".equals(all.getProperty("largeBlocks"));
      progress = !"false".equals(all.getProperty("progress"));
      levels = number(all, "distance", Levels.MOST, 3, Levels.MOST);
      grass = number(all, "grass", 128, 0, 256);
      threads = number(all, "threads", 0, 0, 64);
      haze = number(all, "haze", 80_000, 0, 1_000_000);
      curve = number(all, "curve", 0, 0, 10_000);
      kept = State.now();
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
      all.setProperty("largeBlocks", String.valueOf(large));
      all.setProperty("progress", String.valueOf(progress));
      all.setProperty("distance", String.valueOf(levels));
      all.setProperty("grass", String.valueOf(grass));
      all.setProperty("threads", String.valueOf(threads));
      all.setProperty("haze", String.valueOf(haze));
      all.setProperty("curve", String.valueOf(curve));
      try {
         Files.createDirectories(file.getParent());
         try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            all.store(out, "AFAICS. distance: 3 (7,000 blocks) to 6 (57,000); grass: blocks, 0 to 256; threads: 0 = half of the processor's; haze: blocks to where land melts into the sky, 0 = none; curve: percent of the Earth's, 0 to 10000");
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

   public static boolean halves() {
      return large && !"false".equals(System.getProperty("afaics.halves"));
   }
}
