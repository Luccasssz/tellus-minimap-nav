package com.yucareux.tellusminimap.common.player;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

/** Loader-neutral server radar settings loaded from config/tellus-minimap-server.properties. */
public record PlayerRadarSettings(
    RadarPolicy policy,
    double localRadiusBlocks,
    boolean includeSpectators,
    boolean hideInvisible,
    int fullSnapshotEveryBroadcasts
) {
    public static final PlayerRadarSettings DEFAULT = new PlayerRadarSettings(RadarPolicy.ALL, 512.0, false, true, 10);

    public PlayerRadarSettings {
        policy = policy == null ? RadarPolicy.ALL : policy;
        if (!(localRadiusBlocks >= 16.0) || !Double.isFinite(localRadiusBlocks)) localRadiusBlocks = 512.0;
        localRadiusBlocks = Math.min(100_000.0, localRadiusBlocks);
        fullSnapshotEveryBroadcasts = Math.max(1, Math.min(600, fullSnapshotEveryBroadcasts));
    }

    public static PlayerRadarSettings load(Path configDir) {
        PlayerRadarSettings base = DEFAULT;
        if (configDir == null) return withSystemOverrides(base);
        Path file = configDir.resolve("tellus-minimap-server.properties");
        Properties properties = new Properties();
        if (Files.isRegularFile(file)) {
            try (InputStream input = Files.newInputStream(file)) {
                properties.load(input);
            } catch (IOException ignored) {
                return withSystemOverrides(base);
            }
        }
        PlayerRadarSettings loaded = new PlayerRadarSettings(
            RadarPolicy.parse(properties.getProperty("radar.policy"), base.policy),
            number(properties.getProperty("radar.localRadiusBlocks"), base.localRadiusBlocks),
            bool(properties.getProperty("radar.includeSpectators"), base.includeSpectators),
            bool(properties.getProperty("radar.hideInvisible"), base.hideInvisible),
            integer(properties.getProperty("radar.fullSnapshotEveryBroadcasts"), base.fullSnapshotEveryBroadcasts)
        );
        return withSystemOverrides(loaded);
    }

    private static PlayerRadarSettings withSystemOverrides(PlayerRadarSettings base) {
        return new PlayerRadarSettings(
            RadarPolicy.parse(System.getProperty("tellusminimap.radar.policy"), base.policy),
            number(System.getProperty("tellusminimap.radar.localRadiusBlocks"), base.localRadiusBlocks),
            bool(System.getProperty("tellusminimap.radar.includeSpectators"), base.includeSpectators),
            bool(System.getProperty("tellusminimap.radar.hideInvisible"), base.hideInvisible),
            integer(System.getProperty("tellusminimap.radar.fullSnapshotEveryBroadcasts"), base.fullSnapshotEveryBroadcasts)
        );
    }

    private static double number(String value, double fallback) {
        try { return value == null ? fallback : Double.parseDouble(value.trim()); }
        catch (RuntimeException ignored) { return fallback; }
    }

    private static int integer(String value, int fallback) {
        try { return value == null ? fallback : Integer.parseInt(value.trim()); }
        catch (RuntimeException ignored) { return fallback; }
    }

    private static boolean bool(String value, boolean fallback) {
        if (value == null || value.isBlank()) return fallback;
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if (normalized.equals("true") || normalized.equals("1") || normalized.equals("yes") || normalized.equals("on")) return true;
        if (normalized.equals("false") || normalized.equals("0") || normalized.equals("no") || normalized.equals("off")) return false;
        return fallback;
    }
}
