package com.afaics.render;

import com.afaics.api.GroundKind;
import com.afaics.Afaics;
import com.afaics.near.Looks;
import com.afaics.near.Names;
import com.afaics.platform.Mc;
import com.afaics.surface.Light;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A world's blocks as the voxels show them: shape, and average colours of the player's textures. */
final class BlockLooks implements Looks {
   /** Numbers a look has on the graphics card: top, side (M: 1, a tree; 2, its wood), height (0 to 255), nothing. */
   static final int PARTS = 4;
   private static final int MOST = 65_536;
   private static final int KNOWN = 1 << 31;
   private static final int TREE = 1 << 8;
   private static final int TINTED = 1 << 9;
   private static final int LOG = 1 << 10;

   private record Pair(int state, int biome) {
   }

   /** Per thread: the last looks asked for. */
   private static final class Recent {
      final long[] keys = new long[1 << 12];
      final int[] looks = new int[1 << 12];

      Recent() {
         Arrays.fill(this.keys, -1);
      }
   }

   private final Names names;
   private final Colours colours;
   private final Map<Pair, Integer> numbers = new ConcurrentHashMap<>();
   private final ThreadLocal<Recent> recent = ThreadLocal.withInitial(Recent::new);
   /** By a block's number: its kind, height (from bit 16), and the marks above. */
   private volatile int[] shapes = new int[1024];
   private volatile int[] looks = new int[1024 * PARTS];
   private Pair[] pairs = new Pair[1024];
   private volatile int count;

   BlockLooks(Names names, Colours colours) {
      this.names = names;
      this.colours = colours;
   }

   private int shape(int state) {
      int[] shapes = this.shapes;
      int shape = state < shapes.length ? shapes[state] : 0;
      return shape != 0 ? shape : this.learn(state);
   }

   private synchronized int learn(int state) {
      if (state >= this.shapes.length) {
         this.shapes = Arrays.copyOf(this.shapes, Math.max(state + 1, this.shapes.length * 2));
      }

      int shape = KNOWN | of(this.names.state(state));
      this.shapes[state] = shape;
      return shape;
   }

   private static int of(BlockState state) {
      boolean leaves = state.is(BlockTags.LEAVES);
      int marks = (leaves || GroundKind.tree(state) ? TREE : 0) | (tinted(state) ? TINTED : 0) | (state.is(BlockTags.LOGS) ? LOG : 0);
      if (state.getBlock() instanceof LiquidBlock) {
         return state.getFluidState().is(Fluids.LAVA) || state.getFluidState().is(Fluids.FLOWING_LAVA) ? FULL | 255 << 16 | marks : WATER | 227 << 16 | marks;
      }

      boolean wet = !state.getFluidState().isEmpty();
      if (leaves) {
         return FULL | 255 << 16 | marks;
      }

      try {
         VoxelShape shape = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
         boolean stands = state.getBlock() instanceof SnowLayerBlock || !state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty();
         if (stands && !shape.isEmpty()) {
            AABB box = shape.bounds();
            if (box.getXsize() >= 0.85 && box.getZsize() >= 0.85) {
               // (A shape over its block, or hanging in its upper half, counts as whole.)
               int height = (int)Math.round(Math.clamp(box.maxY, 0, 1) * 255);
               return height >= 236 ? FULL | 255 << 16 | marks : wet ? WATER | 227 << 16 : PARTIAL | Math.max(1, height) << 16 | marks;
            }
         }
      } catch (RuntimeException needsAWorld) {
         return state.canOcclude() ? FULL | 255 << 16 | marks : NOTHING;
      }

      return wet ? WATER | 227 << 16 : NOTHING;
   }

   private static boolean tinted(BlockState state) {
      return state.getBlock() instanceof LiquidBlock || Mc.tinted(state);
   }

   @Override
   public byte kind(int state) {
      return (byte)(this.shape(state) & 255);
   }

   @Override
   public float height(int state) {
      return (this.shape(state) >> 16 & 255) / 255.0F;
   }

   @Override
   public boolean tree(int state) {
      return (this.shape(state) & TREE) != 0;
   }

   @Override
   public boolean log(int state) {
      return (this.shape(state) & LOG) != 0;
   }

   @Override
   public int look(int state, int biome) {
      Recent recent = this.recent.get();
      long key = (long)state << 32 | biome;
      int slot = state * 31 + biome & recent.keys.length - 1;
      if (recent.keys[slot] != key) {
         recent.looks[slot] = this.numbers.computeIfAbsent(new Pair(state, (this.shape(state) & TINTED) == 0 ? 0 : biome), this::add);
         recent.keys[slot] = key;
      }

      return recent.looks[slot];
   }

   private synchronized int add(Pair pair) {
      int number = this.count;
      if (number == MOST) {
         return 0;
      }

      if (number == this.pairs.length) {
         this.pairs = Arrays.copyOf(this.pairs, number * 2);
         this.looks = Arrays.copyOf(this.looks, number * 2 * PARTS);
      }

      this.pairs[number] = pair;
      this.paint(number);
      this.count = number + 1;
      if (this.count == MOST) {
         Afaics.LOG.warn("Near land has more than {} looks of blocks: some will be wrong", MOST);
      }

      return number;
   }

   private void paint(int number) {
      Pair pair = this.pairs[number];
      BlockState state = this.names.state(pair.state);
      Biome biome = this.names.biome(pair.biome).value();
      float[] top = this.colours.look(state, biome, false);
      float[] side = this.colours.look(state, biome, true);
      int[] looks = this.looks;
      looks[number * PARTS] = Colours.material(state) << 24 | Light.stored(top[0], top[1], top[2]);
      looks[number * PARTS + 1] = (this.log(pair.state) ? 2 << 24 : this.tree(pair.state) ? 1 << 24 : 0) | Light.stored(side[0], side[1], side[2]);
      looks[number * PARTS + 2] = this.shape(pair.state) >> 16 & 255;
   }

   /** The textures changed. */
   synchronized void repaint() {
      for (int i = 0; i < this.count; i++) {
         this.paint(i);
      }
   }

   /** Development only: every block met, with its height and colours. */
   synchronized java.util.List<String> list() {
      java.util.List<String> lines = new java.util.ArrayList<>();
      for (int i = 0; i < this.count; i++) {
         lines.add(String.format(java.util.Locale.ROOT, "kind %d height %3d top %06x side %06x %s in %s", this.kind(this.pairs[i].state), this.looks[i * PARTS + 2], this.looks[i * PARTS] & 0xFFFFFF,
            this.looks[i * PARTS + 1] & 0xFFFFFF, this.names.state(this.pairs[i].state), this.names.biome(this.pairs[i].biome).getRegisteredName()));
      }

      return lines;
   }

   int count() {
      return this.count;
   }

   /** {@link #PARTS} numbers a look. */
   int[] all() {
      return this.looks;
   }

   @Override
   public boolean low(int look) {
      return this.looks[look * PARTS + 2] < 255;
   }

   @Override
   public int top(int look) {
      return this.looks[look * PARTS];
   }

   @Override
   public int side(int look) {
      return this.looks[look * PARTS + 1];
   }
}
