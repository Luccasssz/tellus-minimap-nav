package com.yucareux.tellusminimap.client.compat;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;

/** Reflection boundary for player-skin APIs that differ between 1.20.1 and 1.21.1. */
public final class ClientSkinCompat {
   private static final ResourceLocation LAST_RESORT = ResourceLocation.tryParse("minecraft:textures/entity/player/wide/steve.png");

   private ClientSkinCompat() {}

   public static ResourceLocation forPlayer(Object player, UUID uuid) {
      ResourceLocation direct = extractTexture(player);
      return direct != null ? direct : forUuid(uuid, "");
   }

   public static ResourceLocation forUuid(UUID uuid) { return forUuid(uuid, ""); }

   public static ResourceLocation forUuid(UUID uuid, String name) {
      Minecraft minecraft = Minecraft.getInstance();
      Object connection = minecraft.getConnection();
      if (connection != null) {
         Object info = uuid == null ? null : invokeOneArg(connection, "getPlayerInfo", UUID.class, uuid);
         if (info == null && name != null && !name.isBlank()) {
            info = invokeOneArg(connection, "getPlayerInfo", String.class, name);
         }
         ResourceLocation texture = extractTexture(info);
         if (texture != null) return texture;
      }
      ResourceLocation vanillaDefault = defaultSkin(uuid);
      return vanillaDefault != null ? vanillaDefault : LAST_RESORT;
   }

   private static ResourceLocation defaultSkin(UUID uuid) {
      if (uuid == null) return LAST_RESORT;
      try {
         Class<?> type = Class.forName("net.minecraft.client.resources.DefaultPlayerSkin");
         // 1.20.1: DefaultPlayerSkin.getDefaultSkin(UUID) -> ResourceLocation
         Object legacy = invokeStaticOneArg(type, "getDefaultSkin", UUID.class, uuid);
         if (legacy instanceof ResourceLocation location) return location;
         // 1.21.x: DefaultPlayerSkin.get(UUID) -> PlayerSkin, then texture()
         Object skin = invokeStaticOneArg(type, "get", UUID.class, uuid);
         ResourceLocation texture = extractTexture(skin);
         if (texture != null) return texture;
      } catch (ReflectiveOperationException | RuntimeException ignored) {}
      return LAST_RESORT;
   }

   private static ResourceLocation extractTexture(Object source) {
      if (source == null) return null;
      ResourceLocation legacy = invokeResourceLocation(source, "getSkinTextureLocation");
      if (legacy != null) return legacy;
      legacy = invokeResourceLocation(source, "getSkinLocation");
      if (legacy != null) return legacy;
      legacy = invokeResourceLocation(source, "texture");
      if (legacy != null) return legacy;
      Object skin = invokeNoArg(source, "getSkin");
      if (skin == null) skin = invokeNoArg(source, "skin");
      if (skin != null) {
         ResourceLocation texture = invokeResourceLocation(skin, "texture");
         if (texture != null) return texture;
      }
      return null;
   }

   private static ResourceLocation invokeResourceLocation(Object target, String methodName) {
      Object value = invokeNoArg(target, methodName);
      return value instanceof ResourceLocation location ? location : null;
   }

   private static Object invokeNoArg(Object target, String methodName) {
      try {
         Method method = target.getClass().getMethod(methodName);
         return method.invoke(target);
      } catch (ReflectiveOperationException | RuntimeException ignored) { return null; }
   }

   private static Object invokeOneArg(Object target, String methodName, Class<?> argType, Object value) {
      try {
         Method method = target.getClass().getMethod(methodName, argType);
         return method.invoke(target, value);
      } catch (ReflectiveOperationException | RuntimeException ignored) { return null; }
   }

   private static Object invokeStaticOneArg(Class<?> target, String methodName, Class<?> argType, Object value) {
      try {
         Method method = target.getMethod(methodName, argType);
         if (!Modifier.isStatic(method.getModifiers())) return null;
         return method.invoke(null, value);
      } catch (ReflectiveOperationException | RuntimeException ignored) { return null; }
   }
}
