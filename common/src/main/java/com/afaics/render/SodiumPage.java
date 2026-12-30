package com.afaics.render;

import com.afaics.Quality;
import com.afaics.Settings;
import com.afaics.platform.Mc;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import net.caffeinemc.mods.sodium.api.config.ConfigEntryPoint;
import net.caffeinemc.mods.sodium.api.config.ConfigEntryPointForge;
import net.caffeinemc.mods.sodium.api.config.StorageEventHandler;
import net.caffeinemc.mods.sodium.api.config.option.OptionImpact;
import net.caffeinemc.mods.sodium.api.config.structure.BooleanOptionBuilder;
import net.caffeinemc.mods.sodium.api.config.structure.ConfigBuilder;
import net.caffeinemc.mods.sodium.api.config.structure.IntegerOptionBuilder;
import net.minecraft.network.chat.Component;

/**
 * The same settings as {@link SettingsPage}, among Sodium's video settings (0.8 or later, which finds this class by its
 * annotation on NeoForge and by fabric.mod.json on Fabric). Only touched by Sodium.
 */
@ConfigEntryPointForge("afaics")
public final class SodiumPage implements ConfigEntryPoint {
   /** Sodium sets the changed ones one after the other, then says so once. */
   private final StorageEventHandler kept = FarWorld::changed;

   @Override
   public void registerConfigLate(ConfigBuilder builder) {
      builder.registerOwnModOptions().addPage(builder.createOptionPage().setName(Component.translatable("afaics.on"))
         .addOptionGroup(builder.createOptionGroup()
            .addOption(this.yes(builder, "on", true, value -> Settings.on = value, () -> Settings.on).setImpact(OptionImpact.MEDIUM))
            .addOption(this.steps(builder, "distance", Settings.NEAREST, Settings.FURTHEST, Settings.FURTHEST, SettingsPage::distance, value -> Settings.distance = value, () -> Settings.distance).setImpact(OptionImpact.LOW))
            .addOption(this.steps(builder, "grass", 0, 8, 4, SettingsPage::grass, value -> Settings.grass = value * 32, () -> Settings.grass / 32).setImpact(OptionImpact.LOW)))
         .addOptionGroup(builder.createOptionGroup()
            .addOption(this.steps(builder, "quality", 0, Quality.CUSTOM, 2, SettingsPage::quality, value -> Settings.quality = value, () -> Settings.quality).setImpact(OptionImpact.MEDIUM))
            .addOption(this.steps(builder, "near", 0, Quality.NEARS.length - 1, Settings.nearest(Quality.NEARS, Quality.HIGH.near()), SettingsPage::near,
               value -> Settings.near = SettingsPage.chosen(Quality.NEARS, value, Settings.near), () -> Settings.nearest(Quality.NEARS, Settings.near)).setImpact(OptionImpact.MEDIUM))
            .addOption(this.steps(builder, "large", 0, Quality.LARGES.length - 1, Settings.nearest(Quality.LARGES, Quality.HIGH.large()), SettingsPage::large,
               value -> Settings.large = SettingsPage.chosen(Quality.LARGES, value, Settings.large), () -> Settings.nearest(Quality.LARGES, Settings.large)).setImpact(OptionImpact.LOW))
            .addOption(this.steps(builder, "surface", 0, 2, 1, SettingsPage::surface, value -> Settings.surface = value, () -> Settings.surface).setImpact(OptionImpact.MEDIUM)))
         .addOptionGroup(builder.createOptionGroup()
            .addOption(this.steps(builder, "haze", 0, Settings.HAZES.length - 1, Settings.nearest(Settings.HAZES, 80_000), SettingsPage::haze,
               value -> Settings.haze = SettingsPage.chosen(Settings.HAZES, value, Settings.haze), () -> Settings.nearest(Settings.HAZES, Settings.haze)))
            .addOption(this.steps(builder, "curve", 0, Settings.CURVES.length - 1, 0, SettingsPage::curve,
               value -> Settings.curve = SettingsPage.chosen(Settings.CURVES, value, Settings.curve), () -> Settings.nearest(Settings.CURVES, Settings.curve))))
         .addOptionGroup(builder.createOptionGroup()
            .addOption(this.steps(builder, "threads", 0, SettingsPage.mostThreads(), 0, SettingsPage::threads, value -> Settings.threads = value, () -> Math.min(Settings.threads, SettingsPage.mostThreads())))
            .addOption(this.yes(builder, "showProgress", true, value -> Settings.progress = value, () -> Settings.progress))));
   }

   private BooleanOptionBuilder yes(ConfigBuilder builder, String name, boolean usual, Consumer<Boolean> set, Supplier<Boolean> get) {
      return builder.createBooleanOption(Mc.id("afaics", name.toLowerCase(java.util.Locale.ROOT))).setName(Component.translatable("afaics." + name)).setTooltip(Component.translatable("afaics." + name + ".tip"))
         .setDefaultValue(usual).setBinding(set, get).setStorageHandler(this.kept);
   }

   private IntegerOptionBuilder steps(ConfigBuilder builder, String name, int least, int most, int usual, IntFunction<Component> words, Consumer<Integer> set, Supplier<Integer> get) {
      return builder.createIntegerOption(Mc.id("afaics", name)).setName(Component.translatable("afaics." + name)).setTooltip(Component.translatable("afaics." + name + ".tip"))
         .setRange(least, most, 1).setDefaultValue(usual).setValueFormatter(words::apply).setBinding(set, get).setStorageHandler(this.kept);
   }
}
