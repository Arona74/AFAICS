package com.afaics.render;

import com.afaics.Afaics;
import com.afaics.Quality;
import com.afaics.Settings;
import com.afaics.api.BlockLand;
import com.afaics.api.FarLand;
import com.afaics.api.FarLands;
import com.afaics.api.FarProgress;
import com.afaics.iris.IrisLink;
import com.afaics.mixin.BiomeManagerAccessor;
import com.afaics.near.FarTiles;
import com.afaics.near.FineTiles;
import com.afaics.near.Halves;
import com.afaics.near.Names;
import com.afaics.near.Near;
import com.afaics.near.SavedChunks;
import com.afaics.net.RemoteLand;
import com.afaics.platform.Keys;
import com.afaics.platform.Mc;
import com.afaics.surface.Crew;
import com.afaics.surface.Surface;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;

/** The far land of the world the player is in: the blocks, the surface, and the threads that make them. */
public final class FarWorld {
   /** -Dafaics.near=false: the surface alone. */
   private static final boolean BLOCKS = !"false".equals(System.getProperty("afaics.near"));
   /** -Dafaics.remote=true: as if the world were a server's. */
   private static final boolean REMOTE = Boolean.getBoolean("afaics.remote");
   /** -Dafaics.keep=false: the far surface is made anew every time. */
   private static final boolean KEEP = !"false".equals(System.getProperty("afaics.keep"));
   private static final Colours COLOURS = new Colours();
   /** In a tile of the blocks, and of the finest surface. */
   private static final long CHUNKS = 64;
   private static ClientLevel level;
   private static FarWorld current;
   /** The game is closing: no world is opened any more. */
   private static boolean over;
   /** How long the game waits for our threads then. */
   private static final long LAST = 5_000_000_000L;
   /** Folders of worlds left whose threads have not finished: nobody else may open them yet. */
   private static final Set<Path> ENDING = ConcurrentHashMap.newKeySet();
   /** The world to open once its folder is free, and the chunks that came meanwhile. */
   private static Path pending;
   private static ServerLevel pendingOwn;
   private static final List<int[]> EARLY = new ArrayList<>();

   /** What the player wants, or less if the server gives less. */
   volatile Quality quality = Settings.quality();
   final Near near;
   final BlockLooks looks;
   /** The render thread's; made there with the first picture. */
   NearGpu nearGpu;
   /** The grass just past the game's chunks; made with the first picture too. */
   volatile Meadow meadow;
   private final Taking taking;
   private final Crew crew;
   private volatile Surface surface;
   private volatile FarLand land;
   /** What a server gives: the land, or, without a surface, its saved chunks. */
   private volatile RemoteLand remote;
   private final Path folder;
   private final Names names;
   private FineTiles fine;
   private FarTiles far;
   /** The larger blocks around the near ones, or null. */
   volatile Halves halves;
   private volatile boolean opened;
   private volatile boolean closed;

   private FarWorld(ClientLevel level, ServerLevel own, Path folder) throws IOException {
      Files.createDirectories(folder);
      Names names = new Names(folder.resolve("names.txt"), level.registryAccess());
      this.folder = folder;
      this.names = names;
      this.looks = new BlockLooks(names, COLOURS, level.getSeaLevel());
      this.near = new Near(folder, names, this.looks, this.quality.near());
      this.taking = new Taking(level, this.near);
      this.crew = new Crew(Settings.crew(), own == null ? 16 : 0, thread -> this.work(own, level, thread), this::end);
   }

   /** One piece of work for one of the threads. */
   private boolean work(ServerLevel own, ClientLevel level, int thread) {
      if (!this.opened) {
         if (thread != 0) {
            return false;
         }

         FarLand land = null;
         BlockLand saved = null;
         try {
            if (own == null) {
               this.remote = RemoteLand.open(Keys.name(level.dimension()), level.registryAccess());
               land = this.remote != null && this.remote.surface() ? this.remote : null;
               saved = this.remote == null || land != null ? null : this.remote.blocks();
               this.quality = this.remote == null ? this.quality : this.remote.within(this.quality, this.quality.levels(Settings.distance));
            } else {
               land = FarLands.open(own);
               saved = land != null ? null : new SavedChunks(own);
            }
         } catch (RuntimeException | LinkageError failure) {
            Afaics.LOG.error("The far land of this world could not be opened: only chunks seen before are shown", failure);
         }

         this.land = land;
         if (land == null) {
            Afaics.LOG.info("Nothing makes far land for this world: only chunks {} are shown", saved == null ? "seen before" : "that are saved");
         } else {
            try {
               this.fine = land.blocks() == null ? null : new FineTiles(this.folder.resolve("surface"), this.names, land.blocks().version());
               this.far = land.blocks() == null || !KEEP ? null : new FarTiles(this.folder.resolve("far"), this.names, land.blocks().version());
            } catch (IOException failure) {
               Afaics.LOG.error("The far surface cannot be kept on disk", failure);
            }

            try {
               this.halves = land.blocks() == null || !BLOCKS || this.quality.large() == 0 ? null : new Halves(this.folder.resolve("half"), this.near, this.names, this.looks, land.blocks().version(), this.quality);
            } catch (IOException failure) {
               Afaics.LOG.error("The larger blocks cannot be kept on disk: there are none", failure);
               this.quality = this.quality.withoutLarge();
            }

            this.surface = new Surface(land, this.near, this.halves, this.fine, this.far, COLOURS, this.quality, this.quality.levels(Settings.distance));
         }

         this.near.open(!BLOCKS ? null : land == null ? saved : land.blocks(), this.quality.near());
         this.opened = true;
         return true;
      }

      Surface surface = this.surface;
      RemoteLand remote = this.remote;
      boolean ready = remote != null ? remote.ready() : this.land == null || this.land.ready();
      boolean sweep = this.land != null && this.land.sweep() && this.crew.size() >= 4;
      // Rough land everywhere, then the nearest blocks while others make the finer surface under and behind them.
      if (surface != null && (surface.renew() || surface.load() || ready && surface.make(3, false)) || this.near.quick()) {
         return true;
      }

      Meadow meadow = this.meadow;
      if (meadow != null && meadow.run()) {
         return true;
      }

      Halves halves = this.halves;
      if (sweep) {
         // The far country takes minutes, a piece of it seconds: the first thread leaves it to the others, a few make the near land exact meanwhile.
         // (That is many times slower a tile: of a server's threads, one.)
         int few = remote != null ? 1 : Math.max(1, this.crew.size() / 4);
         return (thread & 1) == 0 && this.near.tile(ready) || ready && surface.make(0, false) || this.near.tile(ready) || halves != null && halves.run()
            || ready && (thread > 1 && surface.refine(few) || thread > 0 && surface.make(0, true) || thread > 1 && surface.refine());
      }

      return (thread & 1) == 0 && this.near.tile(ready) || surface != null && ready && surface.make(0, true) || this.near.tile(ready) || halves != null && halves.run()
         // Slow pieces: one thread stays free for changed blocks.
         || surface != null && ready && (thread > 0 || this.crew.size() < 4) && surface.refine();
   }

   /** The threads have stopped. */
   private void end() {
      try {
         if (this.remote != null) {
            Afaics.LOG.info("{}", this.remote.report());
            this.remote.close();
         }

         if (this.land != null) {
            this.land.close();
         }

         this.near.close();
         if (this.halves != null) {
            this.halves.close();
         }

         if (this.fine != null) {
            this.fine.close();
         }

         if (this.far != null) {
            this.far.close();
            Afaics.LOG.info("{}", this.far.report());
         }
      } finally {
         ENDING.remove(this.folder);
      }
   }

   Meadow meadow() {
      if (this.meadow != null && !this.meadow.fits()) {
         this.meadow.free();
         this.meadow = null;
      }

      if (this.meadow == null && Meadow.wanted() && BLOCKS) {
         this.meadow = new Meadow(this, this.names);
      }

      return this.meadow;
   }

   /** What is there of each part, the nearest first. */
   List<FarProgress.Part> parts() {
      List<FarProgress.Part> parts = new ArrayList<>();
      if (BLOCKS && this.near.tilesWanted() > 0) {
         parts.add(new FarProgress.Part(FarProgress.Kind.BLOCKS, this.quality.near(), this.near.tilesThere() * CHUNKS, this.near.tilesWanted() * CHUNKS));
      }

      Surface surface = this.surface;
      if (surface != null) {
         if (surface.exactWanted() > 0) {
            parts.add(new FarProgress.Part(FarProgress.Kind.EXACT, this.quality.blocks(1), surface.exactThere() * CHUNKS, surface.exactWanted() * CHUNKS));
         }

         int all = surface.all();
         parts.add(new FarProgress.Part(FarProgress.Kind.FAR, this.quality.blocks(surface.levels), surface.missing() < 0 ? 0 : all - surface.missing(), all));
      }

      return parts;
   }

   /** Not opened yet, or the land's maker is not ready. */
   boolean waiting() {
      RemoteLand remote = this.remote;
      FarLand land = this.land;
      return !this.opened || (remote != null ? !remote.ready() : land != null && !land.ready());
   }

   FarLand land() {
      return this.land;
   }

   Surface surface() {
      return this.surface;
   }

   static Colours colours() {
      return COLOURS;
   }

   /** Where a server's dimension is kept, or null. One address may lead to several worlds: they are told apart by their seed's hash. */
   private static Path remote(Minecraft game) {
      String address = REMOTE ? "test" : game.getCurrentServer() == null ? null : game.getCurrentServer().ip;
      if (address == null) {
         return null;
      }

      long seed = ((BiomeManagerAccessor)level.getBiomeManager()).afaics$seed();
      return game.gameDirectory.toPath().resolve("afaics").resolve("servers").resolve(address.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9.-]", "_") + "-" + Long.toHexString(seed));
   }

   /** Null: none. */
   static FarWorld current() {
      if (over) {
         return null;
      }

      if (!Afaics.active() || FarRender.testing()) {
         if (level != null) {
            leave();
         }

         return null;
      }

      Minecraft game = Minecraft.getInstance();
      if (game.level != level) {
         leave();
         level = game.level;
         if (level != null && !level.dimensionType().hasCeiling()) {
            IntegratedServer server = REMOTE ? null : game.getSingleplayerServer();
            Path root = server == null ? remote(game) : server.getWorldPath(LevelResource.ROOT).resolve("afaics");
            if (root != null) {
               String[] name = Keys.name(level.dimension()).split(":", 2);
               root = root.toAbsolutePath().normalize();
               pending = root.resolve(name[0]).resolve(name[1]).normalize();
               // (A server names its dimensions: "..:../.." must not lead out of the folder.)
               pending = pending.startsWith(root) && !pending.equals(root) ? pending : null;
               pendingOwn = server == null ? null : server.getLevel(level.dimension());
               // (Switched on in the middle of a world: the game's chunks came long ago.)
               if (game.player != null) {
                  int reach = game.options.getEffectiveRenderDistance() + 1;
                  int x = game.player.getBlockX() >> 4;
                  int z = game.player.getBlockZ() >> 4;
                  for (int c = 0; c < (2 * reach + 1) * (2 * reach + 1); c++) {
                     EARLY.add(new int[]{x - reach + c % (2 * reach + 1), z - reach + c / (2 * reach + 1)});
                  }
               }
            }
         }
      }

      // (Back within seconds: the threads of the time before may still be writing there.)
      if (pending != null && !ENDING.contains(pending)) {
         try {
            current = new FarWorld(level, pendingOwn, pending);
            for (int[] chunk : EARLY) {
               current.taking.changed(chunk[0], chunk[1]);
            }
         } catch (IOException failure) {
            Afaics.LOG.error("The world's far land could not be opened: there will be none", failure);
         }

         forget();
      }

      return current;
   }

   /** After {@link Settings} were changed, by any page: keeps them, and does what they ask for. */
   public static void changed() {
      Settings.State before = Settings.kept();
      int reach = Settings.reach(before);
      Settings.settle();
      Settings.State now = Settings.State.now();
      if (now.equals(before)) {
         return;
      }

      Settings.save();
      boolean packs = now.on() != before.on() || Settings.reach(now) != reach;
      settings(packs || now.distance() != before.distance() || now.near() != before.near() || now.large() != before.large() || now.surface() != before.surface() || now.threads() != before.threads(), packs);
   }

   /** The settings changed. again: the world's far land has to be opened anew for them; packs: they are told of it. */
   public static void settings(boolean again, boolean packs) {
      Afaics.turn();
      if (again) {
         leave();
      }

      current();
      if (packs && Afaics.iris()) {
         IrisLink.reload();
      }
   }

   /** Every client tick. */
   public static void tick() {
      SodiumFollow.tick();
      if (Minecraft.getInstance().player != null) {
         for (var line = Afaics.said(); line != null; line = Afaics.said()) {
            Mc.say(line);
         }
      }

      FarWorld world = current();
      if (world != null && BLOCKS) {
         world.taking.tick();
      }
   }

   public static void changed(ClientLevel in, int chunkX, int chunkZ) {
      FarWorld world = Minecraft.getInstance().level == in ? current() : null;
      if (world != null) {
         world.taking.changed(chunkX, chunkZ);
      } else if (pending != null && level == in) {
         EARLY.add(new int[]{chunkX, chunkZ});
      }
   }

   public static void leaving(ClientLevel in, LevelChunk chunk) {
      if (BLOCKS && current != null && level == in) {
         current.taking.leaving(chunk);
      }
   }

   /** Whether there is far land in this world: with chunks missing beyond the game's, the fog would hide nothing. */
   public static boolean present() {
      return FarRender.testing() || current != null && (current.surface != null || current.near.wide(Minecraft.getInstance().options.getEffectiveRenderDistance()));
   }

   private static void forget() {
      pending = null;
      pendingOwn = null;
      EARLY.clear();
   }

   private static void leave() {
      forget();
      if (current != null) {
         FarWorld old = current;
         current = null;
         ENDING.add(old.folder);
         old.closed = true;
         if (old.surface != null) {
            old.surface.close();
         }

         old.crew.close();
         Mc.later(() -> {
            if (old.nearGpu != null) {
               old.nearGpu.free();
               old.nearGpu = null;
            }

            if (old.meadow != null) {
               old.meadow.free();
               old.meadow = null;
            }
         });
      }

      level = null;
   }

   /** The game closes, its textures are still there: our threads finish their piece of work and what they made is written. */
   public static void over() {
      if (over) {
         return;
      }

      leave();
      over = true;
      long start = System.nanoTime();
      try {
         while (!ENDING.isEmpty() && System.nanoTime() - start < LAST) {
            Thread.sleep(10L);
         }
      } catch (InterruptedException closing) {
         Thread.currentThread().interrupt();
      }

      // Those that need longer read no texture from here on; they end with the game.
      COLOURS.shut();
      Afaics.LOG.info("The far land is closed after {} s{}", String.format(java.util.Locale.ROOT, "%.1f", (System.nanoTime() - start) / 1e9), ENDING.isEmpty() ? "" : ", not all threads had finished");
   }

   /** Resource packs are being loaded: done once no thread of ours reads a texture. {@link #repaint} has to follow. */
   public static CompletableFuture<Void> texturesGo(Executor executor) {
      return CompletableFuture.runAsync(COLOURS::shut, executor);
   }

   /** Resource packs were loaded: the textures' colours again. */
   public static void repaint() {
      COLOURS.forget();
      if (current != null) {
         current.looks.repaint();
         current.near.repaint();
         if (current.halves != null) {
            current.halves.repaint();
         }

         if (current.nearGpu != null) {
            current.nearGpu.repaint();
         }

         if (current.meadow != null) {
            current.meadow.repaint();
         }

         if (current.surface != null) {
            current.surface.repaint();
         }
      }
   }
}
