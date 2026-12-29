package com.afaics;

import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** What the whole mod shares: whether it is on, and its log. */
public final class Afaics {
   public static final String ID = "afaics";
   public static final Logger LOG = LoggerFactory.getLogger("AFAICS");
   /** Mods that draw distant land themselves: packs take one at a time, so with one of them ours stays off. */
   private static final String[] OTHERS = {"voxy", "distanthorizons"};
   private static boolean started;
   private static volatile boolean active;
   private static volatile boolean iris;

   private Afaics() {
   }

   /**
    * Decides whether the mod is on; only the first call counts. It comes from the loader's entry point, or from Iris
    * reading its first pack: NeoForge starts mods later than that.
    */
   public static synchronized void start(Predicate<String> loaded) {
      if (started) {
         return;
      }

      started = true;
      iris = loaded.test("iris");
      for (String other : OTHERS) {
         if (loaded.test(other)) {
            LOG.warn("AFAICS is off: {} is installed and draws distant land itself. Remove one of the two.", other);
            return;
         }
      }

      active = !Boolean.getBoolean("afaics.off");
   }

   public static boolean active() {
      return active;
   }

   public static boolean iris() {
      return iris;
   }
}
