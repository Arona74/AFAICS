package com.afaics.render;

import com.afaics.Afaics;
import com.afaics.platform.Mc;
import java.lang.reflect.Field;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.LocalSectionIndex;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;

/** The sections the game draws in this very frame: having one ready, it draws it a little later only. */
final class Drawn {
   interface Sink {
      void section(int x, int y, int z);
   }

   private static boolean unknown;

   private Drawn() {
   }

   /** Names them all; false: they cannot be known (another Sodium). */
   static boolean each(Sink sink) {
      if (unknown) {
         return false;
      }

      if (!Afaics.sodium()) {
         Mc.drawn(sink::section);
         return true;
      }

      try {
         Sodium.each(sink);
         return true;
      } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
         unknown = true;
         Afaics.LOG.warn("Sodium's drawn chunks cannot be read; ours are taken away a moment after its are ready: {}", failure.toString());
         return false;
      }
   }

   /** Apart, for Sodium's classes. */
   private static final class Sodium {
      private static Field manager;

      static void each(Sink sink) throws ReflectiveOperationException {
         SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
         if (renderer == null) {
            return;
         }

         if (manager == null) {
            Field field = SodiumWorldRenderer.class.getDeclaredField("renderSectionManager");
            field.setAccessible(true);
            manager = field;
         }

         RenderSectionManager sections = (RenderSectionManager)manager.get(renderer);
         if (sections == null) {
            return;
         }

         var lists = sections.getRenderLists().iterator(false);
         while (lists.hasNext()) {
            var list = lists.next();
            var region = list.getRegion();
            var each = list.sectionsWithGeometryIterator(false);
            while (each != null && each.hasNext()) {
               int at = each.nextByteAsInt();
               sink.section(region.getChunkX() + LocalSectionIndex.unpackX(at), region.getChunkY() + LocalSectionIndex.unpackY(at), region.getChunkZ() + LocalSectionIndex.unpackZ(at));
            }
         }
      }
   }
}
