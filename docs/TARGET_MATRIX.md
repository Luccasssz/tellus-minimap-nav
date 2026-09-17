# Target matrix

## Public support for 0.0.1

The `0.0.1` release supports all four targets below.

| Minecraft | Loader | Java | Project |
|---|---|---:|---|
| 1.20.1 | Fabric | 17 | `mc1201` |
| 1.20.1 | Forge | 17 | `mc1201-forge` |
| 1.21.1 | Fabric | 21 | `mc1211` |
| 1.21.1 | NeoForge | 21 | `mc1211-neoforge` |

## Build tasks

```bash
./gradlew build1201   # 1.20.1 Fabric + Forge
./gradlew build1211   # 1.21.1 Fabric + NeoForge
./gradlew buildMatrix # all four supported targets
```

## Release rule

The `0.0.1` release is complete only after all four projects compile against their real
Minecraft and loader classpaths. A future multi-loader release must separately build every
target it claims to support.

## Shared-core boundary

```text
common/
  loader-neutral models, algorithms and network DTOs

mc1201/
  shared Minecraft-facing implementation
  Fabric 1.20.1 adapter

mc1201-forge/
  Forge 1.20.1 lifecycle/network/client adapter

mc1211/
  Fabric 1.21.1 typed-payload/network/client adapter

mc1211-neoforge/
  NeoForge 1.21.1 payload/lifecycle/client adapter

shared/src/main/resources/
  common assets and language resources
```

Product logic such as tile scheduling/caching, gazetteer behavior, radar policy, player protocol semantics, and encyclopedia layout should not be forked per loader unless an API incompatibility makes it unavoidable.
