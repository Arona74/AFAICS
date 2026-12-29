package com.afaics.render;

import com.afaics.Settings;
import com.afaics.platform.Mc;
import com.afaics.surface.Levels;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;

/** Without a shader pack: plain colours, the time of day's light, haze towards the fog's colour. */
final class OwnPass implements Pass {
   private static final String VERTEX = "#version 330 core\n" + Shaders.INPUT + """
      uniform mat4 view;
      uniform mat4 projection;
      uniform float day;
      out vec4 colour;
      out vec3 place;
      void main() {
          afaicsRead();
          place = afaicsPlace + afaicsOffset;
          gl_Position = projection * view * vec4(place, 1.0);
          vec3 n = afaicsUp;
          vec4 own = afaicsShown;
          // The game's own shades: top 1, north and south 0.8, east and west 0.6.
          float shade = n.y * n.y + n.z * n.z * 0.8 + n.x * n.x * 0.6;
          colour = vec4(own.rgb * shade * mix(0.25, 1.0, afaicsSky / 15.0) * day, own.a);
      }
      """;
   private static final String FRAGMENT = """
      #version 330 core
      in vec4 colour;
      in vec3 place;
      uniform vec3 fog;
      uniform bool water;
      uniform sampler2D gameDepth;
      uniform vec4 air;
      uniform float last;
      out vec4 result;
      void main() {
          // Water comes after the game's solid land, which has its own depth: not over it.
          if (water && texelFetch(gameDepth, ivec2(gl_FragCoord.xy), 0).r < 1.0) {
              discard;
          }
          // The light lost on the way and the sky's scattered into it, blue first; the air thins with height. air: the loss a
          // block, where it begins, the camera's height over the sea, the height over which the air thins.
          float rise = place.y / air.w;
          float thin = exp(-max(air.z, 0.0) / air.w) * (abs(rise) < 0.001 ? 1.0 : (1.0 - exp(-rise)) / rise);
          vec3 haze = 1.0 - exp(-max(0.0, length(place) - air.y) * min(thin, 1.0) * air.x * vec3(0.6, 0.85, 1.25));
          // Land that ends nearer than the haze hides it ends in the haze all the same.
          haze = max(haze, vec3(smoothstep(0.65, 0.95, length(place.xz) * last)));
          // (Water is as solid as the air before it.)
          result = vec4(mix(colour.rgb, fog, haze), mix(colour.a, 1.0, haze.g));
      }
      """;
   /** Blocks up to where the air is 2.7 times as thin. */
   private static final float AIR = 800;
   private int program;
   private int framebuffer;

   @Override
   public boolean begin(boolean water, int depth, Matrix4fc view, Matrix4fc projection, float x, float y, float z) {
      if (this.program == 0) {
         this.program = Shaders.link("own", VERTEX, null, null, null, FRAGMENT);
         this.framebuffer = GL30C.glGenFramebuffers();
      }

      GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, this.framebuffer);
      GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, Mc.colour(), 0);
      GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, depth, 0);
      GL20C.glUseProgram(this.program);
      Shaders.matrix(this.program, "view", view);
      Shaders.matrix(this.program, "projection", projection);
      Shaders.input(this.program, null, projection, x, y, z);
      GL20C.glUniform1f(GL20C.glGetUniformLocation(this.program, "day"), 0.15F + 0.85F * Mc.daylight());
      GL20C.glUniform1i(GL20C.glGetUniformLocation(this.program, "water"), water ? 1 : 0);
      Units.bind(Units.GAME_DEPTH, GL11C.GL_TEXTURE_2D, Mc.depth());
      // 2% of the contrast is left at the distance set, the usual meaning of "visibility".
      GL20C.glUniform4f(GL20C.glGetUniformLocation(this.program, "air"), FarView.haze && Settings.haze > 0 ? 3.912F / Settings.haze : 0, FarView.flat(),
         -y - sea(), AIR);
      GL20C.glUniform1f(GL20C.glGetUniformLocation(this.program, "last"), FarView.haze && Settings.levels < Levels.MOST ? 1.0F / FarView.reach() : 0);
      float[] fog = Mc.fogColour();
      GL20C.glUniform3f(GL20C.glGetUniformLocation(this.program, "fog"), fog[0], fog[1], fog[2]);
      return true;
   }

   private static int sea() {
      Minecraft game = Minecraft.getInstance();
      var level = game.level;
      if (level == null) {
         return 63;
      }

      // (The world's own server knows it better: 1.21.1's client always says 63.)
      var server = game.getSingleplayerServer();
      var own = server == null ? null : server.getLevel(level.dimension());
      return own == null ? level.getSeaLevel() : own.getChunkSource().getGenerator().getSeaLevel();
   }

   @Override
   public void end() {
   }
}
