package com.afaics.platform;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;

/** Like {@link Mc}, without anything a server does not have. */
public final class Keys {
   private Keys() {
   }

   public static ResourceKey<Biome> biome(String name) {
      return ResourceKey.create(Registries.BIOME, ResourceLocation.parse(name));
   }

   /** Empty: it is no text. */
   public static String text(net.minecraft.nbt.Tag tag) {
      return tag instanceof net.minecraft.nbt.StringTag ? tag.getAsString() : "";
   }

   /** 0: it is no number. */
   public static int number(net.minecraft.nbt.Tag tag) {
      return tag instanceof net.minecraft.nbt.NumericTag number ? number.getAsInt() : 0;
   }

   /** "minecraft:plains". */
   public static String name(ResourceKey<?> key) {
      return key.location().toString();
   }
}
