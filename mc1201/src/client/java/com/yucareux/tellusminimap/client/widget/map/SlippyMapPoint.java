package com.yucareux.tellusminimap.client.widget.map;

import net.minecraft.util.Mth;

public class SlippyMapPoint {
   public static final double MAX_MERCATOR_LATITUDE = 85.05112878;
   private final double latitude;
   private final double longitude;

   public SlippyMapPoint(double latitude, double longitude) {
      this.latitude = clampLatitude(latitude);
      this.longitude = normalizeLongitude(longitude);
   }

   public SlippyMapPoint(int x, int y, int zoom) {
      double maximumX = 256 * (1 << zoom);
      this.longitude = normalizeLongitude(x / maximumX * 360.0 - 180.0);
      double maximumY = 256 * (1 << zoom);
      this.latitude = clampLatitude(Math.toDegrees(Math.atan(Math.sinh(Math.PI - (Math.PI * 2) * y / maximumY))));
   }

   public double getLatitude() {
      return this.latitude;
   }

   public double getLongitude() {
      return this.longitude;
   }

   public int getX(int zoom) {
      double maximumX = 256 * (1 << zoom);
      return Mth.floor((this.longitude + 180.0) / 360.0 * maximumX);
   }

   public int getY(int zoom) {
      double maximumY = 256 * (1 << zoom);
      double angle = Math.toRadians(this.latitude);
      return Mth.floor((1.0 - Math.log(Math.tan(angle) + 1.0 / Math.cos(angle)) / Math.PI) / 2.0 * maximumY);
   }

   public SlippyMapPoint translate(int x, int y, int zoom) {
      int currentX = this.getX(zoom);
      int currentY = this.getY(zoom);
      return new SlippyMapPoint(currentX + x, currentY + y, zoom);
   }

   private static double clampLatitude(double latitude) {
      if (!Double.isFinite(latitude)) return 0.0;
      return Math.max(-MAX_MERCATOR_LATITUDE, Math.min(MAX_MERCATOR_LATITUDE, latitude));
   }

   private static double normalizeLongitude(double longitude) {
      if (!Double.isFinite(longitude)) return 0.0;
      double normalized = longitude % 360.0;
      if (normalized < -180.0) normalized += 360.0;
      if (normalized >= 180.0) normalized -= 360.0;
      return normalized;
   }
}
