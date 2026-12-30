package com.afaics.net;

import com.afaics.api.BlockTile;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.function.ToIntFunction;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A square of chunks on its way to a player. Blocks go by the game's own numbers, the same on both sides. What nobody can
 * see (surrounded by solid blocks or dark air) goes as if it were like its neighbour: far smaller, and it gives no ores away.
 */
final class SentBlocks implements BlockTile {
   private static final int BIOMES = 64;
   /** By a block's number: 0 not looked at, 1 solid, 2 not. */
   private static final byte[] SOLID = new byte[Block.BLOCK_STATE_REGISTRY.size()];
   private final int x;
   private final int z;
   private final long wanted;
   private final ToIntFunction<Holder<Biome>> biomeNumbers;
   private final Map<BlockState, Integer> known = new IdentityHashMap<>();
   private ByteBuffer out = ByteBuffer.allocate(1 << 18);
   /** The chunk being given, its sections from the lowest. */
   private int[] blocks = new int[0];
   private byte[] sky = new byte[0];
   private int[] biomes = new int[0];
   private boolean[] given = new boolean[0];
   private int first;
   private int sections;
   private int chunkX;
   private int chunkZ;
   private int count;

   SentBlocks(int x, int z, long wanted, ToIntFunction<Holder<Biome>> biomeNumbers) {
      this.x = x;
      this.z = z;
      this.wanted = wanted;
      this.biomeNumbers = biomeNumbers;
   }

   static long wanted(BlockTile tile) {
      long bits = 0;
      for (int c = 0; c < SIZE * SIZE; c++) {
         bits |= tile.wanted(tile.x() * SIZE + c % SIZE, tile.z() * SIZE + c / SIZE) ? 1L << c : 0;
      }

      return bits;
   }

   @Override
   public int x() {
      return this.x;
   }

   @Override
   public int z() {
      return this.z;
   }

   private int at(int chunkX, int chunkZ) {
      int dx = chunkX - this.x * SIZE;
      int dz = chunkZ - this.z * SIZE;
      return dx < 0 || dz < 0 || dx >= SIZE || dz >= SIZE ? -1 : dz * SIZE + dx;
   }

   @Override
   public boolean wanted(int chunkX, int chunkZ) {
      int at = this.at(chunkX, chunkZ);
      return at >= 0 && (this.wanted >>> at & 1) != 0;
   }

   @Override
   public int block(BlockState state) {
      return state.isAir() ? 0 : this.known.computeIfAbsent(state, Block.BLOCK_STATE_REGISTRY::getId);
   }

   @Override
   public int biome(Holder<Biome> biome) {
      return this.biomeNumbers.applyAsInt(biome);
   }

   @Override
   public void section(int chunkX, int sectionY, int chunkZ, int[] blocks, byte[] sky, int[] biomes) {
      if (this.sections == 0 || chunkX != this.chunkX || chunkZ != this.chunkZ) {
         this.sections = 0;
         this.first = sectionY;
         this.chunkX = chunkX;
         this.chunkZ = chunkZ;
      }

      int s = sectionY - this.first;
      if (s < this.sections) {
         throw new IllegalArgumentException("sections must be given from the lowest to the highest");
      }

      if (s >= this.given.length) {
         int room = s + 24;
         this.blocks = Arrays.copyOf(this.blocks, room * 4096);
         this.sky = Arrays.copyOf(this.sky, room * 4096);
         this.biomes = Arrays.copyOf(this.biomes, room * BIOMES);
         this.given = Arrays.copyOf(this.given, room);
      }

      Arrays.fill(this.given, this.sections, s, false);
      Arrays.fill(this.blocks, this.sections * 4096, s * 4096, 0);
      Arrays.fill(this.sky, this.sections * 4096, s * 4096, (byte)15);
      System.arraycopy(blocks, 0, this.blocks, s * 4096, 4096);
      System.arraycopy(sky, 0, this.sky, s * 4096, 4096);
      System.arraycopy(biomes, 0, this.biomes, s * BIOMES, BIOMES);
      this.given[s] = true;
      this.sections = s + 1;
   }

   @Override
   public void done(int chunkX, int chunkZ, boolean real) {
      int at = this.at(chunkX, chunkZ);
      if (this.sections == 0 || at < 0 || chunkX != this.chunkX || chunkZ != this.chunkZ) {
         return;
      }

      this.hide();
      int count = 0;
      for (int s = 0; s < this.sections; s++) {
         count += this.given[s] ? 1 : 0;
      }

      this.room(3);
      this.out.put((byte)at).put((byte)(real ? 1 : 0)).put((byte)count);
      for (int s = 0; s < this.sections; s++) {
         if (this.given[s]) {
            this.room(1 + 2 * (6 + 4096 * 6) + 2048);
            this.out.put((byte)(this.first + s));
            this.numbers(this.blocks, s * 4096, 4096);
            this.numbers(this.biomes, s * BIOMES, BIOMES);
            for (int i = s * 4096; i < (s + 1) * 4096; i += 2) {
               this.out.put((byte)(this.sky[i] & 15 | this.sky[i + 1] << 4));
            }
         }
      }

      this.sections = 0;
      this.count++;
   }

   /** Whether no chunk of the square is missing. */
   boolean whole() {
      return this.count == SIZE * SIZE;
   }

   private void room(int more) {
      if (this.out.remaining() < more) {
         this.out = ByteBuffer.allocate(Math.max(this.out.capacity() * 2, this.out.position() + more)).put(this.out.flip());
      }
   }

   /** Which numbers there are, then which of them each is. */
   private void numbers(int[] all, int from, int count) {
      Map<Integer, Integer> places = new java.util.LinkedHashMap<>();
      int[] each = new int[count];
      int last = -1;
      int place = 0;
      for (int i = 0; i < count; i++) {
         if (all[from + i] != last) {
            last = all[from + i];
            place = places.computeIfAbsent(last, key -> places.size());
         }

         each[i] = place;
      }

      this.out.putShort((short)places.size());
      places.keySet().forEach(this.out::putInt);
      for (int i = 0; places.size() > 1 && i < count; i++) {
         if (places.size() > 256) {
            this.out.putShort((short)each[i]);
         } else {
            this.out.put((byte)each[i]);
         }
      }
   }

   private static boolean solid(int block) {
      byte known = SOLID[block];
      if (known == 0) {
         BlockState state = Block.BLOCK_STATE_REGISTRY.byId(block);
         boolean solid;
         try {
            solid = state != null && state.canOcclude() && Block.isShapeFullBlock(state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
         } catch (RuntimeException needsAWorld) {
            solid = false;
         }

         known = (byte)(solid ? 1 : 2);
         SOLID[block] = known;
      }

      return known == 1;
   }

   /** (The game counts dark air as solid too, see Packed.) */
   private void hide() {
      int all = this.sections * 4096;
      boolean[] solid = new boolean[all];
      for (int i = 0; i < all; i++) {
         solid[i] = this.blocks[i] == 0 ? this.sky[i] == 0 : solid(this.blocks[i]);
      }

      int like = 0;
      for (int i = 0; i < all; i++) {
         int x = i & 15;
         int z = i >> 4 & 15;
         // (What is beside the chunk is not known: its edge is kept as it is.)
         boolean hidden = solid[i] && x > 0 && x < 15 && z > 0 && z < 15 && solid[i - 1] && solid[i + 1] && solid[i - 16] && solid[i + 16]
            && (i < 256 || solid[i - 256]) && i + 256 < all && solid[i + 256];
         if (hidden) {
            this.blocks[i] = like == 0 ? this.blocks[i] : like;
            this.sky[i] = 0;
         }

         like = solid[i] && this.blocks[i] != 0 ? this.blocks[i] : like;
      }
   }

   /** All that was given, packed. */
   byte[] bytes() {
      return squeeze(this.out.array(), this.out.position());
   }

   static byte[] squeeze(byte[] data, int length) {
      Deflater deflater = new Deflater(4, true);
      try {
         deflater.setInput(data, 0, length);
         deflater.finish();
         byte[] packed = new byte[length + 256 + length / 1000];
         int size = 0;
         while (!deflater.finished()) {
            size += deflater.deflate(packed, size, packed.length - size);
         }

         return ByteBuffer.allocate(4 + size).putInt(length).put(packed, 0, size).array();
      } finally {
         deflater.end();
      }
   }

   private static int[] numbers(ByteBuffer in, int count) {
      int[] names = new int[in.getShort() & 0xFFFF];
      for (int i = 0; i < names.length; i++) {
         names[i] = in.getInt();
      }

      int[] all = new int[count];
      for (int i = 0; i < count; i++) {
         all[i] = names[names.length == 1 ? 0 : names.length > 256 ? in.getShort() & 0xFFFF : in.get() & 255];
      }

      return all;
   }

   /** The game's side: gives the tile what was sent. */
   static void give(ByteBuffer packed, BlockTile tile, IntFunction<Holder<Biome>> biomes) {
      byte[] data = new byte[packed.getInt()];
      Inflater inflater = new Inflater(true);
      try {
         inflater.setInput(packed.array(), packed.position(), packed.remaining());
         if (data.length > 0 && inflater.inflate(data) != data.length) {
            throw new IllegalStateException("blocks from the server are cut off");
         }
      } catch (DataFormatException broken) {
         throw new IllegalStateException("blocks from the server cannot be read", broken);
      } finally {
         inflater.end();
      }

      ByteBuffer in = ByteBuffer.wrap(data);
      byte[] sky = new byte[4096];
      while (in.hasRemaining()) {
         int at = in.get() & 63;
         int x = tile.x() * SIZE + at % SIZE;
         int z = tile.z() * SIZE + at / SIZE;
         // (The server may send a whole square it has.)
         boolean wanted = tile.wanted(x, z);
         boolean real = in.get() != 0;
         for (int left = in.get(); left > 0; left--) {
            int y = in.get();
            int[] blocks = numbers(in, 4096);
            int last = -1;
            int number = 0;
            for (int i = 0; wanted && i < 4096; i++) {
               if (blocks[i] != last) {
                  last = blocks[i];
                  BlockState state = Block.BLOCK_STATE_REGISTRY.byId(last);
                  number = last == 0 || state == null ? 0 : tile.block(state);
               }

               blocks[i] = number;
            }

            int[] places = numbers(in, BIOMES);
            for (int i = 0; wanted && i < BIOMES; i++) {
               places[i] = tile.biome(biomes.apply(places[i]));
            }

            for (int i = 0; i < 4096; i += 2) {
               byte two = in.get();
               sky[i] = (byte)(two & 15);
               sky[i + 1] = (byte)(two >> 4 & 15);
            }

            if (wanted) {
               tile.section(x, y, z, blocks, sky, places);
            }
         }

         if (wanted) {
            tile.done(x, z, real);
         }
      }
   }
}
