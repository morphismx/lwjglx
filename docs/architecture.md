# 架构总览与工程布局

本文档定义 `lwjglx` 的核心约束、LWJGL 2/3 API 三桶分类模型、`patch-tool` 与多子项目无环工程结构，以及双构件发布与宿主接入契约。

> **导航**：[文档索引](README.md) | 关联专题：[SHIM 策略](shim.md) · [调用规划](plan.md) · [PATCH 与合并引擎](patch.md) · [WindowBridge API](window.md) · [构建与校验](build.md) · [实施路线图](roadmap.md)

---

## 1. 核心约束与总体架构

源基线 LWJGL `2.9.4-nightly-20150209`（**507** 个公开 API 类）与目标基线 LWJGL `3.4.3`（**1,009** 个公开类）共享 `org.lwjgl.**` 命名空间，其中 LWJGL 3 移除了 **246** 个类，并在共有 **261** 个类中变更了 **107** 个类。`lwjglx` 遵循三条刚性约束：

1. **100% 链接可解析**：所有 LWJGL 2 外部可访问类、构造器、方法与字段均须在 `org.lwjgl.**` 下可正常链接；例外登记在 `scope/known-gaps.txt`，非公开反射契约登记在 `scope/reflective-members.txt`。
2. **保守生成 + `MANUAL` 覆盖**：自动生成仅覆盖可由字节码描述符与 `@NativeType` 100% 确定语义的路由；凡涉及内存生命周期、字符编码、全局状态或语义变更的 API 均须标记 `MANUAL` 并由手写实现覆盖。
3. **宿主托管的后端中立 `WindowBridge` API**：`Display`/`Keyboard`/`Mouse` 严禁自建主窗口、调用 `glfwPollEvents()`/`SDL_PumpEvents()` 或覆盖宿主原生回调，所有窗口、输入与上下文操作经 [WindowBridge](window.md) 委托给宿主。

```mermaid
flowchart TB
    subgraph Build["构建期 (build-logic + :patch-tool CLI)"]
        Diff["双端类图分析<br/>LWJGLClassGraphs -> ClassGraphDiffer"]
        Diff -->|"SHIM (246)"| ShimBuild["Shim 管线<br/>手写门面 + ASM 生成 -> finalizeShims"]
        Diff -->|"PASS (154)"| Pass["直接使用 LWJGL 3 原生类"]
        Diff -->|"PATCH (107)"| PatchBuild["Patch 规划与 1:1 预烘焙<br/>手写 @Patch + 自动生成 -> bakePatches"]
    end

    subgraph Runtime["运行期"]
        Mod["LWJGL 2 模组 / 应用代码"]
        Loader["宿主 ClassLoader<br/>LWJGLXTransformer -> PatchApplier / ClassPatcher"]
        Shims["org.lwjgl.** Shim 类"]
        Patched["合并后的 LWJGL 3 类 (PATCH)"]
        WB["WindowBridge API<br/>宿主窗口 / 输入 / 上下文"]
        RT["持久化运行时状态<br/>net.morphismmc.lwjglx.*"]

        Mod --> Shims
        Mod --> Patched
        Loader -->|"流式合并 + @PatchStamp"| Patched
        Shims --> WB
        Shims --> RT
        Patched --> RT
    end

    ShimBuild -.->|"打入 lwjglx.jar"| Shims
    PatchBuild -.->|"/lwjglx/patches/** + patch.index"| Loader
```

---

## 2. API 差异分类与三桶决策模型

### 2.1 拍平类图（`FlattenedClass`）与三桶判定

为遵循 JVMS §5.4.3.2 / §5.4.3.3 继承解析语义并消除成员上移造成的假阳性差异，`ClassGraph` 按继承拓扑序自顶向下构建 `FlattenedClass`：

- **`supertypes`**：有序传递超类与接口集合（超类链优先，其后按声明顺序递归展开接口）。
- **`exactMethods` / `methodsByName`**：合并继承链全部非私有、非 `<init>`/`<clinit>` 方法（子类覆写同签名父类方法）。
- **`fields`**：按 `自身 -> 直接父接口递归 -> 父类` 顺序拍平可见字段。

基于 `ClassGraphDiffer.diff(lwjgl2, lwjgl3, "org/lwjgl/")`，507 个公开 API 类划分为三桶：

| 分类桶 | 判定条件 | 数量 | 处理策略 |
| :--- | :--- | ---: | :--- |
| **`PASS`** | 同名存在且拍平后的公开/受保护构造器、方法、字段、修饰符及超类契约均兼容 | **154** | 直接使用 LWJGL 3 原生类 |
| **`PATCH`** | 同名存在但存在缺失成员、签名变更、超类移除或可见性收窄 | **107** | 构建期规划并 1:1 预烘焙为 `/lwjglx/patches/**`，类加载期流式合并（见 [patch.md](patch.md)） |
| **`SHIM`** | 仅在 LWJGL 2 中存在（LWJGL 3 已移除） | **246** | 由 `:shim` 按六级策略在 `org.lwjgl.**` 下提供（见 [shim.md](shim.md)） |

### 2.2 全量包级差异分布

| 包名 | 总类数 | `SHIM` | `PATCH` | `PASS` | 代表类与主要处理方式 |
| :--- | ---: | ---: | ---: | ---: | :--- |
| `org.lwjgl` | 10 | 8 | 2 | 0 | `SHIM`: `Sys`, `MemoryUtil`, `BufferChecks`, `LWJGLUtil`, `PointerWrapper*`; `PATCH`: `BufferUtils`, `PointerBuffer` |
| `org.lwjgl.input` | 5 | 5 | 0 | 0 | `Keyboard`, `Mouse`, `Cursor`, `Controller`, `Controllers` |
| `org.lwjgl.openal` | 11 | 6 | 5 | 0 | `SHIM`: `ALCcontext`, `ALCdevice`, `EFX10`, `EFXUtil`, `OpenALException`, `Util`; `PATCH`: `AL`, `AL10`, `AL11`, `ALC10`, `ALC11` |
| `org.lwjgl.opencl` (+ `.api`) | 57 | 57 | 0 | 0 | 不引入 `lwjgl-opencl`：链接安全的纯 Java 类走 `VENDOR`，其余走 `STUB` |
| `org.lwjgl.opengl` | 357 | 103 | 100 | 154 | 154 个兼容扩展走 `PASS`；`GL11`..`GL45` 等 100 类走 `PATCH`；窗口/上下文/旧扩展 103 类走 `SHIM` |
| `org.lwjgl.opengles` | 1 | 1 | 0 | 0 | `ContextAttribs` |
| `org.lwjgl.util` | 17 | 17 | 0 | 0 | `Color`, `Point`, `Dimension`, `Rectangle`, `Readable*`/`Writable*`, `Timer`, `WaveData`, `XPMFile`, `Display` |
| `org.lwjgl.util.glu` (+ `.tessellation`) | 18 | 18 | 0 | 0 | `GLU`, `Project`, `MipMap`, `Quadric`, `Sphere`, `Cylinder`, `Disk`, `GLUtessellatorImpl` 等 |
| `org.lwjgl.util.input` / `.jinput` | 2 | 2 | 0 | 0 | `ControllerAdapter`, `LWJGLEnvironmentPlugin` |
| `org.lwjgl.util.mapped` | 13 | 13 | 0 | 0 | `MappedObject`, `MappedObjectTransformer`, `MappedHelper`, `CacheUtil` 等 |
| `org.lwjgl.util.vector` | 16 | 16 | 0 | 0 | `Vector2f/3f/4f`, `Matrix2f/3f/4f`, `Quaternion` 及 `Readable*`/`Writable*` |
| **合计** | **507** | **246** | **107** | **154** | **507 = 246 (`SHIM`) + 107 (`PATCH`) + 154 (`PASS`)** |

---

## 3. 多子项目工程结构与命名空间隔离

项目采用单一 Gradle Composite Build + 多子项目架构：`build-logic/`（`includeBuild("build-logic")`）与主工程子项目（`:patch-tool`、`:api`、`:core`、`:shim`、`:patch` + 根聚合/校验项目 `:`）。包命名空间严格内外分离，且自有命名空间下**零 Split-Package**：

- **`net.morphismmc.lwjglx.patchtool`**（`:patch-tool`）：纯 ASM 字节码烘焙与流式合并引擎，零 LWJGL 依赖；构建期 CLI 入口隔离在独立 `cli` SourceSet 中，不进入发布包。
- **`net.morphismmc.lwjglx.api`**（`:api`）：宿主编译期集成 API，单包平铺全部公开契约类型，零 LWJGL 依赖。
- **`net.morphismmc.lwjglx`**（`:core`）：独占根包，承载自有运行时支撑引擎与 `@LWJGL2Api`，对 `org.lwjgl.*` 零反向依赖。
- 上述 `net.morphismmc.lwjglx.**` 每个生产包目录均须包含 `@NullMarked package-info.java`。
- **`org.lwjgl.**`**（`:shim`、`:patch`）：严禁出现 `package-info.java`；`:shim` 使用单一 `main` 源集，仅存放 LWJGL 2 原有类，禁止新增任何非 LWJGL 2 原有的类（包括公开类与内部辅助类）。

> **命名缩写约定**：自有类名与标识符中的专有缩写（`LWJGLX`、`LWJGL`、`GL`、`AL`）统一采用全大写（如 `LWJGLXTransformer`、`@LWJGL2Api`、`ALState`、`GLClientArrays`、`GLNativeDispatch`、`LWJGLClassGraphs`）。

### 3.1 模块与包职责布局

```text
lwjglx/
├── build-logic/              # [includeBuild] 约定插件与构建工具链
│   ├── .../lwjglx/           # 预编译插件与 DSL（java-base / java-library / tooling + lwjglx { javaVersion / nullaway }）
│   └── .../net/morphismmc/lwjglx/tooling/
│                             # LWJGLClassGraphs, LWJGLBaselineInputs, support/, graph/, diff/, plan/, generate/, shim/, patch/, task/, verify/
├── patch-tool/               # [:patch-tool] 纯 ASM 字节码补丁引擎（内部子项目，复用 lwjglx.java-library，不单独发布）
│   ├── src/main/.../net/morphismmc/lwjglx/patchtool/
│   │                         # ClassPatcher, PatchApplier, StampCodec, @Patch, @Replace, @PatchConstructor, @PatchStamp
│   └── src/cli/...           # [Phase 3] 构建期 CLI 入口（与 main 隔离，供 build-logic 任务通过 JavaExec 调用）
├── docs/                     # 架构规格文档集与分阶段实施路线图
├── scope/                    # 校验基线清单（known-gaps.txt, known-stubs.txt, reflective-members.txt）
├── api/                      # [:api] 宿主编译期集成 API（发布 lwjglx-api，内嵌 patch-tool）
│   └── .../net/morphismmc/lwjglx/api/
│                             # LWJGLX, LWJGLXTransformer, WindowBridge, SharedContext, VideoMode, ContextRequest, ContextResult, KeyEvent, MouseEvent, PhysicalKey, MouseButton
├── core/                     # [:core] 自有运行时支撑引擎（独占根包，零 org.lwjgl.* 依赖）
│   └── .../net/morphismmc/lwjglx/
│                             # @LWJGL2Api (RetentionPolicy.CLASS), ALState, BufferBounds, DebugCallbacks, GLClientArrays, GLNativeDispatch, KeyMappings, NativeViews, PointerBuffers
├── shim/                     # [:shim] 单源集 main，仅含 LWJGL 2 原有手写类
│   └── .../org/lwjgl/        # (root), input/, openal/, opengl/ (含包级 APIUtil/StateTracker/References)
├── patch/                    # [:patch] MANUAL @Patch 类
│   └── .../org/lwjgl/        # (root), openal/, opengl/
└── src/                      # [根项目 :] 聚合打包 lwjglx.jar、跨模块门禁与端到端测试
    ├── legacyFixture/java/   # 仅依赖 lwjgl2ApiClasspath 的传统 LWJGL 2 调用桩
    └── test/java/            # JUnit 6 单元测试与隔离 ClassLoader 端到端测试
```

### 3.2 编译目标与静态分析矩阵

所有构建期工程（`build-logic`）与根项目测试（JUnit 6）运行在 **Java 21 Toolchain**；`:patch-tool`（`main`）、全部生产子项目与字节码生成产物统一输出 **Java 8 (`--release 8` / `V1_8`)**，确保 `lwjglx-api.jar` 与 `lwjglx.jar` 兼容 Java 8+ 宿主与 LWJGL 3 基础类文件版本。

| 项目 / SourceSet | `--release` | 静态检查 | `compileClasspath` | 产出物去向 |
| :--- | :---: | :--- | :--- | :--- |
| **`:patch-tool` (`main`)** | `8` | Error Prone + **NullAway** | `org.ow2.asm:{asm,asm-tree,asm-commons}`（零 LWJGL 依赖） | 内嵌打入 `lwjglx-api.jar` 与 `lwjglx.jar`，并供 `:patch-tool` `cli` 源集复用 |
| **`:patch-tool` (`cli`)** | `21` | Error Prone + **NullAway** | `:patch-tool` (`main`) + ASM（零 LWJGL 依赖） | 仅以独立 consumable configuration 供 `build-logic` 任务经 `JavaExec` 子进程调用（不进入发布包） |
| **`:api` (`main`)** | `8` | Error Prone + **NullAway** | `:patch-tool` + `org.ow2.asm:{asm,asm-tree,asm-commons}`（零 LWJGL 依赖） | 发布为 `lwjglx-api.jar`（含 `:patch-tool` `main`），并打入 `lwjglx.jar` |
| **`:core` (`main`)** | `8` | Error Prone + **NullAway** | `:api` + `lwjgl3ApiClasspath` + `:core:generateConstantsSource` | 打入 `lwjglx.jar` 根目录 |
| **`:shim` (`main`)** | `8` | Error Prone（关 NullAway） | `:api` + `:core` + `lwjgl3ApiClasspath` + `:shim:generatedShimsJar` | 经 `:shim:finalizeShims` 校验/打标至 `shim/build/classes/shims/` 后打入 `lwjglx.jar` |
| **`:patch` (`main`)** | `8` | Error Prone（关 NullAway） | `:patch-tool` + `:api` + `:core` + `:shim:finalizeShims` + `:shim:generatedShimsJar` + `lwjgl3ApiClasspath` | 与 `:patch:generatePatches` 一同烘焙至 `patch/build/generated/baked-patches/`（`/lwjglx/patches/**` + `/lwjglx/patch.index`） |
| **`:` (`legacyFixture`)** | `8` | 关闭 | **仅 `lwjgl2ApiClasspath`** | 供 `:test` 在隔离 Transforming ClassLoader 下加载 |
| **`:` (`test`)** | `21` | 关闭 | `:patch-tool` + `:api` + `:core` + `:shim` 产物 + `lwjgl3ApiClasspath` + `legacyFixture` + JUnit 6（运行期挂载 `bakePatches`） | `./gradlew test` |

---

## 4. L0–L6 无环依赖拓扑与防成环约束

```mermaid
flowchart TB
    subgraph L0["L0: 基线、:patch-tool 与 :api"]
        PT[":patch-tool:compileJava"]
        Api[":api:compileJava"]
        Base["lwjgl2Api / lwjgl3Api"]
        PT --> Api
    end

    subgraph L1["L1: 运行时引擎与生成 Shim 包"]
        Core[":core:generateConstantsSource<br/>-> :core:compileJava"]
        ShimGen[":shim:generateShims (仅扫源文件路径)<br/>-> :shim:generatedShimsJar"]
    end

    subgraph L2_L3["L2-L3: :shim 编译与门禁"]
        Shim[":shim:compileJava -> :shim:finalizeShims"]
    end

    subgraph L4_L5["L4-L5: :patch 编译与预烘焙"]
        Patch[":patch:compileJava (--release 8)<br/>-> generatePatches -> verifyPatches -> bakePatches"]
    end

    subgraph L6["L6: 根项目聚合、校验与端到端测试"]
        Ver["根 :verifyCoverage / :verifyStubs / :verifyCapabilities / :jar"]
        Fix["根 :compileLegacyFixtureJava<br/>(仅依赖 lwjgl2Api)"]
        Test["根 :test (运行期挂载 bakePatches 资源)"]
        Ver --> Test
        Fix --> Test
    end

    Api --> Core
    Base --> Core
    Base --> ShimGen
    Core --> Shim
    ShimGen --> Shim
    Shim --> Patch
    PT --> Patch
    Patch --> Ver
```

> `:shim:generateShims` 产出的 `VENDOR`、`REBIND` 与 `ContextCapabilities` 直接由纯 ASM 输出 `V1_8` `.class` 至 `shim/build/generated/shims/`，不经 `javac` 针对 `:shim` 编译；它们在运行期允许引用 `:shim`（`MANUAL`/`FORWARD`/`VENDOR`/`REBIND`）与 `:patch` 注入的成员（如 `org.lwjgl.util.glu.*` 调用经 `GL11` 补丁恢复的 `GL11.glMultMatrix`/`glGetInteger`，`REBIND` 调用 `APIUtil`/`StateTracker`/`References`/`GLChecks`），全部符号可达性在 L6 `:verifyCoverage` 整图校验。

编码与任务编排须严格遵守 **4 条防成环约束**：

1. **`:core` 零反向依赖**：`net.morphismmc.lwjglx.*` 运行时引擎仅使用 `long` 句柄及 JDK / LWJGL 3 / `:api` 类型，严禁引用任何 `org.lwjgl.*` Shim 或 Patch 类型。
2. **`:shim:generateShims` 仅扫描源文件路径**：仅读取 `shim/src/main` 文件路径生成 `manual-shims.index`，严禁消费 `:shim:compileJava` 输出，避免 `generateShims -> generatedShimsJar -> compileJava -> generateShims` 成环。
3. **`:shim` 编译期零 `:patch` 依赖（纯 ASM 生成产物运行期可引用 `:patch` 与 `:shim` 成员）**：`shim/src/main` 手写源码在 `:shim:compileJava` 阶段不依赖 `:patch`，访问共有类时须直调 LWJGL 3 原生签名（如 `DrawableGL` 直调 LWJGL 3 `GL11.glClearColor`/`glClear`，`WaveData` 直用 LWJGL 3 `AL10` 常量）；构建期直接输出 `.class` 的 `VENDOR` / `REBIND` 产物（如 `org.lwjgl.util.glu.*`、`org.lwjgl.openal.EFXUtil`/`Util`）不参与 `javac` 编译，运行期允许引用 `:patch` 与 `:shim` 成员并由 L6 `:verifyCoverage` 校验闭环。
4. **`build-logic -> lwjglx (:patch-tool -> :api -> :core -> :shim -> :patch -> :)` 无环构建边界**：`build-logic` 是仓库唯一的 Composite Build（`includeBuild("build-logic")`），统一承载约定插件与构建工具链，严禁在编译期依赖主工程任何子项目（包括 `:patch-tool`、`:api`、`:core`、`:shim`、`:patch`）；`:patch-tool` 作为根工程普通子项目复用 `lwjglx.java-library`（`lwjglx { javaVersion = 8; nullaway = true }`），其构建期 CLI 入口隔离在独立 `cli` SourceSet 中（绝不打入 `lwjglx-api.jar` / `lwjglx.jar`），由 `build-logic` 的 `bakePatches`、`verifyCoverage`、`patchJars` 任务在运行期经 `JavaExec` 子进程调用。

---

## 5. 双构件发布与宿主接入

`:patch-tool`、`:core`、`:shim`、`:patch` 均为内部模块不单独发布，对外仅发布双构件：

| 构件坐标 | 产出源与内容 | 宿主依赖范围 | 用途 |
| :--- | :--- | :--- | :--- |
| **`net.morphismmc:lwjglx-api`** | **`:api`** + **`:patch-tool` (`main`)** 产物（`LWJGLX`、`LWJGLXTransformer`、`WindowBridge`、`SharedContext`、`api` 值类型/枚举，以及内嵌的 `net.morphismmc.lwjglx.patchtool.*`，不含 `cli` 源集，传递依赖 `asm-commons`） | `implementation` / `compileOnly` | 宿主实现 `WindowBridge` 并挂载转换器，编译期零 `org.lwjgl.*` 污染 |
| **`net.morphismmc:lwjglx`** | **根项目 `:`** 聚合产物（`:patch-tool` `main` + `:api` + `:core` + `:shim` 全部类 + `:patch:bakePatches` 资源；不含 `cli` 源集与离线 `patchJars`） | `runtimeOnly` | 运行期提供全部 LWJGL 2 API、预烘焙补丁（`BakedPatch`）与路由实现 |

### 5.1 宿主接入顺序

1. 在宿主类加载器**最上游**（任何 `org.lwjgl.**` 加载前，且早于 Mixin、AccessTransformer 及所有 ASM CoreMod）挂载 `LWJGLXTransformer`：

   ```java
   if (classBytes != null && LWJGLXTransformer.handles(internalName)) {
       return LWJGLXTransformer.transform(internalName, classBytes);
   }
   return classBytes;
   ```

2. 宿主主窗口与 OpenGL 上下文就绪后、任何 LWJGL 2 代码执行前注册 `WindowBridge`：

   ```java
   LWJGLX.setWindowBridge(new HostGlfwWindowBridge(mainWindowHandle, mainGlCapabilities));
   ```
