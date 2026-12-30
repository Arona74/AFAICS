package com.afaics.fabric;

import com.afaics.Afaics;
import com.afaics.net.FarServer;
import com.afaics.net.Link;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** The part of the mod that a server has too: far land for its players. Either side works without the other's. */
public final class AfaicsLink implements ModInitializer {
   record Payload(byte[] data) implements CustomPacketPayload {
      static final Type<Payload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Afaics.ID, "land"));
      static final StreamCodec<FriendlyByteBuf, Payload> CODEC = StreamCodec.of((out, payload) -> out.writeByteArray(payload.data), in -> new Payload(in.readByteArray(1 << 20)));

      @Override
      public Type<Payload> type() {
         return TYPE;
      }
   }

   @Override
   public void onInitialize() {
      PayloadTypeRegistry.serverboundPlay().register(Payload.TYPE, Payload.CODEC);
      PayloadTypeRegistry.clientboundPlay().register(Payload.TYPE, Payload.CODEC);
      ServerPlayNetworking.registerGlobalReceiver(Payload.TYPE, (payload, context) -> FarServer.receive(context.player(), payload.data));
      Link.toPlayer((player, data) -> ServerPlayNetworking.send(player, new Payload(data)));
      ServerLifecycleEvents.SERVER_STARTED.register(server -> FarServer.start(server, FabricLoader.getInstance().getConfigDir()));
      ServerLifecycleEvents.SERVER_STOPPING.register(server -> FarServer.stop());
   }
}
