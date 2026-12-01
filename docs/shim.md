# `SHIM` 类的六级实现策略

本文档定义 LWJGL 3 已移除的 **246** 个 `SHIM` 类（`org.lwjgl.**`）的分级判定模型、手写边界、旧扩展字节码重绑与 `ContextCapabilities` 合成规范。

> **导航**：[文档索引](README.md) | 关联专题：[架构总览](architecture.md) · [PATCH 与合并引擎](patch.md) · [WindowBridge API](window.md) · [构建与校验](build.md) · [实施路线图](roadmap.md)

---

## 1. 六级递进判定模型

`:shim:generateShims` 与 `:shim:finalizeShims` 按以下优先级从高到低判定全部 246 个 `SHIM` 类，统一输出 Java 8 (`V1_8`) 字节码，并由构建期按双版本 LWJGL 2 基线 `origins` 自动写入 `@LWJGL2Api`（打标规范与 `:shim:finalizeShims` 反向一致性门禁见 [build.md](build.md) §2、§4.2）：

```mermaid
flowchart TD
    S["SHIM 类 (246 个)"] --> C1{"1. 有手写实现?"}
    C1 -->|"是"| M["MANUAL<br/>手写门面 + finalizeShims"]
    C1 -->|"否"| C2{"2. 命中转发映射?"}
    C2 -->|"是"| F["FORWARD<br/>ASM 自动转发至 LWJGL 3"]
    C2 -->|"否"| C3{"3. 闭包自包含?"}
    C3 -->|"是"| V["VENDOR<br/>原样提取 LWJGL 2 .class"]
    C3 -->|"否"| C4{"4. 旧 GL 扩展可重绑?"}
    C4 -->|"是"| R["REBIND<br/>native 重绑至 JNI / libffi"]
    C4 -->|"否"| C5{"5. ContextCapabilities?"}
    C5 -->|"是"| Y["CAPABILITIES<br/>ASM 合成 ContextCapabilities"]
    C5 -->|"否"| P["STUB<br/>生成抛异常占位类"]
```

---

## 2. 一级：手写核心门面（`MANUAL`）

手写源码位于 `:shim` 单一 `main` 源集（`shim/src/main/java/org/lwjgl/**`），直接声明 `public static final` 字面量常量（不引入额外 `*Constants` 接口；按需可用 `./gradlew scaffoldShim --shim=<fqcn>` 生成骨架，内部查表常量由 `:core:generateConstantsSource` 生成至 `net.morphismmc.lwjglx.generated.*`）。

| 包 | 类名 | 实现要点 |
| :--- | :--- | :--- |
| `org.lwjgl` | `Sys` | `getTime()` 基于 `System.nanoTime()`、`getTimerResolution()` 返回 `1000L`、`getVersion()` 返回 `"2.9.4"`、`openURL` 委托桌面/系统命令、`initialize()` 空操作 |
| | `MemoryUtil` | 委托 `org.lwjgl.system.MemoryUtil`（`memAddress*`/`memASCII`/`memUTF8`/`memUTF16`），补齐 `getAddress0(Buffer)`、`getAddress(ByteBuffer, int)` 等全部 42 个重载 |
| | `BufferChecks` | 复现 26 个校验方法（`checkBufferSize`/`checkDirect`/`checkNullTerminated`/`checkFunctionAddress` 等），保持异常类型一致 |
| | `LWJGLUtil` | 经 `org.lwjgl.system.Platform.get()` 映射 `PLATFORM_WINDOWS` (3)、`PLATFORM_LINUX` (1)、`PLATFORM_MACOSX` (2)；提供 `log(CharSequence)` |
| | `PointerWrapperAbstract` | 实现 `PointerWrapper`，持有 `protected final long pointer`，实现 `getPointer`/`isValid`/`checkValid`/`equals`/`hashCode`/`toString` |
| `org.lwjgl.opengl` | `Display`, `DisplayMode` | 对接 [WindowBridge](window.md)；`update()` 串联 `swapBuffers()` 与 `processMessages()`（`bridge.pump()` + 拉取输入），`sync(fps)` 高精度休眠与自旋 |
| | `GLContext` | `ThreadLocal<ContextCapabilities>`；当前线程绑定上下文时惰性构造，`useContext` 触发 `GL.createCapabilities()` 并刷新缓存 |
| | `PixelFormat`, `ContextAttribs`, `PixelFormatLWJGL` | 不可变/链式配置值对象，`Display.create` 时前置拦截过时遗留特性并转换为 `ContextRequest`（见 [window.md](window.md) §4.3） |
| | `Drawable`, `DrawableGL`, `SharedDrawable`, `Pbuffer` | `SharedDrawable` 包装 `WindowBridge.createSharedContext()` 供工作线程绑定；`Pbuffer` 委托共享离屏上下文并声明全部 17 个公开常量 |
| | `GLSync` | 继承 `PointerWrapperAbstract`，包装 LWJGL 3 `GL32.glFenceSync` 返回的 `long` 句柄 |
| | `AMDDebugOutputCallback`, `ARBDebugOutputCallback`, `KHRDebugCallback` (+ `$Handler`) | 继承 `PointerWrapperAbstract`，包装 LWJGL 3 `GLDebugMessage*Callback`，经 `memUTF8(message, length)` 解码并分发至 `Handler.handleMessage` |
| | `Util` | `checkGLError()` 调 `GL11.glGetError()` 非 0 时抛 `OpenGLException`；提供 `translateGLErrorString(int)` |
| `org.lwjgl.input` | `Keyboard` | 声明全部 136 个 `KEY_*` 常量；消费 `bridge.pollKeyEvent()`，经 `:core` `KeyMappings` 将 LWJGL 2 键码映射至 `PhysicalKey` 查询 `bridge.keyDown` |
| | `Mouse` | 消费 `bridge.pollMouseEvent()`、`consumeMouseDeltaX/Y()` 与 `consumeMouseWheel()`，执行左上角 -> 左下角坐标系翻转与滚轮 `×120` 换算（见 [window.md](window.md) §4.1） |
| | `Cursor`, `Controller`, `Controllers` | `Cursor` 维护句柄与尺寸约束；`Controllers` 提供安全无手柄空集合 |
| `org.lwjgl.openal` | `ALCcontext`, `ALCdevice` | 包装 `final long device`/`context`；内置包级私有静态 `wrap(long)`/`invalidate(long)` 与 `private static` 并发缓存（与 `:core` `ALState` 联动），供同包 `:patch` 维持实例身份一致 |
| | `EFXUtil`, `Util` | `EFXUtil` 读取 `ALState` 并直调 LWJGL 3 `ALC10.alcIsExtensionPresent` 实现探测（`EFX10` 走 `FORWARD`） |
| `org.lwjgl.util.glu` | `GLU`, `Project`, `MipMap`, `Quadric`, `Sphere`, `Cylinder`, `Disk`, `PartialDisk`, `Registry`, `Util` | 矩阵、二次曲面绘制与软件 MipMap 中的 `GL11` 调用全部直调 LWJGL 3 原生签名 |

---

## 3. 二级与三级：自动转发（`FORWARD`）与原样提取（`VENDOR`）

### 3.1 `FORWARD`：并入核心或更名扩展的自动转发

复用 `DelegatingMethodEmitter`（剥离厂商后缀 + 完整 `CallPlanner`）直出 `V1_8` `.class`，复制原类全部公开 `ConstantValue` 字段，并纳入 `ContextCapabilities` 的 `serviced` 集合：

| LWJGL 2 移除类 | LWJGL 3 目标类 | 说明 |
| :--- | :--- | :--- |
| `org.lwjgl.opengl.AMDMultiDrawIndirect` | `org.lwjgl.opengl.GL43` | 剥离 `AMD` 后缀转发多重间接绘制 |
| `org.lwjgl.opengl.EXTDrawRangeElements` | `org.lwjgl.opengl.GL12` | 剥离 `EXT` 后缀转发 `glDrawRangeElements` |
| `org.lwjgl.opengl.ATIDrawBuffers` | `org.lwjgl.opengl.GL20` | 剥离 `ATI` 后缀转发 `glDrawBuffers` |
| `org.lwjgl.opengl.EXTMultiDrawArrays` | `org.lwjgl.opengl.GL14` | 剥离 `EXT` 后缀转发 `glMultiDrawArrays` |
| `org.lwjgl.openal.EFX10` | `org.lwjgl.openal.EXTEfx` | 复制 477 个常量并转发 39 个方法至 `EXTEfx` |

### 3.2 `VENDOR`：自包含闭包原样提取

对无 `native` 方法且传递引用闭包完全自包含的 LWJGL 2 类，直接从 `lwjgl2.rawBytes` 提取并打标 `@LWJGL2Api`：

- **典型覆盖**：`org.lwjgl`（`LWJGLException`, `LWJGLUtil$TokenFilter`, `PointerWrapper`）、`org.lwjgl.util.vector`（全包 16 类）、`org.lwjgl.util`（`Color`, `Point`, `Dimension`, `Rectangle`, `Readable*`/`Writable*`, `Renderable`, `XPMFile`）、`org.lwjgl.util.glu.tessellation`（全套细分器与内部辅助类，以及 `org.lwjgl.util.glu` 中纯接口/回调类如 `GLUtessellator`/`GLUtessellatorCallback*`；`glu` 其余 10 个核心类归一级 `MANUAL`）、各子包 `*Exception` 与纯常量扩展类。
- **不动点淘汰判定**：
  1. 初始候选为 `org/lwjgl/**` 中未出现在 `lwjgl3`、`MANUAL`、`FORWARD`、`REBIND` 的类（含包级私有内部辅助类），剔除主基线含 `native` 方法或显式排除的类。
  2. 迭代淘汰 `outgoingRefs` 中存在不可达目标的类，直至收敛；目标在以下任一条件成立时视为运行期可达：(a) 非 `org/lwjgl/` 前缀（JDK 标准库）；(b) 属于当前候选集或 `MANUAL`/`FORWARD`/`REBIND`；(c) 存在于 `lwjgl3` 且被访问成员在 `lwjgl3.flattened` 或已规划可生成的 `PATCH` 中存在且可见。
  3. 双版本 LWJGL 2 基线合并时跳过 `isSecondaryOnly` 方法体引用检查，并排除外层类未入选的孤立嵌套类。

---

## 4. 四级：旧版 OpenGL 扩展字节码重绑（`REBIND`）

`org.lwjgl.opengl` 被移除的 **70+ 个旧版 GL 扩展类**（如 `ARBBufferObject`、`ARBProgram`、`ARBGpuShaderFp64`、`ARBVertexAttrib64bit`、`ATI*`、`EXTGpuShader4`、`EXTVertexShader`、`NVFragmentProgram`、`NVGpuShader5`、`NVVertexProgram` 等）保留了完整的 Java 包装逻辑，仅底层 `static native` 入口失去原生库支撑。

### 4.1 零重映射内部支撑

以原包名原类名实现 4 个内部支撑类，彻底消除 `ClassRemapper` 重映射（前 3 个包级私有类在 `finalizeShims` 中自动放行且不打 `@LWJGL2Api`）：

| 内部支撑类 | 落位 | 设计约束 |
| :--- | :--- | :--- |
| `org.lwjgl.opengl.APIUtil` | `:shim`（包级私有） | 仅实现 `REBIND` 所需的 8 个临时缓冲/编码方法，基于 `ThreadLocal`，脱离 `ContextCapabilities` |
| `org.lwjgl.opengl.StateTracker` | `:shim`（包级私有） | `bindBuffer` 为 No-op（禁止与 LWJGL 3 `GL15.glBindBuffer` 产生 VBO 状态分裂）；`getReferences(caps)` 返回 `ThreadLocal<References>` |
| `org.lwjgl.opengl.References` | `:shim`（包级私有） | 仅保留 `REBIND` 访问的 4 个 `Buffer` 槽位（`EXT_fog_coord_*`、`EXT_vertex_shader_*`、`EXT_vertex_weighting_*`、`glVertexAttribPointer_buffer[]`），构造期不调 `glGetInteger` |
| `org.lwjgl.opengl.GLChecks` | `:patch`（`@Patch(GLChecks.class)`） | 向 LWJGL 3 包级私有 `final class GLChecks` 注入 7 个 `public static` 方法：1 个 `calculateImageStorage` 纯数学计算 + 6 个 `ensure*BOenabled/disabled`（默认 No-op，`-Dlwjglx.glChecks=true` 时查 `GL11.glGetInteger`） |

### 4.2 `native` 方法体合成与收敛淘汰

清除 `ACC_NATIVE` 并保留原 Java 包装方法，针对全部 319 个带末尾 `long function_pointer` 的 GL `native` 方法按 4 种模式合成方法体：

1. **直接匹配 `org.lwjgl.system.JNI`（297 / 319，93.1%）**：索引 LWJGL 3 `JNI`（1,327 入口）时**必须剔除方法名含 `N`（`CLong`）的入口**（Windows 64 位 LLP64 下 `N` 为 32 位，统一使用 `P`/`J` 表示 64 位 `long`）；允许 C ABI `B`/`Z` 宽化为 `I` 后二次匹配，直接发射 `INVOKESTATIC org/lwjgl/system/JNI.callXxx`。
2. **`MapBuffer` 内存映射返回 `ByteBuffer`（2 个）**：匹配 `ARBBufferObject.nglMapBufferARB` 与 `ATIMapObjectBuffer.nglMapObjectBufferATI`；先调 `JNI.call...P` 获取 `long address`，再委托 `:core` `GLNativeDispatch.mapped(address, length, old_buffer)`。
3. **`GetPointerv` 指针出参返回 `ByteBuffer`（3 个）**：精确匹配 `(IIJJ)Ljava/nio/ByteBuffer;`（`ARBBufferObject.nglGetBufferPointervARB`、`EXTVertexShader.nglGetVariantPointervEXT`、`NVVertexProgram.nglGetVertexAttribPointervNV`）；底层 C 原型为 `void glGet*Pointerv(GLenum, GLenum, GLvoid **params)`，必须路由至 `GLNativeDispatch.getPointerv(target, pname, resultSize, functionPointer)`（栈上分配 1 槽 `PointerBuffer` + `memByteBufferSafe`），严禁误按返回 `void*` 调用导致 `SIGSEGV`。
4. **构建期静态索引 `libffi` 兜底（<= 9 个）**：`generateShims` 为剩余描述符分配连续 `cifId` 并写出 `/lwjglx/ffi-descriptors.txt`；方法体将前 `N - 1` 个参数装箱为 `long[]`（浮点用 `floatToRawIntBits`/`doubleToRawLongBits`）调用 `GLNativeDispatch.ffi(functionPointer, cifId, args)`，运行期直查预构建定长 `FFICIF[] CIF_TABLE`。

**不动点淘汰**：对 `REBIND` 候选类执行类/字段/方法引用闭环校验，存在悬空引用者（如 `NVVideoCaptureUtil`）迭代移出并降级为六级 `STUB`；最终存活类的全部 `GETFIELD ContextCapabilities.<funcName>:J` 交由第五级 `CAPABILITIES` 合成。

---

## 5. 五级：动态合成 `ContextCapabilities`（`CAPABILITIES`）

纯 ASM 合成 `org.lwjgl.opengl.ContextCapabilities`：类本身及 378 个 `public final boolean` 能力字段按双版本 LWJGL 2 基线 `origins` 打标 `@LWJGL2Api`，包级私有/私有 `REBIND` 函数指针字段不打标。

构造器读取 `GLCapabilities caps3 = GL.getCapabilities()`、`driverExts = GLNativeDispatch.queryDriverExtensions(caps3)` 与 `provider = GL.getFunctionProvider()`，严格执行 **能力诚实原则（Capability Honesty）**：

- **情况 A（`PASS` / `PATCH` 已有能力）**：直接复用 `caps3.<flag>`。
- **情况 B（`MANUAL` / `FORWARD` / `REBIND` 已服务扩展）**：**先判断 `driverExts.contains("<EXT>")`**，命中时才逐一调用 `GLNativeDispatch.getFunctionAddress(provider, fn)` 解析函数指针，并以全部指针 `!= 0L` 的逻辑与赋值标志位；未命中时直接置 `0L` 与 `false`。
- **情况 C（降级为 `STUB` 的扩展，如 `GL_NV_video_capture`）**：强制赋值 `false`，严禁透传驱动扩展字符串。

> [!WARNING]
> **能力诚实原则（Capability Honesty）**：按扩展短路可减少 80% 以上初始化期 `wglGetProcAddress`/`dlsym` 查询，并防止模组误入 `if (caps.GL_NV_xxx)` 分支触发 `STUB` 抛异常而错过正常回退路径。该不变量由构建期 `verifyCapabilities` 的字节码断言强制守护（见 [build.md](build.md) §4.4）。

---

## 6. 六级：生成占位类（`STUB`）与 OpenCL 边界

对剩余 `SHIM` 类（`org.lwjgl.opencl.**`、部分 AWT/视频捕获类及 `org.lwjgl.util.mapped.**`），纯 ASM + `TypeResolver.frameComputingWriter()` 生成 `V1_8` `.class`：

1. **类型闭包与嵌套类**：`expandTypeClosure` 补齐父类、接口及签名引用的 `org.lwjgl.**` 类型；`findAllPublicNestedClasses` 生成全部公开嵌套类并写入 `InnerClasses`。
2. **结构与常量保真**：保留原访问标志、`extends`/`implements` 与可见字段（接口缺失默认值的常量补 boxed 默认值）。
3. **构造器与异常桩**：`resolveSuperCall` 为无无参构造的父类压入零值调用最简可访问 `super(...)`；全部普通方法剥离 `ACC_NATIVE`（防 `UnsatisfiedLinkError`），方法体统一抛出 `UnsupportedOperationException("LWJGLX stub: <Class>.<method>")`。

**`org.lwjgl.opencl.**` 边界**：共 57 个公开类，纯常量/异常走 `VENDOR`，其余走 `STUB`，基线不引入 `org.lwjgl:lwjgl-opencl`（现代宿主普遍不分发 OpenCL 且 macOS 已弃用 ICD；LWJGL 2 面向对象封装与 LWJGL 3 静态 `long` 句柄范式差异极大）。`STUB` 已覆盖 `ARBCLEvent.glCreateSyncFromCLeventARB` 等跨模块链接引用；若未来 `scanUsage` 验证存在实际需求，再以独立可选构件 `net.morphismmc:lwjglx-opencl` 扩展。
