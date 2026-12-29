package com.afaics.land;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Vertices and quads being put together: {@link #STRIDE} bytes a vertex (position, colour, material and light, normal, then the colour
 * and normal it takes far away, where a block is hardly a pixel). */
public final class Mesh {
   public static final int STRIDE = 32;
   private ByteBuffer vertices = ByteBuffer.allocateDirect(1 << 20).order(ByteOrder.nativeOrder());
   private ByteBuffer indices = ByteBuffer.allocateDirect(1 << 18).order(ByteOrder.nativeOrder());
   private int count;

   /** Looks the same from any distance. */
   public int vertex(float x, float y, float z, int abgr, int material, int sky, float nx, float ny, float nz) {
      return this.vertex(x, y, z, abgr, material, sky, nx, ny, nz, abgr, nx, ny, nz);
   }

   /** rgba: 0xAABBGGRR. The normal's parts are -1 to 1. Returns the vertex's number. */
   public int vertex(float x, float y, float z, int abgr, int material, int sky, float nx, float ny, float nz, int farAbgr, float farX, float farY, float farZ) {
      this.vertices = room(this.vertices, STRIDE);
      this.vertices.putFloat(x).putFloat(y).putFloat(z).putInt(abgr);
      this.vertices.put((byte)material).put((byte)sky).put((byte)0).put((byte)0);
      this.vertices.put((byte)Math.round(nx * 127)).put((byte)Math.round(ny * 127)).put((byte)Math.round(nz * 127)).put((byte)0);
      this.vertices.putInt(farAbgr);
      this.vertices.put((byte)Math.round(farX * 127)).put((byte)Math.round(farY * 127)).put((byte)Math.round(farZ * 127)).put((byte)0);
      return this.count++;
   }

   public void quad(int a, int b, int c, int d) {
      this.indices = room(this.indices, 24);
      this.indices.putInt(a).putInt(b).putInt(c).putInt(a).putInt(c).putInt(d);
   }

   private static ByteBuffer room(ByteBuffer buffer, int bytes) {
      if (buffer.remaining() >= bytes) {
         return buffer;
      }

      return ByteBuffer.allocateDirect(buffer.capacity() * 2).order(ByteOrder.nativeOrder()).put(buffer.flip());
   }

   public ByteBuffer vertices() {
      return this.vertices.duplicate().order(ByteOrder.nativeOrder()).flip();
   }

   public ByteBuffer indices() {
      return this.indices.duplicate().order(ByteOrder.nativeOrder()).flip();
   }

   public int indexCount() {
      return this.indices.position() / 4;
   }
}
