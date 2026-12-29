package com.afaics.render;

import com.afaics.Afaics;
import com.afaics.api.FarLand;
import com.afaics.api.FarLands;
import com.afaics.near.FarTiles;
import com.afaics.near.FineTiles;
import com.afaics.near.Halves;
import com.afaics.near.Names;
import com.afaics.near.Near;
import com.afaics.platform.Mc;
import com.afaics.surface.Crew;
import com.afaics.surface.Surface;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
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
   /** -Dafaics.halves=false: no larger blocks beyond the near ones. */
   private static final boolean HALVES = !"false".equals(System.getProperty("afaics.halves"));
   /** -Dafaics.keep=false: the far surface is made anew every time. */
   private static final boolean KEEP = !"false".equals(System.getProperty("afaics.keep"));
   private static final Colours COLOURS = new Colours();
   private static ClientLevel level;
   private static FarWorld current;
   /** Folders of worlds left whose threads have not finished: nobody else may open them yet. */
   private static final Set<Path> ENDING = ConcurrentHashMap.newKeySet();
   /** The world to open once its folder is free, and the chunks that came meanwhile. */
   private static Path pending;
   private static ServerLevel pendingOwn;
   private static final List<int[]> EARLY = new ArrayList<>();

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
      Names names = new Names(folder.resolve("names.txt"), own.registryAccess());
      this.folder = folder;
      this.names = names;
      this.looks = new BlockLooks(names, COLOURS);
      this.near = new Near(folder, names, this.looks);
      this.taking = new Taking(level, this.near);
      int threads = Integer.getInteger("afaics.threads", Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 8));
      this.crew = new Crew(threads, thread -> this.work(own, thread), this::end);
   }

   /** One piece of work for one of the threads. */
   private boolean work(ServerLevel own, int thread) {
      if (!this.opened) {
         if (thread != 0) {
            return false;
         }

         FarLand land = FarLands.open(own);
         this.land = land;
         if (land == null) {
            Afaics.LOG.info("Nothing makes far land for this world: only chunks seen before are shown");
         } else {
            try {
               this.fine = land.blocks() == null ? null : new FineTiles(this.folder.resolve("surface"), this.names, land.blocks().version());
               this.far = land.blocks() == null || !KEEP ? null : new FarTiles(this.folder.resolve("far"), this.names, land.blocks().version());
            } catch (IOException failure) {
               Afaics.LOG.error("The far surface cannot be kept on disk", failure);
            }

            try {
               this.halves = land.blocks() == null || !BLOCKS || !HALVES ? null : new Halves(this.folder.resolve("half"), this.near, this.names, this.looks, land.blocks().version());
            } catch (IOException failure) {
               Afaics.LOG.error("The larger blocks cannot be kept on disk: there are none", failure);
            }

            this.surface = new Surface(land, this.near, this.halves, this.fine, this.far, COLOURS);
         }

         this.near.open(land == null || !BLOCKS ? null : land.blocks());
         this.opened = true;
         return true;
      }

      Surface surface = this.surface;
      boolean ready = this.land == null || this.land.ready();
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
         // The far country takes minutes, a piece of it seconds: the first thread leaves it to the others, some make the near land exact meanwhile.
         return (thread & 1) == 0 && this.near.tile(ready) || ready && surface.make(0, false) || this.near.tile(ready) || halves != null && halves.run()
            || ready && (thread > 1 && (thread & 1) == 1 && surface.refine() || thread > 0 && surface.make(0, true) || thread > 1 && surface.refine());
      }

      return (thread & 1) == 0 && this.near.tile(ready) || surface != null && ready && surface.make(0, true) || this.near.tile(ready) || halves != null && halves.run()
         // Slow pieces: two threads stay free for changed blocks.
         || surface != null && ready && (thread > 1 || this.crew.size() < 4) && surface.refine();
   }

   /** The threads have stopped. */
   private void end() {
      try {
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
      if (this.meadow == null && Meadow.wanted() && BLOCKS) {
         this.meadow = new Meadow(this, this.names);
      }

      return this.meadow;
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

   /** Null: none (a server's world, for now). */
   static FarWorld current() {
      if (!Afaics.active() || FarRender.testing()) {
         return null;
      }

      Minecraft game = Minecraft.getInstance();
      if (game.level != level) {
         leave();
         level = game.level;
         IntegratedServer server = game.getSingleplayerServer();
         ServerLevel own = level == null || server == null || level.dimensionType().hasCeiling() ? null : server.getLevel(level.dimension());
         if (own != null) {
            String[] name = Mc.name(level.dimension()).split(":", 2);
            pending = server.getWorldPath(LevelResource.ROOT).resolve("afaics").resolve(name[0]).resolve(name[1]).toAbsolutePath().normalize();
            pendingOwn = own;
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

   /** Every client tick. */
   public static void tick() {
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
      return FarRender.testing() || current != null && (current.surface != null || current.near.wide());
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
