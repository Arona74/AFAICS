package com.afaics.near;

import java.nio.ByteBuffer;
import java.util.Arrays;
import net.jpountz.lz4.LZ4Factory;

/**
 * A chunk's blocks as they are kept, in memory and on disk: only what the sky's light reaches, or water under it. All else,
 * caves too, is {@link Names#BURIED}, which packs to almost nothing.
 *
 * <p>Unpacked: the first section's y, how many, the blocks and the biomes in it, then each section: all air, all buried, or
 * its 4,096 blocks (index y << 8 | z << 4 | x), light (4 bits each) and 64 biomes.
 */
public final class Packed {
   private static final LZ4Factory LZ4 = LZ4Factory.fastestInstance();
   private static final byte EMPTY = 0;
   private static final byte BURIED = 1;
   private static final byte MIXED = 2;
   /** Blocks on a chunk's sides are kept this far under what can be seen of it: a cliff in the next chunk may show them. */
   private static final int SIDES = 48;
   /** This much air under something, down to land no lower than this under the sea: it floats, like an island in the sky. Caves are smaller, or deeper. */
   static final int GAP = 40;
   static final int SHORE = 8;

   private Packed() {
   }

   /** The y under which nothing is needed of a chunk where no light comes. What its lowest top is of may float, with land far under it. */
   public static int deep(int lowestTop, int sea) {
      return Math.min(lowestTop - 128, sea - 64);
   }

   /** Puts one chunk together. One per thread. */
   public static final class Maker {
      private int[] blocks = new int[0];
      private byte[] light = new byte[0];
      private int[] biomes = new int[0];
      private byte[] kinds = new byte[0];
      private int[] shown = new int[0];
      private boolean[] given = new boolean[0];
      private int first;
      private int sections;
      private byte[] raw = new byte[1 << 16];

      public void begin() {
         this.sections = 0;
      }

      /** As {@link com.afaics.api.BlockTile#section}; from the lowest to the highest, some may be left out. */
      public void section(int sectionY, int[] blocks, byte[] light, int[] biomes) {
         this.first = this.sections == 0 ? sectionY : this.first;
         int s = sectionY - this.first;
         if (s < this.sections) {
            throw new IllegalArgumentException("sections must be given from the lowest to the highest");
         }

         if (s >= this.given.length) {
            int room = s + 24;
            this.blocks = Arrays.copyOf(this.blocks, room * 4096);
            this.light = Arrays.copyOf(this.light, room * 4096);
            this.kinds = Arrays.copyOf(this.kinds, room * 4096);
            this.shown = Arrays.copyOf(this.shown, room * 4096);
            this.biomes = Arrays.copyOf(this.biomes, room * 64);
            this.given = Arrays.copyOf(this.given, room);
         }

         Arrays.fill(this.given, this.sections, s, false);
         System.arraycopy(blocks, 0, this.blocks, s * 4096, 4096);
         System.arraycopy(light, 0, this.light, s * 4096, 4096);
         System.arraycopy(biomes, 0, this.biomes, s * 64, 64);
         this.given[s] = true;
         this.sections = s + 1;
      }

      /** Null: no section was given. water: the number of plain water. */
      public byte[] pack(Looks looks, int water) {
         return this.pack(looks, water, 1);
      }

      /** size: how many blocks wide one of these is. */
      byte[] pack(Looks looks, int water, int size) {
         if (this.sections == 0) {
            return null;
         }

         int low = 0;
         int high = this.sections - 1;
         for (int s = low; s <= high; s++) {
            if (!this.given[s]) {
               Arrays.fill(this.blocks, s * 4096, (s + 1) * 4096, Names.AIR);
               Arrays.fill(this.light, s * 4096, (s + 1) * 4096, (byte)15);
               Arrays.fill(this.biomes, s * 64, (s + 1) * 64, 0);
            }
         }

         int bottom = low * 4096;
         int top = (high + 1) * 4096;
         this.light(looks, water, bottom, top, size);
         int lowest = this.show(bottom, top);
         low = Math.max(low, (lowest - SIDES) >> 4);
         return this.write(low, high);
      }

      /** What each cell is to its neighbours; dark air and the water of caves count as solid, but not the shade of what floats. */
      private void light(Looks looks, int water, int bottom, int top, int size) {
         int shore = looks.sea() - Packed.SHORE;
         for (int column = 0; column < 256; column++) {
            // Over the highest section: open sky.
            boolean open = true;
            // (Air with nothing over it is sky: dark only if its light is missing.)
            boolean under = false;
            // Where the air now passed began, how far down it was looked through, and from where up it is not a cave.
            int began = -1;
            int looked = Integer.MAX_VALUE;
            int shade = Integer.MAX_VALUE;
            for (int i = top - 256 + column; i >= bottom; i -= 256) {
               int block = this.blocks[i];
               byte kind = block == Names.AIR ? Looks.NOTHING : looks.kind(block);
               boolean lit = this.light[i] > 0;
               if (kind != Looks.NOTHING && kind != Looks.PLANT) {
                  began = -1;
                  under = true;
               } else {
                  began = began < 0 ? i : began;
                  if (!lit && under && i < looked) {
                     looked = this.under(looks, i, bottom);
                     if (looked >= bottom && (began - looked >> 8) * size > Packed.GAP && ((this.first << 4) + (looked >> 8)) * size >= shore) {
                        shade = looked;
                     }
                  }

                  lit |= i >= shade && shade != Integer.MAX_VALUE;
               }

               if (kind == Looks.PLANT) {
                  // (To what is around it, it is air.)
                  open = lit;
                  this.blocks[i] = lit ? block : Names.BURIED;
                  kind = lit ? Looks.NOTHING : Looks.FULL;
               } else if (kind == Looks.NOTHING) {
                  open = lit;
                  this.blocks[i] = lit ? Names.AIR : Names.BURIED;
                  kind = lit ? Looks.NOTHING : Looks.FULL;
               } else if (kind == Looks.WATER) {
                  open |= lit;
                  this.blocks[i] = open ? water : Names.BURIED;
                  kind = open ? Looks.WATER : Looks.FULL;
                  this.light[i] = (byte)Math.max(1, this.light[i]);
               } else {
                  open = false;
                  if (kind == Looks.FULL) {
                     this.light[i] = 0;
                  }
               }

               this.kinds[i] = kind;
            }
         }
      }

      /** The first under this one that is not air or a plant. */
      private int under(Looks looks, int i, int bottom) {
         int at = i;
         while (at >= bottom && (this.blocks[at] == Names.AIR || looks.kind(this.blocks[at]) == Looks.PLANT)) {
            at -= 256;
         }

         return at;
      }

      /** Buries every solid block nothing open touches. Returns the lowest y (from the first section's bottom) that shows. */
      private int show(int bottom, int top) {
         int lowest = Integer.MAX_VALUE;
         for (int i = bottom; i < top; i++) {
            int block = this.blocks[i];
            this.shown[i] = block;
            byte kind = this.kinds[i];
            if (kind != Looks.FULL && kind != Looks.PARTIAL) {
               lowest = Math.min(lowest, i >> 8);
               continue;
            }

            if (block == Names.BURIED) {
               continue;
            }

            int x = i & 15;
            int z = i >> 4 & 15;
            boolean seen = kind == Looks.PARTIAL || i + 256 >= top || this.kinds[i + 256] != Looks.FULL || i - 256 >= bottom && this.kinds[i - 256] != Looks.FULL
               || x > 0 && this.kinds[i - 1] != Looks.FULL || x < 15 && this.kinds[i + 1] != Looks.FULL || z > 0 && this.kinds[i - 16] != Looks.FULL
               || z < 15 && this.kinds[i + 16] != Looks.FULL;
            if (seen) {
               lowest = Math.min(lowest, i >> 8);
            } else if (x > 0 && x < 15 && z > 0 && z < 15) {
               this.shown[i] = Names.BURIED;
            }
         }

         lowest = lowest == Integer.MAX_VALUE ? bottom >> 8 : lowest;
         for (int i = bottom; i < Math.min(top, (lowest - SIDES) << 8); i++) {
            this.shown[i] = Names.BURIED;
         }

         return lowest;
      }

      private byte[] write(int low, int high) {
         it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap states = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
         it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap biomes = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
         byte[] types = new byte[high - low + 1];
         for (int s = low; s <= high; s++) {
            boolean empty = true;
            boolean buried = true;
            for (int i = s * 4096; i < (s + 1) * 4096; i++) {
               int block = this.shown[i];
               empty &= block == Names.AIR && this.light[i] == 15;
               buried &= block == Names.BURIED;
               states.putIfAbsent(block, states.size());
            }

            types[s - low] = empty ? EMPTY : buried ? BURIED : MIXED;
            if (types[s - low] == MIXED) {
               for (int c = s * 64; c < (s + 1) * 64; c++) {
                  biomes.putIfAbsent(this.biomes[c], biomes.size());
               }
            }
         }

         boolean wide = states.size() > 256;
         int most = 32 + states.size() * 4 + biomes.size() * 4 + types.length * (1 + 8192 + 2048 + 64);
         if (this.raw.length < most) {
            this.raw = new byte[most];
         }

         ByteBuffer out = ByteBuffer.wrap(this.raw);
         out.putInt(this.first + low).putInt(types.length).putInt(states.size()).putInt(biomes.size());
         table(out, states);
         table(out, biomes);
         for (int s = low; s <= high; s++) {
            out.put(types[s - low]);
            if (types[s - low] != MIXED) {
               continue;
            }

            for (int i = s * 4096; i < (s + 1) * 4096; i++) {
               int number = states.get(this.shown[i]);
               if (wide) {
                  out.putShort((short)number);
               } else {
                  out.put((byte)number);
               }
            }

            for (int i = s * 4096; i < (s + 1) * 4096; i += 2) {
               out.put((byte)(this.light[i] | this.light[i + 1] << 4));
            }

            for (int c = s * 64; c < (s + 1) * 64; c++) {
               out.put((byte)biomes.get(this.biomes[c]));
            }
         }

         int length = out.position();
         byte[] packed = LZ4.fastCompressor().compress(this.raw, 0, length);
         return ByteBuffer.allocate(packed.length + 4).putInt(length).put(packed).array();
      }

      private static void table(ByteBuffer out, it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap numbers) {
         int[] table = new int[numbers.size()];
         numbers.int2IntEntrySet().fastForEach(entry -> table[entry.getIntValue()] = entry.getIntKey());
         for (int number : table) {
            out.putInt(number);
         }
      }
   }

   /** A chunk unpacked, to read from. */
   public static final class View {
      /** The y of the first block kept, and of the first over the last one: solid under them, air over them. */
      public final int bottom;
      public final int top;
      private final byte[] raw;
      private final int[] states;
      private final int[] biomes;
      private final boolean wide;
      /** Where each section's blocks begin in raw; -1: all air, -2: all buried. */
      private final int[] at;

      public View(byte[] packed) {
         ByteBuffer in = ByteBuffer.wrap(packed);
         this.raw = LZ4.fastDecompressor().decompress(packed, 4, in.getInt());
         ByteBuffer raw = ByteBuffer.wrap(this.raw);
         this.bottom = raw.getInt() * 16;
         this.at = new int[raw.getInt()];
         this.top = this.bottom + this.at.length * 16;
         this.states = new int[raw.getInt()];
         this.biomes = new int[raw.getInt()];
         raw.asIntBuffer().get(this.states).get(this.biomes);
         this.wide = this.states.length > 256;
         int next = 16 + (this.states.length + this.biomes.length) * 4;
         for (int s = 0; s < this.at.length; s++) {
            byte type = this.raw[next++];
            this.at[s] = type == EMPTY ? -1 : type == BURIED ? -2 : next;
            next += type == MIXED ? (this.wide ? 8192 : 4096) + 2048 + 64 : 0;
         }
      }

      public int block(int x, int y, int z) {
         if (y < this.bottom || y >= this.top) {
            return y < this.bottom ? Names.BURIED : Names.AIR;
         }

         int at = this.at[y - this.bottom >> 4];
         if (at < 0) {
            return at == -1 ? Names.AIR : Names.BURIED;
         }

         int i = (y & 15) << 8 | z << 4 | x;
         return this.states[this.wide ? (this.raw[at + i * 2] & 255) << 8 | this.raw[at + i * 2 + 1] & 255 : this.raw[at + i] & 255];
      }

      /** Whether the sky's light was missing: nothing is over the highest layer, so it cannot be buried. */
      boolean dark() {
         int buried = 0;
         for (int column = 0; column < 256; column++) {
            buried += this.block(column & 15, this.top - 1, column >> 4) == Names.BURIED ? 1 : 0;
         }

         return buried > 64;
      }

      public int light(int x, int y, int z) {
         if (y < this.bottom || y >= this.top) {
            return y < this.bottom ? 0 : 15;
         }

         int at = this.at[y - this.bottom >> 4];
         if (at < 0) {
            return at == -1 ? 15 : 0;
         }

         int i = (y & 15) << 8 | z << 4 | x;
         return this.raw[at + (this.wide ? 8192 : 4096) + (i >> 1)] >> ((i & 1) << 2) & 15;
      }

      public int biome(int x, int y, int z) {
         int at = y < this.bottom || y >= this.top ? -1 : this.at[y - this.bottom >> 4];
         return at < 0 ? 0 : this.biomes[this.raw[at + (this.wide ? 8192 : 4096) + 2048 + ((y & 15) >> 2 << 4 | z >> 2 << 2 | x >> 2)] & 255];
      }
   }
}
