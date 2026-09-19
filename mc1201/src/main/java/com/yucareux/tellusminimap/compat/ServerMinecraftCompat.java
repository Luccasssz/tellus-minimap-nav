package com.yucareux.tellusminimap.compat;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.LevelHeightAccessor;

public final class ServerMinecraftCompat {
    private ServerMinecraftCompat() {}

    public static ServerLevel level(ServerPlayer player) { return player.serverLevel(); }
    public static String playerName(ServerPlayer player) { return player.getGameProfile().getName(); }
    public static boolean canTeleport(ServerPlayer player) { return player.createCommandSourceStack().hasPermission(2); }
    public static int minY(LevelHeightAccessor level) { return level.getMinBuildHeight(); }
    public static int maxYInclusive(LevelHeightAccessor level) { return level.getMaxBuildHeight() - 1; }
}
