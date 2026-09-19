package com.yucareux.tellusminimap.compat;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.LevelHeightAccessor;

public final class ServerMinecraftCompat {
    private ServerMinecraftCompat() {}

    public static ServerLevel level(ServerPlayer player) { return player.level(); }
    public static String playerName(ServerPlayer player) { return player.getGameProfile().name(); }
    public static boolean canTeleport(ServerPlayer player) {
        return player.createCommandSourceStack().permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }
    public static int minY(LevelHeightAccessor level) { return level.getMinY(); }
    public static int maxYInclusive(LevelHeightAccessor level) { return level.getMaxY(); }
}
