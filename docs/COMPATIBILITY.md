# Compatibility

## Current source support

The current source tree supports seven targets:

- Minecraft 1.20.1 with Java 17
- Minecraft 1.21.1 with Java 21
- Minecraft 1.21.11 with Java 21
- Minecraft 26.2 with Java 25
- Fabric Loader with the matching Fabric API, or NeoForge
- Tellus recommended

Use the JAR matching both the installed Minecraft version and mod loader.

## Tellus compatibility

The map core does not depend on a single Tellus version string. `TellusWorldBridge` probes the running Tellus generator/API for the geographic information required by the minimap:

- Earth generator settings
- world scale and spawn latitude/longitude
- block X/Z to longitude/latitude conversion
- optional safe surface-position lookup

This isolates ordinary Tellus changes from tile, search, radar, and encyclopedia code. A significant upstream API or world-coordinate change may still require a Tellus Minimap update.

## Building

```bash
./gradlew buildMatrix --stacktrace --no-daemon
```

Use the JAR produced for the matching Minecraft version and loader.
