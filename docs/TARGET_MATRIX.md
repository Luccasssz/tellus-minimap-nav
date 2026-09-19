# Target matrix

## Current source support

The current source tree contains seven targets.

| Minecraft | Loader | Java | Project |
|---|---|---:|---|
| 1.20.1 | Fabric | 17 | `mc1201` |
| 1.21.1 | Fabric | 21 | `mc1211` |
| 1.21.1 | NeoForge | 21 | `mc1211-neoforge` |
| 1.21.11 | Fabric | 21 | `mc12111` |
| 1.21.11 | NeoForge | 21 | `mc12111-neoforge` |
| 26.2 | Fabric | 25 | `mc262` |
| 26.2 | NeoForge | 25 | `mc262-neoforge` |

## Build tasks

```bash
./gradlew build1201   # 1.20.1 Fabric
./gradlew build1211   # 1.21.1 Fabric + NeoForge
./gradlew build12111  # 1.21.11 Fabric + NeoForge
./gradlew build262    # 26.2 Fabric + NeoForge
./gradlew buildMatrix # all seven supported targets
```

## Release rule

Build every project against its real Minecraft and loader classpath before publishing it.
Only claim support for JARs produced by a successful build of the matching target.

## Shared-core boundary

```text
common/
  loader-neutral models, algorithms and network DTOs

mc1201/
  shared Minecraft-facing implementation
  Fabric 1.20.1 adapter

mc1211/
  Fabric 1.21.1 typed-payload/network/client adapter

mc1211-neoforge/
  NeoForge 1.21.1 payload/lifecycle/client adapter

mc12111/ and mc12111-neoforge/
  Minecraft 1.21.11 Fabric and NeoForge adapters

mc262/ and mc262-neoforge/
  Minecraft 26.2 Fabric and NeoForge adapters

shared/src/main/resources/
  common assets and language resources
```

Product logic such as tile scheduling/caching, gazetteer behavior, radar policy, player protocol semantics, and encyclopedia layout should not be forked per loader unless an API incompatibility makes it unavoidable.
