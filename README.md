# Tellus Minimap

[English](README_EN.md)

Tellus Minimap 是为 Tellus 制作的地图模组。

当前版本：`0.0.1`
支持：Minecraft 1.20.1 Fabric，1.21.1 Fabric / NeoForge，1.21.11 Fabric / NeoForge，26.2 Fabric / NeoForge

## 功能

- HUD 小地图与全屏地图
- 地点搜索、标记和导航
- 地名与地点百科
- 可选地点图片
- 多人位置显示

地点百科、地点图片和地图百科卡片默认关闭，可在设置中分别开启。相关在线内容可能受网络和服务状态影响。

服务密钥保存在 `config/tellus-minimap-credentials.json`，请勿提交该文件。

视频功能仍在实验阶段。

## 安装

安装对应版本的 Fabric Loader + Fabric API 或 NeoForge，以及 Tellus，然后将匹配的模组 JAR 放入 `mods` 目录。

游戏运行需要 Java 17（1.20.1）、Java 21（1.21.1 / 1.21.11）或 Java 25（26.2）。源码构建使用 JDK 25，并按目标版本准备 Java 17、21、25 工具链。

## NeoForge 1.21.1 道路与车流

本分支可把 Tellus 道路用于地图寻路，并接入黑山车流 0.7.5。安装组合、构建命令和分阶段验证步骤见[道路联动说明](docs/ROAD_INTEGRATION.md)。

## 构建

```powershell
.\gradlew.bat buildMatrix --no-daemon
```

输出位于七个目标项目的 `build/libs/`。只安装与游戏版本和加载器匹配的 JAR。

## 项目

- 维护者：[njojjaa](https://github.com/njojjaa)
- 仓库：[github.com/njojjaa/tellus-minimap](https://github.com/njojjaa/tellus-minimap)
- 问题反馈：[Issues](https://github.com/njojjaa/tellus-minimap/issues)

本项目使用 [LGPL-3.0-only](LICENSE) 许可证。第三方数据遵循各自条款。

本项目使用 AI 辅助开发，代码由维护者审核。
