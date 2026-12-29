package com.afaics.api;

import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.BambooStalkBlock;
import net.minecraft.world.level.block.ChorusFlowerBlock;
import net.minecraft.world.level.block.ChorusPlantBlock;
import net.minecraft.world.level.block.HugeMushroomBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A kind of place ("gentle taiga between 96 and 128"): the blocks its ground is made of and how much of each. No colours:
 * the player's game works them out from its own textures. Keep one object per kind, tiles are painted by it; its blocks may
 * change later, and every tile with it is then painted again.
 */
public final class GroundKind {
   /**
    * One of its blocks.
    *
    * @param top the block on the ground
    * @param side what a slope of it shows: the block itself or the one below
    * @param share its part of the ground; they need not add up to 1. A tree's: how much of the land its crowns cover, to 1
    * @param tall {@link #PLANTS}: small plants, share says how many of these blocks stand on a block of ground on average;
    *    0: ground; more: trees, whose crowns stand this many blocks over the ground on average
    */
   public record Part(BlockState top, BlockState side, Holder<Biome> biome, float share, float tall) {
      public Part(BlockState top, BlockState side, Holder<Biome> biome, float share) {
         this(top, side, biome, share, 0);
      }
   }

   /** {@link Part#tall} of grass, flowers and other small plants on the ground. */
   public static final float PLANTS = -1;
   /** The share of a kind that is only small plants, given to a tile with weights: 1 is this many blocks of them on each block of ground. */
   public static final float MOST_PLANTS = 2;
   private volatile List<Part> parts = List.of();

   public List<Part> parts() {
      return this.parts;
   }

   public void parts(List<Part> parts) {
      this.parts = List.copyOf(parts);
   }

   /** Part of a tree or another tall plant: it stands on the ground and is not the ground. */
   public static boolean tree(BlockState state) {
      return state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS) || state.getBlock() instanceof HugeMushroomBlock || state.getBlock() instanceof BambooStalkBlock
         || state.getBlock() instanceof ChorusPlantBlock || state.getBlock() instanceof ChorusFlowerBlock;
   }
}
