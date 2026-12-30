package com.afaics.api;

/** Makes the blocks of near far land, where the player has not been; see {@link FarLand#blocks}. */
public interface BlockLand {
   /** Changes when it would make other land than before (its version, its settings): what is kept on disk is then made again. */
   String version();

   /** Fills the chunks the tile wants. Called from several threads at once; what it throws is logged and the tile left out. */
   void make(BlockTile tile);

   /**
    * Another number once tile (x, z) may have chunks that it did not have before: it is then asked for again. 0: what is not
    * there now never comes.
    */
   default long stamp(int x, int z) {
      return 0;
   }
}
