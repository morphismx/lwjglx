# `PATCH` 字节码补丁与合并引擎

本文档定义 **107** 个 `PATCH` 类的破坏性变更分类、保守 `MANUAL` 边界、1:1 预烘焙流程，以及运行期 `LWJGLXTransformer` / `PatchApplier` / `ClassPatcher`（`patch-tool`）的字节码安全契约。构建期方法路由与参数转换规划详见 [plan.md](plan.md)。

> **导航**：[文档索引](README.md) | 关联专题：[架构总览](architecture.md) · [SHIM 策略](shim.md) · [调用规划](plan.md) · [WindowBridge API](window.md) · [构建与校验](build.md) · [实施路线图](roadmap.md)

---

## 1. `PATCH` 类的 6 类破坏性变更

107 个 `PATCH` 类中共有 **741** 个移除方法与 **512** 个签名变更方法（合计 **1,253** 个不兼容入口），归为 6 类变更：

1. **移除的方法（741）**：LWJGL 2 将带 C 类型后缀的函数（如 `glFogfv`）折叠为无后缀重载（`glFog`），LWJGL 3 恢复严格后缀命名。
2. **同名但签名变更的方法（512）**：含隐式 `GLenum type`/`stride` 参数（`glVertexPointer`）、输出 Buffer 改为标量返回（`glGetInteger`/`alGetFloat`）、句柄包装退化为 `long`（`alcOpenDevice`/回调），以及 `PointerBuffer` 继承 `CustomBuffer<PointerBuffer>` 导致的协变返回擦除。
3. **移除的构造器（3）**：`BufferUtils()`（LWJGL 3 为 `private`）及 `PointerBuffer(int)`、`PointerBuffer(ByteBuffer)`。
4. **移除的超类关系（5）**：`ARBFragmentProgram`/`ARBVertexProgram`（原继承 `ARBProgram`）与 `ARBPixelBufferObject`/`ARBVertexBufferObject`/`EXTPixelBufferObject`（原继承 `ARBBufferObject`）在 LWJGL 3 中改为直接继承 `java/lang/Object`。
5. **字段变更（移除 219 / 类型变更 30 / 常量值变更 5）**：
   - 219 个移除字段中，**215** 个 `public static final` 编译期常量（`ConstantValue`）由 `ClassPatcher` 直接注入字段表；剩余 **4** 个 `PointerBuffer` 受保护实例字段（`pointers`、`view`、`view32`、`view64`）不得破坏 `CustomBuffer` 实例布局，登记在 `scope/known-gaps.txt`。
   - **30** 个类型变更字段全为 `NVPathRendering` 常量（`int -> byte`）；JVM 字段以 `(name, desc)` 区分，可安全注入原 `I` 描述符 `ConstantValue` 字段以兼容动态/反射读取。
6. **可见性收窄的同名同签名方法**：如 `AL.destroy()` 在 LWJGL 3 中降为包级私有，字节码合并时须以 `@Replace` 升级为 `public`。

> [!NOTE]
> 上述移除方法（741）与签名变更方法（512）在构建期统一送入调用规划与字节码生成流程直出 `V1_8` 委托方法；完整的后缀展开规则、安全护栏、转换矩阵与消歧规范见 [plan.md](plan.md)。

---

## 2. 保守性边界、四大 `MANUAL` 案例与协同烘焙

> [!CAUTION]
> 凡需猜测字符编码、输出容量、对象缓存一致性、上下文全局状态或非平凡语义变更的方法，必须标记为 `MANUAL`，由 `patch/src/main/java/org/lwjgl/**` 手写实现。

### 2.1 四大典型 `MANUAL` `@Patch`

1. **`PointerBufferPatch`**：`@Patch(PointerBuffer.class) public final class PointerBufferPatch extends CustomBuffer<PointerBuffer>`，以 `@PatchConstructor` 委托 `PointerBuffers.allocate` 与 `super(address, source, -1, 0, rem/POINTER_SIZE, rem/POINTER_SIZE)`，并补齐强转 `(PointerBuffer) super.clear()`/`flip()`/`position(int)`/`limit(int)`/`reset()`/`rewind()` 桥接方法。
2. **OpenAL Patch（`ALPatch`、`AL10Patch`、`ALC10Patch`）**：配合 `:core` `ALState` 与 `:shim` `ALCdevice`/`ALCcontext` 包级静态 `wrap`/`invalidate` 缓存（见 [shim.md](shim.md) §2）维护句柄包装身份一致性；`ALPatch` 提供 `create`/`isCreated` 与 `@Replace public static void destroy()`。
3. **调试回调与信息日志（`ARBDebugOutput`/`KHRDebug`/`ARBShaderObjects`/`GL20`）**：`glDebugMessageCallback*` 提取 `CallbackI` 存入 `:core` `DebugCallbacks` 防 GC 释放野指针后转发 `(callbackI, 0L)`；`glGetInfoLogARB`/`glGetShaderInfoLog` 由手写控制 `ByteBuffer` 分配与编码截取。
4. **客户端顶点数组 GC 保活（`GL11`/`GL14`/`GL20` `gl*Pointer`）**：未绑定 VBO 时驱动延迟至绘制期解引用缓冲地址，转发前调用 `GLClientArrays.keep(slot, buffer)` 在 `ThreadLocal` 槽位保活防 `Cleaner` 提前释放。

### 2.2 协同烘焙流水线

1. **手写源码**：`patch/src/main/java/org/lwjgl/<pkg>/<Target>Patch.java` 标注 `@Patch(Target.class)`，以 `--release 8` 编译至 `patch/build/classes/java/main/`。
2. **自动生成**：`:patch:generatePatches` 跳过手写已覆盖签名 `(name, params)`，其余由 `DelegatingMethodEmitter` + `TypeResolver.frameComputingWriter()` 生成 `V1_8` `__LWJGLXGen_<Target>.class` 至 `patch/build/generated/patches/`（不可规划者生成抛异常桩），并输出烘焙前 N:1 原始索引 `patch/build/lwjglx/raw-patches.index`。
3. **1:1 预烘焙**：通过 `:patch:verifyPatches` 后，`:patch:bakePatches` 经 `JavaExec` 调用 `:patch-tool` 独立 `cli` SourceSet 中的 `ClassPatcher.bake`（**`MANUAL` 永远排在生成类之前**，未声明重叠签名直接阻断），输出唯一规范化**预烘焙补丁（`BakedPatch`）** `patch/build/generated/baked-patches/lwjglx/patches/<target>.class` 与 SHA-256 `digest` 清单 `/lwjglx/patch.index`（格式 `<internalName>=<64位SHA-256>`）。

---

## 3. 运行期合并引擎（`LWJGLXTransformer` / `PatchApplier` / `ClassPatcher`）

运行期首次加载 107 个 `PATCH` 类时，由 `:api` 中的 `LWJGLXTransformer` 与 `patch-tool`（`net.morphismmc.lwjglx.patchtool`）中的 `PatchApplier`、`ClassPatcher` 执行幂等校验与单遍流式合并：

```mermaid
sequenceDiagram
    participant Loader as Host ClassLoader
    participant Trans as LWJGLXTransformer
    participant Res as /lwjglx/patches/**
    participant Patcher as ClassPatcher.merge

    Note over Res: 构建期 bakePatches 1:1 预烘焙<br/>BakedPatch .class + SHA-256 patch.index

    Loader->>Trans: handles(name)
    Trans-->>Loader: true (前缀过滤 + O(1) 查表)
    Loader->>Trans: transform(name, lwjgl3Bytes)
    Trans->>Res: PatchApplier 懒加载并缓存 BakedPatch
    Res-->>Trans: bakedBytes + expectedDigest
    Trans->>Patcher: merge(name, lwjgl3Bytes, bakedBytes, expectedDigest)
    Note over Patcher: 1. 校验 @PatchStamp(digest) 幂等戳<br/>2. 单遍 ClassWriter(reader, 0) 合并成员<br/>3. 按需恢复超类并写入新 @PatchStamp
    Patcher-->>Trans: patchedBytes
    Trans-->>Loader: patchedBytes
```

### 3.1 `LWJGLXTransformer` 与 `PatchApplier` 运行时契约

1. **惰性解析索引**：初始化时加载 `/lwjglx/patch.index` 为不可变 `Map<String, String>`（`internalName -> SHA-256 digest`）。
2. **`O(1)` 零分配过滤**：`handles(name)` 先短路检查 `name != null && name.startsWith("org/lwjgl/")`，再查索引表。
3. **纯字节流加载**：`PatchApplier`（位于 `patch-tool`，同时供 `LWJGLXTransformer`、`:verifyCoverage` 与 `patchJars` 复用）通过 `getResourceAsStream("/lwjglx/patches/" + internalName + ".class")` 读取并缓存预烘焙补丁（虚设所有者 `net/morphismmc/lwjglx/patch/baked/<target>`），严禁对补丁类调用 `Class.forName`/`loadClass`。
4. **转换链最高优先级**：宿主必须将 `LWJGLXTransformer` 挂载在 SpongePowered Mixin、AccessTransformer 及所有 ASM CoreMod 之前，确保 `@Mixin(GL11.class)` 等看到完整的已合并字节码。

### 3.2 `ClassPatcher` 七大字节码安全契约

1. **单遍流式 `ClassWriter(reader, 0)`（禁用 `COMPUTE_FRAMES`/`COMPUTE_MAXS`）**：杜绝类加载期 `Class.forName` 重入死锁与 `ClassCircularityError`。所有输入补丁均为构建期预计算完整 `StackMapTable` 的 `V1_8` 字节码；`merge` 校验目标类版本 `>= V1_7`，通过单次 `SimpleRemapper(bakedOwner, targetInternalName)` 同步更新 `FrameNode` 后单遍透传。
2. **`@PatchStamp` 三态幂等与无状态常量约束**：
   - `StampCodec` 读取类头不可见 `@PatchStamp(digest)`：`UNSTAMPED` 正常合并并写戳；`MERGED`（`digest == expectedDigest`）`O(1)` 原样返回；`STALE`（`digest != expectedDigest`）抛 `IllegalStateException`。
   - 禁止非平凡 `<clinit>`（仅允许空 `RETURN`，禁止 `assert`、`switch (enum)`）；仅允许携带非空 `ConstantValue`（基本类型或 `String`）的 `static final` 字段；可变状态统一沉入 `:core` `net.morphismmc.lwjglx.*` 按需 `INVOKESTATIC` 访问。
3. **显式 `@PatchConstructor` 与 `uninitializedThis` 数据流分析**：仅标注 `@PatchConstructor` 的 `<init>` 参与注入；`ClassPatcher.findDelegationInit` 追踪 `uninitializedThis` 捕获首个委托 `INVOKESPECIAL <init>`（`this(...)` 重映射为 `targetName.<init>`，`super(...)` 经 `superConstructorExists` 校验后保留），支持流式替换目标同签名构造器。
4. **`lwjglx$` 私有/合成重命名与 `@LWJGL2Api` 打标**：`bake` 校验目标匹配与无状态后，将所有 `ACC_PRIVATE`/`ACC_SYNTHETIC` 成员（`<init>`/`<clinit>` 除外）重命名为 `lwjglx$<name>` 并折叠自引用至 `bakedOwner`；同时通过 `memberApiVersions` 回调按双版本 LWJGL 2 基线 `origins` 为公开/受保护成员写入 `@LWJGL2Api`（保持 `patch-tool` 与 `:core` 零耦合且 SHA-256 `digest` 确定性可复现，规范见 [build.md](build.md) §2）。
5. **显式 `@Replace` 契约与撞名零容忍**：

   | 成员与注解 | 目标类已存在同签名 | 目标类不存在同签名 | 典型场景 |
   | :--- | :--- | :--- | :--- |
   | **普通新增方法（无 `@Replace`）** | 抛 `IllegalStateException`（构建期拦截） | 追加 | 缺失重载与签名变更方法 |
   | **`@Replace` 方法** | 丢弃原实现并替换 | 抛 `IllegalStateException`（构建期拦截） | 可见性升级（`AL.destroy()`）、状态钩子 |
   | **`ConstantValue` 常量字段** | 抛 `IllegalStateException` | 追加至字段表 | 215 个缺失常量 + 30 个 `I` 描述符常量 |

6. **`$Super` 调用哨兵**：`bake` 重映射前将指向 Patch `superName` 的非 `<init>` `INVOKESPECIAL`（如 `super.clear()`）改写为 `$Super`；`merge` 拿到真实 `targetSuperName` 后精确还原。
7. **无状态工具类超类恢复**：当 `BakedPatch` 携带 `restoredSuperName`（`ARBProgram`/`ARBBufferObject`）且目标原 `superName` 为 `java/lang/Object` 时，`merge` 流式替换 `superName`，并将原 `<init>` 中指向 `java/lang/Object.<init>()V` 的 `INVOKESPECIAL` 同步改写为 `restoredSuperName`。

---

## 4. 可选离线预打补丁工具（`patchJars`）

`patchJars` 仅用于无类加载转换器环境或本地调试（产物 `build/patched/lwjglx-patched-*.jar` **不随 Maven 发布**）：

- 复用 `PatchApplier` 生成确定性（固定时间戳、字典序、剥离原签名、写入 `LWJGLX-Patched` Manifest 与 `NOTICE`）离线 Jar；
- 支持 Multi-Release Jar（基础条目按 Java 8 解析超类构造器，`META-INF/versions/<release>/` 按对应版本视图解析）；
- 产物 `.class` 已带 `@PatchStamp(digest)`，放回挂载 `LWJGLXTransformer` 的宿主时 `merge` 在 `O(1)` 命中 `MERGED` 直接跳过。
