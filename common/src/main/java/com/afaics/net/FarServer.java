package com.afaics.net;

import com.afaics.Afaics;
import com.afaics.Quality;
import com.afaics.api.BlockTile;
import com.afaics.api.GroundKind;
import com.afaics.platform.Keys;
import com.afaics.surface.Levels;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;

/**
 * A dedicated server's part: makes the far land its players' games ask for, one player's ask after another's, and sends it
 * no faster than its owner allows. While the server is behind with its own work, it waits.
 */
public final class FarServer {
   /** A tick this long leaves nothing over. */
   private static final long BUSY = 45_000_000L;
   private static final long LEARNT = 5_000_000_000L;
   /** Answers waiting to be sent to one player before no more are made. */
   private static final int WAITING = 6;
   /** Blocks are asked for this far past the last ones a player may have at most. */
   private static final int SPARE = 1024;
   private static volatile FarServer instance;

   private record Ask(int number, byte what, int level, int x, int z, long wanted) {
   }

   /** made: null, it failed; again: it may work another time. */
   private record Answer(int number, ServerLand.Made made, boolean again) {
   }

   private static final class Session {
      volatile ServerPlayer player;
      final int number;
      final ServerLevel level;
      /** Just come; and those of them that have to be made. */
      final ArrayDeque<Ask> fresh = new ArrayDeque<>();
      final ArrayDeque<Ask> asks = new ArrayDeque<>();
      final ArrayDeque<Answer> answers = new ArrayDeque<>();
      volatile ServerLand land;
      boolean greeted;
      int making;
      // ---- the sender's ----
      int biomes;
      final Map<GroundKind, List<GroundKind.Part>> kinds = new IdentityHashMap<>();
      double allowed;
      long looked = System.nanoTime();
      int sent;

      Session(ServerPlayer player, int number, ServerLevel level) {
         this.player = player;
         this.number = number;
         this.level = level;
      }
   }

   private final MinecraftServer server;
   private final ServerSettings settings;
   private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
   private final Map<ServerLevel, ServerLand> lands = new ConcurrentHashMap<>();
   private final List<Thread> threads = new ArrayList<>();
   private final LongAdder made = new LongAdder();
   private final LongAdder stored = new LongAdder();
   private final LongAdder nanos = new LongAdder();
   private final LongAdder bytes = new LongAdder();
   private volatile boolean closed;
   private volatile boolean failed;
   private int turn;

   private FarServer(MinecraftServer server, ServerSettings settings) {
      this.server = server;
      this.settings = settings;
      for (int t = 0; t < settings.crew(); t++) {
         this.thread("AFAICS server " + t, this::work);
      }

      this.thread("AFAICS reader", this::read);
      this.thread("AFAICS sender", this::send);
   }

   private void thread(String name, Runnable run) {
      Thread thread = new Thread(run, name);
      thread.setDaemon(true);
      thread.setPriority(Thread.MIN_PRIORITY + 1);
      this.threads.add(thread);
      thread.start();
   }

   public static void start(MinecraftServer server, Path settings) {
      if (server.isDedicatedServer()) {
         ServerSettings all = ServerSettings.load(settings);
         if (all.on()) {
            instance = new FarServer(server, all);
            Afaics.LOG.info("Far land for players with AFAICS: {} threads, {} KB/s for each player, {} for all, quality up to {}", all.crew(), all.player(), all.all(), Quality.name(all.quality()));
         }
      }
   }

   /** Before the server closes its worlds. */
   public static void stop() {
      FarServer server = instance;
      instance = null;
      if (server != null) {
         server.close();
      }
   }

   private void close() {
      this.closed = true;
      // (Not interrupted: a thread that reads another mod's jar just then would close it. None sleeps for long.)
      this.lands.values().forEach(ServerLand::stop);
      for (Thread thread : this.threads) {
         try {
            thread.join(20_000L);
         } catch (InterruptedException again) {
            Thread.currentThread().interrupt();
         }
      }

      this.lands.values().forEach(ServerLand::close);
      if (this.made.sum() + this.stored.sum() > 0) {
         Afaics.LOG.info("Far land for players: {}", this.report());
      }
   }

   private String report() {
      return String.format(java.util.Locale.ROOT, "%,d answers made (%.0f ms of thread time each), %,d from disk, %.1f MB sent", this.made.sum(), this.nanos.sum() / 1e6 / Math.max(1, this.made.sum()), this.stored.sum(), this.bytes.sum() / 1e6);
   }

   /** A player's message; the server's own thread. */
   public static void receive(ServerPlayer player, byte[] data) {
      FarServer server = instance;
      try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
         byte kind = in.readByte();
         int number = in.readInt();
         if (kind == Link.HELLO) {
            int version = in.readInt();
            String dimension = in.readUTF();
            ServerLevel level = (ServerLevel)player.level();
            // (On the way to another dimension the game asks once it is there.)
            if (server == null || version != Link.VERSION || !dimension.equals(Keys.name(level.dimension())) || level.dimensionType().hasCeiling()) {
               Link.send(player, message(Link.NONE, number, out -> { }));
               return;
            }

            server.sessions.put(player.getUUID(), new Session(player, number, level));
         } else if (kind == Link.ASK && server != null) {
            Session session = server.sessions.get(player.getUUID());
            if (session != null && session.number == number) {
               session.player = player;
               server.ask(session, new Ask(in.readInt(), in.readByte(), in.readByte(), in.readInt(), in.readInt(), in.readLong()));
            }
         }
      } catch (IOException | RuntimeException broken) {
         Afaics.LOG.warn("A message about far land from {} cannot be read: {}", player.getGameProfile(), broken.toString());
      }
   }

   private void ask(Session session, Ask ask) {
      ServerLand land = session.land;
      boolean good = land != null && ask.what >= Link.ROUGH && ask.what <= Link.AHEAD && land.can(ask.what) && ask.level >= 0 && ask.level < Levels.MOST && (ask.what == Link.ROUGH || ask.level == 0);
      if (good && ask.what != Link.AHEAD) {
         double size = ask.what == Link.BLOCKS ? BlockTile.SIZE * 16 : Levels.size(ask.level);
         Quality most = Quality.preset(this.settings.quality());
         double reach = ask.what == Link.BLOCKS ? most.near() + SPARE : size * (most.kept() / 2 + 4);
         good = Math.abs((ask.x + 0.5) * size - session.player.getX()) < reach && Math.abs((ask.z + 0.5) * size - session.player.getZ()) < reach;
      }

      synchronized (session) {
         if (good && session.fresh.size() + session.asks.size() < Link.OPEN * 2) {
            session.fresh.add(ask);
            return;
         }
      }

      if (ask.what != Link.AHEAD) {
         synchronized (session) {
            session.answers.add(new Answer(ask.number, null, land != null && land.can(ask.what)));
         }
      }
   }

   private interface Body {
      void write(DataOutputStream out) throws IOException;
   }

   private static byte[] message(byte kind, int number, Body body) {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      try (DataOutputStream out = new DataOutputStream(bytes)) {
         out.writeByte(kind);
         out.writeInt(number);
         body.write(out);
      } catch (IOException impossible) {
         throw new IllegalStateException(impossible);
      }

      return bytes.toByteArray();
   }

   // ---- the thread that looks for what was made before ----

   /** What is on disk goes out at once, whatever else is being made; the rest is left to the threads that make. */
   private void read() {
      while (!this.closed) {
         try {
            boolean any = false;
            boolean busy = this.server.getAverageTickTimeNanos() > BUSY;
            for (Session session : busy ? List.<Session>of() : this.sessions.values()) {
               any |= this.look(session);
            }

            if (!any) {
               Thread.sleep(busy ? 200L : 5L);
            }
         } catch (InterruptedException closing) {
            // Looked at above.
         } catch (RuntimeException | LinkageError failure) {
            this.fail(failure);
         }
      }
   }

   private boolean look(Session session) {
      Ask ask;
      synchronized (session) {
         ask = session.answers.size() < WAITING * 2 ? session.fresh.poll() : null;
      }

      if (ask == null) {
         return false;
      }

      ServerLand.Made made = null;
      try {
         made = session.land.stored(ask.what, ask.level, ask.x, ask.z);
      } catch (RuntimeException | LinkageError failure) {
         this.fail(failure);
      }

      synchronized (session) {
         if (made == null) {
            session.asks.add(ask);
         } else {
            session.answers.add(new Answer(ask.number, made, false));
         }
      }

      if (made != null) {
         this.stored.increment();
      }

      return true;
   }

   // ---- the threads that make ----

   private void work() {
      while (!this.closed) {
         try {
            if (this.server.getAverageTickTimeNanos() > BUSY) {
               Thread.sleep(200L);
            } else if (!this.one()) {
               Thread.sleep(10L);
            }
         } catch (InterruptedException closing) {
            // Looked at above.
         } catch (RuntimeException | LinkageError failure) {
            this.fail(failure);
         }
      }
   }

   private void fail(Throwable failure) {
      if (!this.closed && !this.failed) {
         this.failed = true;
         Afaics.LOG.error("Far land for a player could not be made; more of these are not logged", failure);
      }
   }

   private synchronized ServerLand land(ServerLevel level) {
      return this.lands.computeIfAbsent(level, key -> new ServerLand(key, this.settings.keepBlocks()));
   }

   private boolean one() {
      List<Session> all = new ArrayList<>(this.sessions.values());
      int first;
      synchronized (this) {
         first = this.turn++;
      }

      for (int i = 0; i < all.size(); i++) {
         Session session = all.get(Math.floorMod(first + i, all.size()));
         if (session.land == null) {
            boolean mine;
            synchronized (session) {
               mine = session.making == 0;
               session.making = mine ? 1 : session.making;
            }

            if (mine) {
               try {
                  session.land = this.land(session.level);
               } catch (RuntimeException | LinkageError failure) {
                  this.sessions.values().remove(session);
                  Link.send(session.player, message(Link.NONE, session.number, out -> { }));
                  this.fail(failure);
               }

               synchronized (session) {
                  session.making = 0;
               }
            }

            continue;
         }

         if (!session.land.ready()) {
            continue;
         }

         Ask ask;
         synchronized (session) {
            ask = session.answers.size() + session.making < WAITING + this.settings.crew() ? session.asks.poll() : null;
            session.making += ask == null ? 0 : 1;
         }

         if (ask != null) {
            this.make(session, ask);
            return true;
         }
      }

      return false;
   }

   private void make(Session session, Ask ask) {
      long start = System.nanoTime();
      ServerLand.Made made = null;
      try {
         made = session.land.make(ask.what, ask.level, ask.x, ask.z, ask.wanted);
      } catch (java.util.concurrent.CancellationException closing) {
         // The server stops.
      } catch (RuntimeException | LinkageError failure) {
         this.fail(failure);
      }

      synchronized (session) {
         session.making--;
         if (ask.what != Link.AHEAD) {
            session.answers.add(new Answer(ask.number, made, false));
         }
      }

      this.made.increment();
      this.nanos.add(System.nanoTime() - start);
   }

   // ---- the thread that sends ----

   private void send() {
      long last = System.nanoTime();
      double allowed = 0;
      while (!this.closed) {
         try {
            long now = System.nanoTime();
            double seconds = Math.min(1, (now - last) / 1e9);
            last = now;
            allowed = Math.min(allowed + seconds * this.settings.all() * 1024, this.settings.all() * 256.0);
            boolean any = false;
            for (Map.Entry<UUID, Session> entry : this.sessions.entrySet()) {
               Session session = entry.getValue();
               if (session.player.hasDisconnected()) {
                  this.sessions.remove(entry.getKey(), session);
                  continue;
               }

               session.allowed = Math.min(session.allowed + seconds * this.settings.player() * 1024, this.settings.player() * 256.0);
               this.greet(session);
               if (now - session.looked > LEARNT) {
                  session.looked = now;
                  this.table(session, List.copyOf(session.kinds.keySet()));
               }

               if (allowed > 0 && session.allowed > 0) {
                  int sent = this.piece(session);
                  allowed -= sent;
                  session.allowed -= sent;
                  any |= sent > 0;
               }
            }

            if (!any) {
               Thread.sleep(5L);
            }
         } catch (InterruptedException closing) {
            // Looked at above.
         } catch (RuntimeException | LinkageError failure) {
            this.fail(failure);
         }
      }
   }

   private void greet(Session session) {
      ServerLand land = session.land;
      if (land != null && !session.greeted) {
         session.greeted = true;
         Link.send(session.player, message(Link.WELCOME, session.number, out -> {
            out.writeInt(Link.VERSION);
            out.writeInt(land.has() | this.settings.quality() << Link.FINEST);
            out.writeUTF(land.version());
         }));
      }
   }

   /** New names, and of these kinds the ones the player's game does not know as they are now. */
   private void table(Session session, List<GroundKind> kinds) {
      Map<GroundKind, List<GroundKind.Part>> changed = new IdentityHashMap<>();
      for (GroundKind kind : kinds) {
         List<GroundKind.Part> parts = kind.parts();
         if (session.kinds.get(kind) != parts) {
            changed.put(kind, parts);
            parts.forEach(part -> session.land.number(part.biome()));
         }
      }

      List<String> biomes = session.land == null ? List.of() : session.land.biomeNames(session.biomes);
      if (changed.isEmpty() && biomes.isEmpty()) {
         return;
      }

      byte[] message = message(Link.TABLE, session.number, out -> {
         out.writeShort(biomes.size());
         for (int b = 0; b < biomes.size(); b++) {
            out.writeInt(session.biomes + b);
            out.writeUTF(biomes.get(b));
         }

         out.writeShort(changed.size());
         for (Map.Entry<GroundKind, List<GroundKind.Part>> kind : changed.entrySet()) {
            out.writeInt(session.land.number(kind.getKey()));
            out.writeShort(kind.getValue().size());
            for (GroundKind.Part part : kind.getValue()) {
               out.writeInt(Block.BLOCK_STATE_REGISTRY.getId(part.top()));
               out.writeInt(Block.BLOCK_STATE_REGISTRY.getId(part.side()));
               out.writeInt(session.land.number(part.biome()));
               out.writeFloat(part.share());
               out.writeFloat(part.tall());
            }
         }
      });
      session.biomes += biomes.size();
      session.kinds.putAll(changed);
      this.bytes.add(message.length);
      Link.send(session.player, message);
   }

   /** Sends the next piece of the oldest answer; how many bytes. */
   private int piece(Session session) {
      Answer answer;
      synchronized (session) {
         answer = session.answers.peek();
      }

      if (answer == null) {
         return 0;
      }

      byte[] message;
      boolean last = true;
      if (answer.made == null) {
         message = message(Link.FAILED, session.number, out -> {
            out.writeInt(answer.number);
            out.writeBoolean(answer.again);
         });
      } else {
         if (session.sent == 0) {
            this.table(session, answer.made.kinds());
         }

         byte[] all = answer.made.bytes();
         int from = session.sent;
         int length = Math.min(Link.PIECE, all.length - from);
         last = from + length == all.length;
         boolean end = last;
         message = message(Link.ANSWER, session.number, out -> {
            out.writeInt(answer.number);
            out.writeBoolean(end);
            out.write(all, from, length);
         });
         session.sent = last ? 0 : from + length;
      }

      Link.send(session.player, message);
      if (last) {
         synchronized (session) {
            session.answers.poll();
         }
      }

      this.bytes.add(message.length);
      return message.length;
   }
}
