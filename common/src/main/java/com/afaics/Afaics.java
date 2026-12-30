package com.afaics;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** What the whole mod shares: whether it is on, its log, and what it has to tell the player. */
public final class Afaics {
   public static final String ID = "afaics";
   public static final Logger LOG = LoggerFactory.getLogger("AFAICS");
   /** Mods that draw distant land themselves: packs take one at a time, so with one of them ours stays off. */
   private static final String[][] OTHERS = {{"voxy", "Voxy"}, {"distanthorizons", "Distant Horizons"}};
   private static boolean started;
   private static volatile boolean active;
   private static volatile boolean iris;
   private static volatile String other;
   private static final List<Component> SAYING = new ArrayList<>();

   private Afaics() {
   }

   /**
    * Decides whether the mod is on; only the first call counts. It comes from the loader's entry point, or from Iris
    * reading its first pack: NeoForge starts mods later than that.
    */
   public static synchronized void start(Predicate<String> loaded, Path settings) {
      if (started) {
         return;
      }

      started = true;
      iris = loaded.test("iris");
      Settings.load(settings);
      for (String[] mod : OTHERS) {
         if (loaded.test(mod[0])) {
            other = mod[1];
            LOG.warn("AFAICS is off: {} is installed and draws distant land itself. Remove one of the two.", other);
            say("afaics.say.other", other);
            break;
         }
      }

      turn();
   }

   /** Follows the player's setting. */
   public static void turn() {
      active = other == null && Settings.on && !Boolean.getBoolean("afaics.off");
   }

   public static boolean active() {
      return active;
   }

   public static boolean iris() {
      return iris;
   }

   /** Whether Sodium draws the game's chunks. */
   public static boolean sodium() {
      return Sodium.THERE;
   }

   private static final class Sodium {
      static final boolean THERE = there();

      private static boolean there() {
         try {
            Class.forName("net.caffeinemc.mods.sodium.api.config.ConfigEntryPoint", false, Afaics.class.getClassLoader());
            return true;
         } catch (ClassNotFoundException | LinkageError none) {
            return false;
         }
      }
   }

   /** The mod that keeps ours off, or null. */
   public static String other() {
      return other;
   }

   /** A line in the player's chat, as soon as there is a world. Any thread. */
   public static void say(String key, Object... with) {
      synchronized (SAYING) {
         if (SAYING.size() < 5) {
            SAYING.add(Component.translatable(key, with));
         }
      }
   }

   /** The next line for the chat, or null. */
   public static Component said() {
      synchronized (SAYING) {
         return SAYING.isEmpty() ? null : SAYING.removeFirst();
      }
   }
}
