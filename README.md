<div align="center">

<img src="docs/lwjglx.svg" alt="LWJGLX" width="420">

**面向 LWJGL 3 的 LWJGL 2 零重映射二进制兼容层**

Java 8+ 运行时 · LWJGL `2.9.4-nightly` ∪ `2.9.1` → `3.4.3` · 宿主托管窗口 · LGPL-3.0-or-later

[核心特性](#核心特性) · [快速接入](#快速接入) · [模块结构](#模块结构) · [构建与校验](#构建与校验) · [架构文档](#架构文档)

</div>

---

**lwjglx** 让未经修改的 LWJGL 2 字节码（面向旧版 Minecraft 模组生态及其他 LWJGL 2 宿主）直接运行在现代 JVM 与 LWJGL 3 之上。所有生产模块均以 `--release 8` 编译，窗口、输入与 OpenGL 上下文完全交由宿主通过后端无关的 `WindowBridge` 托管，自身不绑定 GLFW/SDL。

## 核心特性

- **零调用方重映射**：全部兼容类、补丁成员与常量原地留在 `org.lwjgl.*`，不改写游戏与模组字节码，天然兼容 Mixin、AccessTransformer 与 CoreMod。
- **三桶分层与六级 SHIM**：
  - `PASS`：与 LWJGL 3 兼容的类直接透传。
  - `PATCH`：110 个差异类由构建期纯 ASM 规划器生成并 1:1 预烘焙（1,124 条自动转换 + 134 个手写语义补丁 + 269 个常量），类加载期 `O(1)` 幂等合并。
  - `SHIM`：被移除的类按 `MANUAL`（20 源文件 / 51 类）→ `FORWARD`（5）→ `VENDOR`（205）→ `REBIND`（31）→ `CAPABILITIES`（1）→ `STUB`（45）分级实现。
- **双版本基线与溯源**：同时覆盖 `2.9.4-nightly-20150209` 与 `2.9.1`，自动合并次基线独有成员并标注 `@LWJGL2Api`。
- **能力诚实（Capability Honesty）**：`ContextCapabilities`（378 个标志、338 个 REBIND 函数指针）仅对真实可用扩展查询驱动，未实现或降级为 `STUB` 的扩展恒为 `false`。
- **全链路门禁校验**：内置 `checkSplitPackage`、`checkAnnotations`、`verifyPatches`、`verifyConversions`、`verifyCoverage`（507 公开类，**0 未登记缺口**）、`verifyStubs`、`verifyCapabilities` 及真实 LWJGL 2 字节码端到端测试。

## 快速接入

项目采用双构件发布（`group = net.morphismmc`），将宿主编译期契约与运行时 `org.lwjgl.*` 兼容层彻底隔离：

| 构件 | 包含内容 | 推荐依赖范围 |
| :--- | :--- | :--- |
| `net.morphismmc:lwjglx-api` | `WindowBridge`、`LWJGLX`、`LWJGLXTransformer` 与 `PatchApplier`（不含 `org.lwjgl.*`） | 宿主模块 `compileOnly` / `implementation` |
| `net.morphismmc:lwjglx` | 完整运行时包（`:api` + `:patch-tool` + `:core` + 全部 `:shim` + `lwjglx/patches/`） | 游戏运行时 `runtimeOnly`（与 LWJGL 3 同在） |

### 1. 注册宿主 `WindowBridge`

在主窗口与 OpenGL 上下文就绪后、加载任何 LWJGL 2 代码前调用：

```java
import net.morphismmc.lwjglx.api.LWJGLX;
import net.morphismmc.lwjglx.api.WindowBridge;

WindowBridge bridge = ...; // 由宿主基于 GLFW / SDL / 自定义后端实现
LWJGLX.setWindowBridge(bridge);
```

### 2. 在转换链最前端挂载 `LWJGLXTransformer`

必须位于 **Mixin、AccessTransformer 与所有 ASM CoreMod 之前**，确保下游转换器读取到合并后的字节码：

```java
import net.morphismmc.lwjglx.api.LWJGLXTransformer;

byte[] transform(String internalName, byte[] classBytes, ClassLoader targetLoader) {
    return LWJGLXTransformer.handles(internalName)
            ? LWJGLXTransformer.transform(internalName, classBytes, targetLoader)
            : classBytes;
}
```

> 若运行环境不支持类加载期转换，可通过 `./gradlew patchJars` 在 `build/patched/` 下离线生成预合并的 LWJGL 3 JAR（不发布至 Maven）。

## 模块结构

单向无环依赖：`:patch-tool -> :api -> :core -> :shim -> :patch -> :`（构建工具链独立位于 `build-logic/`）

| 路径 | 职责 |
| :--- | :--- |
| `build-logic/` | 预编译 Gradle 插件、双端类图、`CallPlanner`、Shim/Patch 生成烘焙与校验门禁 |
| `patch-tool/` | 轻量级 ASM 补丁合并引擎（`ClassPatcher` / `PatchApplier`）与独立 `cli` 源集 |
| `api/` | 宿主接入公共契约（`net.morphismmc.lwjglx.api`） |
| `core/` | 纯运行时支撑（`net.morphismmc.lwjglx`：`@LWJGL2Api`、`GLNativeDispatch`、`KeyMappings` 等） |
| `shim/` | 手写 `MANUAL` 门面与构建期生成的 `FORWARD`/`VENDOR`/`REBIND`/`CAPABILITIES`/`STUB` |
| `patch/` | 手写语义补丁与构建期生成并预烘焙的 `lwjglx/patches/` |
| `scope/` | 门禁基线：[known-gaps.txt](scope/known-gaps.txt) · [known-stubs.txt](scope/known-stubs.txt) · [reflective-members.txt](scope/reflective-members.txt) |
| `src/legacyFixture` | 仅依赖 LWJGL 2.9.4（`--release 8`）编译的真实调用桩，供 `src/test` 端到端验证 |

## 构建与校验

构建需要 **JDK 21**（生产模块自动交叉编译至 `--release 8`）：

```bash
./gradlew spotlessApply check                  # 格式化并执行全套编译、测试与校验门禁
./gradlew :jar :api:jar                        # 构建 lwjglx.jar 与 lwjglx-api.jar
./gradlew apiDiffReport                        # 导出 LWJGL 2 vs 3 差异报告
./gradlew problemsReport                       # 导出四类诊断清单
./gradlew scanUsage -Pjars="mod-a.jar;b.jar"   # 扫描外部模组 JAR 的 LWJGL 2 引用与 @Mixin 目标
./gradlew patchJars                            # 离线预合并 LWJGL 3 JAR -> build/patched/
./gradlew scaffoldShim --shim=org.lwjgl.X      # 生成手写 MANUAL shim 骨架
```

全部报告统一输出至 `build/reports/lwjglx/`（`conversions.txt` 与 `patch-verification.txt` 位于 `patch/build/reports/lwjglx/`）。

## 架构文档

完整设计规范与实施路线见 [docs/README.md](docs/README.md)：

| 文档 | 内容 |
| :--- | :--- |
| [architecture.md](docs/architecture.md) | 架构总览、三桶模型、模块拓扑与宿主接入 |
| [shim.md](docs/shim.md) | `SHIM` 六级策略与能力诚实原则 |
| [plan.md](docs/plan.md) | `CallPlanner` 四阶段规划与转换规则矩阵 |
| [patch.md](docs/patch.md) | `PATCH` 字节码补丁规范与合并引擎契约 |
| [window.md](docs/window.md) | `WindowBridge` 接口规范与 HiDPI 坐标语义 |
| [build.md](docs/build.md) | `build-logic` 工具链与自动化验证闭环 |
| [roadmap.md](docs/roadmap.md) | Phase 1–5 分阶段实施路线图 |

## 致谢

本项目受 [CleanroomMC/LWJGLY](https://github.com/CleanroomMC/LWJGLY) 启发，采用独立的 **Cleanroom（洁净室）** 方式从零实现。

## 许可证

- **lwjglx 原创代码**：基于 **GNU Lesser General Public License v3.0 or later（LGPL-3.0-or-later）** 开源，详见 [LICENSE](LICENSE)。
- **随包打包的 LWJGL 2 字节码**：发布包 `net.morphismmc:lwjglx` 在构建期直接包含来自上游 `org.lwjgl.lwjgl:lwjgl` 与 `org.lwjgl.lwjgl:lwjgl_util` 的部分原始或重绑定类（`VENDOR` / `REBIND` 层）。这些类保留其上游 **BSD 3-Clause License**（Lightweight Java Game Library Project；其中 `org.lwjgl.util.glu.*` 同时遵循上游 **SGI Free Software License B v2.0** 许可条款）。
