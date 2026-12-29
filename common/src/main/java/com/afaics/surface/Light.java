package com.afaics.surface;

/** Colours as light, which can be averaged, and as the numbers they are stored as (sRGB). */
public final class Light {
   private static final float[] OF = new float[256];

   static {
      for (int i = 0; i < 256; i++) {
         float c = i / 255.0F;
         OF[i] = c <= 0.04045F ? c / 12.92F : (float)Math.pow((c + 0.055F) / 1.055F, 2.4);
      }
   }

   private Light() {
   }

   public static float of(int stored) {
      return OF[stored & 255];
   }

   public static int stored(float light) {
      float c = light <= 0.0031308F ? light * 12.92F : 1.055F * (float)Math.pow(light, 1 / 2.4) - 0.055F;
      return Math.clamp(Math.round(c * 255), 0, 255);
   }

   /** 0x00BBGGRR. */
   public static int stored(float r, float g, float b) {
      return stored(b) << 16 | stored(g) << 8 | stored(r);
   }

   /** Adds a stored colour's (0x..BBGGRR) light, this much of it, to sum[at] and the two after. */
   public static void add(float[] sum, int at, int bgr, float weight) {
      sum[at] += OF[bgr & 255] * weight;
      sum[at + 1] += OF[bgr >> 8 & 255] * weight;
      sum[at + 2] += OF[bgr >> 16 & 255] * weight;
   }
}
