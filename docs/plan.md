# 调用规划规范（Call Plan）

本文档定义 LWJGL 2 到 LWJGL 3 之间的确定性调用规划模型与算法规范：给定一个源方法签名，如何通过类级懒加载元数据索引、双侧元数紧界、基于 `@NativeType` 的安全护栏与**非位压缩逐位偏序格（仿 JLS §15.12.2）**，选出唯一安全、最具体的委托转换方案，或在存在真实语义冲突或信息不足时保守退回人工实现。

> **导航**：[文档索引](README.md) | 关联专题：[架构总览](architecture.md) · [SHIM 策略](shim.md) · [PATCH 与合并引擎](patch.md) · [WindowBridge API](window.md) · [构建与校验](build.md) · [实施路线图](roadmap.md)

---

## 1. 规划模型与四阶段流程

调用规划是一个纯确定性、无标量魔法权重打分的映射过程：

- **输入**：源方法签名（所属类、方法名、描述符、静态性）以及目标类搜索范围（主目标类、可选附加目标类与是否允许剥离厂商后缀）。
- **输出**：三态规划结果——
  - **已规划（Planned）**：唯一胜出的偏序格极小元方案，由目标方法、有序**参数转换**、**返回值转换**、**逐位特异性向量（`ConversionSpecificity`）**与**调用前置护栏**组成；
  - **歧义（Ambiguous）**：偏序格极小元前沿上存在多个互不支配的平级候选（如跨参数交叉权衡或不同目标缓冲类型的等距视图分歧），或完全同语义候选在来源优先序决胜后仍并列；
  - **不可规划（Unplannable）**：不存在通过双侧元数紧界与安全护栏的合法目标方法。

```mermaid
flowchart LR
    In["LWJGL 2 方法签名"] --> S1["1. 按来源序候选发现 (跨类映射 / 后缀展开 / n* 扩展)"]
    S1 --> S2["2. 目标类级懒加载索引 (@NativeType / @Nullable / n* 继承)"]
    S2 --> S3["3. 安全护栏与后缀 Pareto DP (双侧元数紧界 / 返回值匹配 / 参数对齐)"]
    S3 --> S4["4. 逐位偏序格消歧 (主类底元短路 / Pareto 前沿 / 来源决胜 / 护栏补全)"]
    S4 --> Ok["唯一调用方案 (Planned)"]
    S4 --> Fail["歧义 / 不可规划 (交由人工实现)"]
```

---

## 2. 阶段 ①：候选发现与类型后缀逆向折叠

### 2.1 OpenGL / OpenAL 类型后缀逆向折叠

> [!IMPORTANT]
> 「已移除方法」与「同名但签名变更的方法」**均须执行完整候选名推导**。例如 `GL11.glGetInteger(int, IntBuffer)`、`AL10.alGetFloat(int, FloatBuffer)`、`AL10.alSourcePlay(IntBuffer)` 因 LWJGL 3 保留了同名标量重载而归为签名变更，必须经后缀展开才能命中 `glGetIntegerv`、`alGetFloatv`、`alSourcePlayv`。

给定源方法名与描述符，按 4 步生成有序去重的候选方法名序列：

1. **剥离并暂存末尾厂商标签**：按长度降序匹配 30 个 OpenGL/OpenAL 厂商标签（`GREMEDY, ALTERA, INTEL, APPLE, MESA, AMDX, 3DFX, SGIX, SGIS, SUNX, REND, INGR, QCOM, OML, KHR, WIN, PGI, EXT, ARB, OES, NVX, SGI, AMD, ATI, SUN, IBM, ARM, HP, S3, NV`），将类型后缀插入词干与厂商标签之间（`<stem><typeSuffix><vendor>`）；在跨类转发场景中额外尝试去掉厂商标签匹配核心方法名。
2. **处理末尾无符号标记 `u`**：若词干以 `u` 结尾且非 `glu`/`alu` 前缀（如 `glPixelMapu`、`glUniformHandleuARB`），同时生成剥离 `u` 后的词干，并优先排列无符号后缀（`uiv`/`ui`/`usv`/`us`/`ui64v`/`ui64`/`ubv`/`ub`）。
3. **按签名推导类型后缀**：
   - **存在数值 NIO `Buffer` 参数**（取最后一个数值 `Buffer`，允许其后跟随显式长度/偏移参数）：

     | 数值 `Buffer` 类型 | 候选后缀顺序 | 示例 (`LWJGL 2 -> LWJGL 3`) |
     | :--- | :--- | :--- |
     | `FloatBuffer` | `fv`, `f` | `glFog(int, FloatBuffer)` -> `glFogfv` |
     | `DoubleBuffer` | `dv`, `d` | `glLoadMatrix(DoubleBuffer)` -> `glLoadMatrixd` |
     | `IntBuffer`（普通 / `u` 结尾） | `iv`, `i`, `uiv`, `ui` / `uiv`, `ui`, `iv`, `i` | `glTexParameter` -> `glTexParameteriv`; `glPixelMapu` -> `glPixelMapuiv` |
     | `ShortBuffer` | `sv`, `s`, `usv`, `us`, `hv`, `h`（`hv`/`h` 垫底仅兜底半精度扩展） | `glPixelMapusv`; `glVertex2hNV` -> `glVertex2hvNV` |
     | `ByteBuffer` | `bv`, `b`, `ubv`, `ub`, `v` | `glSecondaryColorPointerEXT(..., ByteBuffer)` |
     | `LongBuffer`（普通 / `u` 结尾） | `i64v`, `i64`, `ui64v`, `ui64`, `v` / `ui64v`, `ui64`, `i64v`, `i64`, `v` | `glGetInteger64` -> `glGetInteger64v`; `glUniformHandleuARB` -> `glUniformHandleui64vARB` |

   - **无数值 `Buffer` 参数**：依据返回类型（返回 `void` 时退回最后一个参数类型）推导；`int`/`long` 搭配 `u` 词干优先无符号后缀，常规标量依次尝试 `i`/`i64`/`f`/`d`/`b`/`s` 及其 `v` 变体。
4. **正交组合索引后缀**：与 `i64_v`、`i_v`、`i`、`v`、`_v` 组合，并为非 `v` 结尾的类型后缀补充 `<stem><typeSuffix>_v<vendor>`（如 `glGetInteger64i_v`）。

### 2.2 严格来源优先序、`n*` 扩展与候选过滤

为使转换语义特异性与目标来源优先级正交解耦并支撑主类底元短路，候选流严格按三级字典序 **`(classTier ASC, isUnsafeN ASC, nameRank ASC)`** 惰性产出：

- **类层级（`classTier`）**：主目标类为 `0`，声明式跨类回退与兄弟/原超类扩展（如移除后并入核心的扩展类、`ARBVertexProgram`/`ARBFragmentProgram`、`ARBVertexBufferObject`/`GL15` 等）统一为 `1`；来源层级不再以魔法加分混入转换语义比较。
- **安全与不安全 `n*` 分趟（`isUnsafeN`）**：同一层级内先完整枚举安全重载（`isUnsafeN = false`），再按相同候选基名顺位 `nameRank` 枚举 `n<candidate>` 伴生重载（`isUnsafeN = true`；以 `ngl`/`nal`/`ncl` 前缀统一判定不安全 `n*` 方法），确保任何 `n*` 重载不会因基名顺位靠前而压过同语义安全重载。
- **合法性过滤**：仅保留公开且非合成、非桥接的方法；排除与源方法完全同类的同签名方法（防止自递归），并按 `(owner, name, desc)` 去重。

---

## 3. 阶段 ②：目标类级元数据索引与 C 类型归一化

### 3.1 类级懒加载索引与注解提取

每个 LWJGL 3 目标类首次被查询时，一次性构建不可变的原始方法元数据索引（`rawBySig` 与 `rawByName`）并按方法签名缓存继承后的最终 `MethodMeta`，消除单方法重复扫描字节码与重复解析安全伴生重载的开销。对每个方法提取：

- 参数与返回值上的 `@NativeType` 与 `@Nullable`（兼容可见/不可见注解及类型注解，识别 JSpecify / JSR-305 / JetBrains 空性注解）；
- 参数名：优先读取 `MethodParameters` 属性，缺失时按 JVM 局部变量槽位从 `LocalVariableTable` 补全。

### 3.2 `n*` 不安全重载的元数据继承

> [!CAUTION]
> **严禁对缺失 `@NativeType` 语义的参数执行有损或语义猜测转换。**

当 `ngl*`、`nal*`、`ncl*` 入口缺少 `@NativeType`、`@Nullable` 或参数名时，直接从类级索引的 `rawByName` 中查找同类同名安全伴生重载，按三步继承：

1. **精确参数名继承**：在所有配对安全重载中收集同名参数的一致 C 类型；若多类型缓冲重载在指向元素上存在分歧（如 `glTexImage2D`），优先取 `void` 指针（`isPointer && kind == VOID`）；否则仅当指针深度一致，且基类型与语义类别均一致、或所有候选共享同一非 `null` 的定宽元素字节数（`elementBytes`）时才继承，避免将不同无宽度不透明类型误判为一致。
2. **同元数位置回退**：对无调试信息的 `native` 方法，筛选参数个数相同且逐位类型兼容（`long` 兼容 NIO `Buffer`、`PointerBuffer`、`CharSequence`、`String` 及数组）的安全重载按位置回退补全。
3. **紧邻指针的长度参数推导**：对紧邻 `long` 指针**前侧或后侧**（如前向 `nglBufferData(target, size, data, usage)` 与后向 `nglProgramBinary(program, binaryFormat, binary, length)`）的 `int`/`long` 标量参数，若参数名为 `size`/`length`/`bytes`/`datasize`/`bufsize`/`imagesize`，按类型与 API 前缀推导为 `GLsizeiptr`、`GLsizei` 或 `ALsizei`。

### 3.3 C 类型归一化（`CType`）

将 `@NativeType("...")` 剥离 `const`/`volatile`/`restrict`/`__restrict`/`struct`/`union`/`enum` 限定符后（若含 `enum` 关键字则自动识别为 `Kind.ENUM`），通过单一事实来源表 `SPECS`（初始化期校验禁止重复键）归一化为三类正交特征：

1. **指针深度（`pointerDepth`）**：
   - 函数指针经 `\(([^()]*\*[^()]*)\)\s*\(` 精确匹配声明符（支持调用约定、具名回调、多级函数指针 `void (**)(int)`、`void (* const *)(void *)` 与函数指针数组 `void (*callbacks[4])(int)`，避免把数组指针 `int (*)[4]` 误判为函数指针），按声明符内 `*` 与 `[]` 维数计算深度；
   - 普通类型统计 `*` 与 `[]` 维数；无 `*` 的 `GLintptr`/`GLsizeiptr`/`size_t`/`intptr_t` 等判定为标量（深度 `0`）。
2. **互斥语义类别（`Kind`）**：分为 `PLAIN`、`VOID`、`FUNCTION`、`BOOL`、`ENUM`、`SIZE`（通用计数标量 `GLsizei`/`ALsizei`/`ALCsizei`）、`BYTE_SIZE`（字节长度/偏移标量 `GLsizeiptr`/`size_t`/`intptr_t` 等）与 `HANDLE`（不透明原生句柄 `GLsync`/`ALCdevice`/`ALCcontext`/`cl_*`）。
   - **一级指针（`pointerDepth == 1`）**：
     - `Kind.VOID`（`isVoidPointer`）：兼容泛型 `java.nio.Buffer`、任意类型化 NIO `Buffer` 及 `PointerBuffer`；
     - `Kind.FUNCTION`（一级函数指针，如 `void (*)(void *)`）：**严格收紧**，拒绝绑定任何 NIO `Buffer` 或 `PointerBuffer`；
     - 其他定宽或句柄类型：普通类型化 NIO `Buffer` 须满足 `elementBytes == buffer.elementWidth`；`PointerBuffer` 须满足 `elementBytes == 8` 或 `Kind.HANDLE`。
   - **多级指针（`pointerDepth >= 2`）**：含多级数据指针与多级函数指针（如 `void (**)(int)`），仅兼容 `PointerBuffer`，禁止绑定普通 NIO `Buffer`。
3. **定宽元素字节数（`elementBytes: Int?`）**：定宽基础类型映射为 `1`/`2`/`4`/`8`（含 `bool` = 1、`cl_bool` = 4）；`void`、函数指针、不透明句柄及跨平台宽度不确定类型（如 `BOOL`/`Bool`/`Boolean`、`long`）统一为 `null`。

---

## 4. 阶段 ③：安全护栏、双侧元数紧界与偏序格转换模型

### 4.1 前置安全护栏与双侧元数紧界

设返回值匹配后有效源参数个数为 $m'$（命中 `BYTE_BUFFER_WITH_SIZE` 时末尾 `long result_size` 归属返回值阶段，$m' = m - 1$；否则 $m' = m$），目标参数个数为 $n$，有效源参数中类型化 NIO `Buffer` 个数为 $b_{\text{typed}}$，允许无源插入 `GL_TYPE` 的上界为 $g = 1$（当 $b_{\text{typed}} \ge 1$，否则 $g = 0$）。在进入参数对齐前依次执行 5 项前置校验：

1. **禁选堆数组重载**：目标包含 `int[]`/`float[]`/`short[]`/`double[]` 等数组参数且源签名不存在相同数组类型时直接拒绝，避免 DirectBuffer 拷贝回堆数组。
2. **$O(1)$ 双侧元数紧界**：因所有参数规则均满足目标消耗数 $\ge$ 源消耗数，且仅 `BYTE_SIZE_AND_ADDRESS`（每个类型化缓冲至多 $+1$）与 `GL_TYPE`（整次调用至多 $+1$）会净增目标槽位，不满足 $m' \le n \le m' + b_{\text{typed}} + g$ 的候选直接淘汰。
3. **类型枚举优先顺序与唯一性熔断**：推导顺序固定——`GL_TYPE_UNSIGNED` 与 `GL_TYPE` 必须在 `BYTE_SIZE_AND_ADDRESS` 之前评估，单次调用最多合成一次类型枚举；若源端后续存在多个**不同元素类型**的类型化 NIO `Buffer`，触发归属唯一性熔断并拒绝猜测。
4. **非字节计数参数黑名单**：仅当目标长度参数为字节长度标量（或字节寻址/`void *` 指针配对通用计数标量）时允许合成 `BYTE_SIZE_AND_ADDRESS`（优先匹配前向 `(byteSize, addr)`，其次匹配后向 `(addr, byteSize)`）；目标参数名为 `offset`、`offsets`、`num_entries`、`entries`、`stride`、`components`、`count`、`uniformCount`、`maxCount`、`drawcount`、`primcount`、`primCount`、`instancecount`、`instanceCount`、`width`、`height`、`depth` 时一律禁止按字节长度合成。
5. **可空指针保护判定**：结合 `@Nullable` 注解与允许空指针的不安全 `n*` 白名单（如 `nglVertexPointer`、`nglDrawElements`、`nglBindTextures`、`nglBufferData`、`nglTexImage*` 等）决定裸地址提取采用 `memAddressSafe` 还是 `memAddress`。

### 4.2 非位压缩逐位偏序格与后缀 Pareto DP

规划器完全抛弃标量加法权重，采用不可变的**非位压缩逐位特异性向量** `ConversionSpecificity(insertedParams, returnRank, slots)`（灵感源自 JLS §15.12.2，不受槽位数上限约束）：

- **单槽位 7 级偏序等级（`ParamRank`，序数越小越具体）**：

  $$\text{EXACT (0)} \prec \text{SUBTYPE\_WIDENING (1)} \prec \text{DIRECT\_MAP (2)} \prec \text{BUFFER\_VIEW (3)} \prec \text{SAME\_WIDTH\_RETYPE (4)} \prec \text{RAW\_ADDRESS (5)} \prec \text{STACK\_BOXED (6)}$$

  其中 `TYPED_VIEW` 与 `RETYPE` 携带目标缓冲类型标签 `incomparableTag`：同一源槽位在相同等级但目标 `NioBuffer` 不同（如 `ByteBuffer -> ShortBuffer` 与 `ByteBuffer -> IntBuffer`）时判定为**互不可比（`INCOMPARABLE`）**。
- **偏序支配关系（$A \prec B$）**：当且仅当 `A.insertedParams <= B.insertedParams`、`A.returnRank <= B.returnRank`、对所有共享源槽位 $i$ 均满足 $A_i \preceq B_i$（更低 `ParamRank`，或同 `ParamRank` 且 `incomparableTag` 相同），且至少一维严格更小。比较非 `BYTE_BUFFER_WITH_SIZE` 返回与 `BYTE_BUFFER_WITH_SIZE` 返回时，在共享前 $m - 1$ 个源槽位上比较（前者若弱支配前缀则严格支配后者）。
- **记忆化后缀 Pareto DP**：单目标方法内以状态 `(sourceIndex, targetIndex, glTypeUsed)` 维护后缀极小元前沿（保留不可比对齐分支；完全等价的对齐路径按 `ParamRules` 规则定义顺序稳定决胜，保证 `GL_TYPE*` 优先于 `BYTE_SIZE_AND_ADDRESS`、`EXPLICIT_COUNT_ADDRESS` 优先于 `DIRECT + ADDRESS`）。

### 4.3 三层转换矩阵

一次完整的调用方案由**参数转换**、**返回值转换**与**调用前置护栏**三层组成：

#### 参数转换（12 种）

| 策略 | 槽位 `(s -> t)` | 特异性等级（`ParamRank`） | LWJGL 2 源参数 | LWJGL 3 目标 (`@NativeType`) | 转换语义 |
| :--- | :---: | :---: | :--- | :--- | :--- |
| **`DIRECT`（同型）** | `1 -> 1` | `EXACT (0)` | 与目标 JVM 类型完全一致 | 完全同型 | 原样零开销透传 |
| **`DIRECT`（宽化）** | `1 -> 1` | `SUBTYPE_WIDENING (1)` | `String` | `CharSequence` | 引用向上转型透传 |
| **`UNWRAP_HANDLE`** | `1 -> 1` | `DIRECT_MAP (2)` | `ALCdevice`/`ALCcontext`/`GLSync`/`PointerWrapper` | `long`（句柄或兼容指针） | 空值转 `0L`，非空提取底层 `long` 句柄 |
| **`INT_TO_FLOAT`** | `1 -> 1` | `DIRECT_MAP (2)` | `int` | 非枚举 `float` | 数值宽化为 `float` |
| **`GL_TYPE_UNSIGNED`** | `1 -> 1` | `DIRECT_MAP (2)` | `boolean unsigned`（绑定唯一类型化 `Buffer`） | `@NativeType("GLenum") int *type` | 运行期按 `unsigned ? GL_UNSIGNED_<T> : GL_<T>` 选择 GL 枚举常量 |
| **`BYTE_VIEW`** | `1 -> 1` | `BUFFER_VIEW (3)` | 类型化 NIO `Buffer` | `ByteBuffer` | 构造同内存区间的字节视图（按空性透传 `null`） |
| **`TYPED_VIEW`** | `1 -> 1` | `BUFFER_VIEW (3)`（带目标类型标签） | `ByteBuffer` | 其他类型化 NIO `Buffer` | 保留字节序切片为目标类型视图（不同目标类型互不可比） |
| **`RETYPE`** | `1 -> 1` | `SAME_WIDTH_RETYPE (4)`（带目标类型标签） | 类型化 NIO `Buffer` | **同元素位宽**其他数值 NIO `Buffer` | 基于裸地址与剩余元素数重解释为等宽目标视图（不同目标类型互不可比） |
| **`ADDRESS`** | `1 -> 1` | `RAW_ADDRESS (5)` | NIO `Buffer` / `PointerBuffer` | `long`（校验指针深度与位宽） | 提取裸内存地址（按空性决定是否空安全） |
| **`BYTE_SIZE_AND_ADDRESS`** | `1 -> 2` | `RAW_ADDRESS (5)` + `1` 插入 | 单个类型化 NIO `Buffer` | 紧邻 `(byteSize, addr)` 或 `(addr, byteSize)` | 按目标槽位顺序展开为剩余字节长度（`remaining * width`，空值记 `0`）与裸内存地址 |
| **`EXPLICIT_COUNT_ADDRESS`** | `2 -> 2` | `(EXACT (0), RAW_ADDRESS (5))` | 显式 `int count` + 紧邻 `Buffer`/`PointerBuffer` | `n*(..., int count, long addr)`（排除枚举/布尔） | 保留显式计数并空安全解引用地址转发（支持传 `null` 解绑多槽位） |
| **`STACK_SINGLE_ELEMENT`** | `1 -> 1` | `STACK_BOXED (6)` | 单个数值标量 | 单元素类型化 NIO `Buffer` | 在线程 `MemoryStack` 上分配单元素临时缓冲并在调用后释放 |
| **`GL_TYPE`** | `0 -> 1` | 无源插入（`+1` 插入） | 绑定后续唯一类型化 NIO `Buffer`（不占源槽） | `@NativeType("GLenum") int *type` | 由绑定 `Buffer` 元素类型合成编译期 GL 枚举常量（`ByteBuffer` 默认 `GL_UNSIGNED_BYTE`，`glNormalPointer`/`nglNormalPointer` 特例 `GL_BYTE`） |

#### 返回值转换（4 种，`ReturnRank` 全序）

| 策略 | 特异性等级（`ReturnRank`） | LWJGL 2 返回签名 | LWJGL 3 返回签名 | 转换语义 |
| :--- | :---: | :--- | :--- | :--- |
| **`DIRECT`** | `DIRECT (0)` | 与目标完全一致 | 同型 | 原样返回 |
| **`COVARIANT_CAST`** | `COVARIANT_CAST (1)` | 返回具体子类（如 `PointerBuffer`） | 返回泛型父类（如 `CustomBuffer`） | 向下强转回源返回类型 |
| **`WRAP_HANDLE`** | `WRAP_HANDLE (2)` | `GLSync`/`ALCdevice`/`ALCcontext` | `long`（兼容 C 句柄类型） | `0L` 转 `null`，非零包装为对应句柄对象 |
| **`BYTE_BUFFER_WITH_SIZE`** | `BYTE_BUFFER_WITH_SIZE (3)` | 末尾多 `long result_size` 且返回 `ByteBuffer` | 去掉 `result_size` 且返回指针 `long` | 按返回地址与 `result_size` 空安全包装为 `ByteBuffer`（$m' = m - 1$） |

#### 调用前置护栏（2 种，零消歧干扰）

| 护栏 | 触发条件 | 语义 |
| :--- | :--- | :--- |
| **`BUFFER_BOUNDS`** | 原 LWJGL 2 方法字节码中存在最小容量检查（`BufferChecks.checkBuffer(buf, minCount)`） | 委托调用前校验对应 `Buffer` / `PointerBuffer` 剩余元素数不小于 `minCount`（继承该参数空性） |
| **`KEEP_BUFFER_REF`** | 客户端顶点数组系列方法（`glVertexPointer`、`glNormalPointer`、`glColorPointer`、`glTexCoordPointer`、`glVertexAttribPointer` 等） | 委托调用前按槽位保活该 `Buffer` 引用，防止异步绘制前被 GC 回收 |

---

## 5. 阶段 ④：在线 Pareto 消歧、底元短路与来源决胜

按严格来源优先序消费候选流，在线维护 Pareto 极小元前沿并按以下四步确定最终结果：

1. **主类底元 `⊥` 即时短路**：在单一主目标类（`classTier == 0`）中首次命中全局格底元（`insertedParams == 0`、`returnRank == DIRECT` 且所有源槽位均为 `EXACT`）时立即终止搜索并胜出——底元弱支配一切候选，且主类内 `(0, isUnsafeN, nameRank)` 与 JVM 同名同描述符唯一性共同保证不存在来源并列。
2. **在线 Pareto 前沿归约**：每产出合法候选，按 `ConversionSpecificity.comparePartial` 更新前沿，淘汰被严格支配的候选，保留等价或互不可比的极小元。
3. **跨参数 / 异型冲突熔断**：候选流耗尽后，若前沿为空返回 `Unplannable`；若仅余唯一候选直接胜出；若前沿中存在任意两项语义不等价（互不可比），直接诚实判定为 **`Ambiguous`**，拒绝猜测。
4. **同语义来源决胜**：仅当前沿内全部极小元转换语义完全等价时，按严格三级来源序 `(classTier ASC, isUnsafeN ASC, nameRank ASC)` 选取极小来源；若仍不唯一（如多个跨类回退同构命中），返回 **`Ambiguous`** 并交由人工实现。

调用前置护栏（`BUFFER_BOUNDS`、`KEEP_BUFFER_REF`）不参与偏序比较与消歧，仅在确定唯一胜出方案后补全。
