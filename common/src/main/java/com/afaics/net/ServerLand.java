package com.afaics.net;

import com.afaics.Afaics;
import com.afaics.api.BlockLand;
import com.afaics.api.FarLand;
import com.afaics.api.FarLands;
import com.afaics.api.GroundKind;
import com.afaics.api.SurfaceTile;
import com.afaics.near.FarTiles;
import com.afaics.near.FineTiles;
import com.afaics.near.KeptBlocks;
import com.afaics.near.Names;
import com.afaics.near.SavedChunks;
import com.afaics.platform.Keys;
import com.afaics.surface.Levels;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.storage.LevelResource;

/**
 * One dimension's far land on the server, for all its players. What a land maker made is kept on disk, so that it is made
 * for the first player only; the world's saved chunks, which are quick to read, for some minutes.
 */
final class ServerLand {
   private static final long KEPT_NANOS = 300_000_000_000L;
   private static final long KEPT_BYTES = 64L << 20;

   /** An answer and the kinds of ground in it. */
   record Made(byte[] bytes, List<GroundKind> kinds, long at) {
   }

   private record Key(byte what, int x, int z, long wanted) {
   }

   final FarLand land;
   private final BlockLand blocks;
   private FineTiles fine;
   private FarTiles far;
   private KeptBlocks squares;
   private final Map<GroundKind, Integer> kinds = new IdentityHashMap<>();
   private final Map<Holder<Biome>, Integer> biomes = new HashMap<>();
   private final List<String> biomeNames = new ArrayList<>();
   private final LinkedHashMap<Key, Made> kept = new LinkedHashMap<>(64, 0.75F, true);
   private long keptBytes;
   private boolean stopped;

   /** keepBlocks: whether blocks may be kept on disk too. */
   ServerLand(ServerLevel level, boolean keepBlocks) {
      this.land = FarLands.open(level);
      this.blocks = this.land == null ? new SavedChunks(level) : this.land.blocks();
      if (this.land != null && this.blocks != null) {
         String[] name = Keys.name(level.dimension()).split(":", 2);
         Path folder = level.getServer().getWorldPath(LevelResource.ROOT).resolve("afaics-server").resolve(name[0]).resolve(name[1]);
         try {
            Files.createDirectories(folder);
            Names names = new Names(folder.resolve("names.txt"), level.registryAccess());
            this.fine = new FineTiles(folder.resolve("surface"), names, this.blocks.version());
            this.far = new FarTiles(folder.resolve("far"), names, this.blocks.version());
            if (keepBlocks) {
               // All biomes get their numbers now, in one order: the blocks kept have them inside.
               level.registryAccess().lookupOrThrow(Registries.BIOME).listElements().sorted(Comparator.comparing(biome -> Keys.name(biome.key()))).forEach(this::number);
               this.squares = new KeptBlocks(folder.resolve("blocks"), names, level, this.blocks.version(), this.biomeNames.hashCode());
            }
         } catch (IOException failure) {
            Afaics.LOG.error("Far land cannot be kept on the server's disk", failure);
         }
      }
   }

   int has() {
      return (this.land != null ? Link.SURFACE | (this.land.sweep() ? Link.SWEEP : 0) : 0) | (this.blocks != null ? Link.NEAR : 0);
   }

   String version() {
      return this.blocks == null ? "" : this.blocks.version();
   }

   boolean ready() {
      return this.land == null || this.land.ready();
   }

   synchronized int number(GroundKind kind) {
      return this.kinds.computeIfAbsent(kind, key -> this.kinds.size());
   }

   int number(Holder<Biome> biome) {
      synchronized (this.biomes) {
         return this.biomes.computeIfAbsent(biome, key -> {
            this.biomeNames.add(biome.unwrapKey().map(Keys::name).orElse("minecraft:plains"));
            return this.biomeNames.size() - 1;
         });
      }
   }

   /** The names of all biomes met, by number; those from here on. */
   List<String> biomeNames(int from) {
      synchronized (this.biomes) {
         return new ArrayList<>(this.biomeNames.subList(from, this.biomeNames.size()));
      }
   }

   private Made made(SurfaceTile tile, byte[] rest) {
      List<GroundKind> kinds = List.copyOf(tile.kinds());
      byte[] surface = FarTiles.pack(tile, kinds.stream().mapToInt(this::number).toArray());
      if (rest == null) {
         return new Made(surface, kinds, System.nanoTime());
      }

      return new Made(ByteBuffer.allocate(4 + surface.length + rest.length).putInt(surface.length).put(surface).put(rest).array(), kinds, System.nanoTime());
   }

   /** The answer to an ask if it was made before, or null. It may hold more chunks than are wanted. */
   Made stored(byte what, int level, int x, int z) {
      switch (what) {
         case Link.ROUGH -> {
            SurfaceTile tile = this.far == null ? null : this.far.read(level, x, z);
            return tile == null || tile.outdated ? null : this.made(tile, null);
         }
         case Link.EXACT -> {
            SurfaceTile tile = this.fine == null ? null : this.fine.read(x, z);
            return tile == null ? null : this.made(tile, null);
         }
         case Link.EXACT_BLOCKS -> {
            byte[] blocks = this.squares == null ? null : this.squares.read(what, x, z);
            SurfaceTile tile = blocks == null ? null : this.fine.read(x, z);
            return tile == null ? null : this.made(tile, blocks);
         }
         case Link.BLOCKS -> {
            byte[] blocks = this.squares == null ? null : this.squares.read(what, x, z);
            return blocks == null ? null : new Made(blocks, List.of(), 0);
         }
         default -> {
            return null;
         }
      }
   }

   /** The answer to an ask that is not {@link #stored}; no bytes: there is nothing better. Several threads at once. */
   Made make(byte what, int level, int x, int z, long wanted) {
      int size = Levels.size(level);
      switch (what) {
         case Link.ROUGH -> {
            SurfaceTile tile = new SurfaceTile(Levels.spacing(level), x * size, z * size);
            this.land.make(tile);
            if (this.far != null) {
               this.far.write(level, x, z, tile);
            }

            return this.made(tile, null);
         }
         case Link.EXACT -> {
            SurfaceTile tile = new SurfaceTile(Levels.spacing(0), x * size, z * size);
            if (!this.land.exact(tile)) {
               return new Made(new byte[0], List.of(), 0);
            }

            this.keep(tile, x, z);
            return this.made(tile, null);
         }
         case Link.AHEAD -> {
            this.land.ahead(x, z);
            return null;
         }
         default -> {
            Key key = new Key(what, x, z, wanted);
            Made made = this.kept(key);
            if (made != null) {
               return made;
            }

            // (Whole squares only: who asks for a part has the rest from the game.)
            boolean keep = this.squares != null && wanted == -1L;
            int stamp = keep ? this.squares.stamp(x, z) : 0;
            byte[] bytes;
            SentBlocks blocks = new SentBlocks(x, z, wanted, this::number);
            if (what == Link.BLOCKS) {
               this.blocks.make(blocks);
               bytes = blocks.bytes();
               made = new Made(bytes, List.of(), System.nanoTime());
            } else {
               SurfaceTile tile = new SurfaceTile(Levels.spacing(0), x * size, z * size);
               if (!this.land.exact(tile, blocks)) {
                  return new Made(new byte[0], List.of(), 0);
               }

               this.keep(tile, x, z);
               bytes = blocks.bytes();
               made = this.made(tile, bytes);
            }

            if (keep && blocks.whole()) {
               this.squares.write(what, x, z, stamp, bytes);
               return made;
            }

            this.keep(key, made);
            return made;
         }
      }
   }

   private void keep(SurfaceTile tile, int x, int z) {
      tile.exact = true;
      if (this.fine != null) {
         this.fine.write(x, z, tile);
      }
   }

   private Made kept(Key key) {
      synchronized (this.kept) {
         Made made = this.kept.get(key);
         return made == null || System.nanoTime() - made.at > KEPT_NANOS ? null : made;
      }
   }

   private void keep(Key key, Made made) {
      synchronized (this.kept) {
         Made old = this.kept.put(key, made);
         this.keptBytes += made.bytes.length - (old == null ? 0 : old.bytes.length);
         var all = this.kept.values().iterator();
         while (this.keptBytes > KEPT_BYTES && all.hasNext()) {
            this.keptBytes -= all.next().bytes.length;
            all.remove();
         }
      }
   }

   boolean can(byte what) {
      return what == Link.BLOCKS ? this.blocks != null : this.land != null;
   }

   /** What is being made is given up as soon as may be; the server's own thread. (No lock held: those who make need it.) */
   void stop() {
      if (this.land != null && !this.stopped) {
         this.stopped = true;
         this.land.close();
      }
   }

   /** Its threads have stopped. */
   void close() {
      this.stop();

      if (this.fine != null) {
         this.fine.close();
      }

      if (this.far != null) {
         this.far.close();
      }

      if (this.squares != null) {
         this.squares.close();
      }
   }
}
