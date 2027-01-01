package com.afaics.render;

import com.afaics.Quality;
import com.afaics.Settings;

/** The quality and the three settings it stands for, as a page shows them: places among the choices. */
record Shape(int quality, int near, int large, int surface) {
   /** What a page has to show after this was changed from before: a preset brings its values, other values make it another or Custom. */
   Shape after(Shape before) {
      if (this.quality != before.quality) {
         return this.quality == Quality.CUSTOM ? this : of(this.quality, Quality.preset(this.quality));
      }

      return this.equals(before) ? this : new Shape(new Quality(512 << this.surface, SettingsPage.chosen(Quality.NEARS, this.near, Settings.near),
         SettingsPage.chosen(Quality.LARGES, this.large, Settings.large)).which(), this.near, this.large, this.surface);
   }

   private static Shape of(int which, Quality preset) {
      return new Shape(which, Settings.nearest(Quality.NEARS, preset.near()), Settings.nearest(Quality.LARGES, preset.large()),
         Integer.numberOfTrailingZeros(preset.points()) - 9);
   }
}
