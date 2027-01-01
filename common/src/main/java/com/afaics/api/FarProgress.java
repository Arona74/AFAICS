package com.afaics.api;

import java.util.List;

/** How much of the far land around the player is there, for a mod that shows it. The render thread's. */
public final class FarProgress {
   /** What a part is made of. */
   public enum Kind {
      /** Single blocks, the nearest. */
      BLOCKS,
      /** The surface past them made exact, and the larger blocks that come with it. */
      EXACT,
      /** All of the surface, as first made: far quicker, and there before the others. */
      FAR
   }

   /**
    * @param blocks how far it reaches
    * @param done how much of total is there: chunks, for {@link Kind#FAR} tiles of very different sizes
    */
   public record Part(Kind kind, int blocks, long done, long total) {
   }

   /** Within this time of {@link #parts} the caller is taken to show them. */
   private static final long SHOWN = 1_000_000_000L;
   private static long asked;

   private FarProgress() {
   }

   /** The parts this world has, the nearest first; none without far land. Who asks shows them: meanwhile our own line stays away. */
   public static List<Part> parts() {
      asked = System.nanoTime();
      return com.afaics.render.FarRender.parts();
   }

   /** Whether what makes the land cannot work yet. */
   public static boolean waiting() {
      return com.afaics.render.FarRender.waiting();
   }

   /** Whether another mod shows all this now. */
   public static boolean shown() {
      return asked != 0 && System.nanoTime() - asked < SHOWN;
   }
}
