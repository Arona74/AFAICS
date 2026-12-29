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
   private static Path file;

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
   }

   private static int number(Properties all, String name, int usual, int least, int most) {
      try {
         return Math.clamp(Integer.parseInt(all.getProperty(name, String.valueOf(usual)).trim()), least, most);
      } catch (NumberFormatException wrong) {
         return usual;
      }
   }

   public static void save() {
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
      try {
         Files.createDirectories(file.getParent());
         try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            all.store(out, "AFAICS. distance: 3 (7,000 blocks) to 6 (57,000); grass: blocks, 0 to 256; threads: 0 = half of the processor's");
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
