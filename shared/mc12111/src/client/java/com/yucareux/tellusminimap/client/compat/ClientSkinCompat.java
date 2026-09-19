package com.yucareux.tellusminimap.client.compat;

import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.resources.Identifier;

/** Typed access keeps skin lookup valid after production remapping. */
public final class ClientSkinCompat {
   private static final Identifier LAST_RESORT = Identifier.tryParse("minecraft:textures/entity/player/wide/steve.png");

   private ClientSkinCompat() {}

   public static Identifier forPlayer(Object player, UUID uuid) {
      return player instanceof AbstractClientPlayer clientPlayer
         ? clientPlayer.getSkin().body().texturePath() : forUuid(uuid, "");
   }

   public static Identifier forUuid(UUID uuid) { return forUuid(uuid, ""); }

   public static Identifier forUuid(UUID uuid, String name) {
      Minecraft minecraft = Minecraft.getInstance();
      var connection = minecraft.getConnection();
      if (connection != null) {
         PlayerInfo info = uuid == null ? null : connection.getPlayerInfo(uuid);
         if (info == null && name != null && !name.isBlank()) {
            info = connection.getPlayerInfo(name);
         }
         if (info != null) return info.getSkin().body().texturePath();
      }
      return uuid == null ? LAST_RESORT : DefaultPlayerSkin.get(uuid).body().texturePath();
   }

}
