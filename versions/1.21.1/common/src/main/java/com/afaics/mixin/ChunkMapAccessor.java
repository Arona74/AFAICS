package com.afaics.mixin;

import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ChunkMap.class)
public interface ChunkMapAccessor {
   /** What the server holds of a chunk (x in the lower half), or null; any thread may ask. */
   @Invoker("getVisibleChunkIfPresent")
   ChunkHolder afaics$holder(long place);
}
