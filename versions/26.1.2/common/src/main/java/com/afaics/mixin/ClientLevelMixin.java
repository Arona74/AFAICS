package com.afaics.mixin;

import com.afaics.render.FarWorld;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Chunks that come, change and go. */
@Mixin(ClientLevel.class)
public class ClientLevelMixin {
   @Inject(method = "onChunkLoaded", at = @At("TAIL"))
   private void afaics$loaded(ChunkPos pos, CallbackInfo info) {
      FarWorld.changed((ClientLevel)(Object)this, pos.x(), pos.z());
   }

   @Inject(method = "sendBlockUpdated", at = @At("TAIL"))
   private void afaics$changed(BlockPos pos, BlockState old, BlockState now, int flags, CallbackInfo info) {
      FarWorld.changed((ClientLevel)(Object)this, pos.getX() >> 4, pos.getZ() >> 4);
   }

   @Inject(method = "unload", at = @At("HEAD"))
   private void afaics$leaving(LevelChunk chunk, CallbackInfo info) {
      FarWorld.leaving((ClientLevel)(Object)this, chunk);
   }
}
