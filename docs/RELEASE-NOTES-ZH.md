# CG Map 1.21.11-1.0.0 发布说明

**版本**：`1.21.11-1.0.0`  
**发布日期**：2026-12-05  
**适用端**：Minecraft 1.21.11 / Fabric **客户端**

## 版本概述

CG Map 是 ChunkGovernor 的客户端地图界面：在游戏地形上查看机器组边界、归属、运行状态和成本，并直接对选区执行现有 `/cg` 命令。本版是面向 Minecraft 1.21.11 的公开重发版本；历史 `1.1.0+1.21.11`、`1.1.0+26.3` 仅作为旧版本归档，不是版本回退。

## 附件与校验

| 附件 | 用途 |
|---|---|
| `cgmap-1.21.11-1.0.0.jar` | 客户端运行文件，直接放入 `mods/` |
| `cgmap-1.21.11-1.0.0-release.zip` | 完整发布包，含 JAR、源码和文档 |
| `SHA256SUMS.txt` | 上述文件的 SHA-256 校验清单 |

校验方式（PowerShell）：

```powershell
Get-FileHash .\cgmap-1.21.11-1.0.0.jar -Algorithm SHA256
Get-FileHash .\cgmap-1.21.11-1.0.0-release.zip -Algorithm SHA256
```

将输出与 `SHA256SUMS.txt` 中的值逐项比对。升级时先移出旧版 `cgmap-*.jar`，同一实例只保留一份。

## 兼容要求

**最低运行环境**

| 项目 | 要求 |
|---|---|
| Minecraft | 1.21.11 |
| Java | 21+ |
| Fabric Loader | 0.18.4+ |
| Fabric API | 适配 1.21.11 的版本 |
| 服务端（使用组管理功能时） | ChunkGovernor `1.0.0-1.21.11`（当前公开发布，Release 标签 `v1.0.0-1.21.11`），或提供兼容 `/cg` 命令与回执格式的更高版本 |

**构建/验证环境**：Fabric Loader 0.20.1、Fabric API 0.141.6+1.21.11、JDK 25（编译目标 Java 21）。这不是玩家的最低运行要求。

CG Map 只安装在客户端。没有 ChunkGovernor 的世界仍可浏览地形；组管理功能需要服务端提供对应的 `/cg` 命令，具体以服务端命令树和回执为准。

## 核心变更

- 地图支持地表、顶岩下、Y 切片与生物群系，以及独立的组归属、运行状态、成本和选区图层。
- 点选或框选打开机器组栏；执行速度可直接编辑，配置模式与运行状态独立呈现。
- 查询默认以表格和字段显示，保留原始回执和命令记录；开图自动同步，地图工具栏提供地形缓存刷新。
- 发包节流与队列化权威请求，降低连点丢命令、查询被服务端冷却吞掉的概率。
- 静默开关可过滤结构化的 `/cg` 数据行，命令回执仍可查看。

完整变更见 [CHANGELOG.md](https://github.com/Lem0nNa/ChunkGovernorMap/blob/main/CHANGELOG.md)。

## 安装与文档

1. 安装 Minecraft 1.21.11、Fabric Loader 0.18.4+、Java 21+ 与适配 1.21.11 的 Fabric API。
2. 把 `cgmap-1.21.11-1.0.0.jar` 放进客户端 `mods/`，移出旧版 CG Map。
3. 进入世界按 **M** 打开地图。

- [README](https://github.com/Lem0nNa/ChunkGovernorMap/blob/main/README.md)
- [维护与命令对照](https://github.com/Lem0nNa/ChunkGovernorMap/blob/main/docs/维护与对照.md)

## English summary

CG Map 1.21.11-1.0.0 for Minecraft 1.21.11 on Fabric. A client-side map for ChunkGovernor: inspect group boundaries, runtime state, costs, and selections on terrain, then issue existing `/cg` commands. Install the JAR into the client `mods/` folder; the release ZIP bundles the JAR, source, and docs. Minimum runtime: Fabric Loader 0.18.4+, Java 21+, Fabric API for 1.21.11. Server-side group management requires ChunkGovernor 1.0.0-1.21.11 or a compatible `/cg` implementation.