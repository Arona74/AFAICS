package com.afaics.net;

import com.afaics.Afaics;
import com.afaics.Quality;
import com.afaics.api.BlockLand;
import com.afaics.api.BlockTile;
import com.afaics.api.FarLand;
import com.afaics.api.GroundKind;
import com.afaics.api.SurfaceTile;
import com.afaics.near.FarTiles;
import com.afaics.platform.Keys;
import com.afaics.surface.Crew;
import com.afaics.surface.Levels;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Far land that a server makes: every question is passed on, and the thread that asked waits for the answer. What is asked
 * first, and what is kept on disk, is the same as with a land maker in the game itself.
 */
public final class RemoteLand implements FarLand, BlockLand {
   private static final long GREETING = 10;
   private static final long PATIENCE = 120;
   private static final AtomicInteger NUMBERS = new AtomicInteger();
   private static volatile RemoteLand current;

   private static final class Open {
      final CompletableFuture<byte[]> answer = new CompletableFuture<>();
      final ByteArrayOutputStream pieces = new ByteArrayOutputStream();
   }

   private final int number = NUMBERS.incrementAndGet();
   private final HolderLookup.RegistryLookup<Biome> registry;
   private final CompletableFuture<Boolean> welcome = new CompletableFuture<>();
   private final Map<Integer, Open> open = new ConcurrentHashMap<>();
   private final AtomicInteger asks = new AtomicInteger();
   private final Map<Integer, GroundKind> kinds = new ConcurrentHashMap<>();
   private final Map<Integer, Holder<Biome>> biomes = new ConcurrentHashMap<>();
   private final LongAdder answers = new LongAdder();
   private final LongAdder bytes = new LongAdder();
   private volatile int has;
   private volatile String version = "";
   private volatile boolean closed;

   private RemoteLand(HolderLookup.Provider registries) {
      this.registry = registries.lookupOrThrow(Registries.BIOME);
   }

   /** This dimension's land from the server, or null: it has none for us. Waits for the server to say so. */
   public static RemoteLand open(String dimension, HolderLookup.Provider registries) {
      RemoteLand land = new RemoteLand(registries);
      current = land;
      if (!Link.send(land.message(Link.HELLO, out -> {
         out.writeInt(Link.VERSION);
         out.writeUTF(dimension);
      }))) {
         return null;
      }

      try {
         if (Crew.waits(() -> land.welcome.get(GREETING, TimeUnit.SECONDS))) {
            Afaics.LOG.info("The server gives {} of {}", land.surface() ? "all far land" : "the saved chunks", dimension);
            return land;
         }
      } catch (InterruptedException closing) {
         throw new CancellationException("The far land is closed");
      } catch (TimeoutException silent) {
         Afaics.LOG.warn("The server did not answer about far land: only chunks seen before are shown");
      } catch (Exception failure) {
         Afaics.LOG.error("The server's far land could not be opened", failure);
      }

      land.close();
      return null;
   }

   private interface Body {
      void write(DataOutputStream out) throws IOException;
   }

   private byte[] message(byte kind, Body body) {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      try (DataOutputStream out = new DataOutputStream(bytes)) {
         out.writeByte(kind);
         out.writeInt(this.number);
         body.write(out);
      } catch (IOException impossible) {
         throw new IllegalStateException(impossible);
      }

      return bytes.toByteArray();
   }

   /** What came from the server, in the order it was sent. */
   public static void receive(byte[] data) {
      RemoteLand land = current;
      try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
         byte kind = in.readByte();
         // (Another number: an answer to a dimension already left.)
         if (land != null && in.readInt() == land.number && !land.closed) {
            land.receive(kind, in);
         }
      } catch (IOException | RuntimeException broken) {
         Afaics.LOG.error("A message about far land from the server cannot be read", broken);
      }
   }

   private void receive(byte kind, DataInputStream in) throws IOException {
      switch (kind) {
         case Link.WELCOME -> {
            int version = in.readInt();
            this.has = in.readInt();
            this.version = in.readUTF();
            this.welcome.complete(version == Link.VERSION);
         }
         case Link.NONE -> this.welcome.complete(false);
         case Link.TABLE -> this.table(in);
         case Link.FAILED -> {
            Open ask = this.open.remove(in.readInt());
            if (ask != null) {
               ask.answer.completeExceptionally(in.readBoolean() ? new CancellationException("The server did not take it: the player is elsewhere") : new IllegalStateException("the server could not make it"));
            }
         }
         case Link.ANSWER -> {
            int number = in.readInt();
            boolean last = in.readBoolean();
            byte[] piece = in.readAllBytes();
            this.bytes.add(piece.length);
            Open ask = this.open.get(number);
            if (ask != null) {
               ask.pieces.writeBytes(piece);
               if (last) {
                  this.open.remove(number);
                  this.answers.increment();
                  ask.answer.complete(ask.pieces.toByteArray());
               }
            }
         }
         default -> {
         }
      }
   }

   private void table(DataInputStream in) throws IOException {
      for (int left = in.readUnsignedShort(); left > 0; left--) {
         int number = in.readInt();
         String name = in.readUTF();
         Holder<Biome> biome = this.registry.get(Keys.biome(name)).<Holder<Biome>>map(found -> found).orElse(null);
         this.biomes.put(number, biome != null ? biome : this.registry.listElements().findFirst().orElseThrow());
      }

      for (int left = in.readUnsignedShort(); left > 0; left--) {
         int number = in.readInt();
         List<GroundKind.Part> parts = new ArrayList<>();
         for (int more = in.readUnsignedShort(); more > 0; more--) {
            parts.add(new GroundKind.Part(state(in.readInt()), state(in.readInt()), this.biomes.get(in.readInt()), in.readFloat(), in.readFloat()));
         }

         this.kinds.computeIfAbsent(number, key -> new GroundKind()).parts(parts);
      }
   }

   private static BlockState state(int number) {
      BlockState state = Block.BLOCK_STATE_REGISTRY.byId(number);
      return state == null ? Blocks.STONE.defaultBlockState() : state;
   }

   /** Asks, and waits; the bytes of the answer. */
   private ByteBuffer ask(byte what, int level, int x, int z, long wanted) {
      int number = this.asks.incrementAndGet();
      Open ask = new Open();
      this.open.put(number, ask);
      try {
         if (this.closed || !Link.send(this.message(Link.ASK, out -> {
            out.writeInt(number);
            out.writeByte(what);
            out.writeByte(level);
            out.writeInt(x);
            out.writeInt(z);
            out.writeLong(wanted);
         }))) {
            throw new CancellationException("The far land is closed");
         }

         return ByteBuffer.wrap(Crew.waits(() -> ask.answer.get(PATIENCE, TimeUnit.SECONDS)));
      } catch (InterruptedException | TimeoutException closing) {
         // (Too slow: asked again later.)
         throw new CancellationException("No answer from the server");
      } catch (java.util.concurrent.ExecutionException failure) {
         throw new IllegalStateException(failure.getCause());
      } catch (RuntimeException failure) {
         throw failure;
      } catch (Exception failure) {
         throw new IllegalStateException(failure);
      } finally {
         this.open.remove(number);
      }
   }

   /** Whether it has a surface; if not, only {@link #make(BlockTile)} is of use. */
   public boolean surface() {
      return (this.has & Link.SURFACE) != 0;
   }

   /** What of this quality, with so many levels, the server gives. */
   public Quality within(Quality wanted, int levels) {
      int finest = this.has >> Link.FINEST & 3;
      // (Servers of 0.2.0 know six levels.)
      Quality given = finest == 0 && levels > 6 ? new Quality(Quality.HIGH.points(), wanted.near(), wanted.large()) : wanted;
      given = given.within(Quality.preset(finest == 0 ? Quality.HIGH.which() : finest));
      if (!given.equals(wanted)) {
         Afaics.LOG.info("The server gives less than the quality set: {} instead of {}", given, wanted);
      }

      return given;
   }

   /** (With no more open than the server takes: the other threads have other work.) */
   @Override
   public boolean ready() {
      return !this.closed && this.open.size() < Link.OPEN;
   }

   @Override
   public boolean sweep() {
      return (this.has & Link.SWEEP) != 0;
   }

   @Override
   public void ahead(int x, int z) {
      Link.send(this.message(Link.ASK, out -> {
         out.writeInt(0);
         out.writeByte(Link.AHEAD);
         out.writeByte(0);
         out.writeInt(x);
         out.writeInt(z);
         out.writeLong(0);
      }));
   }

   private static int level(SurfaceTile tile) {
      return Integer.numberOfTrailingZeros(tile.spacing / Levels.spacing(0));
   }

   private void fill(SurfaceTile tile, byte[] packed) {
      int level = level(tile);
      SurfaceTile sent = FarTiles.unpack(packed, level, Math.floorDiv(tile.x, Levels.size(level)), Math.floorDiv(tile.z, Levels.size(level)), this.kinds::get);
      if (sent == null) {
         throw new IllegalStateException("a surface tile from the server cannot be read");
      }

      tile.exact = sent.exact;
      System.arraycopy(sent.ground, 0, tile.ground, 0, tile.ground.length);
      System.arraycopy(sent.water, 0, tile.water, 0, tile.water.length);
      System.arraycopy(sent.liquids(), 0, tile.liquids(), 0, tile.liquids().length);
      System.arraycopy(sent.mix(), 0, tile.mix(), 0, tile.mix().length);
      System.arraycopy(sent.weights(), 0, tile.weights(), 0, tile.weights().length);
      tile.kinds().clear();
      tile.kinds().addAll(sent.kinds());
      for (int p = 0; sent.cover() != null && p < sent.cover().length; p++) {
         tile.trees(p % SurfaceTile.CELLS, p / SurfaceTile.CELLS, sent.cover()[p], sent.raise()[p]);
      }
   }

   private ByteBuffer ask(byte what, SurfaceTile tile, long wanted) {
      int level = level(tile);
      return this.ask(what, level, Math.floorDiv(tile.x, Levels.size(level)), Math.floorDiv(tile.z, Levels.size(level)), wanted);
   }

   @Override
   public void make(SurfaceTile tile) {
      this.fill(tile, this.ask(Link.ROUGH, tile, 0).array());
   }

   @Override
   public boolean exact(SurfaceTile tile) {
      byte[] answer = this.ask(Link.EXACT, tile, 0).array();
      if (answer.length > 0) {
         this.fill(tile, answer);
      }

      return answer.length > 0;
   }

   @Override
   public boolean exact(SurfaceTile tile, BlockTile blocks) {
      ByteBuffer answer = this.ask(Link.EXACT_BLOCKS, tile, SentBlocks.wanted(blocks));
      if (!answer.hasRemaining()) {
         return false;
      }

      byte[] surface = new byte[answer.getInt()];
      answer.get(surface);
      this.fill(tile, surface);
      SentBlocks.give(answer, blocks, this.biomes::get);
      return true;
   }

   @Override
   public BlockLand blocks() {
      return (this.has & Link.NEAR) != 0 ? this : null;
   }

   @Override
   public String version() {
      return this.version;
   }

   @Override
   public void make(BlockTile tile) {
      SentBlocks.give(this.ask(Link.BLOCKS, 0, tile.x(), tile.z(), SentBlocks.wanted(tile)), tile, this.biomes::get);
   }

   @Override
   public String report() {
      return String.format(java.util.Locale.ROOT, "%,d answers from the server, %.1f MB", this.answers.sum(), this.bytes.sum() / 1e6);
   }

   @Override
   public void close() {
      this.closed = true;
      this.open.values().forEach(ask -> ask.answer.completeExceptionally(new CancellationException("The far land is closed")));
      if (current == this) {
         current = null;
      }
   }
}
