package com.afaics.api;

/** What makes one dimension's far land; opened by a {@link FarLands.Source}. */
public interface FarLand {
   /** Whether it can work yet; asked again until it can. */
   default boolean ready() {
      return true;
   }

   /** Fills the tile. Called from several threads at once; what it throws is logged and the tile left out. */
   void make(SurfaceTile tile);

   /**
    * Fills a tile of the finest level as exactly as can be, slower than {@link #make}: asked for once all land is there, the
    * nearest first, and kept on disk. Its kinds must be of one block each (tall: any height; {@link SurfaceTile#trees} says
    * how high). False: {@link #make}'s is the best there is.
    */
   default boolean exact(SurfaceTile tile) {
      return false;
   }

   /**
    * The same, and all blocks of the tile's 8 x 8 chunks from the same work: {@link BlockTile#x} and z are the tile's. False:
    * it cannot, {@link #exact(SurfaceTile)} is asked.
    */
   default boolean exact(SurfaceTile tile, BlockTile blocks) {
      return false;
   }

   /**
    * Whether a place's land comes from work for a large piece of country around it (some 10,000 blocks), of which only a few
    * are kept: far tiles are then asked in rings, one direction after the other, instead of the roughest first everywhere.
    */
   default boolean sweep() {
      return false;
   }

   /** With {@link #sweep}: tiles near this place are asked soon. Called beside {@link #make}, from the same threads. */
   default void ahead(int x, int z) {
   }

   /** What makes the blocks up to about 1,000 blocks away, or null: only chunks the player has seen are shown there. */
   default BlockLand blocks() {
      return null;
   }

   /** Progress for the log and the debug screen, or empty. */
   default String report() {
      return "";
   }

   /** The world is left: no call follows. */
   default void close() {
   }
}
