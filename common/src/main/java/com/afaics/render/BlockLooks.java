package com.afaics.render;

import com.afaics.api.GroundKind;
import com.afaics.Afaics;
import com.afaics.near.Looks;
import com.afaics.near.Names;
import com.afaics.platform.Mc;
import com.afaics.surface.Light;
import java.util.Arrays;
import java.util.HashMap;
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

   private record Pair(int state, int biome, int plants) {
   }

   /** What the graphics card gets of a look. */
   private record Same(int top, int side, int height) {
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
   private volatile ThreadLocal<Recent> recent = ThreadLocal.withInitial(Recent::new);
   /** By a block's number: its kind, height (from bit 16), and the marks above. */
   private volatile int[] shapes = new int[1024];
   private volatile int[] looks = new int[1024 * PARTS];
   private Pair[] pairs = new Pair[1024];
   private volatile int count;
   /** Ground under plants comes in thousands of mixtures: those that look the same share a number. */
   private final Map<Same, Integer> covered = new HashMap<>();

   private final int sea;

   BlockLooks(Names names, Colours colours, int sea) {
      this.sea = sea;
      this.names = names;
      this.colours = colours;
   }

   @Override
   public int sea() {
      return this.sea;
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
      shape = (shape & 255) == NOTHING ? KNOWN | this.plant(this.names.state(state)) : shape;
      this.shapes[state] = shape;
      return shape;
   }

   /** What nobody bumps into: a plant by how much its model shows. */
   private int plant(BlockState state) {
      if (state.isAir() || state.getLightEmission() > 0) {
         return NOTHING;
      }

      try {
         float area = this.colours.plant(state, this.names.biome(0).value())[3];
         return area < 0.05F ? NOTHING : PLANT | (Mc.tinted(state) ? TINTED : 0);
      } catch (java.util.concurrent.CancellationException closing) {
         throw closing;
      } catch (RuntimeException needsAWorld) {
         return NOTHING;
      }
   }

   @Override
   public float[] plant(int state, int biome) {
      return this.colours.plant(this.names.state(state), this.names.biome((this.shape(state) & TINTED) == 0 ? 0 : biome).value());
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
   public int look(int state, int biome, int plants) {
      Recent recent = this.recent.get();
      long key = (long)state << 40 | (long)biome << 20 | plants;
      int slot = (state * 31 + biome) * 31 + plants * 7 & recent.keys.length - 1;
      if (recent.keys[slot] != key) {
         recent.looks[slot] = this.numbers.computeIfAbsent(new Pair(state, (this.shape(state) & TINTED) == 0 ? 0 : biome, plants), this::add);
         recent.keys[slot] = key;
      }

      return recent.looks[slot];
   }

   private synchronized int add(Pair pair) {
      int number = this.count;
      Same same = pair.plants == 0 ? null : this.colours(pair);
      Integer shared = same == null ? null : this.covered.get(same);
      if (shared != null) {
         return shared;
      }

      if (number == MOST) {
         return 0;
      }

      if (same != null) {
         this.covered.put(same, number);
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

   private Same colours(Pair pair) {
      BlockState state = this.names.state(pair.state);
      Biome biome = this.names.biome(pair.biome).value();
      float[] top = this.colours.look(state, biome, false);
      float[] side = this.colours.look(state, biome, true);
      if (pair.plants != 0) {
         top = top.clone();
         side = side.clone();
         Looks.cover(top, pair.plants);
         Looks.cover(side, pair.plants);
      }

      return new Same((pair.plants >> 15) << 28 | Colours.material(state) << 24 | stored(top, pair.plants),
         (this.log(pair.state) ? 2 << 24 : this.tree(pair.state) ? 1 << 24 : 0) | stored(side, pair.plants), this.shape(pair.state) >> 16 & 255);
   }

   /** Under plants in steps of 8, as fine as the plants' own colour. */
   private static int stored(float[] light, int plants) {
      int colour = Light.stored(light[0], light[1], light[2]);
      return plants == 0 ? colour : colour & 0xF8F8F8 | 0x040404;
   }

   private Same paint(int number) {
      Same same = this.colours(this.pairs[number]);
      int[] looks = this.looks;
      looks[number * PARTS] = same.top;
      looks[number * PARTS + 1] = same.side;
      looks[number * PARTS + 2] = same.height;
      return same;
   }

   /** The textures changed; every face is made again after this. */
   void repaint() {
      Pair[] pairs;
      synchronized (this) {
         this.covered.clear();
         for (int i = 0; i < this.count; i++) {
            Same same = this.paint(i);
            if (this.pairs[i].plants != 0) {
               this.covered.putIfAbsent(same, i);
            }
         }

         pairs = this.pairs;
      }

      // Those that shared a number may differ now. (Not under the lock: add() is called from inside this map.)
      this.numbers.entrySet().removeIf(entry -> entry.getValue() < pairs.length && pairs[entry.getValue()] != null && !pairs[entry.getValue()].equals(entry.getKey()));
      this.recent = ThreadLocal.withInitial(Recent::new);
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
