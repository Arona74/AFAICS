package com.afaics.render;

import com.afaics.Settings;
import com.afaics.platform.Mc;
import com.afaics.surface.Levels;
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
            .addOption(this.steps(builder, "distance", 3, Levels.MOST, Levels.MOST, SettingsPage::distance, value -> Settings.levels = value, () -> Settings.levels).setImpact(OptionImpact.LOW))
            .addOption(this.yes(builder, "large", true, value -> Settings.large = value, () -> Settings.large).setImpact(OptionImpact.LOW))
            .addOption(this.steps(builder, "grass", 0, 8, 4, SettingsPage::grass, value -> Settings.grass = value * 32, () -> Settings.grass / 32).setImpact(OptionImpact.LOW)))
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
