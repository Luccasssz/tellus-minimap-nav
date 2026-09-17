# Tellus Minimap

[简体中文](README.md)

Tellus Minimap is a map mod for Tellus.

Version: `0.0.1`
Support: Minecraft 1.20.1 Fabric / Forge and 1.21.1 Fabric / NeoForge

## Features

- HUD minimap and full map
- Place search, markers, and navigation
- Place names and encyclopedia entries
- Optional place images
- Multiplayer positions

Place encyclopedia, place images, and the map encyclopedia card are disabled by default. Online content depends on network and provider availability.

Provider keys are stored in `config/tellus-minimap-credentials.json`. Do not commit this file.

Video features are experimental.

## Installation

Install the matching Fabric Loader + Fabric API, Forge, or NeoForge and Tellus, then place the matching mod JAR in the `mods` directory.

Use Java 17 for Minecraft 1.20.1 or Java 21 for 1.21.1. Build with JDK 21 and an installed JDK 17 toolchain.

## Build

```bash
./gradlew buildMatrix --no-daemon
```

Artifacts are written to each target project's `build/libs/`. Install only the JAR matching both your Minecraft version and mod loader.

## Project

- Maintainer: [njojjaa](https://github.com/njojjaa)
- Repository: [github.com/njojjaa/tellus-minimap](https://github.com/njojjaa/tellus-minimap)
- Issues: [GitHub Issues](https://github.com/njojjaa/tellus-minimap/issues)

Licensed under [LGPL-3.0-only](LICENSE). Third-party data remains subject to its own terms.

This project was developed with AI assistance and reviewed by the maintainer.
