# 构建工具链与自动化校验体系（`build-logic`）

本文档定义 `build-logic` 的双端类图与双版本源基线底座、`@LWJGL2Api` 自动打标规范、生成/烘焙/报告任务契约，以及纳入 `./gradlew check` 的自动化校验门禁体系与端到端测试闭环。

> **导航**：[文档索引](README.md) | 关联专题：[架构总览](architecture.md) · [SHIM 策略](shim.md) · [调用规划](plan.md) · [PATCH 与合并引擎](patch.md) · [WindowBridge API](window.md) · [实施路线图](roadmap.md)

---

## 1. 双端类图与双版本源基线底座（`LWJGLClassGraphs` & `TypeResolver`）

所有分析、纯 ASM 生成、1:1 烘焙与校验任务统一收敛在 `build-logic`（`net.morphismmc.lwjglx.tooling.**`；涉及 `ClassPatcher` / `PatchApplier` 的任务经 `JavaExec` 子进程调用 `:patch-tool` 独立 `cli` SourceSet），通过 `@ServiceReference(LWJGLClassGraphs.SERVICE_NAME)` 共享 `LWJGLClassGraphs` `BuildService`：

1. **隔离的源/目标基线配置（`lwjglx.tooling`）**：
   - 声明源基线 `lwjgl2Api`（主基线 `2.9.4-nightly-20150209`，支持合并次基线 `2.9.1` 构成双版本 LWJGL 2 基线，覆盖 MC 1.7.10–1.12.2）与目标基线 `lwjgl3Api`（`3.4.3`），解析为 `lwjgl2ApiClasspath` / `lwjgl3ApiClasspath`（`isCanBeConsumed = false`），严禁 LWJGL 2 Jar 泄漏至 `:patch-tool`、`:api`、`:core` 或运行期类路径。
   - 双版本 LWJGL 2 基线合并追踪每个类与成员的 `origins` 及 `isSecondaryOnly`：`VENDOR` 判定跳过次基线独有方法体避免误杀，`origins` 作为 `@LWJGL2Api` 打标的唯一真源。
2. **共享内存类图服务（`LWJGLClassGraphs` & `ClassGraph`）**：
   - `LWJGLClassGraphs` 惰性持有源基线 `lwjgl2`、目标基线 `lwjgl3` 以及共享的 `typeResolver` 与默认 `lwjglDiff` 报告；每次构建各读取一次，支持 Multi-Release Jar（最高至 `META-INF/versions/21/`）与 First-Entry-Wins 遮蔽语义；所有消费任务经 `LWJGL2BaselineTask` / `LWJGL3TargetTask` 统一自动注入 `@Nested` 基线输入（含版本字符串 `@Input`）以保证构建缓存完备性。
   - 每张 `ClassGraph` 提供 `rawBytes`（防御性拷贝）、轻量结构树 `nodes`（`SKIP_CODE | SKIP_DEBUG`）、按需全量节点 `fullNode(name)`（保留指令与 `LocalVariableTable`）、双向引用图 `outgoingRefs`/`incomingRefs` 及拓扑拍平视图 `flattened`。
3. **纯 ASM `TypeResolver`（禁 `Class.forName`）**：
   - 通过 `ClassLoader.getPlatformClassLoader().getResourceAsStream("$internalName.class")` + ASM 解析 JDK 类型层级，提供 `TypeResolver.frameComputingWriter()` 在构建期为 `generateShims`/`generatePatches` 预计算 `V1_8` `StackMapTable`。

---

## 2. `@LWJGL2Api` 版本溯源自动打标规范

`core/src/main/java/net/morphismmc/lwjglx/LWJGL2Api.java` 定义 class-retention 版本溯源注解：

```java
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.TYPE, ElementType.CONSTRUCTOR, ElementType.METHOD, ElementType.FIELD})
public @interface LWJGL2Api {
    String[] value(); // 如 {"2.9.1", "2.9.4-nightly-20150209"}、{"2.9.4-nightly-20150209"} 或 {"2.9.1"}
}
```

- **源码禁手写**：`shim/src/main` 与 `patch/src/main` 手写源码中出现 `@LWJGL2Api` 直接报错阻断构建。
- **构建期统一写入**：由 `:shim:finalizeShims`、`:shim:generateShims` 与 `:patch:bakePatches` 从双版本 LWJGL 2 基线 `LWJGLClassGraphs` 读取类及各 `public`/`protected` 成员的 `origins`（去重、字典序）自动写入字节码。
- **豁免范围**：原 LWJGL 2 包级私有内部支撑类（`APIUtil`/`StateTracker`/`References`）、非公开内部类、`ContextCapabilities` 包级私有/私有 `REBIND` 函数指针字段及 `lwjglx$` 重命名私有成员不打标。

---

## 3. 生成、烘焙与诊断报告任务契约

> L0–L6 子项目分层拓扑图与 4 条防成环约束见 [architecture.md](architecture.md) §4。
> **中间目录分层约定**：`build/classes/` 归属源码编译链路（如 `shim/build/classes/java/main/`、`shim/build/classes/shims/`），`build/generated/` 归属工具生成链路（生成源码、ASM 字节码与预烘焙资源）；全部诊断与校验报告统一收敛在 `build/reports/lwjglx/` 下并采用小写短横线命名。

所有构建任务均声明 `@CacheableTask`（其中 `:shim:finalizeShims` 兼具门禁与打标输出职责，归入 §4 门禁表）：

| 任务名称 | 阶段 | 核心输入 (`@Input*`) | 主要输出 (`@Output*`) | 核心职责 |
| :--- | :--- | :--- | :--- | :--- |
| **`apiDiffReport`** | 基线诊断 | `lwjgl2ApiClasspath`, `lwjgl3ApiClasspath`, `packagePrefix` | `build/reports/lwjglx/api-diff.{md,json}` | 输出双端全量类与成员差异报告 |
| **`:core:generateConstantsSource`** | 常量生成 | `lwjgl2ApiClasspath` | `core/build/generated/sources/lwjgl2-constants/` | 生成 `net.morphismmc.lwjglx.generated.*` 只读查表常量源码供 `:core` 内部使用 |
| **`:shim:generateShims`** | 纯 ASM 生成 | `lwjgl2ApiClasspath`, `lwjgl3ApiClasspath`, `shim/src/main`（仅路径） | `shim/build/generated/shims/`, `shim/build/lwjglx/manual-shims.index`, `shim/build/reports/lwjglx/native-calls.md` | 写出 `manual-shims.index`，直出 `FORWARD`/`VENDOR`/`REBIND`/`CAPABILITIES`/`STUB` `V1_8` `.class`、打标 `@LWJGL2Api` 并汇总 `native-calls.md` |
| **`:shim:generatedShimsJar`** | 编译辅助 | `shim/build/generated/shims/` | `shim/build/libs/shim-*-generated-shims.jar` | 将自动生成的 Shim 字节码挂载至 `:shim`、`:patch`、`:test` 编译类路径 |
| **`:patch:generatePatches`** | 纯 ASM 生成 | `lwjgl2Baseline`, `lwjgl3ApiClasspath`, `patch/build/classes/java/main/` | `patch/build/generated/patches/`, `patch/build/lwjglx/raw-patches.index`, `patch/build/reports/lwjglx/planned-conversions.json` | 跳过手写覆盖签名，经 `CallPlanner` 输出 `V1_8` 委托 `.class`、缺失 `ConstantValue` 及不可规划异常桩 |
| **`:patch:bakePatches`** | 1:1 预烘焙 | `patch/build/classes/java/main/`, `patch/build/generated/patches/`, `raw-patches.index`, `lwjgl2ApiClasspath` | `patch/build/generated/baked-patches/lwjglx/patches/**`, `/lwjglx/patch.index` | 通过 `JavaExec` 调用 `:patch-tool` `cli` 源集执行 `ClassPatcher.bake` 1:1 烘焙 `BakedPatch`、打标 `@LWJGL2Api` 并写出 SHA-256 `digest` 清单 |
| **`problemsReport`** | 诊断报告 | 最终运行期类图（`EffectiveGraph`） | `build/reports/lwjglx/problems.md` | 纯诊断导出四类问题清单（不承担失败门禁断言） |
| **`scaffoldShim`**（按需） | 开发脚手架 | `lwjgl2ApiClasspath`, `--shim=<fqcn>` | `build/shim-skeletons/<pkg>/<Name>.java` | 从 LWJGL 2 字节码生成含字面量常量与方法桩的手写门面骨架 |
| **`patchJars`**（按需） | 离线工具 | `baked-patches`, `lwjgl3ApiClasspath`, `NOTICE` | `build/patched/lwjglx-patched-*.jar` | 本地离线预打补丁调试工具（不随 Maven 发布） |
| **`scanUsage`**（按需） | 模组扫描 | `-Pjars="a.jar;b.jar"`, `EffectiveGraph` | `build/reports/lwjglx/usage.md` | 扫描外部 Jar 引用与 `@Mixin` 目标，按 `SUPPORTED`/`STUB`/`GAP` 统计 |

---

## 4. 自动化校验门禁与端到端测试

校验与诊断任务遵循清晰的前缀分层规范：

- **`check*`**：静态源码与外部依赖环境检查（不依赖编译/生成产物）。
- **`verify*`**：字节码与语义门禁（消费编译/生成/烘焙产物，违规即阻断构建）。
- **`*Report`**：纯诊断报告导出（如 `apiDiffReport`、`problemsReport`，不阻断构建）。

以下全部门禁与端到端测试任务均纳入 `./gradlew check`：

> [!IMPORTANT]
> **Split-Package 合法性前提**：`:shim` 类直接以 `org.lwjgl.**` 包名打包在 `lwjglx.jar` 中，要求宿主运行在 Classpath / Legacy Module 模式下，且 LWJGL 3 所有 Jar 既无 `Sealed: true` 清单属性，也无数字签名（`META-INF/*.SF`/`*.DSA`/`*.RSA`/`*.EC`）。该前提由 `checkSplitPackage` 强制校验。

| 任务 | 类别 | 核心输入 | 输出产物 | 职责摘要 |
| :--- | :--- | :--- | :--- | :--- |
| **`checkSplitPackage`** | 静态检查 | `lwjgl3ApiClasspath` | `build/reports/lwjglx/split-package.txt` | 校验 LWJGL 3 Jar 未封包且未数字签名 |
| **`checkAnnotations`** | 静态检查 | 手写 `.java` 源码、`:patch-tool`/`:api`/`:core` 源码根 | `build/reports/lwjglx/annotation-policy.txt` | 校验 JSpecify/JetBrains 注解隔离与 `@NullMarked` 包约定 |
| **`:shim:finalizeShims`** | 门禁与打标 | `lwjgl2ApiClasspath`, `shim/build/classes/java/main/`, `shim/src/main` | `shim/build/classes/shims/` | 公开类反向 API 一致性校验并按 `origins` 写入 `@LWJGL2Api` |
| **`:patch:verifyPatches`** | 语义门禁 | `patch/build/classes/java/main/`, `patch/build/generated/patches/`, `raw-patches.index`, `lwjgl3ApiClasspath` | `patch/build/reports/lwjglx/patch-verification.txt` | 校验全部 Patch `.class` 注解、无状态与流式安全契约 |
| **`:patch:verifyConversions`** | 语义门禁 | `planned-conversions.json`, `lwjgl3ApiClasspath` | `patch/build/reports/lwjglx/conversions.txt` | 对照 LWJGL 3 `@NativeType` 复核参数与返回值转换 |
| **`verifyCoverage`** | 语义门禁 | `lwjgl2Api`/`lwjgl3Api`, `shim/build/classes/shims/`, `shim/build/generated/shims/`, `baked-patches`, `scope/known-gaps.txt`, `scope/reflective-members.txt` | `build/reports/lwjglx/coverage-gaps.txt` | 组装 `EffectiveGraph` 校验 100% 链接覆盖率与反射契约 |
| **`verifyStubs`** | 语义门禁 | `EffectiveGraph`, `scope/known-stubs.txt` | `build/reports/lwjglx/stubs.md` | 严格集合相等校验全部 `throws-only` 方法防退化 |
| **`verifyCapabilities`** | 语义门禁 | `EffectiveGraph` | `build/reports/lwjglx/capabilities.txt` | 扫描 `ContextCapabilities.<init>` 断言守护能力诚实原则 |
| **`:test`（含 `legacyFixture`）** | 端到端测试 | `:patch-tool` + `:api` + `:core` + `:shim` + `baked-patches` + `lwjgl3ApiClasspath` + `legacyFixture` | 测试报告 | 隔离 ClassLoader 挂载 `LWJGLXTransformer` 验证真实 LWJGL 2 字节码链接与执行 |

- **`build-logic:check`**：根 `./gradlew check` 同步触发 `build-logic` 的工具链单元测试（`ClassGraphTest`、`ClassGraphDifferTest` 等）与严格 `validatePlugins`。

### 4.1 静态环境与源码规范（`checkSplitPackage` / `checkAnnotations`）

- **`checkSplitPackage`**：扫描 `lwjgl3ApiClasspath` 所有 Jar 的 `META-INF/MANIFEST.MF`（主属性及 `org/lwjgl/` Per-Entry 属性）禁止 `Sealed: true`，并禁止存在 `META-INF/*.SF`/`*.DSA`/`*.RSA`/`*.EC` 签名文件。
- **`checkAnnotations`**：`org.jspecify.annotations.*` 独占空安全，`org.jetbrains.annotations.*` 独占语义契约；全局源码禁止 `org.jetbrains.annotations.Nullable`/`NotNull` 及通配符 `import org.jetbrains.annotations.*;`。`:patch-tool`/`:api`/`:core` 每个生产包必须包含 `@NullMarked package-info.java`，`org/lwjgl/**` 严禁出现 `package-info.java`。
- **编译器静态分析**：生产模块全部通过 `lwjglx.java-library` 开启 **Error Prone**，并通过 `lwjglx { javaVersion = ...; nullaway = ... }` DSL 声明目标版本与空安全检查：`:patch-tool`/`:api`/`:core` 设 `nullaway = true`（`OnlyNullMarked=true`、`JSpecifyMode=true`、`CheckContracts=true`、`CheckOptionalEmptiness=true`）；`:shim`/`:patch` 设 `nullaway = false`（避免 LWJGL 3.4.3 `@NullMarked` 误报）；`test`/`legacyFixture` 关闭 Error Prone。

### 4.2 `:shim:finalizeShims` 反向 API 一致性门禁

在 `:shim:compileJava` 之后门禁 `:shim` 全部公开类（包级私有类 `APIUtil`/`StateTracker`/`References` 及非公开内部类自动放行），输出至独立目录 `shim/build/classes/shims/`（绝不覆写 `shim/build/classes/java/main/`，确保增量与 `@CacheableTask` 合法）：

1. **超类与接口严格一致**：`superName == lwjgl2.superName` 且 `TreeSet(interfaces) == TreeSet(lwjgl2.interfaces)`。
2. **编译期常量双向一致**：LWJGL 2 每个公开 `ConstantValue` 必须类型与值完全匹配（缺失时日志输出可直接粘贴的 Java 字段声明）。
3. **零额外公开成员泄露**：禁止公开类声明 LWJGL 2 不存在的 `public`/`protected` 字段、构造器或方法（包级私有与 `private` 辅助合法允许，如 `ALCdevice`/`ALCcontext` 内置句柄缓存）。
4. **禁止源码手写 `@LWJGL2Api`**，由本任务按 §2 统一自动写入。

### 4.3 `:patch:verifyPatches` 与 `:patch:verifyConversions`

- **`:patch:verifyPatches`**（在 `bakePatches` 之前校验全部手写与生成 Patch `.class`）：
  1. Classfile 版本为 `V1_8`（`>= V1_7`）。
  2. 所有非内部类标注 `@Patch(Target.class)` 且与 `raw-patches.index` 一致（禁孤儿 `.class`），禁源码手写 `@LWJGL2Api`。
  3. 字段仅允许 `ACC_STATIC | ACC_FINAL` 且 `value != null` 的基本类型/`String` 常量，禁同目标跨 Patch 或与目标类撞名。
  4. `<clinit>` 仅允许空 `RETURN`；禁止 `ACC_NATIVE` / `ACC_ABSTRACT` 方法。
  5. 所有 `public`/`protected` `<init>` 必须标注 `@PatchConstructor`，通过 `ClassPatcher.findDelegationInit` 校验且无跨 Patch 冲突。
  6. 无 `@Replace` 非私有/非合成方法禁与目标类同签名；标注 `@Replace` 时目标类必须存在同签名；禁跨 Patch 公开方法撞名。
- **`:patch:verifyConversions`**（对照 LWJGL 3 `@NativeType` 复核）：
  - `ADDRESS`：目标 `long` 须具合法 `@NativeType`（非标量）；`pointerDepth >= 2` 仅允许 `PointerBuffer`；普通 `Buffer` 元素位宽须匹配 C 宽度（`void*` 除外）。
  - `TYPED_VIEW`/`BYTE_VIEW`/`RETYPE`：`TYPED_VIEW` 目标不得为标量；`RETYPE` 双方 Java 位宽相等且匹配 C 宽度。
  - `BYTE_SIZE_AND_ADDRESS`/`GL_TYPE*`/`INT_TO_FLOAT`：`BYTE_SIZE_AND_ADDRESS` 长度目标须带 `@NativeType`；`GL_TYPE*` 目标须属 `enumTypedefs`；`INT_TO_FLOAT` 目标不得为枚举。
  - `UNWRAP_HANDLE`：目标不得为 `GLenum`，C 类型与源包装类语义一致。

### 4.4 覆盖率、防退化、能力诚实断言与端到端验证

- **`verifyCoverage`**：通过 `:patch-tool` `cli` 源集经 `JavaExec` 对 `PATCH` 类执行 `PatchApplier.apply` 合并后，组装最终运行期类图（`EffectiveGraph`：`PASS` 取 `lwjgl3`；`SHIM` 取 `shim/build/classes/shims/` + `shim/build/generated/shims/`；`PATCH` 取真实合并后的字节码），对全部公开类/嵌套类执行 JVMS 链接可达性校验并断言 `actualGaps == knownGaps`（`scope/known-gaps.txt`），同时校验 `scope/reflective-members.txt` 登记的反射目标存在且非仅抛异常占位。
- **`verifyStubs`**：扫描 `EffectiveGraph` 中全部 `throws-only` 方法，与 `scope/known-stubs.txt` 执行严格集合相等校验（防未登记退化或陈旧条目残留），写出 `build/reports/lwjglx/stubs.md`。
- **`verifyCapabilities`**：扫描 `ContextCapabilities.<init>` 中的 `LDC "GL_*"` 指令，强制断言任何 `alwaysFalse` 或降级为 `STUB` 的扩展均未传入驱动扩展查询（守护能力诚实原则 Capability Honesty），写出 `build/reports/lwjglx/capabilities.txt`。
- **`problemsReport` / `scanUsage`**：`problemsReport` 基于 `EffectiveGraph` 纯导出 `build/reports/lwjglx/problems.md` 四类诊断清单（`NO_TARGET`、`Manual Method Body`、`Classes with Unvendorable Bodies`、`Capability flags that always read false`）；`scanUsage`（`./gradlew scanUsage -Pjars="path1.jar;path2.jar"`）按需扫描外部模组常量池引用、调用指令与 `@Mixin` 目标，按 `SUPPORTED`/`STUB`/`GAP` 输出频次统计至 `build/reports/lwjglx/usage.md`。
- **`:test`（含 `legacyFixture`）**：`src/legacyFixture` 以 `--release 8` 且**仅依赖 `lwjgl2ApiClasspath`** 编译生成真实 LWJGL 2 调用桩；`src/test`（JUnit 6）运行 `ClassPatcher` 单元测试，并通过挂载 `LWJGLXTransformer` 与 `baked-patches` 的隔离 ClassLoader 加载 `legacyFixture`，在 LWJGL 3 + Mock `WindowBridge` 下验证实际链接与运行时路由。
