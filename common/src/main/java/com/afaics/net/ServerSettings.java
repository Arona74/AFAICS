package com.afaics.net;

import com.afaics.Afaics;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * What a server's owner chose: config/afaics-server.properties, written at the first start.
 *
 * @param threads that make far land, 0: a quarter of the processor's, 4 at most
 * @param player kilobytes a second to one player
 * @param all kilobytes a second to all of them
 * @param keepBlocks whether generated blocks are kept on disk, for the next player
 * @param quality the finest a player may have, 1 (medium) to 3 (ultra)
 */
record ServerSettings(boolean on, int threads, int player, int all, boolean keepBlocks, int quality) {
   static ServerSettings load(Path folder) {
      Path file = folder.resolve("afaics-server.properties");
      Properties all = new Properties();
      if (Files.exists(file)) {
         try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            all.load(in);
         } catch (IOException | IllegalArgumentException failure) {
            Afaics.LOG.warn("The server's settings could not be read: they are as at first", failure);
            all.clear();
         }
      }

      ServerSettings settings = new ServerSettings(!"false".equals(all.getProperty("on")), number(all, "threads", 0, 0, 64), number(all, "playerKBps", 2048, 16, 1 << 20),
         number(all, "totalKBps", 8192, 16, 1 << 20), !"false".equals(all.getProperty("keepBlocks")), Math.clamp(com.afaics.Quality.named(all.getProperty("quality"), 2), 1, 3));
      if (!Files.exists(file)) {
         all.setProperty("on", String.valueOf(settings.on));
         all.setProperty("threads", String.valueOf(settings.threads));
         all.setProperty("playerKBps", String.valueOf(settings.player));
         all.setProperty("totalKBps", String.valueOf(settings.all));
         all.setProperty("keepBlocks", String.valueOf(settings.keepBlocks));
         all.setProperty("quality", com.afaics.Quality.name(settings.quality));
         try {
            Files.createDirectories(folder);
            try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
               all.store(out, "AFAICS on a server: far land for players who have it too. threads: 0 = a quarter of the processor's, 4 at most; KBps: kilobytes a second; keepBlocks: blocks made for one player are kept on disk for the next; quality: the finest a player may have, medium, high or ultra (several times the work)");
            }
         } catch (IOException failure) {
            Afaics.LOG.warn("The server's settings could not be written", failure);
         }
      }

      return settings;
   }

   private static int number(Properties all, String name, int usual, int least, int most) {
      try {
         return Math.clamp(Integer.parseInt(all.getProperty(name, String.valueOf(usual)).trim()), least, most);
      } catch (NumberFormatException wrong) {
         return usual;
      }
   }

   int crew() {
      return this.threads > 0 ? this.threads : Math.clamp(Runtime.getRuntime().availableProcessors() / 4, 1, 4);
   }
}
