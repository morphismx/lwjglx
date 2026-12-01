# 分阶段实施路线图（Roadmap）

> **关联专题**：[文档索引](README.md) | [架构总览与工程布局](architecture.md) | [SHIM 策略](shim.md) | [调用规划](plan.md) | [PATCH 与合并引擎](patch.md) | [WindowBridge API](window.md) | [构建与校验](build.md)

```mermaid
flowchart LR
    P1["Phase 1 (单版本源基线已完成)\nAPI 基线与类图差异分析"] --> P2["Phase 2\n多子项目骨架、patch-tool 与 :api"]
    P1 --> P3["Phase 3\n双版本源基线演进、规划器与纯 ASM 生成烘焙管线"]
    P2 --> P4["Phase 4\n:core 运行时、:shim 与 :patch"]
    P3 --> P4
    P4 --> P5["Phase 5\n自动化校验门禁闭环与端到端集成"]
```

---

## Phase 1：API 基线与类图差异分析（单版本源基线已完成）

- **交付物**：统一 `build-logic` Composite Build，包含精简的预编译插件与 `lwjglx { ... }` DSL（`lwjglx.java-base`、`lwjglx.java-library`、`lwjglx.tooling`）与工具链核心（`LWJGLClassGraphs`、`ClassGraph`、`ClassGraphDiffer`、`ApiDiffReportTask`、`./gradlew apiDiffReport`）。
- **已达成基线**：源基线 LWJGL `2.9.4-nightly-20150209`（507 公开类）对比目标基线 LWJGL `3.4.3`（1,009 公开类），确立 `PASS` (154) / `PATCH` (107) / `SHIM` (246) 三桶分类。

---

## Phase 2：多子项目骨架、静态分析约定、`:patch-tool` 与 `:api`

- **交付物**：
  1. 配置 `:patch-tool`、`:api`、`:core`、`:shim`（单源集 `main`）、`:patch`（全生产模块通过 `lwjglx { javaVersion = 8 }` 统一输出 `--release 8`）与根项目 `:`（`legacyFixture` `--release 8`、`test` Java 21）的单向 DAG（`:patch-tool -> :api -> :core -> :shim -> :patch -> :`），接入 `lwjglx.java-library`（Error Prone）并通过 `lwjglx { nullaway = true/false }` 控制 NullAway（`:patch-tool`/`:api`/`:core` 开启）及双构件发布（`:api:jar` 含 `:patch-tool` -> `lwjglx-api`，根 `:jar` -> `lwjglx`）。
  2. 实现 `:patch-tool`（`net.morphismmc.lwjglx.patchtool`：`@Patch`、`@Replace`、`@PatchConstructor`、`@PatchStamp`、`StampCodec`、`ClassPatcher.bake`（`lwjglx$` 重命名、`$Super` 哨兵、`@LWJGL2Api` 版本溯源、SHA-256 `digest`）、`ClassPatcher.merge`（`@PatchStamp` `O(1)` 幂等 + 单遍 `ClassWriter(reader, 0)`、超类恢复、`findDelegationInit` 数据流）与 `PatchApplier`）。
  3. 实现 `:api`（`net.morphismmc.lwjglx.api`：`LWJGLX`、`LWJGLXTransformer` 与 `WindowBridge` 完整契约：`SharedContext`、`VideoMode`、`ContextRequest`、`ContextResult`、`KeyEvent`、`MouseEvent`、`PhysicalKey`、`MouseButton`）。
- **验收标准**：`ClassPatcherTest` 覆盖所有烘焙、合并、冲突阻断、数据流与幂等分支并全部通过。

---

## Phase 3：双版本 LWJGL 2 基线演进、规划器与纯 ASM 生成烘焙管线（`build-logic`）

- **交付物**：
  1. `lwjglx.tooling` 与 `ClassGraph` 支持双版本 LWJGL 2 基线合并（`2.9.4-nightly ∪ 2.9.1`，追踪 `origins` 与 `isSecondaryOnly`）、惰性 `fullNode`、`TypeResolver`（`PlatformClassLoader` + ASM，零 `Class.forName`）及 `frameComputingWriter()`。
  2. `net.morphismmc.lwjglx.tooling.plan` 规划器（对外契约 `CallPlan`、`CallPlanner` + 内部 4 阶段管线 `plan.pipeline`：`CandidateResolver`、`TargetMetadataReader`、`CType`、`CallMatcher`、`ParamRules`、`CallGuardDetector`）。
  3. `:patch-tool` 新增独立 `cli` SourceSet（与 `main` 及发布包隔离）提供烘焙/合并/离线打补丁 CLI 入口；`net.morphismmc.lwjglx.tooling.generate` 生成与烘焙套件（`:core:generateConstantsSource`、`:shim:generateShims` + `:shim:generatedShimsJar`、`:shim:finalizeShims` + `scaffoldShim`、`:patch:generatePatches`、`:patch:bakePatches` 及离线 `patchJars`），涉及 `ClassPatcher`/`PatchApplier` 的任务通过 `JavaExec` 调用 `:patch-tool` `cli` 源集。
- **验收标准**：
  `./gradlew checkSplitPackage :core:generateConstantsSource :shim:generateShims :shim:generatedShimsJar :shim:compileJava :shim:finalizeShims :patch:compileJava :patch:generatePatches :patch:verifyPatches :patch:bakePatches` 全链路通过。

---

## Phase 4：纯运行时引擎（`:core`）、手写 `:shim` 与 `:patch`

- **交付物**：
  1. **`:core`**（`core/src/main/java/net/morphismmc/lwjglx/`，独占根包，开 NullAway）：`@LWJGL2Api`（`RetentionPolicy.CLASS`，`String[] value()`）与运行时支撑（`ALState`、`BufferBounds`、`DebugCallbacks`、`GLClientArrays`、`GLNativeDispatch`、`KeyMappings`、`NativeViews`、`PointerBuffers`）。
  2. **`:shim`**（`shim/src/main/java/org/lwjgl/`）：`MANUAL` LWJGL 2 公开门面（含内置包级私有静态句柄缓存的 `ALCdevice`/`ALCcontext`；`EFX10` 改由 `FORWARD` 生成）及原 LWJGL 2 包级私有支撑（`APIUtil`、`StateTracker`、`References`）。
  3. **`:patch`**（`patch/src/main/java/org/lwjgl/`）：`BufferUtilsPatch`、`PointerBufferPatch`、OpenAL Patch、`GLChecksPatch` 及 `GL11Patch`..`GL45Patch` 等非平凡语义 Patch。
- **验收标准**：`:core:compileJava`、`:shim:finalizeShims` 与 `:patch:compileJava` 零错误通过，Mock `WindowBridge` 窗口/输入/坐标转换与 `PointerBuffer` 测试通过。

---

## Phase 5：自动化校验门禁闭环与端到端集成测试

- **交付物**：
  1. `net.morphismmc.lwjglx.tooling.verify` 全套门禁与诊断报告：静态检查（`checkSplitPackage`、`checkAnnotations`）、语义门禁（`:patch:verifyPatches`、`:patch:verifyConversions`、`verifyCoverage`、`verifyStubs`、`verifyCapabilities`）、纯诊断报告（`problemsReport`）及按需 `scanUsage`，全部报告统一输出至 `build/reports/lwjglx/`。
  2. 根项目 `src/legacyFixture`（仅依赖 `lwjgl2Api`）+ `src/test`（`LWJGLXTransformer` 隔离类加载器 + LWJGL 3 + Mock `WindowBridge`）。
- **验收标准**：`./gradlew check` 全绿通过，`verifyCoverage` 未登记链接缺口为 **0**。
