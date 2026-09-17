package com.yucareux.tellusminimap.client.atlas;

import java.util.Locale;

/** Shared encyclopedia administrative scope, ordered from broadest to most specific. */
public enum GeoAdminLevel {
   COUNTRY,
   ADMIN1,
   ADMIN2,
   ADMIN3,
   TOWN,
   VILLAGE;

   public GeoAdminLevel broader() {
      GeoAdminLevel[] values = values();
      return values[Math.max(0, this.ordinal() - 1)];
   }

   public GeoAdminLevel finer() {
      GeoAdminLevel[] values = values();
      return values[Math.min(values.length - 1, this.ordinal() + 1)];
   }

   public String translationKey() {
      return "gui.tellus_minimap.encyclopedia.admin_level." + this.name().toLowerCase(Locale.ROOT);
   }
}
