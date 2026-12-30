package com.afaics.net;

import java.util.function.BiConsumer;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;

/**
 * The channel "afaics:land" between a server with this mod and its players' games: bytes each way, which the loader's side
 * carries. Every message begins with its kind and the number the game gave the dimension it is in (a new one each time).
 *
 * <p>To the server: HELLO (version, dimension); ASK (its number, what for, level, x, z in tiles, 64 bits: the chunks wanted).
 * To the game: WELCOME (version, {@link #SURFACE}..., the blocks' version); NONE; TABLE (new or changed names); ANSWER (the
 * ask's number, whether it is the last piece, bytes); FAILED (the ask's number, whether it is worth asking again).
 */
public final class Link {
   public static final int VERSION = 1;
   static final byte HELLO = 0;
   static final byte ASK = 1;
   static final byte WELCOME = 10;
   static final byte NONE = 11;
   static final byte TABLE = 12;
   static final byte ANSWER = 13;
   static final byte FAILED = 14;
   /** What an ASK is for. */
   static final byte ROUGH = 0;
   static final byte EXACT = 1;
   static final byte EXACT_BLOCKS = 2;
   static final byte BLOCKS = 3;
   static final byte AHEAD = 4;
   /** What a WELCOME says there is. */
   static final int SURFACE = 1;
   static final int SWEEP = 2;
   static final int NEAR = 4;
   /** From this bit on: the finest quality it gives, 1 to 3 ({@link com.afaics.Quality#preset}); 0: a server of 0.2.0. */
   static final int FINEST = 8;
   /** Bytes of an ANSWER's piece; the game takes a megabyte at most. */
   static final int PIECE = 128 * 1024;
   /** The most asks a game has open. */
   static final int OPEN = 16;
   private static volatile BiConsumer<ServerPlayer, byte[]> toPlayer;
   private static volatile Predicate<byte[]> toServer;

   private Link() {
   }

   public static void toPlayer(BiConsumer<ServerPlayer, byte[]> sender) {
      toPlayer = sender;
   }

   /** Any thread; false: the server has no such channel. */
   public static void toServer(Predicate<byte[]> sender) {
      toServer = sender;
   }

   static void send(ServerPlayer player, byte[] data) {
      toPlayer.accept(player, data);
   }

   static boolean send(byte[] data) {
      Predicate<byte[]> sender = toServer;
      return sender != null && sender.test(data);
   }
}
