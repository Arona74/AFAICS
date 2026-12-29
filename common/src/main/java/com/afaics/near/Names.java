package com.afaics.near;

import com.afaics.Afaics;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Numbers for blocks and biomes that stay the same as long as the world does, whatever mods come and go: a list on disk,
 * only ever added to. Any thread.
 */
public final class Names {
   public static final int AIR = 0;
   /** Solid and never seen: what it is made of is not kept. */
   public static final int BURIED = 1;
   private final Path file;
   private final Map<BlockState, Integer> numbers = new ConcurrentHashMap<>();
   private final Map<Holder<Biome>, Integer> biomeNumbers = new ConcurrentHashMap<>();
   private final Map<String, Integer> biomeNames = new HashMap<>();
   private volatile BlockState[] states = new BlockState[256];
   private volatile List<Holder<Biome>> biomes = List.of();
   private int count = 2;
   private final List<String> unsaved = new ArrayList<>();

   /** file: null, nothing is kept. */
   public Names(Path file, HolderLookup.Provider registries) throws IOException {
      this.file = file;
      this.states[AIR] = Blocks.AIR.defaultBlockState();
      this.states[BURIED] = Blocks.STONE.defaultBlockState();
      if (file == null || !Files.exists(file)) {
         return;
      }

      var blocks = registries.lookupOrThrow(Registries.BLOCK);
      var known = registries.lookupOrThrow(Registries.BIOME);
      List<Holder<Biome>> biomes = new ArrayList<>();
      int lost = 0;
      for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
         String name = line.substring(2);
         if (line.startsWith("s ")) {
            BlockState state;
            try {
               state = BlockStateParser.parseForBlock(blocks, name, false).blockState();
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException gone) {
               // Its mod was removed.
               state = Blocks.STONE.defaultBlockState();
               lost++;
            }

            this.room();
            this.states[this.count] = state;
            this.numbers.putIfAbsent(state, this.count++);
         } else {
            Holder<Biome> biome = known.get(ResourceKey.create(Registries.BIOME, ResourceLocation.parse(name))).<Holder<Biome>>map(b -> b).orElse(null);
            lost += biome == null ? 1 : 0;
            this.biomeNames.put(name, biomes.size());
            biomes.add(biome != null ? biome : known.listElements().findFirst().orElseThrow());
         }
      }

      this.biomes = List.copyOf(biomes);
      if (lost > 0) {
         Afaics.LOG.info("{} blocks and biomes in this world's far land no longer exist", lost);
      }
   }

   private void room() {
      if (this.count == this.states.length) {
         this.states = Arrays.copyOf(this.states, this.count * 2);
      }
   }

   public int of(BlockState state) {
      if (state.isAir()) {
         return AIR;
      }

      Integer known = this.numbers.get(state);
      if (known != null) {
         return known;
      }

      synchronized (this) {
         return this.numbers.computeIfAbsent(state, key -> {
            this.room();
            this.states[this.count] = state;
            this.unsaved.add("s " + BlockStateParser.serialize(state));
            return this.count++;
         });
      }
   }

   /** The world's server and the player's game have different objects for the same biome: they get the same number. */
   public int of(Holder<Biome> biome) {
      Integer known = this.biomeNumbers.get(biome);
      if (known != null) {
         return known;
      }

      synchronized (this) {
         String name = biome.unwrapKey().map(key -> key.location().toString()).orElse("minecraft:plains");
         int number = this.biomeNames.computeIfAbsent(name, key -> {
            List<Holder<Biome>> more = new ArrayList<>(this.biomes);
            more.add(biome);
            this.biomes = List.copyOf(more);
            this.unsaved.add("b " + name);
            return more.size() - 1;
         });
         this.biomeNumbers.put(biome, number);
         return number;
      }
   }

   public BlockState state(int number) {
      return this.states[number];
   }

   public Holder<Biome> biome(int number) {
      return this.biomes.get(number);
   }

   /** Before anything that uses new numbers is written. */
   synchronized void save() throws IOException {
      if (this.file != null && !this.unsaved.isEmpty()) {
         Files.write(this.file, this.unsaved, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
         this.unsaved.clear();
      }
   }
}
