package com.afaics.render;

import com.afaics.land.Mesh;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;

/** A {@link Mesh} on the graphics card. The attributes' numbers are those {@link #attributes} gives every program. */
final class GpuMesh {
   private final int array = GL30C.glGenVertexArrays();
   private final int count;

   GpuMesh(Mesh mesh) {
      this.count = mesh.indexCount();
      GL30C.glBindVertexArray(this.array);
      GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, GL15C.glGenBuffers());
      GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, mesh.vertices(), GL15C.GL_STATIC_DRAW);
      GL15C.glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, GL15C.glGenBuffers());
      GL15C.glBufferData(GL15C.GL_ELEMENT_ARRAY_BUFFER, mesh.indices(), GL15C.GL_STATIC_DRAW);
      GL20C.glVertexAttribPointer(0, 3, GL11C.GL_FLOAT, false, Mesh.STRIDE, 0L);
      GL20C.glVertexAttribPointer(1, 4, GL11C.GL_UNSIGNED_BYTE, true, Mesh.STRIDE, 12L);
      GL30C.glVertexAttribIPointer(2, 4, GL11C.GL_UNSIGNED_BYTE, Mesh.STRIDE, 16L);
      GL20C.glVertexAttribPointer(3, 3, GL11C.GL_BYTE, true, Mesh.STRIDE, 20L);
      GL20C.glVertexAttribPointer(4, 4, GL11C.GL_UNSIGNED_BYTE, true, Mesh.STRIDE, 24L);
      GL20C.glVertexAttribPointer(5, 3, GL11C.GL_BYTE, true, Mesh.STRIDE, 28L);
      for (int i = 0; i < 6; i++) {
         GL20C.glEnableVertexAttribArray(i);
      }
   }

   static void attributes(int program) {
      GL20C.glBindAttribLocation(program, 0, "afaicsPos");
      GL20C.glBindAttribLocation(program, 1, "afaicsColour");
      GL20C.glBindAttribLocation(program, 2, "afaicsExtra");
      GL20C.glBindAttribLocation(program, 3, "afaicsNormal");
      GL20C.glBindAttribLocation(program, 4, "afaicsFarColour");
      GL20C.glBindAttribLocation(program, 5, "afaicsFarNormal");
      // The surface's tiles.
      GL20C.glBindAttribLocation(program, 6, "afaicsAt");
      GL20C.glBindAttribLocation(program, 7, "afaicsNode");
   }

   void draw() {
      GL30C.glBindVertexArray(this.array);
      GL11C.glDrawElements(GL11C.GL_TRIANGLES, this.count, GL11C.GL_UNSIGNED_INT, 0L);
   }
}
