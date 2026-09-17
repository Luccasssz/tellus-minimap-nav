package com.yucareux.tellusminimap.common.runtime;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Objects;

/** Loader-neutral access to the game and config directories. Platform entrypoints install real paths. */
public final class RuntimePaths {
    private static volatile Path gameDir = Paths.get(".").toAbsolutePath().normalize();
    private static volatile Path configDir = gameDir.resolve("config");

    private RuntimePaths() {}

    public static void configure(Path gameDirectory, Path configDirectory) {
        if (gameDirectory != null) gameDir = gameDirectory.toAbsolutePath().normalize();
        configDir = (configDirectory != null ? configDirectory : gameDir.resolve("config")).toAbsolutePath().normalize();
    }

    public static Path gameDir() {
        return Objects.requireNonNull(gameDir, "gameDir");
    }

    public static Path configDir() {
        return Objects.requireNonNull(configDir, "configDir");
    }
}
