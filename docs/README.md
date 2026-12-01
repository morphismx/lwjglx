# `lwjglx` 架构设计文档

本目录为 `lwjglx`（LWJGL 2 -> LWJGL 3 兼容层）的目标终态架构规格；当前分阶段实施进度与验收标准见 [实施路线图](roadmap.md)。

## 文档索引

| 文档 | 核心职责 | 关键主题 |
| :--- | :--- | :--- |
| [architecture.md](architecture.md) | 架构总览与工程布局 | 设计约束、三桶分类（`PASS`/`PATCH`/`SHIM`）、`patch-tool` 与多子项目布局、L0–L6 无环拓扑、双构件发布与宿主接入 |
| [shim.md](shim.md) | `SHIM` 六级实现策略 | `MANUAL` / `FORWARD` / `VENDOR` / `REBIND` / `CAPABILITIES` / `STUB` 决策模型、零重映射内部支撑、能力诚实原则（Capability Honesty） |
| [patch.md](patch.md) | `PATCH` 规划与字节码合并引擎 | 6 类破坏性变更、`MethodNaming` 与 `CallPlanner` 规划、保守边界、1:1 预烘焙、`LWJGLXTransformer`/`PatchApplier`/`ClassPatcher` 七大契约、离线 `patchJars` |
| [window.md](window.md) | `WindowBridge` API 规范 | 宿主托管约束、`net.morphismmc.lwjglx.api` 契约（`WindowBridge`/`SharedContext`/值类型）、HiDPI 坐标系翻转与线程上下文同步 |
| [build.md](build.md) | 构建工具链与自动化校验 | 双端类图与双版本源基线 `LWJGLClassGraphs`、`@LWJGL2Api` 自动打标、生成/烘焙任务契约、自动化校验门禁体系与端到端集成测试 |
| [roadmap.md](roadmap.md) | 分阶段实施路线图 | Phase 1–5 阶段划分、模块交付物与验收标准 |

## 推荐阅读顺序

1. **整体脉络与集成边界**：先读 [architecture.md](architecture.md) 掌握三桶模型、模块拓扑与双构件接入方式。
2. **宿主接入开发**：重点阅读 [window.md](window.md)（`WindowBridge` API）与 [patch.md](patch.md) §4.1（`LWJGLXTransformer` 挂载顺序）。
3. **兼容层内部实现**：按需深入 [shim.md](shim.md) 与 [patch.md](patch.md)。
4. **构建管线与实施进度**：查阅 [build.md](build.md) 了解 `build-logic/tooling` 任务与校验闭环，结合 [roadmap.md](roadmap.md) 跟踪分阶段实施进度。
