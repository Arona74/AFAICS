package com.afaics.render;

import com.afaics.near.CellMesh;
import com.afaics.near.Halves;
import com.afaics.near.Near;
import com.afaics.platform.Mc;
import com.afaics.surface.Surface;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.system.MemoryUtil;

/**
 * The blocks around the player on the graphics card: one buffer of faces, which {@link Shaders#INPUT} reads in the vertex
 * stage, drawn in one call. A small map of chunks says where the game draws its own, where there are blocks of ours, and
 * where the surface's finest level is there to turn into.
 */
final class NearGpu {
   private static final int CELL = Near.CELL;
   /** Chunks a side of the map (a power of two, from 256 on): room for all blocks. */
   private final int side;
   private static final byte GAME = 1;
   private static final byte BLOCKS = 2;
   private static final byte SURFACE = 4;
   /** There are large blocks ({@link Halves}). */
   private static final byte HALF = 8;
   /** Bytes of faces sent a frame at most, but for the first cell. */
   private static final int SENT = 3 << 20;
   /** Blocks beyond the last ones drawn at which a cell's faces are let go. */
   private static final int KEEP = 80;
   /** Faces one draw can have. */
   private static final int LONGEST = 1 << 16;

   private static final class Section {
      int number;
      int y;
      int at;
      int[] from;
      int water;
      int waters;
   }

   private static final class Cell {
      int x;
      int z;
      Section[] sections;
      boolean[] chunks;
      int[] low;
      int[] high;
      double distance;
      final long since = System.nanoTime();
      /** Of blocks twice as large, 0 or 1; its size in blocks. */
      int half;
      int size;
   }

   private final Near near;
   private final FarWorld world;
   private final BlockLooks looks;
   private final int array = GL30C.glGenVertexArrays();
   private final int indices = GL15C.glGenBuffers();
   private final int faceTexture = GL11C.glGenTextures();
   private final int sectionBuffer = GL15C.glGenBuffers();
   private final int sectionTexture = GL11C.glGenTextures();
   private final int lookBuffer = GL15C.glGenBuffers();
   private final int lookTexture = GL11C.glGenTextures();
   private final int mapTexture = GL11C.glGenTextures();
   private int faceBuffer;
   private int room = 1 << 20;
   /** Of the buffer of faces. */
   private final Pieces pieces = new Pieces();
   private final ArrayDeque<Integer> freeNumbers = new ArrayDeque<>();
   private int numbers;
   private int looksSent;
   private final Map<Long, Cell> cells = new HashMap<>();
   private final Map<Long, Cell> halves = new HashMap<>();
   private List<Cell> order = new ArrayList<>();
   private boolean reorder;
   private int orderX = Integer.MIN_VALUE;
   private int orderZ;
   private final byte[] map;
   private final byte[] sentMap;
   private final ByteBuffer mapBuffer;
   /** Chunks whose sections the game has ready, looked at in turns. */
   private final boolean[] ready;
   /** Of those: which the game was seen to draw. Only then ours go: between the two is a frame or more with neither. */
   private final boolean[] settled;
   /** When it could have drawn those it was not seen to draw yet, in System.nanoTime(); 0: no wait. */
   private final long[] waiting;
   /** And when a part of those was first seen drawn. */
   private final long[] partly;
   /** The chunks in question in this frame, x and z, and the sections drawn of them. */
   private final it.unimi.dsi.fastutil.ints.IntArrayList asked = new it.unimi.dsi.fastutil.ints.IntArrayList();
   private final boolean[] ask;
   private final it.unimi.dsi.fastutil.longs.LongOpenHashSet drawn = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
   /** Longest wait for the rest of a chunk that is drawn in part: sections with nothing to draw are never named. */
   private static final long REST = 60_000_000L;
   /** For the log: chunks that came later than they were ready (within a second), and the longest wait. */
   private int late;
   private long latest;
   private int turn;
   private int readyX;
   private int readyZ;
   private int readyReach = -1;
   private double cameraX;
   private double cameraZ;
   /** Where the map says that the game draws its own. */
   private final it.unimi.dsi.fastutil.ints.IntArrayList games = new it.unimi.dsi.fastutil.ints.IntArrayList();
   private IntBuffer counts = MemoryUtil.memAllocInt(1 << 13);
   private IntBuffer bases = MemoryUtil.memAllocInt(1 << 13);
   private PointerBuffer starts = MemoryUtil.memCallocPointer(1 << 13);
   /** Draws of the last look: the solid ones first. */
   private int solids;
   private int waters;
   private long faces;
   private long kept;
   /** For the log: how often a chunk of the game's was taken for ours again, and where the camera was. */
   private long lost;
   private double lostX;
   private double lostZ;

   NearGpu(FarWorld world) {
      this.world = world;
      int most = Math.max(world.quality.near(), world.quality.large()) + KEEP + 2 * CELL;
      this.side = Math.max(256, Integer.highestOneBit(most * 2 / 16 - 1) * 2);
      this.map = new byte[this.side * this.side];
      this.sentMap = new byte[this.map.length];
      this.ready = new boolean[this.map.length];
      this.settled = new boolean[this.map.length];
      this.waiting = new long[this.map.length];
      this.partly = new long[this.map.length];
      this.ask = new boolean[this.map.length];
      this.mapBuffer = MemoryUtil.memAlloc(this.map.length);
      this.near = world.near;
      this.looks = world.looks;
      this.pieces.give(0, this.room);
      this.faceBuffer = buffer(GL15C.glGenBuffers(), this.room * 8L);
      buffer(this.sectionBuffer, 65_536 * 16L);
      buffer(this.lookBuffer, 65_536L * BlockLooks.PARTS * 4);
      int active = Units.active(Units.FACES);
      texture(this.faceTexture, GL30C.GL_RG32UI, this.faceBuffer);
      texture(this.sectionTexture, GL30C.GL_RGBA32I, this.sectionBuffer);
      texture(this.lookTexture, GL30C.GL_RGBA32UI, this.lookBuffer);
      GL11C.glBindTexture(GL31C.GL_TEXTURE_BUFFER, 0);
      GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, this.mapTexture);
      GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
      GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
      GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
      this.sendMap(true);
      GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, 0);
      org.lwjgl.opengl.GL13C.glActiveTexture(active);

      GL30C.glBindVertexArray(this.array);
      IntBuffer corners = MemoryUtil.memAllocInt(LONGEST * 6);
      for (int face = 0; face < LONGEST; face++) {
         int a = face * 4;
         corners.put(a).put(a + 1).put(a + 2).put(a).put(a + 2).put(a + 3);
      }

      GL15C.glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, this.indices);
      GL15C.glBufferData(GL15C.GL_ELEMENT_ARRAY_BUFFER, corners.flip(), GL15C.GL_STATIC_DRAW);
      MemoryUtil.memFree(corners);
      GL30C.glBindVertexArray(0);
   }

   private static int buffer(int buffer, long bytes) {
      GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, buffer);
      GL15C.glBufferData(GL31C.GL_COPY_WRITE_BUFFER, bytes, GL15C.GL_DYNAMIC_DRAW);
      GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, 0);
      return buffer;
   }

   private static void texture(int texture, int format, int buffer) {
      GL11C.glBindTexture(GL31C.GL_TEXTURE_BUFFER, texture);
      GL31C.glTexBuffer(GL31C.GL_TEXTURE_BUFFER, format, buffer);
   }

   private static long key(int x, int z) {
      return (long)x << 32 | z & 0xFFFFFFFFL;
   }

   // ---- the buffer of faces ----

   private int place(int faces) {
      if (faces == 0) {
         return 0;
      }

      int at = this.pieces.take(faces);
      if (at >= 0) {
         return at;
      }

      // Twice as large, the old one copied over.
      int old = this.room;
      while (this.room - old < faces) {
         this.room *= 2;
      }

      int larger = buffer(GL15C.glGenBuffers(), this.room * 8L);
      GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, this.faceBuffer);
      GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, larger);
      GL31C.glCopyBufferSubData(GL31C.GL_COPY_READ_BUFFER, GL31C.GL_COPY_WRITE_BUFFER, 0, 0, old * 8L);
      GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, 0);
      GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, 0);
      GL15C.glDeleteBuffers(this.faceBuffer);
      this.faceBuffer = larger;
      int active = Units.active(Units.FACES);
      texture(this.faceTexture, GL30C.GL_RG32UI, larger);
      GL11C.glBindTexture(GL31C.GL_TEXTURE_BUFFER, 0);
      org.lwjgl.opengl.GL13C.glActiveTexture(active);
      this.pieces.give(old, this.room - old);
      return this.place(faces);
   }

   private void write(int at, long[] faces, int number) {
      if (faces.length == 0) {
         return;
      }

      ByteBuffer data = MemoryUtil.memAlloc(faces.length * 8);
      for (long face : faces) {
         data.putLong(face | (long)number << 48);
      }

      GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, this.faceBuffer);
      GL15C.glBufferSubData(GL31C.GL_COPY_WRITE_BUFFER, at * 8L, data.flip());
      MemoryUtil.memFree(data);
   }

   // ---- every frame ----

   /** Takes new faces, lets go of far ones. */
   void send(Surface surface, double cameraX, double cameraZ) {
      int unpack = GL11C.glGetInteger(GL31C.GL_PIXEL_UNPACK_BUFFER_BINDING);
      GL15C.glBindBuffer(GL31C.GL_PIXEL_UNPACK_BUFFER, 0);
      long sent = 0;
      while (sent < SENT) {
         CellMesh mesh = this.near.poll();
         if (mesh == null && this.world.halves != null) {
            mesh = this.world.halves.poll();
         }

         if (mesh == null) {
            break;
         }

         sent += this.add(mesh);
      }

      int count = this.looks.count();
      if (count > this.looksSent) {
         int[] all = this.looks.all();
         IntBuffer data = MemoryUtil.memAllocInt((count - this.looksSent) * BlockLooks.PARTS);
         data.put(all, this.looksSent * BlockLooks.PARTS, data.capacity()).flip();
         GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, this.lookBuffer);
         GL15C.glBufferSubData(GL31C.GL_COPY_WRITE_BUFFER, this.looksSent * BlockLooks.PARTS * 4L, data);
         MemoryUtil.memFree(data);
         this.looksSent = count;
      }

      GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, 0);
      int x = (int)Math.floor(cameraX / CELL);
      int z = (int)Math.floor(cameraZ / CELL);
      if (this.reorder || x != this.orderX || z != this.orderZ) {
         this.reorder = false;
         this.orderX = x;
         this.orderZ = z;
         this.sort(cameraX, cameraZ);
      }

      this.map(surface, cameraX, cameraZ);
      int active = Units.active(Units.MASK);
      GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, this.mapTexture);
      this.sendMap(false);
      GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, 0);
      org.lwjgl.opengl.GL13C.glActiveTexture(active);
      GL15C.glBindBuffer(GL31C.GL_PIXEL_UNPACK_BUFFER, unpack);
   }

   /** The textures changed. */
   void repaint() {
      this.looksSent = 0;
   }

   private long add(CellMesh mesh) {
      Map<Long, Cell> cells = mesh.half ? this.halves : this.cells;
      Cell old = cells.get(key(mesh.x, mesh.z));
      if (old != null) {
         this.drop(old);
      }

      Cell cell = new Cell();
      cell.half = mesh.half ? 1 : 0;
      cell.size = CELL << cell.half;
      cell.x = mesh.x;
      cell.z = mesh.z;
      cell.chunks = mesh.chunks;
      cell.low = mesh.low;
      cell.high = mesh.high;
      cell.sections = new Section[mesh.sections.size()];
      long bytes = 0;
      for (int s = 0; s < cell.sections.length; s++) {
         CellMesh.Section made = mesh.sections.get(s);
         Section section = new Section();
         section.number = this.freeNumbers.isEmpty() ? Math.min(this.numbers++, 65_535) : this.freeNumbers.pop();
         section.y = made.y();
         section.from = made.from();
         section.at = this.place(made.faces().length);
         this.write(section.at, made.faces(), section.number);
         section.waters = made.water() == null ? 0 : made.water().length;
         section.water = this.place(section.waters);
         if (section.waters > 0) {
            this.write(section.water, made.water(), section.number);
         }

         bytes += (made.faces().length + section.waters) * 8L;
         GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, this.sectionBuffer);
         GL15C.glBufferSubData(GL31C.GL_COPY_WRITE_BUFFER, section.number * 16L, new int[]{mesh.x, made.y(), mesh.z, cell.half});
         cell.sections[s] = section;
      }

      this.kept += bytes / 8;
      cells.put(key(mesh.x, mesh.z), cell);
      this.mark(cell, true);

      this.reorder = true;
      return bytes + 1024;
   }

   private void drop(Cell cell) {
      for (Section section : cell.sections) {
         int faces = section.from[CellMesh.SIDES];
         this.pieces.give(section.at, faces);
         this.pieces.give(section.water, section.waters);
         this.freeNumbers.push(section.number);
         this.kept -= faces + section.waters;
      }

      (cell.half == 1 ? this.halves : this.cells).remove(key(cell.x, cell.z));
      this.mark(cell, false);
   }

   /** Says on the map where the cell has blocks, or that it no longer has. */
   private void mark(Cell cell, boolean there) {
      int side = 2 << cell.half;
      byte mark = cell.half == 1 ? HALF : BLOCKS;
      for (int c = 0; c < side * side; c++) {
         int x = c % side;
         int z = c / side;
         int at = at(cell.x * side + x, cell.z * side + z);
         boolean has = there && cell.chunks[(z >> cell.half) * 2 + (x >> cell.half)];
         this.map[at] = (byte)(has ? this.map[at] | mark : this.map[at] & ~mark);
         this.ready[at] &= cell.half == 1;
      }
   }

   private void sort(double cameraX, double cameraZ) {
      List<Cell> order = new ArrayList<>(this.cells.values());
      order.addAll(this.halves.values());
      for (Cell cell : order) {
         double size = cell.size;
         double dx = Math.max(Math.max(cell.x * size - cameraX, cameraX - (cell.x + 1) * size), 0);
         double dz = Math.max(Math.max(cell.z * size - cameraZ, cameraZ - (cell.z + 1) * size), 0);
         cell.distance = Math.sqrt(dx * dx + dz * dz);
      }

      order.sort(Comparator.comparingDouble(cell -> cell.distance));
      for (Cell cell : order) {
         if (cell.half == 0 && cell.distance > this.world.quality.near() + KEEP) {
            this.drop(cell);
            this.near.dropped(cell.x, cell.z);
         } else if (cell.half == 1 && (cell.distance > this.world.quality.large() + KEEP || cell.distance < this.world.quality.change() - 6 * KEEP)) {
            this.drop(cell);
            this.world.halves.dropped(cell.x, cell.z);
         }
      }

      order.removeIf(cell -> (cell.half == 1 ? this.halves : this.cells).get(key(cell.x, cell.z)) != cell);
      this.order = order;
   }

   // ---- the map ----

   private int at(int chunkX, int chunkZ) {
      return (chunkZ & this.side - 1) * this.side + (chunkX & this.side - 1);
   }

   private void map(Surface surface, double cameraX, double cameraZ) {
      this.cameraX = cameraX;
      this.cameraZ = cameraZ;
      int middleX = (int)Math.floor(cameraX / 16);
      int middleZ = (int)Math.floor(cameraZ / 16);
      // (Tiles come and go now and then only.)
      this.turn = this.turn + 1 & 7;
      for (int z = -this.side / 2 + this.turn * 8; z < this.side / 2; z += 64) {
         for (int x = -this.side / 2; x < this.side / 2; x += 8) {
            int cx = (middleX + x) & ~7;
            int cz = (middleZ + z) & ~7;
            boolean there = surface != null && surface.finest(cx * 16, cz * 16);
            for (int c = 0; c < 64; c++) {
               int at = at(cx + (c & 7), cz + (c >> 3));
               this.map[at] = (byte)(this.map[at] & ~SURFACE | (there ? SURFACE : 0));
            }
         }
      }

      ClientLevel level = Minecraft.getInstance().level;
      // (Sodium: one more for the last block before the next chunk.)
      int reach = Minecraft.getInstance().options.getEffectiveRenderDistance() + 1;
      // What the game had at the place left behind says nothing about the next visit.
      for (int z = this.readyZ - this.readyReach; z <= this.readyZ + this.readyReach && (middleX != this.readyX || middleZ != this.readyZ || reach != this.readyReach); z++) {
         for (int x = this.readyX - this.readyReach; x <= this.readyX + this.readyReach; x++) {
            if (Math.abs(x - middleX) > reach || Math.abs(z - middleZ) > reach) {
               int at = at(x, z);
               this.ready[at] = false;
               this.settled[at] = false;
               this.waiting[at] = 0;
            }
         }
      }

      this.readyX = middleX;
      this.readyZ = middleZ;
      this.readyReach = reach;
      int[] before = this.games.toIntArray();
      for (int at : before) {
         this.map[at] &= ~GAME;
      }

      this.games.clear();
      this.asked.clear();
      for (int dz = -reach; dz <= reach; dz++) {
         for (int dx = -reach; dx <= reach; dx++) {
            int cx = middleX + dx;
            int cz = middleZ + dz;
            int at = at(cx, cz);
            if ((this.map[at] & BLOCKS) == 0) {
               continue;
            }

            boolean within = FarView.drawn(cx, cz, cameraX, cameraZ);
            // Those not ready at every frame: faces made anew forget it, and ours would show through the game's leaves until then.
            if ((cx + cz * 3 & 7) == this.turn || within && !this.ready[at]) {
               this.ready[at] = this.ready(level, cx, cz);
            }

            if (this.ready[at] && within && this.settled[at]) {
               this.map[at] |= GAME;
               this.games.add(at);
            } else if (this.ready[at] && (within || this.settled[at])) {
               this.asked.add(cx);
               this.asked.add(cz);
               this.ask[at] = true;
            } else {
               this.settled[at] = false;
               this.waiting[at] = 0;
            }
         }
      }

      this.ask(level);

      if (cameraX == this.lostX && cameraZ == this.lostZ) {
         for (int at : before) {
            this.lost += (this.map[at] & GAME) == 0 ? 1 : 0;
         }
      }

      this.lostX = cameraX;
      this.lostZ = cameraZ;
   }

   /** Whether this chunk is left to the game in this frame. (The map repeats: only for chunks nearer than half of it.) */
   boolean games(int chunkX, int chunkZ) {
      return Math.abs(chunkX - this.readyX) <= this.readyReach && Math.abs(chunkZ - this.readyZ) <= this.readyReach && (this.map[at(chunkX, chunkZ)] & GAME) != 0;
   }

   /** Ours go when the game's are drawn, and come when they no longer are. */
   private void ask(ClientLevel level) {
      if (this.asked.isEmpty()) {
         return;
      }

      this.drawn.clear();
      boolean known = Drawn.each((x, y, z) -> {
         if (Math.abs(x - this.readyX) <= this.readyReach && Math.abs(z - this.readyZ) <= this.readyReach && this.ask[at(x, z)]) {
            this.drawn.add(net.minecraft.core.SectionPos.asLong(x, y, z));
         }
      });
      long now = System.nanoTime();
      for (int i = 0; i < this.asked.size(); i += 2) {
         int cx = this.asked.getInt(i);
         int cz = this.asked.getInt(i + 1);
         int at = at(cx, cz);
         this.ask[at] = false;
         if (this.waiting[at] == 0) {
            this.waiting[at] = now;
         }

         long waited = now - this.waiting[at];
         int parts = known ? this.parts(level, cx, cz) : waited > REST ? 2 : 0;
         if (parts == 0 || this.partly[at] == 0) {
            this.partly[at] = parts == 0 ? 0 : now;
         }

         // (One the game lets go of has no need of all its parts.)
         if (this.settled[at] ? parts > 0 && known : parts == 2 || parts == 1 && now - this.partly[at] > REST) {
            if (!this.settled[at] && waited > 0 && waited < 1_000_000_000L) {
               this.late++;
               this.latest = Math.max(this.latest, waited);
            }

            this.settled[at] = true;
            this.map[at] |= GAME;
            this.games.add(at);
         } else if (this.settled[at]) {
            this.settled[at] = false;
            this.waiting[at] = 0;
         }
      }
   }

   /** Of the sections the game has of a chunk where we have blocks: 2, all are drawn, 1, some, 0, none. */
   private int parts(ClientLevel level, int x, int z) {
      Cell cell = this.cells.get(key(x >> 1, z >> 1));
      LevelChunk chunk = level.getChunkSource().getChunk(x, z, false);
      if (cell == null || chunk == null) {
         return 0;
      }

      int c = (z & 1) * 2 + (x & 1);
      boolean some = false;
      boolean all = true;
      for (int y = cell.low[c]; y <= cell.high[c]; y++) {
         int s = level.getSectionIndexFromSectionY(y);
         if (s >= 0 && s < chunk.getSectionsCount() && !chunk.getSection(s).hasOnlyAir()) {
            boolean there = this.drawn.contains(net.minecraft.core.SectionPos.asLong(x, y, z));
            some |= there;
            all &= there;
         }
      }

      return some ? all ? 2 : 1 : 0;
   }

   /** Whether the chunk's water is drawn in its own place, by the game or as blocks not yet sinking into the surface. */
   boolean water(int chunkX, int chunkZ) {
      double dx = chunkX * 16 + 8 - this.cameraX;
      double dz = chunkZ * 16 + 8 - this.cameraZ;
      double most = (Shaders.moved != null ? Shaders.moved[0] : Math.min(this.world.quality.change(), this.world.quality.sinks())) - 48;
      return most > 0 && dx * dx + dz * dz < most * most && (this.map[at(chunkX, chunkZ)] & BLOCKS) != 0 || this.games(chunkX, chunkZ);
   }

   /** Whether the game shows this chunk itself. */
   boolean game(int x, int z) {
      if (!FarRender.packed()) {
         return this.games(x, z);
      }

      // Packs thin their last ones out: those count by their middle.
      double dx = x * 16 + 8 - this.cameraX;
      double dz = z * 16 + 8 - this.cameraZ;
      double most = FarView.game();
      return this.ready[at(x, z)] && dx * dx + dz * dz < most * most && (this.map[at(x, z)] & BLOCKS) != 0;
   }

   /** Whether the game has everything of the chunk that we would show. */
   private boolean ready(ClientLevel level, int x, int z) {
      Cell cell = this.cells.get(key(x >> 1, z >> 1));
      LevelChunk chunk = level.getChunkSource().getChunk(x, z, false);
      if (cell == null || chunk == null) {
         return false;
      }

      int c = (z & 1) * 2 + (x & 1);
      BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
      for (int y = cell.low[c]; y <= cell.high[c]; y++) {
         int s = level.getSectionIndexFromSectionY(y);
         if (s < 0 || s >= chunk.getSectionsCount()) {
            continue;
         }

         LevelChunkSection section = chunk.getSection(s);
         if (!section.hasOnlyAir() && !Mc.shown(pos.set(x * 16 + 8, y * 16 + 8, z * 16 + 8))) {
            return false;
         }
      }

      return true;
   }

   private void sendMap(boolean first) {
      if (!first && Arrays.equals(this.map, this.sentMap)) {
         return;
      }

      System.arraycopy(this.map, 0, this.sentMap, 0, this.map.length);
      this.mapBuffer.clear();
      this.mapBuffer.put(this.map).flip();
      GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, 4);
      GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, 0);
      GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, 0);
      GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, 0);
      if (first) {
         GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_R8UI, this.side, this.side, 0, GL30C.GL_RED_INTEGER, GL11C.GL_UNSIGNED_BYTE, this.mapBuffer);
      } else {
         GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, this.side, this.side, GL30C.GL_RED_INTEGER, GL11C.GL_UNSIGNED_BYTE, this.mapBuffer);
      }
   }

   // ---- drawing ----

   /** Works out what the camera sees, nearest first. */
   void look(Matrix4fc view, Matrix4fc projection, double cameraX, double cameraY, double cameraZ) {
      this.counts.clear();
      this.bases.clear();
      this.faces = 0;
      FrustumIntersection seen = new FrustumIntersection(projection.mul(view, new Matrix4f()), false);
      int lowest = FarView.section(false, cameraY);
      int highest = FarView.section(true, cameraY);
      com.afaics.Quality quality = this.world.quality;
      List<Section> wet = new ArrayList<>();
      for (Cell cell : this.order) {
         if (cell.sections.length == 0) {
            continue;
         }

         int size = cell.size;
         float x = (float)(cell.x * (double)size - cameraX);
         float z = (float)(cell.z * (double)size - cameraZ);
         boolean covered = cell.half == 0;
         // Small blocks past the change-over, or large ones before it, with the others in their place.
         float middle = (float)Math.sqrt((x + size / 2.0F) * (x + size / 2.0F) + (z + size / 2.0F) * (z + size / 2.0F));
         boolean other = cell.half == 0 ? middle > quality.change() + 1 : middle < quality.change() - 24;
         for (int c = 0; c < 4 && (covered || other); c++) {
            int span = 1 << cell.half;
            byte map = this.map[at((cell.x * 2 + (c & 1)) * span, (cell.z * 2 + (c >> 1)) * span)];
            covered &= !cell.chunks[c] || (map & GAME) != 0;
            other &= !cell.chunks[c] || (map & (cell.half == 0 ? HALF : BLOCKS)) != 0;
         }

         float least = (float)FarView.least(x, z, x + size, z + size);
         float most = (float)FarView.most(x, z, x + size, z + size);
         float low = (float)(cell.sections[0].y * (double)size - cameraY);
         float high = (float)((cell.sections[cell.sections.length - 1].y + 1) * (double)size - cameraY);
         if (other || cell.distance > (cell.half == 0 ? quality.near() : Shaders.sink(1)) || covered && cell.sections[0].y * size >> 4 >= lowest && ((cell.sections[cell.sections.length - 1].y + 1) * size >> 4) - 1 <= highest
            || !seen.testAab(x, low - most - 8, z, x + size, high - least + 8, z + size)) {
            continue;
         }

         for (Section section : cell.sections) {
            float y = (float)(section.y * (double)size - cameraY);
            if (!seen.testAab(x, y - most - 8, z, x + size, y - least + size + 8, z + size)) {
               continue;
            }

            // Only the sides that look towards the camera; those next to each other in one piece. (Far away they bend: all.)
            boolean all = cell.distance + size * 1.5F > (cell.half == 0 ? Math.min(quality.sinks(), Shaders.sink(0)) : Shaders.sink(0));
            int from = -1;
            for (int d = 0; d <= CellMesh.SIDES; d++) {
               float near = d < 2 ? x : d == 2 ? y - least : d == 3 ? y - most : z;
               boolean towards = d < CellMesh.SIDES && (all || ((d & 1) == 0 ? near + size > 0 : near < 0));
               if (towards && from < 0) {
                  from = section.from[d];
               } else if (!towards && from >= 0) {
                  this.draw(section.at + from, section.from[d] - from);
                  from = -1;
               }
            }

            if (section.waters > 0) {
               wet.add(section);
            }
         }
      }

      this.solids = this.counts.position();
      for (Section section : wet) {
         this.draw(section.water, section.waters);
      }

      this.waters = this.counts.position() - this.solids;
   }

   private void draw(int at, int faces) {
      this.faces += faces;
      while (faces > 0) {
         if (!this.counts.hasRemaining()) {
            this.counts = MemoryUtil.memRealloc(this.counts, this.counts.capacity() * 2);
            this.bases = MemoryUtil.memRealloc(this.bases, this.bases.capacity() * 2);
            MemoryUtil.memFree(this.starts);
            this.starts = MemoryUtil.memCallocPointer(this.counts.capacity());
         }

         int now = Math.min(faces, LONGEST);
         this.counts.put(now * 6);
         this.bases.put(at * 4);
         at += now;
         faces -= now;
      }
   }

   /** The map, which the surface reads too. */
   void bindMap() {
      Units.bind(Units.MASK, GL11C.GL_TEXTURE_2D, this.mapTexture);
   }

   /** Draws with the bound program (made with {@link Shaders#INPUT}). */
   void draw(boolean water, double cameraX, double cameraZ) {
      int first = water ? this.solids : 0;
      int draws = water ? this.waters : this.solids;
      if (draws == 0) {
         return;
      }

      int program = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM);
      GL20C.glUniform1i(GL20C.glGetUniformLocation(program, "afaicsKind"), water ? 4 : 3);
      int x = (int)Math.floor(cameraX);
      int z = (int)Math.floor(cameraZ);
      GL20C.glUniform2i(GL20C.glGetUniformLocation(program, "afaicsCamera"), x, z);
      GL20C.glUniform2f(GL20C.glGetUniformLocation(program, "afaicsWithin"), (float)(cameraX - x), (float)(cameraZ - z));
      Units.bind(Units.FACES, GL31C.GL_TEXTURE_BUFFER, this.faceTexture);
      Units.bind(Units.SECTIONS, GL31C.GL_TEXTURE_BUFFER, this.sectionTexture);
      Units.bind(Units.LOOKS, GL31C.GL_TEXTURE_BUFFER, this.lookTexture);
      GL30C.glBindVertexArray(this.array);
      GL32C.nglMultiDrawElementsBaseVertex(GL11C.GL_TRIANGLES, MemoryUtil.memAddress(this.counts, first), GL11C.GL_UNSIGNED_INT, MemoryUtil.memAddress(this.starts, 0), draws,
         MemoryUtil.memAddress(this.bases, first));
   }

   /** When the faces at this block came, in System.nanoTime(); 0: there are none. */
   long since(int blockX, int blockZ) {
      Cell cell = this.cells.get(key(Math.floorDiv(blockX, CELL), Math.floorDiv(blockZ, CELL)));
      return cell == null ? 0 : cell.since;
   }

   /** For the log. */
   String report() {
      return String.format(java.util.Locale.ROOT, "blocks: %,d faces of %,d in %d draws, %d MB, %d chunks taken back, %d late by up to %.0f ms", this.faces, this.kept, this.solids + this.waters, (this.room * 8L >> 20) + 2, this.lost, this.late, this.latest / 1e6);
   }

   void free() {
      GL30C.glDeleteVertexArrays(this.array);
      GL15C.glDeleteBuffers(new int[]{this.indices, this.faceBuffer, this.sectionBuffer, this.lookBuffer});
      GL11C.glDeleteTextures(new int[]{this.faceTexture, this.sectionTexture, this.lookTexture, this.mapTexture});
      MemoryUtil.memFree(this.mapBuffer);
      MemoryUtil.memFree(this.counts);
      MemoryUtil.memFree(this.bases);
      MemoryUtil.memFree(this.starts);
   }
}
