package com.afaics.api;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.server.level.ServerLevel;

/** Where other mods give AFAICS their far land. */
public final class FarLands {
   /** A mod that makes far land for some worlds. */
   @FunctionalInterface
   public interface Source {
      /** This dimension's far land, or null: not one of its worlds. */
      FarLand open(ServerLevel level);
   }

   private static final List<Source> SOURCES = new CopyOnWriteArrayList<>();

   private FarLands() {
   }

   /** Any time before a world is opened. The first source that answers for a dimension makes it. */
   public static void register(Source source) {
      SOURCES.add(source);
   }

   public static FarLand open(ServerLevel level) {
      for (Source source : SOURCES) {
         FarLand land = source.open(level);
         if (land != null) {
            return land;
         }
      }

      return null;
   }
}
