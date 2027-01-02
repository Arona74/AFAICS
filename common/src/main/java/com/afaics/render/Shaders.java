package com.afaics.render;

import com.afaics.Quality;
import com.afaics.near.Near;
import com.afaics.surface.Levels;
import com.afaics.surface.Tile;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4fc;
import org.joml.Vector3fc;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL40C;
import org.lwjgl.system.MemoryStack;

/** GL programs from source. */
public final class Shaders {
   /**
    * How every program for the far land reads its vertices. afaicsRead() fills the rest, from one of two sources (afaicsKind):
    *
    * <ul>
    *   <li>0, a mesh: its own attributes. The sides of single blocks turn into moire once they are thinner than a pixel, so
    *   they take the colour and slope of the ground around them before that.
    *   <li>1, the surface's ground, and 2, its water: a point of one of its levels ({@link SurfaceGpu}). With distance it moves
    *   to where the next level has it, on the line between two of that one's points: no edge shows where the levels meet, and
    *   nothing jumps when they move. Its places are seen from the camera already, but for the height. Where there are blocks
    *   it goes on under them.
    *   <li>3, the faces of blocks, and 4, their water ({@link NearGpu}): eight bytes a face, found by the vertex's number.
    *   Those the game draws itself collapse into a point. Between two distances they sink into the surface and take its colour.
    * </ul>
    */
   public static final String INPUT = """
      in vec3 afaicsPos;
      in vec4 afaicsColour;
      in uvec4 afaicsExtra;
      in vec3 afaicsNormal;
      in vec4 afaicsFarColour;
      in vec3 afaicsFarNormal;
      in vec2 afaicsAt;
      in ivec3 afaicsNode;
      uniform int afaicsKind;
      uniform vec3 afaicsOffset;
      uniform float afaicsPixels;
      uniform float afaicsHole;
      uniform sampler2DArray afaicsHeights;
      uniform sampler2DArray afaicsSlopes;
      uniform sampler2DArray afaicsColours;
      uniform sampler2DArray afaicsWaters;
      uniform usamplerBuffer afaicsFaces;
      uniform isamplerBuffer afaicsSections;
      uniform usamplerBuffer afaicsLooks;
      uniform usampler2D afaicsMask;
      uniform ivec2 afaicsCamera;
      uniform vec2 afaicsWithin;
      // The lowest section the map has a bit for.
      uniform int afaicsGame;
      uniform vec2 afaicsOver;
      uniform vec2 afaicsSink;
      // The quality: points to where the finest level and the others begin to change and where they have; blocks to the large ones.
      uniform vec4 afaicsShape;
      uniform float afaicsShade;
      uniform vec3 afaicsSun;
      uniform vec2 afaicsBend;
      vec3 afaicsPlace;
      vec4 afaicsShown;
      vec3 afaicsUp;
      int afaicsMaterial;
      float afaicsSky;
      vec3 afaicsRgb(uint c) {
          return vec3(float(c & 255u), float(c >> 8 & 255u), float(c >> 16 & 255u)) / 255.0;
      }
      // Ground under grass is darker with packs, whose blades shade it and each other: all: how much of it they hide, over the material.
      // from: its place seen from the camera. With the sun behind the camera the blades hide their own shadows, against it one sees them all.
      float afaicsDim(int all, vec3 from) {
          float against = 0.4 + 0.6 * (0.5 + 0.5 * dot(normalize(from), afaicsSun));
          return pow(1.0 - afaicsShade * against * float(all >> 4) / 8.0, 1.0 / 2.2);
      }
      vec4 afaicsGround(ivec3 at, vec3 from) {
          vec4 colour = texelFetch(afaicsColours, at, 0);
          int all = int(colour.a * 255.0 + 0.5);
          return vec4(colour.rgb * afaicsDim(all, from), float(all & 15));
      }
      uint afaicsMap(ivec2 block) {
          return texelFetch(afaicsMask, block >> 4 & textureSize(afaicsMask, 0).x - 1, 0).r & 255u;
      }
      // Whether the game itself draws these sections (16 blocks high) of the chunk: a bit each, see NearGpu.
      bool afaicsHidden(ivec2 block, int low, int high) {
          uvec2 all = texelFetch(afaicsMask, block >> 4 & textureSize(afaicsMask, 0).x - 1, 0).rg;
          ivec2 at = ivec2(low, high) - afaicsGame;
          if (at.x < 0 || at.y > 55) {
              return false;
          }
          uint one = at.x < 24 ? all.r >> uint(at.x + 8) : all.g >> uint(at.x - 24);
          uint two = at.y < 24 ? all.r >> uint(at.y + 8) : all.g >> uint(at.y - 24);
          return (one & two & 1u) != 0u;
      }
      // How far blocks have gone down into the surface: large: where there are the larger ones behind the player's.
      float afaicsInto(float blocks, bool large) {
          return large ? smoothstep(afaicsSink.x, afaicsSink.y, blocks) : smoothstep(afaicsOver.x, afaicsOver.y, blocks);
      }
      void afaicsBlock() {
          uvec2 face = texelFetch(afaicsFaces, gl_VertexID >> 2).rg;
          int corner = gl_VertexID & 3;
          uvec4 look = texelFetch(afaicsLooks, int(face.y & 0xFFFFu));
          ivec4 section = texelFetch(afaicsSections, int(face.y >> 16));
          // The size of a block: 1 or 2.
          int unit = 1 << section.w;
          ivec3 first = (section.xyz * CELL + ivec3(face.x & 31u, face.x >> 5 & 31u, face.x >> 10 & 31u)) * unit;
          int side = int(face.x >> 15 & 7u);
          ivec2 size = (ivec2(face.x >> 18 & 15u, face.x >> 22 & 31u) + 1) * unit;
          afaicsSky = float(face.x >> 27 & 15u);
          bool solid = afaicsKind == 3;
          vec2 at = vec2(corner == 1 || corner == 2 ? 1.0 : 0.0, corner >= 2 ? 1.0 : 0.0);
          ivec2 whole = ivec2(at) * size;
          float positive = float(side & 1);
          float edge = positive * float(unit);
          vec2 middle = vec2(((first.xz >> 4) << 4) + 8 - afaicsCamera) - afaicsWithin;
          uint map = afaicsMap(first.xz);
          afaicsUp = vec3(0.0, 1.0, 0.0);
          afaicsMaterial = solid ? int(look.x >> 24 & 15u) : 12;
          afaicsShown = vec4(0.0);
          afaicsPlace = vec3(0.0);
          if ((map & 1u) != 0u && afaicsHidden(first.xz, first.y >> 4, first.y + (side == 2 || side == 3 ? 0 : size.y - 1) >> 4)) {
              return;
          }
          // Small and large blocks change over by squares of 32.
          bool past = length(vec2(((first.xz >> 5) << 5) + 16 - afaicsCamera) - afaicsWithin) > CHANGE;
          bool large = unit == 2 || (map & 8u) != 0u;
          if (length(middle) > (large ? afaicsSink.y : afaicsOver.y) || (unit == 2 ? !past && (map & 2u) != 0u : past && large)) {
              return;
          }
          float height = float(look.z & 255u) / 255.0;
          vec3 inside;
          vec3 grow;
          ivec2 block;
          vec2 out_ = at * 2.0 - 1.0;
          if (side < 2) {
              inside = vec3(edge, float(whole.y), float(whole.x));
              grow = vec3(0.0, out_.y, out_.x);
              block = first.xz + ivec2((side & 1) * unit, whole.x);
          } else if (side < 4) {
              inside = vec3(float(whole.x), edge * height, float(whole.y));
              grow = vec3(out_.x, 0.0, out_.y);
              block = first.xz + whole;
          } else {
              inside = vec3(float(whole.x), float(whole.y), edge);
              grow = vec3(out_.x, out_.y, 0.0);
              block = first.xz + ivec2(whole.x, (side & 1) * unit);
          }
          if ((side < 2 || side > 3) && corner >= 2) {
              inside.y -= (1.0 - height) * float(unit);
          }
          // A thin trunk keeps its width.
          if (unit == 2 && look.y >> 24 == 2u && side != 2 && side != 3 && size.x == 2) {
              inside.xz = inside.xz * 0.5 + 0.5;
          }
          vec3 place = vec3(vec2(first.xz - afaicsCamera) - afaicsWithin, float(first.y)).xzy + inside;
          vec3 from = vec3(place.x, place.y + afaicsOffset.y, place.z);
          float blocks = length(from);
          float pixel = blocks / afaicsPixels;
          // Joined faces of different lengths leave single holes between them: each reaches a little under the next.
          if (solid) {
              place += grow * min(pixel * 0.3, 0.3);
          }
          // (Large ones that begin nearer than usual are as soft there as the usual ones where those begin.)
          float far = 1.0 - smoothstep(1.2, 3.0, float(unit) / pixel / (unit == 2 ? max(1.0, 800.0 / CHANGE) : 1.0));
          float into = (map & 4u) != 0u ? afaicsInto(length(place.xz), large) : 0.0;
          vec3 up = vec3(0.0);
          if (side < 2) up.x = positive * 2.0 - 1.0; else if (side < 4) up.y = positive * 2.0 - 1.0; else up.z = positive * 2.0 - 1.0;
          vec4 colour = vec4(afaicsRgb(side == 3 ? look.x : look.y) * afaicsDim(int(look.x >> 24), from), 1.0);
          if (!solid) {
              colour = vec4(afaicsRgb(look.x), 190.0 / 255.0);
          } else if (side != 2 && side != 3 && look.y >> 24 == 0u) {
              // Grass on the step below hides this side: one sees its tips, lit like the ground.
              float hidden = float(look.x >> 28) / 8.0;
              colour.rgb = mix(colour.rgb, afaicsRgb(look.x) * afaicsDim(int(look.x >> 24), from), hidden);
              up = mix(up, vec3(0.0, 1.0, 0.0), hidden);
          }
          if ((map & 4u) != 0u && max(far, into) > 0.0) {
              ivec2 node = block >> 2;
              vec2 part = vec2(block & 3) * 0.25;
              ivec3 a = ivec3(node & (textureSize(afaicsHeights, 0).x - 1), 0);
              ivec3 b = ivec3((node + 1) & (textureSize(afaicsHeights, 0).x - 1), 0);
              vec2 surface = mix(mix(texelFetch(afaicsHeights, a, 0).rg, texelFetch(afaicsHeights, ivec3(b.x, a.y, 0), 0).rg, part.x),
                  mix(texelFetch(afaicsHeights, ivec3(a.x, b.y, 0), 0).rg, texelFetch(afaicsHeights, b, 0).rg, part.x), part.y) * (65535.0 / 16.0) + LOWEST;
              // What floats far over the land, like an island in the sky, has nothing to do with it: it stays until its chunk is left out.
              bool floats = float(first.y) - surface.r > (look.y >> 24 != 0u ? 80.0 : 40.0);
              ivec3 nearest = ivec3((block + 2 >> 2) & (textureSize(afaicsHeights, 0).x - 1), 0);
              if (solid && floats) {
                  into = 0.0;
              } else if (solid) {
                  vec3 ground = afaicsGround(nearest, from).rgb;
                  vec2 slope = texelFetch(afaicsSlopes, nearest, 0).rg;
                  vec3 smooth_ = vec3(slope.x, sqrt(max(0.0, 1.0 - dot(slope, slope))), slope.y);
                  // A tree keeps its own colour until it goes down into the wood's.
                  bool tree = look.y >> 24 != 0u;
                  colour.rgb = mix(colour.rgb, ground, tree ? into : max(far, into));
                  afaicsSky = mix(afaicsSky, 15.0, tree ? into : far);
                  up = mix(up, tree ? mix(normalize(up * 0.4 + vec3(0.0, 0.8, 0.0)), smooth_, into) : smooth_, max(far, into));
                  place.y = mix(place.y, surface.r, into);
              } else {
                  vec4 water = texelFetch(afaicsWaters, nearest, 0);
                  colour = mix(colour, water.a > 0.0 ? water : colour, into);
                  up = mix(up, vec3(0.0, 1.0, 0.0), into);
                  place.y = mix(place.y, max(surface.g, surface.r - 1.0), into);
              }
          }
          afaicsSky = mix(afaicsSky, 15.0, into);
          afaicsPlace = place;
          afaicsShown = colour;
          afaicsUp = normalize(up + vec3(0.0, 1.0e-4, 0.0));
      }
      void afaicsFlat() {
          if (afaicsKind >= 3) {
              afaicsBlock();
              return;
          }
          if (afaicsKind == 0) {
              float far = 1.0 - smoothstep(1.2, 3.0, afaicsPixels / length(afaicsPos + afaicsOffset));
              afaicsPlace = afaicsPos;
              afaicsShown = mix(afaicsColour, afaicsFarColour, far);
              afaicsUp = normalize(mix(normalize(afaicsNormal), normalize(afaicsFarNormal), far));
              afaicsMaterial = int(afaicsExtra.x);
              afaicsSky = float(afaicsExtra.y);
              return;
          }
          int level = afaicsNode.z;
          float size = float(SPACING << level);
          ivec2 node = afaicsNode.xy + ivec2(afaicsPos.xz);
          vec2 flat_ = afaicsAt + afaicsPos.xz * size;
          float blocks = length(flat_);
          float next = level == textureSize(afaicsSlopes, 0).z - 1 ? 0.0 : smoothstep(level == 0 ? afaicsShape.x : afaicsShape.y, afaicsShape.z, blocks / size);
          ivec3 here = ivec3(node & (textureSize(afaicsHeights, 0).x - 1), level);
          ivec3 one = ivec3((node >> 1) & (textureSize(afaicsHeights, 0).x - 1), level + 1);
          ivec3 other = ivec3(((node >> 1) + (node & 1)) & (textureSize(afaicsHeights, 0).x - 1), level + 1);
          vec2 height = texelFetch(afaicsHeights, here, 0).rg;
          if (next > 0.0) {
              height = mix(height, (texelFetch(afaicsHeights, one, 0).rg + texelFetch(afaicsHeights, other, 0).rg) * 0.5, next);
          }
          height = height * (65535.0 / 16.0) + LOWEST;
          // Under the game's own chunks it goes on a little lower: seen only where they are not there yet, or are left out
          // because the camera is high above them.
          float near = 1.0 - smoothstep(0.75, 1.0, max(blocks, abs(height.r + afaicsOffset.y)) / max(afaicsHole, 1.0));
          height -= near * 24.0;
          // Where there are blocks it runs under them, up to where they have become the same.
          if (level == 0 && blocks < max(afaicsOver.y, afaicsSink.y)) {
              ivec2 block = node * SPACING;
              uint all = afaicsMap(block + 6) & afaicsMap(block - 6) & afaicsMap(block + ivec2(6, -6)) & afaicsMap(block + ivec2(-6, 6));
              bool large = (all & 8u) != 0u;
              if (large && (blocks > CHANGE - 24.0 || (all & 2u) != 0u) || (all & 2u) != 0u && blocks < afaicsOver.y) {
                  float apart = 1.0 - afaicsInto(blocks, large);
                  // (The large blocks leave their water to it.)
                  height -= vec2(apart * apart * 64.0 + 0.5, (all & 2u) != 0u && !(large && blocks > CHANGE) ? 0.5 : 0.0);
              }
          }
          afaicsSky = 15.0;
          if (afaicsKind == 2) {
              vec4 colour = texelFetch(afaicsWaters, here, 0);
              if (next > 0.0) {
                  colour = mix(colour, (texelFetch(afaicsWaters, one, 0) + texelFetch(afaicsWaters, other, 0)) * 0.5, next);
              }
              afaicsShown = colour;
              afaicsUp = vec3(0.0, 1.0, 0.0);
              afaicsMaterial = 12;
              afaicsPlace = vec3(flat_.x, height.g, flat_.y);
              return;
          }
          vec3 from = vec3(flat_.x, height.r + afaicsOffset.y, flat_.y);
          vec4 colour = afaicsGround(here, from);
          vec2 slope = texelFetch(afaicsSlopes, here, 0).rg;
          afaicsMaterial = int(colour.a + 0.5);
          if (next > 0.0) {
              colour = mix(colour, (afaicsGround(one, from) + afaicsGround(other, from)) * 0.5, next);
              slope = mix(slope, (texelFetch(afaicsSlopes, one, 0).rg + texelFetch(afaicsSlopes, other, 0).rg) * 0.5, next);
          }
          afaicsShown = vec4(colour.rgb, 1.0);
          afaicsUp = normalize(vec3(slope.x, sqrt(max(0.0, 1.0 - dot(slope, slope))), slope.y));
          // Far away, depth is only right to a few blocks: a sea bed just under its water would show through it.
          float under = height.g - height.r;
          float y = height.r - (under > 0.0 ? min(under * 2.0, blocks / 4000.0) : 0.0);
          afaicsPlace = vec3(flat_.x, y, flat_.y);
      }
      void afaicsRead() {
          afaicsFlat();
          // The world's curve: nothing within afaicsBend.x (squared).
          vec2 way = afaicsPlace.xz + afaicsOffset.xz;
          afaicsPlace.y -= max(0.0, dot(way, way) - afaicsBend.x) * afaicsBend.y;
      }
      """.replace("SPACING", String.valueOf(Levels.spacing(0))).replace("CHANGE", "afaicsShape.w")
      .replace("CELL", String.valueOf(Near.CELL)).replace("LOWEST", "(" + Tile.LOWEST + ".0)");
   /** -Dafaics.soft=false: without that, to compare. */
   private static final boolean SOFT = !"false".equals(System.getProperty("afaics.soft"));

   /** Of the world being drawn. */
   static Quality quality = Quality.HIGH;
   /** Where blocks turn into the surface: from, to; tests set it, to see one place as both; or null. */
   public static float[] moved;

   private static final float[] sink = new float[2];
   /** Points of the finer surface are drawn down to this many pixels apart: smaller triangles cost much and show nothing. */
   private static final float SMALLEST = Float.parseFloat(System.getProperty("afaics.smallest", "1.6"));
   private static float reach;

   /** This frame's: before anything of it is worked out. */
   static void frame(Matrix4fc projection) {
      float pixels = Minecraft.getInstance().getMainRenderTarget().height / 2.0F * projection.m11();
      int least = Math.min(quality.reach(), Quality.HIGH.reach());
      reach = Math.clamp(pixels / SMALLEST, least, quality.reach());
   }

   /** Points from the camera to where a level has taken the next one's shape; further when the player zooms in. */
   static float reach() {
      return reach;
   }
   /** With this quality large blocks go as far as they can be told from the surface; those that go further stay longer. */
   private static final float USUAL = Quality.HIGH.large();

   /** Towards the sun in the last pack's program, for the tests. */
   public static final org.joml.Vector3f sun = new org.joml.Vector3f(0, 1, 0);

   private Shaders() {
   }

   /** Where large blocks turn into the surface: from (0), to (1); this frame's. */
   static float sink(int which) {
      return sink[which];
   }

   /** From two and a half pixels a block down to one and a half: they would flicker; so further out when the player zooms in. */
   private static void sink(float pixels) {
      float longer = Math.max(1, quality.large() / USUAL);
      sink[0] = moved != null ? moved[0] : Math.clamp(pixels * 0.8F * longer, quality.sinks(), Math.max(quality.sinks(), quality.large() - 180));
      sink[1] = moved != null ? moved[1] : Math.clamp(pixels * 1.2F * longer, quality.near(), Math.max(quality.near(), quality.large()));
   }

   /** A program with our mesh's attributes; the middle stages may be null. */
   public static int link(String name, String vertex, String control, String evaluation, String geometry, String fragment) {
      int program = GL20C.glCreateProgram();
      GpuMesh.attributes(program);
      int[] types = {GL20C.GL_VERTEX_SHADER, GL40C.GL_TESS_CONTROL_SHADER, GL40C.GL_TESS_EVALUATION_SHADER, GL32C.GL_GEOMETRY_SHADER, GL20C.GL_FRAGMENT_SHADER};
      String[] sources = {vertex, control, evaluation, geometry, fragment};
      try {
         for (int i = 0; i < types.length; i++) {
            if (sources[i] != null) {
               int shader = GL20C.glCreateShader(types[i]);
               GL20C.glShaderSource(shader, sources[i]);
               GL20C.glCompileShader(shader);
               GL20C.glAttachShader(program, shader);
               // Freed with the program.
               GL20C.glDeleteShader(shader);
               if (GL20C.glGetShaderi(shader, GL20C.GL_COMPILE_STATUS) != GL11C.GL_TRUE) {
                  throw new IllegalStateException(name + ", stage " + i + ": " + GL20C.glGetShaderInfoLog(shader));
               }
            }
         }

         GL20C.glLinkProgram(program);
         if (GL20C.glGetProgrami(program, GL20C.GL_LINK_STATUS) != GL11C.GL_TRUE) {
            throw new IllegalStateException(name + ", link: " + GL20C.glGetProgramInfoLog(program));
         }

         return program;
      } catch (RuntimeException failure) {
         GL20C.glDeleteProgram(program);
         throw failure;
      }
   }

   /** How much darker packs make ground wholly under grass, seen straight against the sun: measured in Conquest against the game's own chunks (LandTest, GRASS). */
   private static final float SHADE = Float.parseFloat(System.getProperty("afaics.shade", "1"));

   /** The uniforms of {@link #INPUT}; sun: towards the sun, or the moon at night, one long, for a shader pack's program, else null; the land's origin seen from the camera, the height in pixels of a block one block away. */
   public static void input(int program, Vector3fc sun, Matrix4fc projection, float x, float y, float z) {
      GL20C.glUniform1i(GL20C.glGetUniformLocation(program, "afaicsKind"), 0);
      GL20C.glUniform3f(GL20C.glGetUniformLocation(program, "afaicsOffset"), x, y, z);
      GL20C.glUniform1f(GL20C.glGetUniformLocation(program, "afaicsHole"), FarView.hole());
      GL20C.glUniform1i(GL20C.glGetUniformLocation(program, "afaicsGame"), NearGpu.lowest);
      GL20C.glUniform2f(GL20C.glGetUniformLocation(program, "afaicsOver"), moved != null ? moved[0] : quality.sinks(), moved != null ? moved[1] : quality.near());
      GL20C.glUniform4f(GL20C.glGetUniformLocation(program, "afaicsShape"), reach - 44, reach * 9 / 14, reach, quality.change());
      GL20C.glUniform2f(GL20C.glGetUniformLocation(program, "afaicsBend"), FarView.flat() * FarView.flat(), (float)FarView.bend());
      GL20C.glUniform1f(GL20C.glGetUniformLocation(program, "afaicsShade"), sun != null ? SHADE : 0);
      if (sun != null) {
         Shaders.sun.set(sun);
      }

      GL20C.glUniform3f(GL20C.glGetUniformLocation(program, "afaicsSun"), Shaders.sun.x, Shaders.sun.y, Shaders.sun.z);
      Units.tell(program);
      float pixels = Minecraft.getInstance().getMainRenderTarget().height / 2.0F * projection.m11();
      sink(pixels);
      GL20C.glUniform2f(GL20C.glGetUniformLocation(program, "afaicsSink"), sink[0], sink[1]);
      GL20C.glUniform1f(GL20C.glGetUniformLocation(program, "afaicsPixels"), SOFT ? pixels : 1.0E9F);
   }

   /** The bound program's matrix, if it has it. */
   public static void matrix(int program, String name, Matrix4fc value) {
      int at = GL20C.glGetUniformLocation(program, name);
      if (at >= 0) {
         try (MemoryStack stack = MemoryStack.stackPush()) {
            GL20C.glUniformMatrix4fv(at, false, value.get(stack.mallocFloat(16)));
         }
      }
   }
}
