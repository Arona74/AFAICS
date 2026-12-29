package com.afaics.render;

import com.afaics.Settings;
import com.afaics.surface.Levels;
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
      (name, levels) -> Options.genericValueLabel(name, Component.translatable("afaics.blocks", String.format("%,d", Levels.reach(levels) / 1000 * 1000))),
      new OptionInstance.IntRange(3, Levels.MOST), Settings.levels, value -> { });
   private final OptionInstance<Boolean> large = yes("afaics.large", Settings.large);
   private final OptionInstance<Integer> grass = steps("afaics.grass", 0, 8, Settings.grass / 32, step -> step == 0 ? Component.translatable("options.off") : Component.translatable("afaics.blocks", step * 32));
   private final OptionInstance<Integer> threads = steps("afaics.threads", 0, Math.clamp(Runtime.getRuntime().availableProcessors(), 1, 32), Settings.threads,
      count -> count == 0 ? Component.translatable("afaics.auto") : Component.literal(String.valueOf(count)));
   private final OptionInstance<Boolean> progress = yes("afaics.showProgress", Settings.progress);
   private StringWidget state;

   public SettingsPage(Screen before) {
      super(before, Minecraft.getInstance().options, Component.translatable("afaics.settings"));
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
      this.list.addSmall(this.on, this.distance, this.large, this.grass, this.threads, this.progress);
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
      boolean packs = Settings.on != this.on.get() || Settings.levels != this.distance.get();
      boolean again = packs || Settings.large != this.large.get() || Settings.threads != this.threads.get();
      boolean any = again || Settings.grass != this.grass.get() * 32 || Settings.progress != this.progress.get();
      if (!any) {
         return;
      }

      Settings.on = this.on.get();
      Settings.levels = this.distance.get();
      Settings.large = this.large.get();
      Settings.threads = this.threads.get();
      Settings.grass = this.grass.get() * 32;
      Settings.progress = this.progress.get();
      Settings.save();
      FarWorld.settings(again, packs);
   }
}
