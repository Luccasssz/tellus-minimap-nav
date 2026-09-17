package com.yucareux.tellusminimap.client.ui;

import com.yucareux.tellusminimap.client.config.ClientConfig;
import com.yucareux.tellusminimap.client.config.DistanceUnit;
import java.util.Locale;
import net.minecraft.client.Minecraft;

/** Locale-aware display formatter. All callers keep metres internally. */
public final class DistanceFormatter {
   private static final double METERS_PER_MILE = 1609.344;
   private static final double METERS_PER_FOOT = 0.3048;
   private DistanceFormatter() {}

   public static String format(double meters) {
      if (!Double.isFinite(meters) || meters < 0.0) return "";
      DistanceUnit unit = effectiveUnit();
      if (unit == DistanceUnit.MILES) {
         double miles = meters / METERS_PER_MILE;
         if (miles < 0.10) return String.format(Locale.ROOT, "%.0f ft", meters / METERS_PER_FOOT);
         if (miles < 100.0) return String.format(Locale.ROOT, "%.1f mi", miles);
         return String.format(Locale.ROOT, "%.0f mi", miles);
      }
      if (meters < 1000.0) return String.format(Locale.ROOT, "%.0f m", meters);
      double km = meters / 1000.0;
      if (km < 100.0) return String.format(Locale.ROOT, "%.1f km", km);
      return String.format(Locale.ROOT, "%.0f km", km);
   }

   /** More compact scale-bar label; physical scale remains unchanged. */
   public static String formatScale(double meters) {
      if (!Double.isFinite(meters) || meters <= 0.0) return "";
      DistanceUnit unit = effectiveUnit();
      if (unit == DistanceUnit.MILES) {
         double miles = meters / METERS_PER_MILE;
         if (miles < 0.10) return String.format(Locale.ROOT, "%.0f ft", meters / METERS_PER_FOOT);
         return miles >= 10.0 ? String.format(Locale.ROOT, "%.0f mi", miles) : String.format(Locale.ROOT, "%.1f mi", miles);
      }
      if (meters >= 1000.0) {
         double km = meters / 1000.0;
         return km >= 10.0 || Math.abs(km - Math.rint(km)) < 0.001
            ? String.format(Locale.ROOT, "%.0f km", km) : String.format(Locale.ROOT, "%.1f km", km);
      }
      if (meters >= 1.0) return String.format(Locale.ROOT, "%.0f m", meters);
      return String.format(Locale.ROOT, "%.0f cm", meters * 100.0);
   }

   public static DistanceUnit effectiveUnit() {
      DistanceUnit configured = ClientConfig.configuredDistanceUnit();
      if (configured != DistanceUnit.AUTO) return configured;
      String language = "";
      try { language = Minecraft.getInstance().getLanguageManager().getSelected(); }
      catch (RuntimeException ignored) {}
      String normalized = language == null ? "" : language.toLowerCase(Locale.ROOT).replace('-', '_');
      String region = normalized.contains("_") ? normalized.substring(normalized.lastIndexOf('_') + 1) : "";
      return region.equals("us") || region.equals("lr") || region.equals("mm") ? DistanceUnit.MILES : DistanceUnit.KILOMETERS;
   }
}
