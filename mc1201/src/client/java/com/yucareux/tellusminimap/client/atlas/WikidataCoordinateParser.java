package com.yucareux.tellusminimap.client.atlas;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Strict parser for Wikidata coordinate-location (P625) entity claims. */
final class WikidataCoordinateParser {
   private WikidataCoordinateParser() {}

   static double[] parse(JsonObject root, String qid) {
      String entityId = qid == null ? "" : qid.trim();
      if (!entityId.matches("Q\\d+")) return null;
      JsonObject entities = object(root, "entities");
      JsonObject entity = object(entities, entityId);
      JsonObject claims = object(entity, "claims");
      JsonArray coordinates = array(claims, "P625");
      if (coordinates == null) return null;

      for (JsonElement claimElement : coordinates) {
         if (claimElement == null || !claimElement.isJsonObject()) continue;
         JsonObject mainsnak = object(claimElement.getAsJsonObject(), "mainsnak");
         JsonObject datavalue = object(mainsnak, "datavalue");
         JsonObject value = object(datavalue, "value");
         if (value == null) continue;
         String globe = string(value, "globe");
         if (!globe.isBlank() && !(globe.endsWith("/Q2") || globe.endsWith(":Q2"))) continue;
         double latitude = number(value, "latitude", Double.NaN);
         double longitude = number(value, "longitude", Double.NaN);
         if (validCoordinate(latitude, longitude)) return new double[]{latitude, longitude};
      }
      return null;
   }

   private static JsonObject object(JsonObject root, String key) {
      try {
         JsonElement value = root == null ? null : root.get(key);
         return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
      } catch (RuntimeException ignored) { return null; }
   }

   private static JsonArray array(JsonObject root, String key) {
      try {
         JsonElement value = root == null ? null : root.get(key);
         return value != null && value.isJsonArray() ? value.getAsJsonArray() : null;
      } catch (RuntimeException ignored) { return null; }
   }

   private static String string(JsonObject root, String key) {
      try {
         JsonElement value = root == null ? null : root.get(key);
         return value != null && value.isJsonPrimitive() ? value.getAsString().trim() : "";
      } catch (RuntimeException ignored) { return ""; }
   }

   private static double number(JsonObject root, String key, double fallback) {
      try {
         JsonElement value = root == null ? null : root.get(key);
         return value != null && value.isJsonPrimitive() ? value.getAsDouble() : fallback;
      } catch (RuntimeException ignored) { return fallback; }
   }

   private static boolean validCoordinate(double latitude, double longitude) {
      return Double.isFinite(latitude) && Double.isFinite(longitude)
         && latitude >= -85.05112878 && latitude <= 85.05112878
         && longitude >= -180.0 && longitude <= 180.0;
   }
}
