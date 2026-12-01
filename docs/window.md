# 后端中立的窗口、输入与上下文桥接（`WindowBridge` API）

本文档定义 `net.morphismmc.lwjglx.api` 的宿主窗口/输入/上下文桥接契约、Java 8+ 不可变值类型，以及坐标系换算与线程上下文同步规范。

> **导航**：[文档索引](README.md) | 关联专题：[架构总览](architecture.md) · [SHIM 策略](shim.md) · [调用规划](plan.md) · [PATCH 与合并引擎](patch.md) · [构建与校验](build.md) · [实施路线图](roadmap.md)

---

## 1. 设计约束

1. **宿主托管与单一事件泵**：`lwjglx` 严禁自建主窗口、调用 `GLFW.glfwPollEvents()`/`SDL_PumpEvents()` 或覆盖宿主原生回调。宿主主循环收集事件推入 `WindowBridge`，`Display.processMessages()`/`Display.update()` 仅经 `WindowBridge.pump()` 通知宿主刷新队列。
2. **HiDPI 帧缓冲物理像素空间与左上角原点**：
   - `WindowBridge` 以**窗口客户区左上角 `(0, 0)`** 为原点（`X+` 向右、`Y+` 向下），滚轮向上/远离用户为正（`+`）。
   - `width()`、`height()`、`size(int, int)`、`mouseX()`、`mouseY()`、`mousePosition(float, float)`、`consumeMouseDeltaX/Y()` 与 `MouseEvent` 坐标均采用**帧缓冲物理像素空间（Framebuffer Pixels）**，与 `GL11.glViewport` 1:1 对齐；仅窗口桌面位置 `x()`/`y()`/`position(int, int)` 采用桌面逻辑坐标系。
   - LWJGL 2 的左下角原点翻转、滚轮 `×120` 放大系数与键码映射全部下沉至 `Mouse`/`Keyboard` 与 `:core` `KeyMappings` 内部完成。
3. **后端常量隔离**：`:api` 零 GLFW/SDL 依赖，所有状态均使用 `net.morphismmc.lwjglx.api` 值类型与枚举，不泄漏后端魔数或 DirectInput 历史键名。

---

## 2. 公开 API 接口契约

宿主初始化主窗口与 OpenGL 上下文后、任何 LWJGL 2 代码执行前调用 `LWJGLX.setWindowBridge(bridge)` 注册实现。接口命名严格遵循四条风格约定：

- **属性读写**：无 `get`/`set` 前缀的同名重载（如 `title()`/`title(String)`、`mouseGrabbed()`/`mouseGrabbed(boolean)`）。
- **消费型读取**（读并清零/复位）：统一 `consume*`（`consumeResized`、`consumeExposed`、`consumeMouseDeltaX/Y`、`consumeMouseWheel`）。
- **非阻塞队列出队**（队列为空返回 `null`）：统一 `poll*`，并在 `@NullMarked` 下显式标注 `@Nullable`。
- **带返回值或显式动作的方法**：统一动词前缀（`applyIcons`、`adoptContext`、`makeCurrent`、`releaseContext`、`swapBuffers`、`createSharedContext`、`pump`）。

### 2.1 `WindowBridge`

```java
package net.morphismmc.lwjglx.api;

import java.nio.ByteBuffer;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 后端中立的宿主窗口、上下文与键鼠输入桥接契约。
 * 坐标系约定：窗口客户区左上角为 (0, 0)，X+ 向右、Y+ 向下；
 * 尺寸与鼠标坐标均使用帧缓冲物理像素（Framebuffer Pixels），
 * 仅窗口位置 x()/y()/position() 使用桌面逻辑坐标。
 */
public interface WindowBridge {
    // --- 1. 窗口几何与状态 ---
    long handle();                                      // 原生窗口句柄（无头模式返回非零占位句柄）
    int width();                                        // 帧缓冲物理像素宽度 (>= 1)
    int height();                                       // 帧缓冲物理像素高度 (>= 1)
    void size(int width, int height);                   // 设置尺寸（帧缓冲物理像素，宿主按 contentScale 换算）
    default float contentScaleX() { return 1.0f; }      // Framebuffer Width / Logical Width
    default float contentScaleY() { return 1.0f; }      // Framebuffer Height / Logical Height
    int x();                                            // 桌面逻辑坐标系客户区左上角 X
    int y();                                            // 桌面逻辑坐标系客户区左上角 Y
    void position(int x, int y);                        // 移动窗口至桌面逻辑坐标 (x, y)
    String title();
    void title(String title);
    boolean closeRequested();
    boolean focused();
    boolean visible();
    boolean resizable();
    void resizable(boolean resizable);
    boolean consumeResized();                           // 读取并清零 resize 脏标志
    boolean consumeExposed();                           // 读取并清零重绘脏标志
    int applyIcons(ByteBuffer... rgbaIcons);            // 32-bit 紧密排列 RGBA 图标，返回采纳数量

    // --- 2. 全屏、显示模式与垂直同步 ---
    boolean fullscreen();
    void fullscreen(boolean fullscreen);
    void fullscreen(VideoMode mode);
    List<VideoMode> videoModes();                       // 首个元素应为当前桌面默认显示模式
    void vsync(boolean vsync);

    // --- 3. OpenGL 上下文领养、绑定与共享上下文 ---
    ContextResult adoptContext(ContextRequest request);
    void makeCurrent();                                 // 原子完成 OS 上下文绑定 + GL.setCapabilities(...)
    void releaseContext();                              // 原子解绑 OS 上下文 + GL.setCapabilities(null)
    void swapBuffers();
    SharedContext createSharedContext();

    // --- 4. 事件泵与键鼠输入流 ---
    void pump();
    @Nullable KeyEvent pollKeyEvent();                  // 非阻塞出队，队列为空返回 null
    int queuedKeyEvents();
    boolean keyDown(PhysicalKey key);
    void textInput(boolean enabled);
    @Nullable MouseEvent pollMouseEvent();              // 非阻塞出队，队列为空返回 null
    int queuedMouseEvents();
    boolean mouseButtonDown(MouseButton button);
    float mouseX();                                     // 左上角原点 [0, width)，帧缓冲物理像素
    float mouseY();                                     // 左上角原点 [0, height)，帧缓冲物理像素
    void mousePosition(float x, float y);               // 移动光标至左上角原点 (x, y)
    float consumeMouseDeltaX();                         // 消费并清零累计 dX（向右为正）
    float consumeMouseDeltaY();                         // 消费并清零累计 dY（向下为正）
    float consumeMouseWheel();                          // 消费并清零滚轮刻度（向上为正，1.0 = 1 格）
    boolean mouseGrabbed();
    void mouseGrabbed(boolean grabbed);
    boolean mouseInside();
}
```

### 2.2 `SharedContext`

```java
package net.morphismmc.lwjglx.api;

public interface SharedContext extends AutoCloseable {
    long handle();
    void makeCurrent();     // 激活共享上下文并同步 GL.setCapabilities(...)
    void releaseContext();  // 解绑共享上下文并调用 GL.setCapabilities(null)
    @Override void close();
}
```

---

## 3. 不可变值类型与枚举（`--release 8`）

所有值类型位于 `net.morphismmc.lwjglx.api`，采用 `final class` + 无 `get`/`is` 前缀访问器，保持 Java 8 二进制兼容：

| 类型 | 成员与契约 |
| :--- | :--- |
| **`VideoMode`** (`final`) | `(int width, int height, int bitsPerPixel, int refreshRate)` 及同名访问器 |
| **`ContextRequest`** (`final`) | 内嵌 `enum Profile { DEFAULT, CORE, COMPATIBILITY, ES }`；仅包含现代宿主可协商的上下文与帧缓冲属性：`majorVersion`、`minorVersion`、`profile`、`forwardCompatible`、`debug`、`robustAccess`、`colorBits`、`alphaBits`、`depthBits`、`stencilBits`、`samples`、`srgb`、`stereo` |
| **`ContextResult`** (`final`) | 静态工厂 `accept()`、`reject(String reason)`；访问器 `boolean accepted()`、`@Nullable String rejectionReason()` |
| **`KeyEvent`** (`final`) | `PhysicalKey key`、`char character`（无字符为 `'\0'`，对应 `Keyboard.CHAR_NONE`）、`boolean pressed`、`boolean repeat`、`long timestampNanos`（`System.nanoTime()` 单调基准） |
| **`MouseEvent`** (`final`) | `@Nullable MouseButton button`（纯移动/滚轮为 `null`）、`boolean pressed`、`float x`、`float y`、`float deltaX`（右+）、`float deltaY`（下+）、`float wheelDelta`（上+，`1.0f`=1 格）、`long timestampNanos` |
| **`PhysicalKey`** (`enum`) | 标准 104/108 键后端中立物理布局（`ESCAPE`、`DIGIT_0`..`DIGIT_9`、`A`..`Z`、`F1`..`F15`、`LEFT_SHIFT`/`RIGHT_SHIFT`、`LEFT_CONTROL`/`RIGHT_CONTROL`、`LEFT_ALT`/`RIGHT_ALT`、`LEFT_META`/`RIGHT_META`、`UP`/`DOWN`/`LEFT`/`RIGHT`、`NUMPAD_0`..`NUMPAD_9` 等）；由 `:core` `KeyMappings` 提供与 `Keyboard.KEY_*` 的 `O(1)` 双向数组查表 |
| **`MouseButton`** (`enum`) | `LEFT` (0)、`RIGHT` (1)、`MIDDLE` (2)、`BUTTON_4` (3) 至 `BUTTON_8` (7)，与 LWJGL 2 按钮索引一一对应 |

---

## 4. 坐标转换、线程上下文同步与领养校验

### 4.1 鼠标坐标系与滚轮转换

| 物理量 | `WindowBridge` API | `org.lwjgl.input.Mouse` (LWJGL 2) | Shim 换算公式 |
| :--- | :--- | :--- | :--- |
| 绝对 `X` | 左边缘 `0`，向右 `[0, width)` | 左边缘 `0`，向右 `[0, width)` | `Math.round(bridge.mouseX())` |
| 绝对 `Y` | **顶边缘 `0`**，向下 `[0, height)` | **底边缘 `0`**，向上 `[0, height)` | `Math.max(0, bridge.height() - 1 - Math.round(bridge.mouseY()))` |
| 相对 `dX` | `consumeMouseDeltaX()`（向右为正 `+`） | 向右为正 `+` | `Math.round(rawDeltaX)` |
| 相对 `dY` | `consumeMouseDeltaY()`（**向下为正 `+`**） | **向上为正 `+`** | `-Math.round(rawDeltaY)` |
| 滚轮 `dWheel` | `consumeMouseWheel()`（`1.0f` = 1 格） | `int` 步进（`120` = 1 格） | `Math.round(rawWheel * 120.0f)` |
| `setCursorPosition(x, y)` | 接收顶原点 `y_topDown` | 传入底原点 `y_bottomUp` | `bridge.mousePosition(x, bridge.height() - 1 - y_bottomUp)` |

### 4.2 线程级 `GLCapabilities` 原子同步

LWJGL 3 `GL` 通过 `ThreadLocal<GLCapabilities>` 维护当前线程函数指针表，未同步将导致 `GL11.*` 抛 `IllegalStateException`：

1. `WindowBridge.makeCurrent()` 与 `SharedContext.makeCurrent()` 必须原子完成 OS 上下文绑定与 `GL.setCapabilities(caps)`。
2. `DrawableGL.makeCurrent()` 与 `SharedDrawable.makeCurrent()` 紧随其后调用 `GLContext.useContext(...)` 刷新 `ContextCapabilities`。
3. `releaseContext()` 必须同步清理 `GLContext` ThreadLocal、调用 `GL.setCapabilities(null)` 并解绑底层上下文。

### 4.3 `Display.create` 前置拦截与上下文领养（`adoptContext`）

1. **`:shim` 前置拦截过时遗留特性**：`Display.create` 将 `PixelFormat`/`ContextAttribs` 翻译为 `ContextRequest` 之前，凡请求现代宿主普遍不支持的遗留属性（`auxBuffers > 0`、`accumBits > 0`、`isFloatingPoint()` / `floating_point_packed`、`colorSamples > 0`、`layerPlane != 0`、`contextResetIsolation`），直接在 `:shim` 层抛出 `LWJGLException` 触发调用方降级重试，避免宿主在 `adoptContext` 中重复编写样板防御代码。
2. **最低水位线匹配**：宿主当前 `colorBits`/`alphaBits`/`depthBits`/`stencilBits`/`samples` 均 `>=` 请求值即放行。
3. **Profile、版本与可选特性检查**：请求版本高于宿主实际版本时返回 `ContextResult.reject(...)`；请求 `Profile.COMPATIBILITY`（或未指定 Core）而宿主为 `3.2+ Core Profile` 时按宿主策略告警或拒绝；请求宿主未启用的 `srgb` 或 `stereo` 时返回 `ContextResult.reject(reason)`，由 `Display.create` 转为 `LWJGLException`。
