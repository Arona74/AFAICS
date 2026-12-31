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
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.LevelChunk;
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
   /** As the graphics card has it: two numbers a chunk, the map's and {@link #hidden}. */
   private final int[] sentMap;
   private final IntBuffer mapBuffer;
   /** Sections (16 blocks high) a chunk has here, one bit each, from {@link #lowest} on: 28 below the camera's to 27 above. */
   private static final int SECTIONS = 56;
   /** This frame's lowest section there is a bit for. */
   static int lowest;
   /** What the game draws in this very frame, by its own word. */
   private final long[] listed;
   /** Where ours is left out for it: only where it draws something, or has only air. */
   private final long[] hidden;
   /** Which sections the game has ready, and which have only air; looked at in turns, the last chunks in every frame. */
   private final long[] built;
   private final long[] empty;
   private final int[] builtFrom;
   private final boolean[] stale;
   /** Without the game's word: since when a chunk is ready, in System.nanoTime(), and how long ours stays after that. */
   private final long[] since;
   private static final long REST = 60_000_000L;
   /** Chunks from the game's last ones inwards that are looked at in every frame: there it lets go of them. */
   private static final int RING = 3;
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
   /** What the map takes a frame, in nanoseconds: lately. */
   private long took;
   private double lostX;
   private double lostZ;

   NearGpu(FarWorld world) {
      this.world = world;
      int most = Math.max(world.quality.near(), world.quality.large()) + KEEP + 2 * CELL;
      this.side = Math.max(256, Integer.highestOneBit(most * 2 / 16 - 1) * 2);
      this.map = new byte[this.side * this.side];
      this.sentMap = new int[this.map.length * 2];
      this.listed = new long[this.map.length];
      this.hidden = new long[this.map.length];
      this.built = new long[this.map.length];
      this.empty = new long[this.map.length];
      this.builtFrom = new int[this.map.length];
      this.stale = new boolean[this.map.length];
      this.since = new long[this.map.length];
      this.mapBuffer = MemoryUtil.memAllocInt(this.sentMap.length);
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
   void send(Surface surface, double cameraX, double cameraY, double cameraZ) {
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

      long before = System.nanoTime();
      this.map(surface, cameraX, cameraY, cameraZ);
      int active = Units.active(Units.MASK);
      GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, this.mapTexture);
      this.sendMap(false);
      this.took += (System.nanoTime() - before - this.took) / 64;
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
         this.stale[at] |= cell.half == 0;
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

   private void map(Surface surface, double cameraX, double cameraY, double cameraZ) {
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
      // (Sodium also draws some past its distance, more or fewer from frame to frame.)
      int reach = Minecraft.getInstance().options.getEffectiveRenderDistance() + 2;
      for (int z = this.readyZ - this.readyReach; z <= this.readyZ + this.readyReach; z++) {
         for (int x = this.readyX - this.readyReach; x <= this.readyX + this.readyReach; x++) {
            int at = at(x, z);
            this.listed[at] = 0;
            // What the game had at the place left behind says nothing about the next visit.
            if (Math.abs(x - middleX) > reach || Math.abs(z - middleZ) > reach) {
               this.stale[at] = true;
               this.built[at] = 0;
            }
         }
      }

      this.readyX = middleX;
      this.readyZ = middleZ;
      this.readyReach = reach;
      lowest = (int)Math.floor(cameraY / 16) - SECTIONS / 2;
      int[] before = this.games.toIntArray();
      for (int at : before) {
         this.map[at] &= ~GAME;
         this.hidden[at] = 0;
      }

      this.games.clear();
      boolean known = Drawn.each((x, y, z) -> {
         int bit = y - lowest;
         if (bit >= 0 && bit < SECTIONS && Math.abs(x - middleX) <= reach && Math.abs(z - middleZ) <= reach) {
            this.listed[at(x, z)] |= 1L << bit;
         }
      });
      boolean packed = FarRender.packed();
      int inner = Math.max(reach - 2 - RING, 0);
      for (int dz = -reach; dz <= reach; dz++) {
         for (int dx = -reach; dx <= reach; dx++) {
            int cx = middleX + dx;
            int cz = middleZ + dz;
            int at = at(cx, cz);
            if ((this.map[at] & BLOCKS) == 0 || known && this.listed[at] == 0) {
               continue;
            }

            // (The last ones in every frame: they are let go of as soon as a chunk next to them is, though still named.)
            if ((cx + cz * 3 & 7) == this.turn || (this.listed[at] & ~this.built[at]) != 0 || this.stale[at] || this.builtFrom[at] != lowest || dx * dx + dz * dz >= inner * inner) {
               this.look(level, cx, cz, at);
            }

            long drawn = this.listed[at] & this.built[at];
            if (!known) {
               // Its rule, and a moment for what is ready to be drawn.
               drawn = this.built[at] != 0 && System.nanoTime() - this.since[at] > REST ? this.built[at] & range(cameraY) : 0;
            }

            if (drawn != 0 && (packed || !known) && !FarView.drawn(cx, cz, cameraX, cameraZ)) {
               drawn = 0;
            }

            if (drawn != 0) {
               this.hidden[at] = (drawn | this.empty[at]) & (packed ? range(cameraY) : -1L);
               this.map[at] |= GAME;
               this.games.add(at);
            }
         }
      }

      if (cameraX == this.lostX && cameraZ == this.lostZ) {
         for (int at : before) {
            this.lost += (this.map[at] & GAME) == 0 ? 1 : 0;
         }
      }

      this.lostX = cameraX;
      this.lostZ = cameraZ;
   }

   /** The sections the game draws by its rule, or has whole with a pack. */
   private static long range(double cameraY) {
      int from = Math.clamp(FarView.section(false, cameraY) - lowest, 0, SECTIONS);
      int to = Math.clamp(FarView.section(true, cameraY) + 1 - lowest, 0, SECTIONS);
      return to <= from ? 0 : (1L << to) - (1L << from);
   }

   /** Finds which of a chunk's sections, where we have blocks, the game has ready. */
   private void look(ClientLevel level, int x, int z, int at) {
      this.stale[at] = false;
      this.builtFrom[at] = lowest;
      Cell cell = this.cells.get(key(x >> 1, z >> 1));
      LevelChunk chunk = level.getChunkSource().getChunk(x, z, false);
      long built = 0;
      long empty = 0;
      if (cell != null && chunk != null) {
         int c = (z & 1) * 2 + (x & 1);
         BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
         for (int y = Math.max(cell.low[c], lowest); y <= Math.min(cell.high[c], lowest + SECTIONS - 1); y++) {
            int s = level.getSectionIndexFromSectionY(y);
            long bit = 1L << y - lowest;
            if (s < 0 || s >= chunk.getSectionsCount() || chunk.getSection(s).hasOnlyAir()) {
               empty |= bit;
            } else if (Mc.shown(pos.set(x * 16 + 8, y * 16 + 8, z * 16 + 8))) {
               built |= bit;
            }
         }
      }

      if (built != 0 && this.built[at] == 0) {
         this.since[at] = System.nanoTime();
      }

      this.built[at] = built;
      this.empty[at] = empty;
   }

   /** Whether the game draws all of a chunk of ours. */
   private boolean covered(Cell cell, int c, int at) {
      int from = cell.low[c] - lowest;
      int to = cell.high[c] - lowest;
      if (from > to) {
         return true;
      }

      long all = from < 0 || to >= SECTIONS ? 0 : (1L << to + 1) - (1L << from);
      return all != 0 && (this.hidden[at] & all) == all;
   }

   /** Whether this chunk is left to the game in this frame. (The map repeats: only for chunks nearer than half of it.) */
   boolean games(int chunkX, int chunkZ) {
      return Math.abs(chunkX - this.readyX) <= this.readyReach && Math.abs(chunkZ - this.readyZ) <= this.readyReach && (this.map[at(chunkX, chunkZ)] & GAME) != 0;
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
      return this.listed[at(x, z)] != 0 && dx * dx + dz * dz < most * most && (this.map[at(x, z)] & BLOCKS) != 0;
   }

   private void sendMap(boolean first) {
      GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, 4);
      GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, 0);
      GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, 0);
      GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, 0);
      if (first) {
         this.mapBuffer.clear();
         GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_RG32UI, this.side, this.side, 0, GL30C.GL_RG_INTEGER, GL11C.GL_UNSIGNED_INT, this.mapBuffer.put(this.sentMap).flip());
         return;
      }

      // Only rows that changed, those next to each other at once.
      int from = -1;
      for (int row = 0; row <= this.side; row++) {
         boolean changed = false;
         for (int at = row * this.side; row < this.side && at < (row + 1) * this.side; at++) {
            // The map's eight bits, then the sections'.
            int one = this.map[at] & 0xFF | (int)this.hidden[at] << 8;
            int two = (int)(this.hidden[at] >>> 24);
            if (this.sentMap[at * 2] != one || this.sentMap[at * 2 + 1] != two) {
               this.sentMap[at * 2] = one;
               this.sentMap[at * 2 + 1] = two;
               changed = true;
            }
         }

         if (changed && from < 0) {
            from = row;
         } else if (!changed && from >= 0) {
            this.mapBuffer.clear();
            this.mapBuffer.put(this.sentMap, from * this.side * 2, (row - from) * this.side * 2).flip();
            GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, from, this.side, row - from, GL30C.GL_RG_INTEGER, GL11C.GL_UNSIGNED_INT, this.mapBuffer);
            from = -1;
         }
      }
   }

   // ---- drawing ----

   /** Works out what the camera sees, nearest first. */
   void look(Matrix4fc view, Matrix4fc projection, double cameraX, double cameraY, double cameraZ) {
      this.counts.clear();
      this.bases.clear();
      this.faces = 0;
      FrustumIntersection seen = new FrustumIntersection(projection.mul(view, new Matrix4f()), false);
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
            covered = covered && (!cell.chunks[c] || this.covered(cell, c, at(cell.x * 2 + (c & 1), cell.z * 2 + (c >> 1))));
            other &= !cell.chunks[c] || (map & (cell.half == 0 ? HALF : BLOCKS)) != 0;
         }

         float least = (float)FarView.least(x, z, x + size, z + size);
         float most = (float)FarView.most(x, z, x + size, z + size);
         float low = (float)(cell.sections[0].y * (double)size - cameraY);
         float high = (float)((cell.sections[cell.sections.length - 1].y + 1) * (double)size - cameraY);
         if (other || cell.distance > (cell.half == 0 ? quality.near() : Shaders.sink(1)) || covered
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
      return String.format(java.util.Locale.ROOT, "blocks: %,d faces of %,d in %d draws, %d MB, %d chunks taken back, map %.2f ms", this.faces, this.kept, this.solids + this.waters, (this.room * 8L >> 20) + 2, this.lost, this.took / 1e6);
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
