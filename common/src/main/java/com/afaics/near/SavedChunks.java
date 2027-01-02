package com.afaics.near;

import com.afaics.Afaics;
import com.afaics.api.BlockLand;
import com.afaics.api.BlockTile;
import com.afaics.mixin.ChunkMapAccessor;
import com.afaics.platform.Keys;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;

/**
 * The near blocks of a world nothing makes far land for: the finished chunks the game has saved, also from before this mod
 * was there, and those it still holds in memory: around a player it saves them late, often only when the world is closed.
 * Nothing is ever written to the world's files.
 */
public final class SavedChunks implements BlockLand {
   /** Minecraft 1.18: chunks saved before are laid out differently. */
   private static final int OLDEST = 2860;
   /** Where the chunks are, 4 bytes each, then when they were written. */
   private static final int HEADER = 8192;
   private final ServerLevel level;
   private final Path folder;
   private final HolderLookup<net.minecraft.world.level.block.Block> blocks;
   private final HolderLookup.RegistryLookup<Biome> biomes;
   private volatile boolean failed;
   /** Chunks that were not finished, and when they had been written: not read again until they are written again. */
   private final java.util.Map<Long, Integer> unfinished = new java.util.concurrent.ConcurrentHashMap<>();

   public SavedChunks(ServerLevel level) {
      this.level = level;
      this.folder = DimensionType.getStorageFolder(level.dimension(), level.getServer().getWorldPath(LevelResource.ROOT)).resolve("region");
      this.blocks = level.registryAccess().lookupOrThrow(Registries.BLOCK);
      this.biomes = level.registryAccess().lookupOrThrow(Registries.BIOME);
   }

   @Override
   public String version() {
      return "saved";
   }

   private Path file(int tileX, int tileZ) {
      return this.folder.resolve("r." + (tileX * BlockTile.SIZE >> 5) + "." + (tileZ * BlockTile.SIZE >> 5) + ".mca");
   }

   /** Changes when the game writes there, and with the number of finished chunks it holds. */
   @Override
   public long stamp(int x, int z) {
      int held = 0;
      for (int c = 0; c < BlockTile.SIZE * BlockTile.SIZE; c++) {
         held += this.held(x * BlockTile.SIZE + c % BlockTile.SIZE, z * BlockTile.SIZE + c / BlockTile.SIZE) != null ? 1 : 0;
      }

      return Math.max(1, this.file(x, z).toFile().lastModified() * 128 + held);
   }

   /** The finished chunk the game holds in memory there, wherever the players are, or null. Any thread. */
   private LevelChunk held(int x, int z) {
      ChunkHolder holder = ((ChunkMapAccessor)this.level.getChunkSource().chunkMap).afaics$holder(x & 0xFFFFFFFFL | (long)z << 32);
      ChunkAccess chunk = holder == null ? null : holder.getLatestChunk();
      if (chunk instanceof ImposterProtoChunk inside) {
         chunk = inside.getWrapped();
      }

      return chunk instanceof LevelChunk whole && whole.isLightCorrect() ? whole : null;
   }

   @Override
   public void make(BlockTile tile) {
      // (A tile lies in one region file. Asking the game for a chunk of a region that is not there would make its file.)
      int firstX = tile.x() * BlockTile.SIZE;
      int firstZ = tile.z() * BlockTile.SIZE;
      boolean[] taken = new boolean[BlockTile.SIZE * BlockTile.SIZE];
      for (int c = 0; c < taken.length; c++) {
         int x = firstX + c % BlockTile.SIZE;
         int z = firstZ + c / BlockTile.SIZE;
         LevelChunk held = tile.wanted(x, z) ? this.held(x, z) : null;
         try {
            taken[c] = held != null && this.held(tile, x, z, held);
         } catch (RuntimeException broken) {
            // (The game may change it meanwhile.) It is read from disk once it is there.
            if (!this.failed) {
               this.failed = true;
               Afaics.LOG.warn("The chunk {} {} could not be taken from the game: it waits until it is saved (more of these are not logged)", x, z, broken);
            }
         }
      }

      ByteBuffer header = header(this.file(tile.x(), tile.z()));
      if (header == null) {
         return;
      }

      long now = System.currentTimeMillis() / 1000;
      List<ChunkPos> places = new ArrayList<>();
      List<CompletableFuture<Optional<CompoundTag>>> reads = new ArrayList<>();
      for (int z = firstZ; z < firstZ + BlockTile.SIZE; z++) {
         for (int x = firstX; x < firstX + BlockTile.SIZE; x++) {
            int at = ((z & 31) * 32 + (x & 31)) * 4;
            Integer before = this.unfinished.get(Near.key(x, z));
            if (!taken[(z - firstZ) * BlockTile.SIZE + x - firstX] && tile.wanted(x, z) && header.getInt(at) != 0 && (before == null || before != header.getInt(at + 4096))) {
               ChunkPos place = new ChunkPos(x, z);
               places.add(place);
               reads.add(this.level.getChunkSource().chunkMap.read(place));
            }
         }
      }

      for (int i = 0; i < reads.size(); i++) {
         int x = places.get(i).getMinBlockX() >> 4;
         int z = places.get(i).getMinBlockZ() >> 4;
         try {
            CompoundTag chunk = reads.get(i).join().orElse(null);
            if (chunk != null) {
               if (this.chunk(tile, x, z, chunk)) {
                  this.unfinished.remove(Near.key(x, z));
               } else {
                  // (Whole seconds: one written just now may be written again with the same.)
                  int written = header.getInt(((z & 31) * 32 + (x & 31)) * 4 + 4096);
                  if (now - written > 2) {
                     this.unfinished.put(Near.key(x, z), written);
                  }
               }
            }
         } catch (RuntimeException broken) {
            if (!this.failed) {
               this.failed = true;
               Afaics.LOG.warn("The saved chunk {} {} could not be read: it is left out (more of these are not logged)", x, z, broken);
            }
         }
      }
   }

   /** Gives a chunk in memory. False: its light is not there. */
   private boolean held(BlockTile tile, int x, int z, LevelChunk chunk) {
      LevelChunkSection[] sections = chunk.getSections();
      int bottom = this.level.dimensionType().minY() >> 4;
      boolean sky = this.level.dimensionType().hasSkyLight();
      int[] tops = new int[256];
      int lowest = Integer.MAX_VALUE;
      for (int column = 0; column < 256; column++) {
         tops[column] = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, column & 15, column >> 4);
         lowest = Math.min(lowest, tops[column]);
      }

      DataLayer[] light = new DataLayer[sections.length];
      boolean lit = !sky;
      boolean empty = true;
      int first = 0;
      int last = -1;
      for (int s = 0; s < sections.length; s++) {
         light[s] = sky ? this.level.getLightEngine().getLayerListener(LightLayer.SKY).getDataLayerData(SectionPos.of(x, bottom + s, z)) : null;
         lit |= light[s] != null;
         // Far under the lowest top, where no light comes: not needed.
         if (first == s && sky && (light[s] == null || light[s].isEmpty()) && (bottom + s + 1) * 16 < Packed.deep(lowest, this.level.getSeaLevel())) {
            first = s + 1;
         }

         if (!sections[s].hasOnlyAir()) {
            empty = false;
            last = s;
         }
      }

      if (empty || !lit) {
         return false;
      }

      int[] blocks = new int[4096];
      byte[] lights = new byte[4096];
      int[] places = new int[64];
      for (int s = first; s <= last; s++) {
         Arrays.fill(blocks, 0);
         Arrays.fill(places, 0);
         if (!sections[s].hasOnlyAir()) {
            BlockState before = null;
            int number = 0;
            for (int i = 0; i < 4096; i++) {
               BlockState state = sections[s].getBlockState(i & 15, i >> 8, i >> 4 & 15);
               if (state != before) {
                  before = state;
                  number = tile.block(state);
               }

               blocks[i] = number;
            }

            for (int c = 0; c < 64; c++) {
               places[c] = tile.biome(sections[s].getNoiseBiome(c & 3, c >> 4, c >> 2 & 3));
            }
         }

         for (int i = 0; i < 4096; i++) {
            // Light that is not there: full over the ground, none under it.
            lights[i] = !sky ? 15 : light[s] != null ? (byte)light[s].get(i & 15, i >> 8, i >> 4 & 15) : (byte)((bottom + s) * 16 + (i >> 8) >= tops[i & 255] ? 15 : 0);
         }

         tile.section(x, bottom + s, z, blocks, lights, places);
      }

      tile.done(x, z, true);
      return true;
   }

   /** Where a region's chunks are, or null: there is none. */
   private static ByteBuffer header(Path file) {
      if (!Files.isRegularFile(file)) {
         return null;
      }

      try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
         if (in.length() < HEADER) {
            return null;
         }

         byte[] header = new byte[HEADER];
         in.readFully(header);
         return ByteBuffer.wrap(header);
      } catch (IOException failure) {
         return null;
      }
   }

   /** False: it is not finished. */
   private boolean chunk(BlockTile tile, int x, int z, CompoundTag chunk) {
      if (!"minecraft:full".equals(Keys.text(chunk.get("Status"))) || Keys.number(chunk.get("DataVersion")) < OLDEST || !(chunk.get("sections") instanceof ListTag sections)) {
         return false;
      }

      int bottom = this.level.dimensionType().minY();
      boolean sky = this.level.dimensionType().hasSkyLight();
      int[] tops = new int[256];
      int lowest = Integer.MAX_VALUE;
      if (chunk.get("Heightmaps") instanceof CompoundTag maps && maps.get("WORLD_SURFACE") instanceof LongArrayTag heights) {
         int bits = 32 - Integer.numberOfLeadingZeros(this.level.dimensionType().height());
         for (int column = 0; column < 256; column++) {
            tops[column] = bottom + at(heights.getAsLongArray(), bits, column) - 1;
            lowest = Math.min(lowest, tops[column]);
         }
      } else {
         return false;
      }

      CompoundTag[] found = new CompoundTag[1024];
      int first = Integer.MAX_VALUE;
      int last = Integer.MIN_VALUE;
      for (int i = 0; i < sections.size(); i++) {
         if (sections.get(i) instanceof CompoundTag section) {
            int y = Keys.number(section.get("Y"));
            if (section.get("block_states") instanceof CompoundTag && y * 16 >= bottom && y < 512) {
               // Far under the lowest top, where no light comes: not needed.
               if (sky && !(section.get("SkyLight") instanceof ByteArrayTag) && (y + 1) * 16 < Packed.deep(lowest, this.level.getSeaLevel())) {
                  continue;
               }

               found[y + 512] = section;
               first = Math.min(first, y);
               last = Math.max(last, y);
            }
         }
      }

      int[] blocks = new int[4096];
      byte[] lights = new byte[4096];
      int[] places = new int[64];
      for (int y = first; y <= last; y++) {
         CompoundTag section = found[y + 512];
         Arrays.fill(blocks, 0);
         Arrays.fill(places, 0);
         byte[] light = null;
         if (section != null) {
            CompoundTag states = (CompoundTag)section.get("block_states");
            fill(blocks, states, 4, entry -> tile.block(NbtUtils.readBlockState(this.blocks, (CompoundTag)entry)));
            if (section.get("biomes") instanceof CompoundTag biomes) {
               fill(places, biomes, 1, entry -> tile.biome(this.biome(Keys.text(entry))));
            }

            light = section.get("SkyLight") instanceof ByteArrayTag stored && stored.getAsByteArray().length == 2048 ? stored.getAsByteArray() : null;
         }

         for (int i = 0; i < 4096; i++) {
            // Light that is not there: full over the ground, none under it.
            lights[i] = !sky ? 15 : light != null ? (byte)(light[i >> 1] >> (i & 1) * 4 & 15) : (byte)(y * 16 + (i >> 8) >= tops[i & 255] ? 15 : 0);
         }

         tile.section(x, y, z, blocks, lights, places);
      }

      if (first <= last) {
         tile.done(x, z, true);
      }

      return true;
   }

   private Holder<Biome> biome(String name) {
      Optional<Holder.Reference<Biome>> biome = this.biomes.get(Keys.biome(name));
      return biome.isPresent() ? biome.get() : this.biomes.listElements().findFirst().orElseThrow();
   }

   /** A list of what is there and, if that is more than one thing, a number of it for each place. */
   private static void fill(int[] all, CompoundTag stored, int least, java.util.function.ToIntFunction<Tag> number) {
      ListTag names = (ListTag)stored.get("palette");
      int[] numbers = new int[names.size()];
      for (int i = 0; i < numbers.length; i++) {
         numbers[i] = number.applyAsInt(names.get(i));
      }

      if (!(stored.get("data") instanceof LongArrayTag data)) {
         Arrays.fill(all, numbers[0]);
         return;
      }

      int bits = Math.max(least, 32 - Integer.numberOfLeadingZeros(numbers.length - 1));
      long[] packed = data.getAsLongArray();
      int each = 64 / bits;
      if (packed.length != (all.length + each - 1) / each) {
         throw new IllegalArgumentException(packed.length + " numbers for " + numbers.length + " names");
      }

      for (int i = 0; i < all.length; i++) {
         all[i] = numbers[at(packed, bits, i)];
      }
   }

   /** Number i of those packed with this many bits each, none across two longs. */
   private static int at(long[] packed, int bits, int i) {
      int each = 64 / bits;
      return (int)(packed[i / each] >>> i % each * bits & (1L << bits) - 1);
   }
}
