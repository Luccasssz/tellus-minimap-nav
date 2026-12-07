package com.yucareux.tellusminimap.client.minimap;

import com.yucareux.tellusminimap.client.geo.ClientGeoState;
import net.minecraft.client.Minecraft;

/** Session-local navigation and death markers shared by the large map and minimap. */
public final class ClientMapNavigationState {
   private static volatile GeoMarker navigationTarget;
   private static volatile GeoMarker deathMarker;
   private static boolean wasDead;

   private ClientMapNavigationState() {
   }

   public static GeoMarker navigationTarget() {
      return navigationTarget;
   }

   public static GeoMarker deathMarker() {
      return deathMarker;
   }

   public static void setNavigationTarget(double latitude, double longitude) {
      setNavigationTarget(latitude, longitude, "");
   }

   public static void setNavigationTarget(double latitude, double longitude, String preferredTitle) {
      if (!Double.isFinite(latitude) || !Double.isFinite(longitude)) return;
      if (navigationTarget == null || navigationTarget.latitude() != latitude || navigationTarget.longitude() != longitude) ClientRoadNavigation.reset();
      navigationTarget = new GeoMarker(latitude, longitude, Kind.TARGET, preferredTitle);
   }

   public static void clearNavigationTarget() {
      ClientRoadNavigation.reset();
      navigationTarget = null;
   }

   public static void onClientTick(Minecraft minecraft) {
      ClientRoadNavigation.tick(minecraft, navigationTarget);
      if (minecraft == null || minecraft.player == null || !ClientGeoState.isTellusWorld()) {
         wasDead = false;
         return;
      }
      boolean dead = minecraft.player.isDeadOrDying() || minecraft.player.getHealth() <= 0.0F;
      if (dead && !wasDead) {
         ClientGeoState.GeoPoint point = ClientGeoState.playerGeoPoint(minecraft.player);
         deathMarker = new GeoMarker(point.latitude(), point.longitude(), Kind.DEATH, "");
      }
      wasDead = dead;
   }

   public static void clearSession() {
      ClientRoadNavigation.reset();
      navigationTarget = null;
      deathMarker = null;
      wasDead = false;
   }

   public enum Kind {
      TARGET,
      DEATH
   }

   public record GeoMarker(double latitude, double longitude, Kind kind, String preferredTitle) {
      public GeoMarker { preferredTitle = preferredTitle == null ? "" : preferredTitle.trim(); }
   }
}
