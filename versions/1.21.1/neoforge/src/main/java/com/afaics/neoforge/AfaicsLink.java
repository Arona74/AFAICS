package com.afaics.neoforge;

import com.afaics.Afaics;
import com.afaics.net.FarServer;
import com.afaics.net.Link;
import com.afaics.net.RemoteLand;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** The part of the mod that a server has too: far land for its players. Either side works without the other's. */
@Mod(Afaics.ID)
public final class AfaicsLink {
   record Payload(byte[] data) implements CustomPacketPayload {
      static final Type<Payload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Afaics.ID, "land"));
      static final StreamCodec<FriendlyByteBuf, Payload> CODEC = StreamCodec.of((out, payload) -> out.writeByteArray(payload.data), in -> new Payload(in.readByteArray(1 << 20)));

      @Override
      public Type<Payload> type() {
         return TYPE;
      }
   }

   public AfaicsLink(IEventBus bus) {
      bus.addListener(RegisterPayloadHandlersEvent.class, event -> event.registrar("1").optional().playBidirectional(Payload.TYPE, Payload.CODEC, (payload, context) -> {
         if (context.player() instanceof ServerPlayer player) {
            FarServer.receive(player, payload.data);
         } else {
            RemoteLand.receive(payload.data);
         }
      }));
      Link.toPlayer((player, data) -> PacketDistributor.sendToPlayer(player, new Payload(data)));
      NeoForge.EVENT_BUS.addListener(ServerStartedEvent.class, event -> FarServer.start(event.getServer(), FMLPaths.CONFIGDIR.get()));
      NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.HIGHEST, ServerStoppingEvent.class, event -> FarServer.stop());
   }
}
