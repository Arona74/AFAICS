package com.afaics.render;

import com.afaics.Afaics;
import com.afaics.Settings;
import com.afaics.iris.IrisLink;
import com.afaics.near.Looks;
import com.afaics.near.Names;
import com.afaics.near.Packed;
import com.afaics.platform.Mc;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

/**
 * The small plants themselves in a ring around the game's own chunks, with the game's models, textures and program, or the
 * pack's in its place: they get the same light as those in front of them. They thin out with distance, so that no edge shows
 * where the bare, coloured ground ({@link Looks#cover}) goes on alone.
 *
 * <p>One patch a chunk. Its plants are sorted by chance: any first part of them is a thinner meadow.
 */
public final class Meadow {
   /** How wide the ring is, in blocks; 0: none. */
   private final int width = Settings.meadow();
   /** Faces a plant may have: the models have up to 54, mostly pairs, one for each side of a leaf. */
   private static final int MOST = 8;
   /** A corner: place, colour, texture, light, normal, then what packs want: block, middle of the texture, tangent, middle of the block. */
   private static final int CORNER = 44;
   private static final int FACE = CORNER * 4;
   private static final int STEPS = 16;
   /** Faces that look away from the camera are left out until it has gone this far around them. */
   private static final double TURN = Math.toRadians(20);
   /** Blocks inside the game's own land that are kept ready. */
   private static final int NEARER = 40;
   private static final int LONGEST = 1 << 14;
   private static final double AWAY_FACE = Math.sin(TURN + Math.toRadians(5));
   /** Bytes sent to the graphics card a frame. */
   private static final long SENT = 6L << 20;
   /** Blocks from the point the places are counted from: a grid a thousandth of a block fine. */
   private static final int AWAY = 8000;

   /** Whether faces are darker by the way they look, how much they are near the ground, and whether packs get that apart, as alpha. */
   public record Light(boolean shaded, float ground, boolean apart) {
   }

   /** What to make: a chunk's plants, the first steps of them, for a camera that way (an angle). */
   private record Wanted(int x, int z, byte[] packed, int steps, int anchorX, int anchorZ, Object ids, Light light, int turn, double way) {
   }

   private record Made(Wanted wanted, ByteBuffer data, int[] upTo, float low, float high) {
   }

   private static final class Patch {
      Wanted wanted;
      int at;
      int faces;
      /** Faces of the first plants, by how many sixteenths of them are shown. */
      int[] upTo;
      float low;
      float high;
   }

   private final FarWorld world;
   private final Names names;
   private final Map<Long, Patch> patches = new HashMap<>();
   private final Map<Long, Wanted> asked = new HashMap<>();
   private volatile List<Wanted> work = List.of();
   private volatile AtomicInteger next = new AtomicInteger();
   private final ConcurrentLinkedQueue<Made> made = new ConcurrentLinkedQueue<>();
   private final LongAdder nanos = new LongAdder();
   private final LongAdder count = new LongAdder();
   private final Pieces pieces = new Pieces();
   private int room = 1 << 16;
   private int buffer;
   private final int array = GL30C.glGenVertexArrays();
   private final int indices = GL15C.glGenBuffers();
   private final Hidden hidden = new Hidden();
   private int anchorX;
   private int anchorZ;
   private Object ids;
   private Light light = new Light(true, 1, false);
   /** One more with every load of the textures. */
   private int turn;
   private boolean anchored;
   private double plannedX = Double.NaN;
   private double plannedZ;
   private int frames;
   private IntBuffer counts = MemoryUtil.memAllocInt(1 << 12);
   private IntBuffer bases = MemoryUtil.memAllocInt(1 << 12);
   private PointerBuffer starts = MemoryUtil.memCallocPointer(1 << 12);
   private long shown;
   private volatile boolean failed;

   Meadow(FarWorld world, Names names) {
      this.world = world;
      this.names = names;
      this.pieces.give(0, this.room);
      this.buffer = make(this.room);
      int bound = GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING);
      GL30C.glBindVertexArray(this.array);
      IntBuffer corners = MemoryUtil.memAllocInt(LONGEST * 6);
      for (int face = 0; face < LONGEST; face++) {
         int a = face * 4;
         corners.put(a).put(a + 1).put(a + 2).put(a + 2).put(a + 3).put(a);
      }

      GL15C.glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, this.indices);
      GL15C.glBufferData(GL15C.GL_ELEMENT_ARRAY_BUFFER, corners.flip(), GL15C.GL_STATIC_DRAW);
      MemoryUtil.memFree(corners);
      GL30C.glBindVertexArray(bound);
   }

   /** Whether it is still as wide as the player wants it. */
   boolean fits() {
      return this.width == Settings.meadow();
   }

   static boolean wanted() {
      return Settings.meadow() > 0;
   }

   private static int make(int faces) {
      int buffer = GL15C.glGenBuffers();
      GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, buffer);
      GL15C.glBufferData(GL31C.GL_COPY_WRITE_BUFFER, (long)faces * FACE, GL15C.GL_DYNAMIC_DRAW);
      GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, 0);
      return buffer;
   }

   private static long key(int x, int z) {
      return (long)x << 32 | z & 0xFFFFFFFFL;
   }

   // ---- the crew's threads ----

   /** Makes one patch; false: none is wanted. */
   boolean run() {
      List<Wanted> work = this.work;
      int i = this.next.getAndIncrement();
      if (i >= work.size()) {
         return false;
      }

      long start = System.nanoTime();
      Made made;
      try {
         made = this.make(work.get(i));
      } catch (RuntimeException failure) {
         // (Another mod's plant: this chunk's stay ground.)
         if (!this.failed) {
            this.failed = true;
            Afaics.LOG.warn("Plants of a chunk could not be made; more like it are not reported", failure);
         }

         made = new Made(work.get(i), null, new int[STEPS + 1], 0, 0);
      }

      this.made.add(made);
      this.nanos.add(System.nanoTime() - start);
      this.count.increment();
      return true;
   }

   private Made make(Wanted wanted) {
      Packed.View view = new Packed.View(wanted.packed);
      Looks looks = this.world.looks;
      // The columns by chance, the same in every chunk's life: x, z and step.
      List<int[]>[] steps = new List[STEPS];
      int most = 0;
      for (int c = 0; c < 256; c++) {
         int x = c & 15;
         int z = c >> 4;
         int step = chance(wanted.x * 16 + x, wanted.z * 16 + z) * STEPS >> 16;
         if (step >= wanted.steps) {
            continue;
         }

         for (int y = view.top - 1; y >= view.bottom; y--) {
            int block = view.block(x, y, z);
            if (block == Names.AIR) {
               continue;
            }

            byte kind = block == Names.BURIED ? Looks.FULL : looks.kind(block);
            if (kind == Looks.PLANT) {
               steps[step] = steps[step] == null ? new ArrayList<>() : steps[step];
               steps[step].add(new int[]{x, y, z, block, view.biome(x, y, z), view.light(x, y, z)});
               most++;
            } else if (!looks.tree(block)) {
               break;
            }
         }
      }

      ByteBuffer data = most == 0 ? null : MemoryUtil.memAlloc(most * MOST * FACE);
      int[] upTo = new int[STEPS + 1];
      float low = Float.MAX_VALUE;
      float high = -Float.MAX_VALUE;
      for (int s = 0; s < STEPS; s++) {
         if (steps[s] != null) {
            for (int[] plant : steps[s]) {
               this.plant(data, wanted, plant);
               low = Math.min(low, plant[1]);
               high = Math.max(high, plant[1] + 2);
            }
         }

         upTo[s + 1] = data == null ? 0 : data.position() / FACE;
      }

      return new Made(wanted, data == null ? null : data.flip(), upTo, low, high);
   }

   private static int chance(int x, int z) {
      int h = x * 0x9E3779B1 ^ z * 0x85EBCA6B;
      h = (h ^ h >>> 15) * 0xC2B2AE35;
      return (h ^ h >>> 13) & 0xFFFF;
   }

   private void plant(ByteBuffer data, Wanted wanted, int[] plant) {
      BlockState state = this.names.state(plant[3]);
      BlockPos pos = new BlockPos(wanted.x * 16 + plant[0], plant[1], wanted.z * 16 + plant[2]);
      List<Mc.Leaf> leaves = Mc.leaves(state, pos);
      int id = wanted.ids instanceof it.unimi.dsi.fastutil.objects.Object2IntMap<?> ids ? ids.getOrDefault((Object)state, -1) : -1;
      float x = pos.getX() - wanted.anchorX;
      float z = pos.getZ() - wanted.anchorZ;
      var offset = Mc.offset(state, pos);
      int pairs = (leaves.size() + 1) / 2;
      int all = Math.min(pairs, MOST / 2);
      for (int p = 0; p < all; p++) {
         // Spread over the whole model.
         int from = (int)((long)p * pairs / all) * 2;
         for (int f = from; f < Math.min(from + 2, leaves.size()); f++) {
            Mc.Leaf leaf = leaves.get(f);
            int tint = leaf.tint() < 0 ? 0xFFFFFF : Mc.tint(state, this.names.biome(plant[4]).value(), pos, leaf.tint());
            face(data, leaf, x, plant[1], z, (float)offset.x, (float)offset.y, (float)offset.z, tint, wanted, plant[5], id);
         }
      }
   }

   private static void face(ByteBuffer data, Mc.Leaf leaf, float x, float y, float z, float dx, float dy, float dz, int tint, Wanted wanted, int light, int id) {
      float[] at = leaf.at();
      float[] uv = leaf.uv();
      Vector3f one = new Vector3f(at[3] - at[0], at[4] - at[1], at[5] - at[2]);
      Vector3f two = new Vector3f(at[6] - at[0], at[7] - at[1], at[8] - at[2]);
      Vector3f normal = new Vector3f(at[6] - at[0], at[7] - at[1], at[8] - at[2]).cross(at[9] - at[3], at[10] - at[4], at[11] - at[5]).normalize();
      double level = Math.sqrt(normal.x * normal.x + normal.z * normal.z);
      if (level > 0.7 && (normal.x * Math.cos(wanted.way) + normal.z * Math.sin(wanted.way)) / level < -AWAY_FACE) {
         return;
      }

      float u1 = uv[2] - uv[0];
      float v1 = uv[3] - uv[1];
      float u2 = uv[4] - uv[0];
      float v2 = uv[5] - uv[1];
      float f = u1 * v2 - u2 * v1;
      f = f == 0 ? 1 : 1 / f;
      Vector3f tangent = new Vector3f(one).mul(v2).sub(new Vector3f(two).mul(v1)).mul(f);
      tangent = tangent.lengthSquared() > 0 ? tangent.normalize() : tangent.set(1, 0, 0);
      Vector3f other = new Vector3f(two).mul(u1).sub(new Vector3f(one).mul(u2)).mul(f);
      int packedNormal = bytes(normal.x, normal.y, normal.z, 0);
      int packedTangent = bytes(tangent.x, tangent.y, tangent.z, new Vector3f(tangent).cross(normal).dot(other) < 0 ? -1 : 1);
      float midU = (uv[0] + uv[2] + uv[4] + uv[6]) / 4;
      float midV = (uv[1] + uv[3] + uv[5] + uv[7]) / 4;
      for (int c = 0; c < 4; c++) {
         // The game's light in corners: over flat ground two of the four blocks around the foot of a face are solid.
         float corner = leaf.corners() ? 1 - 0.4F * wanted.light.ground * (1 - Math.clamp(at[c * 3 + 1], 0, 1)) : 1;
         float shade = (wanted.light.shaded ? leaf.shade() : 1) * (wanted.light.apart ? 1 : corner);
         int colour = (wanted.light.apart ? (int)(corner * 255) : 255) << 24 | (int)((tint & 255) * shade) << 16 | (int)((tint >> 8 & 255) * shade) << 8 | (int)((tint >> 16 & 255) * shade);
         float px = at[c * 3] + dx;
         float py = at[c * 3 + 1] + dy;
         float pz = at[c * 3 + 2] + dz;
         data.putFloat(x + px).putFloat(y + py).putFloat(z + pz).putInt(colour).putShort(part(uv[c * 2])).putShort(part(uv[c * 2 + 1]));
         data.putShort((short)0).putShort((short)(light << 4)).putInt(packedNormal);
         data.putShort((short)id).putShort((short)-1).putShort(part(midU)).putShort(part(midV)).putInt(packedTangent);
         data.put((byte)((0.5F - px) * 64)).put((byte)((0.5F - py) * 64)).put((byte)((0.5F - pz) * 64)).put((byte)0);
      }
   }

   private static short part(float of) {
      return (short)Math.round(of * 65535);
   }

   private static int bytes(float x, float y, float z, float w) {
      return (int)(x * 127) & 255 | ((int)(y * 127) & 255) << 8 | ((int)(z * 127) & 255) << 16 | ((int)(w * 127) & 255) << 24;
   }

   // ---- the render thread ----

   /** The textures changed. */
   void repaint() {
      this.turn++;
   }

   /** How many sixteenths of a chunk's plants are shown this far away. */
   private int steps(double distance, double edge) {
      double part = 1 - Math.max(0, distance - edge) / this.width;
      return part <= 0 ? 0 : Math.min(STEPS, (int)Math.ceil(part * STEPS));
   }

   private void plan(NearGpu blocks, double cameraX, double cameraZ) {
      Object ids = Afaics.iris() ? IrisLink.blocks() : null;
      boolean moved = !this.anchored || Math.abs(cameraX - this.anchorX) > AWAY || Math.abs(cameraZ - this.anchorZ) > AWAY;
      if (moved) {
         this.anchored = true;
         this.anchorX = (int)Math.floor(cameraX / 4096 + 0.5) * 4096;
         this.anchorZ = (int)Math.floor(cameraZ / 4096 + 0.5) * 4096;
      }

      Light light = Afaics.iris() ? IrisLink.light() : this.light;
      boolean anew = moved || ids != this.ids || !light.equals(this.light);
      this.light = light;
      this.ids = ids;
      if (!anew && this.frames++ < 20 && Math.abs(cameraX - this.plannedX) + Math.abs(cameraZ - this.plannedZ) < 8) {
         return;
      }

      this.frames = 0;
      this.plannedX = cameraX;
      this.plannedZ = cameraZ;
      double edge = FarView.game();
      int reach = (int)Math.ceil((edge + this.width) / 16) + 1;
      int cx = (int)Math.floor(cameraX / 16);
      int cz = (int)Math.floor(cameraZ / 16);
      List<Wanted> wanted = new ArrayList<>();
      Map<Long, Wanted> asked = new HashMap<>();
      for (int z = cz - reach; z <= cz + reach; z++) {
         for (int x = cx - reach; x <= cx + reach; x++) {
            double distance = distance(x, z, cameraX, cameraZ);
            // (Those just inside are ready before the game lets go of them.)
            int steps = distance < edge - NEARER ? 0 : steps(distance - 24, edge);
            byte[] packed = steps == 0 ? null : this.world.near.packed(x, z);
            if (packed == null) {
               continue;
            }

            long key = key(x, z);
            Patch patch = this.patches.get(key);
            Wanted has = patch == null ? null : patch.wanted;
            double way = Math.atan2(cameraZ - z * 16 - 8, cameraX - x * 16 - 8);
            // In quarters: not made again at every step.
            int quarters = (steps + 3 >> 2) * 4;
            if (has != null && has.packed == packed && has.steps >= steps && has.steps <= quarters + 8 && this.fits(has) && turned(has.way, way) < TURN) {
               continue;
            }

            Wanted now = this.asked.get(key);
            if (now == null || now.packed != packed || now.steps != quarters || !this.fits(now) || turned(now.way, way) >= TURN) {
               now = new Wanted(x, z, packed, quarters, this.anchorX, this.anchorZ, ids, this.light, this.turn, way);
            }

            asked.put(key, now);
            wanted.add(now);
         }
      }

      this.asked.clear();
      this.asked.putAll(asked);
      wanted.sort(Comparator.comparingDouble(w -> distance(w.x, w.z, cameraX, cameraZ)));
      this.next = new AtomicInteger(Integer.MAX_VALUE / 2);
      this.work = List.copyOf(wanted);
      this.next = new AtomicInteger();
      for (Iterator<Map.Entry<Long, Patch>> all = this.patches.entrySet().iterator(); all.hasNext();) {
         Patch patch = all.next().getValue();
         double distance = distance(patch.wanted.x, patch.wanted.z, cameraX, cameraZ);
         if (!this.fits(patch.wanted) || distance > edge + this.width + 48 || distance < edge - NEARER - 24) {
            this.pieces.give(patch.at, patch.faces);
            all.remove();
         }
      }
   }

   private static double turned(double one, double other) {
      double by = Math.abs(one - other);
      return Math.min(by, Math.PI * 2 - by);
   }

   private boolean fits(Wanted wanted) {
      return wanted.anchorX == this.anchorX && wanted.anchorZ == this.anchorZ && wanted.ids == this.ids && wanted.light.equals(this.light) && wanted.turn == this.turn;
   }

   private static double distance(int x, int z, double cameraX, double cameraZ) {
      double dx = x * 16 + 8 - cameraX;
      double dz = z * 16 + 8 - cameraZ;
      return Math.sqrt(dx * dx + dz * dz);
   }

   private void send() {
      long sent = 0;
      for (Made made; sent < SENT && (made = this.made.poll()) != null;) {
         long key = key(made.wanted.x, made.wanted.z);
         if (this.asked.get(key) == made.wanted && this.fits(made.wanted)) {
            this.asked.remove(key);
            Patch old = this.patches.remove(key);
            if (old != null) {
               this.pieces.give(old.at, old.faces);
            }

            Patch patch = new Patch();
            patch.wanted = made.wanted;
            patch.upTo = made.upTo;
            patch.faces = made.upTo[STEPS];
            patch.low = made.low;
            patch.high = made.high;
            if (patch.faces > 0) {
               patch.at = this.place(patch.faces);
               GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, this.buffer);
               GL15C.glBufferSubData(GL31C.GL_COPY_WRITE_BUFFER, (long)patch.at * FACE, made.data);
               GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, 0);
               sent += (long)patch.faces * FACE;
            }

            this.patches.put(key, patch);
         }

         if (made.data != null) {
            MemoryUtil.memFree(made.data);
         }
      }
   }

   private int place(int faces) {
      for (int at; ; ) {
         at = this.pieces.take(faces);
         if (at >= 0) {
            return at;
         }

         int old = this.room;
         this.room += Math.max(faces, old / 4);
         int larger = make(this.room);
         GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, this.buffer);
         GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, larger);
         GL31C.glCopyBufferSubData(GL31C.GL_COPY_READ_BUFFER, GL31C.GL_COPY_WRITE_BUFFER, 0, 0, (long)old * FACE);
         GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, 0);
         GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, 0);
         GL15C.glDeleteBuffers(this.buffer);
         this.buffer = larger;
         this.pieces.give(old, this.room - old);
      }
   }

   /** After the solid far land and before the game's: farDepth: that land's depth. */
   void draw(NearGpu blocks, Matrix4fc view, Matrix4fc projection, double x, double y, double z, int farDepth) {
      this.plan(blocks, x, z);
      this.send();
      this.counts.clear();
      this.bases.clear();
      this.shown = 0;
      double edge = FarView.game();
      FrustumIntersection seen = new FrustumIntersection(projection.mul(view, new Matrix4f()), false);
      for (Patch patch : this.patches.values()) {
         int cx = patch.wanted.x;
         int cz = patch.wanted.z;
         int faces = patch.upTo[Math.min(steps(distance(cx, cz, x, z), edge), patch.wanted.steps)];
         float px = (float)(cx * 16.0 - x);
         float pz = (float)(cz * 16.0 - z);
         if (faces == 0 || blocks.game(cx, cz) || !seen.testAab(px - 1, (float)(patch.low - y), pz - 1, px + 17, (float)(patch.high - y), pz + 17)) {
            continue;
         }

         this.shown += faces;
         for (int from = 0; from < faces; from += LONGEST) {
            if (!this.counts.hasRemaining()) {
               this.counts = MemoryUtil.memRealloc(this.counts, this.counts.capacity() * 2);
               this.bases = MemoryUtil.memRealloc(this.bases, this.bases.capacity() * 2);
               MemoryUtil.memFree(this.starts);
               this.starts = MemoryUtil.memCallocPointer(this.counts.capacity());
            }

            this.counts.put(Math.min(faces - from, LONGEST) * 6);
            this.bases.put((patch.at + from) * 4);
         }
      }

      if (this.shown == 0) {
         return;
      }

      // What far hills hide must stay hidden: their depth goes into the game's for the time being.
      this.hidden.put(farDepth);
      try {
         Matrix4f moved = new Matrix4f(view).translate((float)(this.anchorX - x), (float)-y, (float)(this.anchorZ - z));
         Mc.cutout(moved, projection, this::draw);
      } finally {
         this.hidden.remove(farDepth);
      }
   }

   /** With the game's program for leaves and grass bound, or the pack's. */
   private void draw() {
      int program = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM);
      int array = GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING);
      int bound = GL11C.glGetInteger(GL15C.GL_ARRAY_BUFFER_BINDING);
      GL30C.glBindVertexArray(this.array);
      GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, this.buffer);
      int[] used = {attribute(program, "Position", 3, GL11C.GL_FLOAT, false, 0), attribute(program, "Color", 4, GL11C.GL_UNSIGNED_BYTE, true, 12),
         attribute(program, "UV0", 2, GL11C.GL_UNSIGNED_SHORT, true, 16), attribute(program, "UV2", 2, GL11C.GL_SHORT, false, 20), attribute(program, "Normal", 3, GL11C.GL_BYTE, true, 24),
         attribute(program, "mc_Entity", 2, GL11C.GL_SHORT, false, 28), attribute(program, "mc_midTexCoord", 2, GL11C.GL_UNSIGNED_SHORT, true, 32),
         attribute(program, "at_tangent", 4, GL11C.GL_BYTE, true, 36), attribute(program, "at_midBlock", 4, GL11C.GL_BYTE, false, 40)};
      // Packs cut their blocks off where the game's chunks end.
      int far = GL20C.glGetUniformLocation(program, "far");
      float before = far < 0 ? 0 : GL20C.glGetUniformf(program, far);
      if (far >= 0) {
         GL20C.glUniform1f(far, before + this.width * 2 + 64);
      }

      GL32C.nglMultiDrawElementsBaseVertex(GL11C.GL_TRIANGLES, MemoryUtil.memAddress(this.counts, 0), GL11C.GL_UNSIGNED_INT, MemoryUtil.memAddress(this.starts, 0), this.counts.position(),
         MemoryUtil.memAddress(this.bases, 0));
      if (far >= 0) {
         GL20C.glUniform1f(far, before);
      }

      for (int location : used) {
         if (location >= 0) {
            GL20C.glDisableVertexAttribArray(location);
         }
      }

      GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, bound);
      GL30C.glBindVertexArray(array);
   }

   private static int attribute(int program, String name, int size, int type, boolean whole, int at) {
      int location = GL20C.glGetAttribLocation(program, "iris_" + name);
      location = location >= 0 ? location : GL20C.glGetAttribLocation(program, name);
      if (location < 0) {
         return -1;
      }

      GL20C.glEnableVertexAttribArray(location);
      if (type != GL11C.GL_FLOAT && !whole && integer(program, location)) {
         GL30C.glVertexAttribIPointer(location, size, type, CORNER, at);
      } else {
         GL20C.glVertexAttribPointer(location, size, type, whole, CORNER, at);
      }

      return location;
   }

   private static boolean integer(int program, int location) {
      int all = GL20C.glGetProgrami(program, GL20C.GL_ACTIVE_ATTRIBUTES);
      try (MemoryStack stack = MemoryStack.stackPush()) {
         IntBuffer size = stack.mallocInt(1);
         IntBuffer type = stack.mallocInt(1);
         for (int i = 0; i < all; i++) {
            String name = GL20C.glGetActiveAttrib(program, i, size, type);
            if (GL20C.glGetAttribLocation(program, name) == location) {
               int kind = type.get(0);
               return kind == GL11C.GL_INT || kind == GL11C.GL_UNSIGNED_INT || kind >= GL20C.GL_INT_VEC2 && kind <= GL20C.GL_INT_VEC4
                  || kind >= GL30C.GL_UNSIGNED_INT_VEC2 && kind <= GL30C.GL_UNSIGNED_INT_VEC4;
            }
         }
      }

      return false;
   }

   /** For the log. */
   String report() {
      return String.format(java.util.Locale.ROOT, "grass: %,d faces in %d draws, %d patches, %d wanted, %d MB of %d, %d made (%.2f ms of thread time each)", this.shown, this.counts.position(), this.patches.size(),
         this.asked.size(), this.patches.values().stream().mapToLong(patch -> patch.faces).sum() * FACE >> 20, (long)this.room * FACE >> 20, this.count.sum(), this.nanos.sum() / 1e6 / Math.max(1, this.count.sum()));
   }

   void free() {
      GL30C.glDeleteVertexArrays(this.array);
      GL15C.glDeleteBuffers(new int[]{this.indices, this.buffer});
      this.hidden.free();
      MemoryUtil.memFree(this.counts);
      MemoryUtil.memFree(this.bases);
      MemoryUtil.memFree(this.starts);
      for (Made made; (made = this.made.poll()) != null;) {
         if (made.data != null) {
            MemoryUtil.memFree(made.data);
         }
      }
   }
}
