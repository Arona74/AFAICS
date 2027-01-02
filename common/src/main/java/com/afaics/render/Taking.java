package com.afaics.render;

import com.afaics.near.Names;
import com.afaics.near.Near;
import com.afaics.near.Packed;
import it.unimi.dsi.fastutil.longs.Long2IntLinkedOpenHashMap;
import java.util.Arrays;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.levelgen.Heightmap;

/** Takes the chunks the game shows for the near land, when they come and when they change. The game's thread only. */
final class Taking {
   /** Ticks from a chunk's first change to its taking: many changes, and its light, come together. */
   private static final int WAIT = 8;
   private static final int A_TICK = 24;
   private final ClientLevel level;
   private final Near near;
   /** Chunks to take, and since which tick, oldest first. */
   private final Long2IntLinkedOpenHashMap changed = new Long2IntLinkedOpenHashMap();
   private int tick;

   Taking(ClientLevel level, Near near) {
      this.level = level;
      this.near = near;
   }

   private static long key(int x, int z) {
      return x & 0xFFFFFFFFL | (long)z << 32;
   }

   private static long key(LevelChunk chunk) {
      return key(chunk.getPos().getMinBlockX() >> 4, chunk.getPos().getMinBlockZ() >> 4);
   }

   void changed(int x, int z) {
      this.changed.putIfAbsent(key(x, z), this.tick);
   }

   void tick() {
      this.tick++;
      for (int n = 0; n < A_TICK && !this.changed.isEmpty() && this.tick - this.changed.get(this.changed.firstLongKey()) >= WAIT; n++) {
         long key = this.changed.firstLongKey();
         this.changed.removeFirstInt();
         LevelChunk chunk = this.level.getChunkSource().getChunk((int)key, (int)(key >> 32), false);
         if (chunk != null && this.lit(chunk)) {
            this.take(chunk);
         } else if (chunk != null) {
            this.changed.put(key, this.tick);
         }
      }
   }

   /** The game lets go of the chunk: what is new in it now or never. */
   void leaving(LevelChunk chunk) {
      if (this.changed.containsKey(key(chunk))) {
         this.changed.remove(key(chunk));
         if (this.lit(chunk)) {
            this.take(chunk);
         }
      }
   }

   /**
    * Whether the chunk's light has come: it does so after its blocks, later still while many chunks come. Without it the air
    * over the ground would be kept as dark, which is as solid.
    */
   private boolean lit(LevelChunk chunk) {
      if (!this.level.dimensionType().hasSkyLight()) {
         return true;
      }

      int first = chunk.getSectionYFromSectionIndex(0);
      DataLayer[] light = new DataLayer[chunk.getSectionsCount()];
      boolean any = false;
      boolean empty = true;
      for (int s = 0; s < light.length; s++) {
         light[s] = this.level.getLightEngine().getLayerListener(LightLayer.SKY).getDataLayerData(SectionPos.of(chunk.getPos(), first + s));
         any |= light[s] != null;
         empty &= chunk.getSection(s).hasOnlyAir();
      }

      int dark = 0;
      for (int column = 0; column < 256; column++) {
         int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, column & 15, column >> 4) + 1;
         int s = (y >> 4) - first;
         dark += s >= 0 && s < light.length && light[s] != null && light[s].get(column & 15, y & 15, column >> 4) < 15 ? 1 : 0;
      }

      return empty || any && dark <= 64;
   }

   private void take(LevelChunk chunk) {
      LevelChunkSection[] sections = chunk.getSections();
      int count = sections.length;
      int first = chunk.getSectionYFromSectionIndex(0);
      @SuppressWarnings("unchecked")
      PalettedContainer<BlockState>[] states = new PalettedContainer[count];
      @SuppressWarnings("unchecked")
      PalettedContainerRO<Holder<Biome>>[] biomes = new PalettedContainerRO[count];
      DataLayer[] light = new DataLayer[count];
      ChunkPos pos = chunk.getPos();
      boolean sky = this.level.dimensionType().hasSkyLight();
      int[] tops = new int[256];
      int lowest = Integer.MAX_VALUE;
      for (int column = 0; column < 256; column++) {
         tops[column] = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, column & 15, column >> 4);
         lowest = Math.min(lowest, tops[column]);
      }

      // Far under the lowest top, where no light comes: not needed.
      int from = 0;
      for (int s = 0; s < count; s++) {
         DataLayer layer = sky ? this.level.getLightEngine().getLayerListener(LightLayer.SKY).getDataLayerData(SectionPos.of(pos, first + s)) : null;
         if (from == s && sky && (layer == null || layer.isEmpty()) && (first + s + 1) * 16 < Packed.deep(lowest, this.level.getSeaLevel())) {
            from = s + 1;
            continue;
         }

         light[s] = layer == null ? null : layer.copy();
         if (!sections[s].hasOnlyAir()) {
            states[s] = sections[s].getStates().copy();
            biomes[s] = sections[s].getBiomes();
         }
      }

      int start = from;
      this.near.take(pos.getMinBlockX() >> 4, pos.getMinBlockZ() >> 4, (maker, names) -> fill(maker, names, first, start, states, biomes, light, tops, sky));
   }

   private static void fill(Packed.Maker maker, Names names, int first, int from, PalettedContainer<BlockState>[] states, PalettedContainerRO<Holder<Biome>>[] biomes,
      DataLayer[] light, int[] tops, boolean sky) {
      int[] blocks = new int[4096];
      byte[] lights = new byte[4096];
      int[] places = new int[64];
      int last = states.length - 1;
      while (last > from && states[last] == null) {
         last--;
      }

      for (int s = from; s <= last; s++) {
         Arrays.fill(places, 0);
         if (states[s] == null) {
            Arrays.fill(blocks, Names.AIR);
         } else {
            BlockState before = null;
            int number = 0;
            for (int i = 0; i < 4096; i++) {
               BlockState state = states[s].get(i & 15, i >> 8, i >> 4 & 15);
               if (state != before) {
                  before = state;
                  number = names.of(state);
               }

               blocks[i] = number;
            }

            for (int c = 0; c < 64; c++) {
               places[c] = names.of(biomes[s].get(c & 3, c >> 4, c >> 2 & 3));
            }
         }

         for (int i = 0; i < 4096; i++) {
            // Light that is not there: full over the ground, none under it.
            lights[i] = !sky ? 15 : light[s] != null ? (byte)light[s].get(i & 15, i >> 8, i >> 4 & 15) : (byte)((first + s) * 16 + (i >> 8) >= tops[i & 255] ? 15 : 0);
         }

         maker.section(first + s, blocks, lights, places);
      }
   }
}
