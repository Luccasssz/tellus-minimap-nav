package com.yucareux.tellusminimap.client.map;

import com.yucareux.tellusminimap.world.data.source.Gcj02ServiceRegion;
import com.yucareux.tellusminimap.client.widget.map.SlippyMapPoint;
import java.util.Objects;

public final class CoordinateAdapters {
   private static final double PI = Math.PI;
   private static final double X_PI = Math.PI * 3000.0 / 180.0;
   private static final double A = 6378245.0;
   private static final double EE = 0.006693421622965943;

   private CoordinateAdapters() {
   }

   public static SlippyMapPoint toProviderPoint(double wgs84Latitude, double wgs84Longitude, MapTileProvider provider) {
      Objects.requireNonNull(provider, "provider");
      double latitude = wgs84Latitude;
      double longitude = wgs84Longitude;

      switch (provider.coordinateSystem()) {
         case GCJ02_WEB_MERCATOR -> {
            double[] gcj = wgs84ToGcj02(latitude, longitude);
            latitude = gcj[0];
            longitude = gcj[1];
         }
         case BD09_WEB_MERCATOR -> {
            double[] gcj = wgs84ToGcj02(latitude, longitude);
            double[] bd = gcj02ToBd09(gcj[0], gcj[1]);
            latitude = bd[0];
            longitude = bd[1];
         }
         case WGS84_WEB_MERCATOR -> {
         }
      }

      return new SlippyMapPoint(latitude, longitude);
   }

   public static SlippyMapPoint toProviderPoint(SlippyMapPoint wgs84Point, MapTileProvider provider) {
      Objects.requireNonNull(wgs84Point, "wgs84Point");
      return toProviderPoint(wgs84Point.getLatitude(), wgs84Point.getLongitude(), provider);
   }

   public static SlippyMapPoint fromProviderPoint(SlippyMapPoint providerPoint, MapTileProvider provider) {
      Objects.requireNonNull(providerPoint, "providerPoint");
      Objects.requireNonNull(provider, "provider");
      double latitude = providerPoint.getLatitude();
      double longitude = providerPoint.getLongitude();

      switch (provider.coordinateSystem()) {
         case GCJ02_WEB_MERCATOR -> {
            double[] wgs = gcj02ToWgs84(latitude, longitude);
            latitude = wgs[0];
            longitude = wgs[1];
         }
         case BD09_WEB_MERCATOR -> {
            double[] gcj = bd09ToGcj02(latitude, longitude);
            double[] wgs = gcj02ToWgs84(gcj[0], gcj[1]);
            latitude = wgs[0];
            longitude = wgs[1];
         }
         case WGS84_WEB_MERCATOR -> {
         }
      }

      return new SlippyMapPoint(latitude, longitude);
   }

   public static boolean isInsideChina(double latitude, double longitude) {
      return !outsideChina(latitude, longitude);
   }

   /** Convert WGS84 coordinates to GCJ-02 for mainland-China Web Service APIs such as AMap. */
   public static SlippyMapPoint toGcj02(double wgs84Latitude, double wgs84Longitude) {
      double[] gcj = wgs84ToGcj02(wgs84Latitude, wgs84Longitude);
      return new SlippyMapPoint(gcj[0], gcj[1]);
   }

   /** Convert GCJ-02 coordinates returned by mainland-China Web Service APIs back to WGS84. */
   public static SlippyMapPoint fromGcj02(double gcjLatitude, double gcjLongitude) {
      double[] wgs = gcj02ToWgs84(gcjLatitude, gcjLongitude);
      return new SlippyMapPoint(wgs[0], wgs[1]);
   }


   /** Convert WGS84 coordinates to BD-09, used by optional Baidu Maps Web Service providers. */
   public static SlippyMapPoint toBd09(double wgs84Latitude, double wgs84Longitude) {
      double[] gcj = wgs84ToGcj02(wgs84Latitude, wgs84Longitude);
      double[] bd = gcj02ToBd09(gcj[0], gcj[1]);
      return new SlippyMapPoint(bd[0], bd[1]);
   }

   /** Convert BD-09 coordinates returned by Baidu Maps Web Service APIs back to WGS84. */
   public static SlippyMapPoint fromBd09(double bd09Latitude, double bd09Longitude) {
      double[] gcj = bd09ToGcj02(bd09Latitude, bd09Longitude);
      double[] wgs = gcj02ToWgs84(gcj[0], gcj[1]);
      return new SlippyMapPoint(wgs[0], wgs[1]);
   }

   private static double[] wgs84ToGcj02(double latitude, double longitude) {
      if (outsideChina(latitude, longitude)) {
         return new double[]{latitude, longitude};
      }

      double dLat = transformLatitude(longitude - 105.0, latitude - 35.0);
      double dLon = transformLongitude(longitude - 105.0, latitude - 35.0);
      double radLat = latitude / 180.0 * PI;
      double magic = Math.sin(radLat);
      magic = 1.0 - EE * magic * magic;
      double sqrtMagic = Math.sqrt(magic);
      dLat = dLat * 180.0 / (A * (1.0 - EE) / (magic * sqrtMagic) * PI);
      dLon = dLon * 180.0 / (A / sqrtMagic * Math.cos(radLat) * PI);
      return new double[]{latitude + dLat, longitude + dLon};
   }

   private static double[] gcj02ToWgs84(double latitude, double longitude) {
      if (outsideChina(latitude, longitude)) {
         return new double[]{latitude, longitude};
      }

      // Fixed-point inverse. The common one-step approximation can leave metre-level error in
      // some regions; iterating the forward transform converges rapidly to sub-centimetre error.
      double wgsLat = latitude;
      double wgsLon = longitude;
      for (int i = 0; i < 10; i++) {
         double[] projected = wgs84ToGcj02(wgsLat, wgsLon);
         double latError = projected[0] - latitude;
         double lonError = projected[1] - longitude;
         wgsLat -= latError;
         wgsLon -= lonError;
         if (Math.abs(latError) <= 1.0E-8 && Math.abs(lonError) <= 1.0E-8) break;
      }
      return new double[]{wgsLat, wgsLon};
   }

   private static double[] gcj02ToBd09(double latitude, double longitude) {
      double z = Math.sqrt(longitude * longitude + latitude * latitude) + 0.00002 * Math.sin(latitude * X_PI);
      double theta = Math.atan2(latitude, longitude) + 0.000003 * Math.cos(longitude * X_PI);
      double bdLon = z * Math.cos(theta) + 0.0065;
      double bdLat = z * Math.sin(theta) + 0.006;
      return new double[]{bdLat, bdLon};
   }

   private static double[] bd09ToGcj02(double latitude, double longitude) {
      double x = longitude - 0.0065;
      double y = latitude - 0.006;
      double z = Math.sqrt(x * x + y * y) - 0.00002 * Math.sin(y * X_PI);
      double theta = Math.atan2(y, x) - 0.000003 * Math.cos(x * X_PI);
      double ggLon = z * Math.cos(theta);
      double ggLat = z * Math.sin(theta);
      return new double[]{ggLat, ggLon};
   }

   private static boolean outsideChina(double latitude, double longitude) {
      return !Gcj02ServiceRegion.contains(latitude, longitude);
   }

   private static double transformLatitude(double x, double y) {
      double result = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x));
      result += (20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0 / 3.0;
      result += (20.0 * Math.sin(y * PI) + 40.0 * Math.sin(y / 3.0 * PI)) * 2.0 / 3.0;
      result += (160.0 * Math.sin(y / 12.0 * PI) + 320.0 * Math.sin(y * PI / 30.0)) * 2.0 / 3.0;
      return result;
   }

   private static double transformLongitude(double x, double y) {
      double result = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x));
      result += (20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0 / 3.0;
      result += (20.0 * Math.sin(x * PI) + 40.0 * Math.sin(x / 3.0 * PI)) * 2.0 / 3.0;
      result += (150.0 * Math.sin(x / 12.0 * PI) + 300.0 * Math.sin(x / 30.0 * PI)) * 2.0 / 3.0;
      return result;
   }
}
