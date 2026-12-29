package com.afaics.iris;

import com.afaics.platform.Mc;
import com.afaics.render.Shaders;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.irisshaders.iris.gl.IrisRenderSystem;
import net.irisshaders.iris.gl.blending.BlendModeOverride;
import net.irisshaders.iris.gl.blending.BufferBlendOverride;
import net.irisshaders.iris.gl.program.ProgramImages;
import net.irisshaders.iris.gl.program.ProgramSamplers;
import net.irisshaders.iris.gl.program.ProgramUniforms;
import net.irisshaders.iris.gl.state.FogMode;
import net.irisshaders.iris.gl.texture.TextureType;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.TransformPatcher;
import net.irisshaders.iris.samplers.IrisSamplers;
import net.irisshaders.iris.shaderpack.programs.ProgramSource;
import net.irisshaders.iris.uniforms.CelestialUniforms;
import net.irisshaders.iris.uniforms.CommonUniforms;
import net.irisshaders.iris.uniforms.builtin.BuiltinReplacementUniforms;
import net.irisshaders.iris.uniforms.custom.CustomUniforms;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.system.MemoryStack;

/**
 * One of a pack's programs for distant land (dh_terrain, dh_water), translated by Iris and fed from our own vertices:
 * the function in which Iris reads Distant Horizons' is replaced ({@link #READ}).
 */
final class PackProgram {
   private static final String HEAD = "void _vert_init()";
   private static final String READ = Shaders.INPUT + """
      void _vert_init() {
          afaicsRead();
          _vert_position = afaicsPlace;
          _vert_normal = afaicsUp;
          _vert_color = afaicsShown;
          _vert_tex_light_coord = vec2(0.5 / 16.0, (afaicsSky + 0.5) / 16.0);
          dhMaterialId = afaicsMaterial;
      }
      """;
   /** Towards the sun, or the moon at night, tilted as the pack wants it. */
   private final Vector3f sun = new Vector3f(0, 1, 0);
   private final CelestialUniforms sky;
   private final int id;
   private final ProgramUniforms uniforms;
   private final ProgramSamplers samplers;
   private final ProgramImages images;
   private final CustomUniforms custom;
   private final BlendModeOverride blend;
   private final List<BufferBlendOverride> bufferBlends = new ArrayList<>();

   PackProgram(IrisRenderingPipeline pipeline, ProgramSource source, boolean water) {
      String name = source.getName();
      this.sky = new CelestialUniforms(pipeline.getSunPathRotation());
      Map<PatchShaderType, String> stages = TransformPatcher.patchDHTerrain(name, source.getVertexSource().orElseThrow(), source.getTessControlSource().orElse(null),
         source.getTessEvalSource().orElse(null), source.getGeometrySource().orElse(null), source.getFragmentSource().orElseThrow(), pipeline.getTextureMap());
      this.id = Shaders.link(name, ownVertices(stages.get(PatchShaderType.VERTEX)), stages.get(PatchShaderType.TESS_CONTROL),
         stages.get(PatchShaderType.TESS_EVAL), stages.get(PatchShaderType.GEOMETRY), stages.get(PatchShaderType.FRAGMENT));

      this.blend = source.getDirectives().getBlendModeOverride().orElse(null);
      int[] buffers = source.getDirectives().getDrawBuffers();
      source.getDirectives().getBufferBlendOverrides().forEach(given -> {
         for (int i = 0; i < buffers.length; i++) {
            if (buffers[i] == given.index()) {
               this.bufferBlends.add(new BufferBlendOverride(i, given.blendMode()));
            }
         }
      });

      GL20C.glUseProgram(this.id);
      this.custom = pipeline.getCustomUniforms();
      ProgramUniforms.Builder uniforms = ProgramUniforms.builder(name, this.id);
      CommonUniforms.addDynamicUniforms(uniforms, FogMode.PER_VERTEX);
      this.custom.assignTo(uniforms);
      BuiltinReplacementUniforms.addBuiltinReplacementUniforms(uniforms);
      ProgramSamplers.Builder samplers = ProgramSamplers.builder(this.id, IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS);
      ProgramImages.Builder images = ProgramImages.builder(this.id);
      pipeline.addGbufferOrShadowSamplers(samplers, images, water ? pipeline::getFlippedAfterTranslucent : pipeline::getFlippedAfterPrepare, false, false, true, false);
      this.custom.mapholderToPass(uniforms, this);
      this.uniforms = uniforms.buildUniforms();
      this.samplers = samplers.build();
      this.images = images.build();
      GL20C.glUseProgram(0);
   }

   /** The vertex stage with {@link #READ} in the place of Iris's function. */
   private static String ownVertices(String vertex) {
      int start = vertex.indexOf(HEAD);
      int at = start < 0 ? -1 : vertex.indexOf('{', start);
      if (at < 0) {
         throw new IllegalStateException("Iris's vertex function was not found: another Iris version?");
      }

      int depth = 0;
      do {
         char c = vertex.charAt(at++);
         depth += c == '{' ? 1 : c == '}' ? -1 : 0;
      } while (depth > 0);
      return vertex.substring(0, start) + READ + vertex.substring(at);
   }

   void use(Matrix4fc view, Matrix4fc projection, float x, float y, float z) {
      GL20C.glUseProgram(this.id);
      if (this.blend != null) {
         this.blend.apply();
      }

      this.bufferBlends.forEach(BufferBlendOverride::apply);
      IrisRenderSystem.bindTextureToUnit(TextureType.TEXTURE_2D.getGlType(), IrisSamplers.LIGHTMAP_TEXTURE_UNIT, Mc.lightmap());
      Matrix4f viewBack = view.invert(new Matrix4f());
      Shaders.matrix(this.id, "iris_ModelViewMatrix", view);
      Shaders.matrix(this.id, "iris_ModelViewMatrixInverse", viewBack);
      Shaders.matrix(this.id, "iris_ProjectionMatrix", projection);
      Shaders.matrix(this.id, "iris_ProjectionMatrixInverse", projection.invert(new Matrix4f()));
      int normals = GL20C.glGetUniformLocation(this.id, "iris_NormalMatrix");
      if (normals >= 0) {
         try (MemoryStack stack = MemoryStack.stackPush()) {
            GL20C.glUniformMatrix3fv(normals, false, viewBack.transpose3x3(new Matrix3f()).get(stack.mallocFloat(9)));
         }
      }

      int offset = GL20C.glGetUniformLocation(this.id, "modelOffset");
      if (offset >= 0) {
         GL20C.glUniform3f(offset, x, y, z);
      }

      Vector4f light = this.sky.getShadowLightPositionInWorldSpace();
      this.sun.set(light.x, light.y, light.z).normalize();
      Shaders.input(this.id, this.sun, projection, x, y, z);
      this.samplers.update();
      this.uniforms.update();
      this.custom.push(this);
      this.images.update();
   }

   void done() {
      ProgramUniforms.clearActiveUniforms();
      ProgramSamplers.clearActiveSamplers();
      BlendModeOverride.restore();
   }

   void free() {
      GL20C.glDeleteProgram(this.id);
   }
}
