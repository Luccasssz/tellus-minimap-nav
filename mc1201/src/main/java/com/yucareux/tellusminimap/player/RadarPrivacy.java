package com.yucareux.tellusminimap.player;

import net.minecraft.server.level.ServerPlayer;

/** Persistent, server-authoritative per-player radar opt-out backed by a scoreboard tag. */
public final class RadarPrivacy {
   public static final String HIDDEN_TAG = "tellus_minimap.hidden";
   private RadarPrivacy() {}

   public static boolean isHidden(ServerPlayer player) {
      return player != null && player.getTags().contains(HIDDEN_TAG);
   }

   public static void setHidden(ServerPlayer player, boolean hidden) {
      if (player == null) return;
      if (hidden) player.addTag(HIDDEN_TAG); else player.removeTag(HIDDEN_TAG);
   }
}
