package com.afaics.api;

import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;

/** A square of {@link #SIZE} x {@link #SIZE} chunks to fill with blocks. Used by one thread at a time. */
public interface BlockTile {
   int SIZE = 8;

   /** Its place, in tiles: its first chunk is x * SIZE, z * SIZE. */
   int x();

   int z();

   /** Whether this chunk (its position in the world) is still to be made. */
   boolean wanted(int chunkX, int chunkZ);

   /** The number of a block to give in {@link #section}; 0: air. */
   int block(BlockState state);

   int biome(Holder<Biome> biome);

   /**
    * 16 x 16 x 16 blocks, copied. Only the sections around the surface are needed: under the lowest one given the chunk is
    * solid, over the highest it is air.
    *
    * @param blocks numbers of {@link #block}, at y << 8 | z << 4 | x
    * @param sky the sky's light in each, 0 to 15, at the same places
    * @param biomes numbers of {@link #biome} for each 4 x 4 x 4 blocks, at y << 4 | z << 2 | x
    */
   void section(int chunkX, int sectionY, int chunkZ, int[] blocks, byte[] sky, int[] biomes);

   /** All sections of the chunk were given. real: they are the world's own blocks, not a likeness: nothing generated replaces them. */
   void done(int chunkX, int chunkZ, boolean real);
}
