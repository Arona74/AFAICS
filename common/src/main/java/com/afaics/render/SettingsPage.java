package com.afaics.render;

import com.afaics.Quality;
import com.afaics.Settings;
import java.util.List;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.network.chat.Component;

/** The player's settings. What was changed counts once the page is closed. */
public final class SettingsPage extends OptionsSubScreen {
   private static final int WIDTH = 310;
   private final OptionInstance<Boolean> on = yes("afaics.on", Settings.on);
   private final OptionInstance<Integer> distance = new OptionInstance<>("afaics.distance", tip("afaics.distance"),
      (name, far) -> Options.genericValueLabel(name, distance(far)),
      new OptionInstance.IntRange(Settings.NEAREST, Settings.FURTHEST), Settings.distance, value -> { });
   private final OptionInstance<Integer> quality = steps("afaics.quality", 0, Quality.CUSTOM, Settings.quality, SettingsPage::quality);
   private final OptionInstance<Integer> near = steps("afaics.near", 0, Quality.NEARS.length - 1, Settings.nearest(Quality.NEARS, Settings.near), SettingsPage::near);
   private final OptionInstance<Integer> large = steps("afaics.large", 0, Quality.LARGES.length - 1, Settings.nearest(Quality.LARGES, Settings.large), SettingsPage::large);
   private final OptionInstance<Integer> surface = steps("afaics.surface", 0, 2, Settings.surface, SettingsPage::surface);
   private final OptionInstance<Integer> grass = steps("afaics.grass", 0, 8, Settings.grass / 32, SettingsPage::grass);
   private final OptionInstance<Integer> threads = steps("afaics.threads", 0, mostThreads(), Settings.threads, SettingsPage::threads);
   private final OptionInstance<Boolean> progress = yes("afaics.showProgress", Settings.progress);
   private final OptionInstance<Integer> haze = steps("afaics.haze", 0, Settings.HAZES.length - 1, Settings.nearest(Settings.HAZES, Settings.haze), SettingsPage::haze);
   private final OptionInstance<Integer> curve = steps("afaics.curve", 0, Settings.CURVES.length - 1, Settings.nearest(Settings.CURVES, Settings.curve), SettingsPage::curve);
   private StringWidget state;

   public SettingsPage(Screen before) {
      super(before, Minecraft.getInstance().options, Component.translatable("afaics.settings"));
   }

   // ---- how the values are said, here and on Sodium's page ----

   static Component distance(int far) {
      return Component.translatable("afaics.blocks", String.format("%,d", Quality.HIGH.blocks(far) / 1000 * 1000));
   }

   static Component quality(int which) {
      return Component.translatable("afaics.quality." + Quality.name(which));
   }

   static Component near(int choice) {
      return Component.translatable("afaics.blocks", String.format("%,d", Quality.NEARS[choice]));
   }

   static Component large(int choice) {
      return choice == 0 ? Component.translatable("options.off") : Component.translatable("afaics.blocks", String.format("%,d", Quality.LARGES[choice]));
   }

   static Component surface(int choice) {
      return Component.translatable("afaics.surface." + choice);
   }

   static Component grass(int step) {
      return step == 0 ? Component.translatable("options.off") : Component.translatable("afaics.blocks", step * 32);
   }

   static Component threads(int count) {
      return count == 0 ? Component.translatable("afaics.auto") : Component.literal(String.valueOf(count));
   }

   static Component haze(int choice) {
      return choice == 0 ? Component.translatable("options.off") : Component.translatable("afaics.blocks", String.format("%,d", Settings.HAZES[choice]));
   }

   static Component curve(int choice) {
      return choice == 0 ? Component.translatable("options.off") : Component.literal(String.format("%,d%%", Settings.CURVES[choice]));
   }

   static int mostThreads() {
      return Math.clamp(Runtime.getRuntime().availableProcessors(), 1, 32);
   }

   private static <T> OptionInstance.TooltipSupplier<T> tip(String key) {
      return OptionInstance.cachedConstantTooltip(Component.translatable(key + ".tip"));
   }

   private static OptionInstance<Boolean> yes(String key, boolean now) {
      return OptionInstance.createBoolean(key, tip(key), now);
   }

   private static OptionInstance<Integer> steps(String key, int least, int most, int now, Function<Integer, Component> words) {
      return new OptionInstance<>(key, tip(key), (name, value) -> Options.genericValueLabel(name, words.apply(value)), new OptionInstance.IntRange(least, most), Math.clamp(now, least, most), value -> { });
   }

   @Override
   protected void addOptions() {
      this.state = new StringWidget(WIDTH, 20, Progress.state(), this.font);
      this.list.addSmall(List.of(this.state));
      this.list.addSmall(this.on, this.quality, this.distance, this.near, this.large, this.surface, this.grass, this.haze, this.curve, this.threads, this.progress);
   }

   @Override
   public void tick() {
      super.tick();
      if (this.state != null) {
         this.state.setMessage(Progress.state());
      }
   }

   @Override
   public void removed() {
      super.removed();
      Settings.on = this.on.get();
      Settings.distance = this.distance.get();
      Settings.quality = this.quality.get();
      Settings.near = chosen(Quality.NEARS, this.near.get(), Settings.near);
      Settings.large = chosen(Quality.LARGES, this.large.get(), Settings.large);
      Settings.surface = this.surface.get();
      Settings.threads = this.threads.get();
      Settings.grass = this.grass.get() * 32;
      Settings.progress = this.progress.get();
      // (A value of the file that is none of the choices stays until another is chosen.)
      Settings.haze = chosen(Settings.HAZES, this.haze.get(), Settings.haze);
      Settings.curve = chosen(Settings.CURVES, this.curve.get(), Settings.curve);
      FarWorld.changed();
   }

   static int chosen(int[] choices, int choice, int now) {
      return Settings.nearest(choices, now) == choice ? now : choices[choice];
   }
}
