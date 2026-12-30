package com.afaics.render;

import com.afaics.api.SurfaceTile;
import com.afaics.surface.Levels;
import com.afaics.surface.Surface;
import com.afaics.surface.Tile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.ARBInstancedArrays;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL33C;

/**
 * The surface on the graphics card: every level's points in one layer of four textures, and one square of triangles, drawn
 * once per tile. {@link Shaders#INPUT} reads the points in the vertex stage.
 */
final class SurfaceGpu {
   private static final int CELLS = SurfaceTile.CELLS;
   /** A chunk's side in cells of the finest level, a tile's in chunks. */
   private static final int CHUNK = 16 / Levels.spacing(0);
   private static final int CHUNKS = CELLS / CHUNK;
   /** Tiles sent a frame at most: 16 KB each. */
   private static final int SENT = 48;
   private static final int[] INNER = {GL30C.GL_RG16, GL31C.GL_RG16_SNORM, GL11C.GL_RGBA8, GL11C.GL_RGBA8};
   private static final int[] FORMAT = {GL30C.GL_RG, GL30C.GL_RG, GL11C.GL_RGBA, GL11C.GL_RGBA};
   private static final int[] TYPE = {GL11C.GL_UNSIGNED_SHORT, GL11C.GL_SHORT, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_UNSIGNED_BYTE};
   private final int[] textures = new int[4];
   private final int array = GL30C.glGenVertexArrays();
   private final int instances = GL15C.glGenBuffers();
   private final int points = GL15C.glGenBuffers();
   private final int indices = GL15C.glGenBuffers();
   private final IntBuffer upload = ByteBuffer.allocateDirect(CELLS * CELLS * 4).order(ByteOrder.nativeOrder()).asIntBuffer();
   /** Where each tile to draw is seen from the camera, its first point and its level: 5 numbers. */
   private ByteBuffer land = ByteBuffer.allocateDirect(4096 * 20).order(ByteOrder.nativeOrder());
   private ByteBuffer wet = ByteBuffer.allocateDirect(4096 * 20).order(ByteOrder.nativeOrder());
   /** The finest level's tiles with water: their first chunk (x, z) and their place in the list. */
   private final java.util.List<int[]> fineWet = new java.util.ArrayList<>();
   /** Of one tile: the pieces of its triangles to draw. */
   private final IntBuffer pieceCounts = org.lwjgl.BufferUtils.createIntBuffer(CHUNKS * CHUNKS);
   private final org.lwjgl.PointerBuffer pieceStarts = org.lwjgl.BufferUtils.createPointerBuffer(CHUNKS * CHUNKS);

   final int levels;
   /** A side of each. */
   final int side;

   SurfaceGpu(int side, int levels) {
      this.side = side;
      this.levels = levels;
      this.land.limit(0);
      this.wet.limit(0);
      int active = Units.active(Units.HEIGHTS);
      for (int t = 0; t < 4; t++) {
         this.textures[t] = GL11C.glGenTextures();
         GL11C.glBindTexture(GL30C.GL_TEXTURE_2D_ARRAY, this.textures[t]);
         GL12C.glTexImage3D(GL30C.GL_TEXTURE_2D_ARRAY, 0, INNER[t], side, side, levels, 0, FORMAT[t], TYPE[t], 0L);
         GL11C.glTexParameteri(GL30C.GL_TEXTURE_2D_ARRAY, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
         GL11C.glTexParameteri(GL30C.GL_TEXTURE_2D_ARRAY, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
         GL11C.glTexParameteri(GL30C.GL_TEXTURE_2D_ARRAY, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
      }

      GL11C.glBindTexture(GL30C.GL_TEXTURE_2D_ARRAY, 0);
      GL13C.glActiveTexture(active);
      GL30C.glBindVertexArray(this.array);
      ByteBuffer points = ByteBuffer.allocateDirect((CELLS + 1) * (CELLS + 1) * 4);
      for (int z = 0; z <= CELLS; z++) {
         for (int x = 0; x <= CELLS; x++) {
            points.put((byte)x).put((byte)0).put((byte)z).put((byte)0);
         }
      }

      GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, this.points);
      GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, points.flip(), GL15C.GL_STATIC_DRAW);
      GL20C.glVertexAttribPointer(0, 3, GL11C.GL_UNSIGNED_BYTE, false, 4, 0L);
      GL20C.glEnableVertexAttribArray(0);
      IntBuffer indices = ByteBuffer.allocateDirect(CELLS * CELLS * 24).order(ByteOrder.nativeOrder()).asIntBuffer();
      // Chunk after chunk (of the finest level), so that single ones can be left out.
      for (int c = 0; c < CHUNKS * CHUNKS; c++) {
         for (int i = 0; i < CHUNK * CHUNK; i++) {
            int x = c % CHUNKS * CHUNK + i % CHUNK;
            int z = c / CHUNKS * CHUNK + i / CHUNK;
            // Cut from the first corner to the opposite one: the shader takes a finer point in the middle from those two.
            int a = z * (CELLS + 1) + x;
            int d = a + CELLS + 2;
            indices.put(a).put(a + CELLS + 1).put(d).put(a).put(d).put(a + 1);
         }
      }

      GL15C.glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, this.indices);
      GL15C.glBufferData(GL15C.GL_ELEMENT_ARRAY_BUFFER, indices.flip(), GL15C.GL_STATIC_DRAW);
      GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, this.instances);
      GL20C.glVertexAttribPointer(6, 2, GL11C.GL_FLOAT, false, 20, 0L);
      GL30C.glVertexAttribIPointer(7, 3, GL11C.GL_INT, 20, 8L);
      perTile(6);
      perTile(7);
      GL20C.glEnableVertexAttribArray(6);
      GL20C.glEnableVertexAttribArray(7);
      GL30C.glBindVertexArray(0);
      GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, 0);
   }

   /** An attribute read once per tile. The game asks for OpenGL 3.2, and some drivers then give this one as an extension only. */
   private static void perTile(int attribute) {
      if (GL.getCapabilities().glVertexAttribDivisor != 0L) {
         GL33C.glVertexAttribDivisor(attribute, 1);
      } else {
         ARBInstancedArrays.glVertexAttribDivisorARB(attribute, 1);
      }
   }

   /** Megabytes of graphics memory it takes. */
   int megabytes() {
      return (int)(this.side * (long)this.side * this.levels * 16 >> 20);
   }

   /** Sends the tiles that are ready. */
   void send(Surface surface) {
      Tile tile = surface.poll();
      if (tile == null) {
         return;
      }

      int unpack = GL11C.glGetInteger(GL31C.GL_PIXEL_UNPACK_BUFFER_BINDING);
      GL15C.glBindBuffer(GL31C.GL_PIXEL_UNPACK_BUFFER, 0);
      GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, 4);
      GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, 0);
      GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, 0);
      GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, 0);
      int active = Units.active(Units.HEIGHTS);
      for (int n = 0; tile != null; tile = ++n < SENT ? surface.poll() : null) {
         int[][] parts = {tile.heights, tile.slopes, tile.colours, tile.waters};
         for (int t = 0; t < 4; t++) {
            if (parts[t] != null) {
               this.upload.clear();
               this.upload.put(parts[t]).flip();
               GL11C.glBindTexture(GL30C.GL_TEXTURE_2D_ARRAY, this.textures[t]);
               org.lwjgl.opengl.GL12C.nglTexSubImage3D(GL30C.GL_TEXTURE_2D_ARRAY, 0, (tile.x & this.side / CELLS - 1) * CELLS, (tile.z & this.side / CELLS - 1) * CELLS, tile.level, CELLS, CELLS, 1,
                  FORMAT[t], TYPE[t], org.lwjgl.system.MemoryUtil.memAddress(this.upload));
            }
         }

         surface.sent(tile);
      }

      GL11C.glBindTexture(GL30C.GL_TEXTURE_2D_ARRAY, 0);
      GL13C.glActiveTexture(active);
      GL15C.glBindBuffer(GL31C.GL_PIXEL_UNPACK_BUFFER, unpack);
   }

   /** Works out what the camera sees. */
   void look(Surface surface, Matrix4fc view, Matrix4fc projection, double cameraX, double cameraY, double cameraZ) {
      this.land.clear();
      this.wet.clear();
      this.fineWet.clear();
      FrustumIntersection seen = new FrustumIntersection(projection.mul(view, new Matrix4f()), false);
      surface.draw(new Surface.Sink() {
         @Override
         public boolean seen(double x0, double low, double z0, double x1, double high, double z1) {
            // (24: lowered under the game's own chunks.)
            double least = FarView.least(x0 - cameraX, z0 - cameraZ, x1 - cameraX, z1 - cameraZ);
            double most = FarView.most(x0 - cameraX, z0 - cameraZ, x1 - cameraX, z1 - cameraZ);
            return seen.testAab((float)(x0 - cameraX), (float)(low - 24 - most - cameraY), (float)(z0 - cameraZ), (float)(x1 - cameraX), (float)(high - least - cameraY), (float)(z1 - cameraZ));
         }

         @Override
         public void draw(Tile tile) {
            SurfaceGpu.this.land = put(SurfaceGpu.this.land, tile, cameraX, cameraZ);
            if (tile.wet) {
               SurfaceGpu.this.wet = put(SurfaceGpu.this.wet, tile, cameraX, cameraZ);
               if (tile.level == 0) {
                  SurfaceGpu.this.fineWet.add(new int[]{tile.x * CHUNKS, tile.z * CHUNKS, SurfaceGpu.this.wet.position() / 20 - 1});
               }
            }
         }
      }, cameraX, cameraZ, Shaders.reach());
      this.land.flip();
      this.wet.flip();
   }

   private static ByteBuffer put(ByteBuffer to, Tile tile, double cameraX, double cameraZ) {
      ByteBuffer buffer = to.remaining() >= 20 ? to : ByteBuffer.allocateDirect(to.capacity() * 2).order(ByteOrder.nativeOrder()).put(to.flip());
      int size = Levels.size(tile.level);
      // The point's number, kept small: only its last bits matter.
      buffer.putFloat((float)((double)tile.x * size - cameraX)).putFloat((float)((double)tile.z * size - cameraZ)).putInt((tile.x & 0xFFF) * CELLS).putInt((tile.z & 0xFFF) * CELLS)
         .putInt(tile.level);
      return buffer;
   }

   /** Triangles in the last picture's land and water. */
   int triangles() {
      return (this.land.limit() + this.wet.limit()) / 20 * CELLS * CELLS * 2;
   }

   /** Its points, which the blocks near by read too. */
   void bind() {
      for (int t = 0; t < 4; t++) {
         Units.bind(Units.HEIGHTS + t, GL30C.GL_TEXTURE_2D_ARRAY, this.textures[t]);
      }
   }

   /**
    * Draws with the bound program (made with {@link Shaders#INPUT}). Water is left out where the game or our blocks have it:
    * where the game's sea bed ends before one's view through its water does, it would be a second layer, a dark strip along
    * the game's last chunks.
    */
   void draw(boolean water, NearGpu near) {
      ByteBuffer tiles = water ? this.wet : this.land;
      if (tiles.limit() == 0) {
         return;
      }

      int program = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM);
      GL20C.glUniform1i(GL20C.glGetUniformLocation(program, "afaicsKind"), water ? 2 : 1);
      GL30C.glBindVertexArray(this.array);
      GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, this.instances);
      GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, tiles, GL15C.GL_STREAM_DRAW);
      int from = 0;
      for (int[] tile : water && FarRender.cut ? this.fineWet : java.util.List.<int[]>of()) {
         if (this.pieces(near, tile[0], tile[1])) {
            this.whole(from, tile[2]);
            from = tile[2] + 1;
            if (this.pieceCounts.hasRemaining()) {
               this.first(tile[2]);
               org.lwjgl.opengl.GL14C.glMultiDrawElements(GL11C.GL_TRIANGLES, this.pieceCounts, GL11C.GL_UNSIGNED_INT, this.pieceStarts);
            }
         }
      }

      this.whole(from, tiles.limit() / 20);
      this.first(0);
      GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, 0);
   }

   /** Draws these tiles of the list. */
   private void whole(int from, int to) {
      if (to > from) {
         this.first(from);
         GL31C.glDrawElementsInstanced(GL11C.GL_TRIANGLES, CELLS * CELLS * 6, GL11C.GL_UNSIGNED_INT, 0L, to - from);
      }
   }

   /** The tile the next draw begins with; the list's buffer has to be bound. */
   private void first(int tile) {
      GL20C.glVertexAttribPointer(6, 2, GL11C.GL_FLOAT, false, 20, tile * 20L);
      GL30C.glVertexAttribIPointer(7, 3, GL11C.GL_INT, 20, tile * 20L + 8);
   }

   /** Finds the parts of a tile whose water nothing else draws; false: that is all of it. */
   private boolean pieces(NearGpu near, int chunkX, int chunkZ) {
      this.pieceCounts.clear();
      this.pieceStarts.clear();
      int each = CHUNK * CHUNK * 6;
      int first = 0;
      boolean any = false;
      for (int c = 0; c <= CHUNKS * CHUNKS; c++) {
         boolean there = c < CHUNKS * CHUNKS && near.water(chunkX + c % CHUNKS, chunkZ + c / CHUNKS);
         any |= there;
         if (there || c == CHUNKS * CHUNKS) {
            if (c > first) {
               this.pieceCounts.put((c - first) * each);
               this.pieceStarts.put(first * each * 4L);
            }

            first = c + 1;
         }
      }

      this.pieceCounts.flip();
      this.pieceStarts.flip();
      return any;
   }

   void free() {
      for (int texture : this.textures) {
         GL11C.glDeleteTextures(texture);
      }

      GL30C.glDeleteVertexArrays(this.array);
      GL15C.glDeleteBuffers(this.instances);
      GL15C.glDeleteBuffers(this.points);
      GL15C.glDeleteBuffers(this.indices);
   }
}
