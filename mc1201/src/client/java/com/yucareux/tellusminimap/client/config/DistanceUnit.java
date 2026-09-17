package com.yucareux.tellusminimap.client.config;

/** Player-facing distance display unit. Internal geographic calculations remain in metres. */
public enum DistanceUnit {
   AUTO,
   KILOMETERS,
   MILES;

   public DistanceUnit next() {
      DistanceUnit[] values = values();
      return values[(this.ordinal() + 1) % values.length];
   }

   public String translationKey() {
      return "gui.tellus_minimap.settings.distance_unit." + this.name().toLowerCase(java.util.Locale.ROOT);
   }
}
