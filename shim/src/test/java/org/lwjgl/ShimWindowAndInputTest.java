package org.lwjgl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import net.morphismmc.lwjglx.api.ContextRequest;
import net.morphismmc.lwjglx.api.ContextResult;
import net.morphismmc.lwjglx.api.KeyEvent;
import net.morphismmc.lwjglx.api.LWJGLX;
import net.morphismmc.lwjglx.api.MouseButton;
import net.morphismmc.lwjglx.api.MouseEvent;
import net.morphismmc.lwjglx.api.PhysicalKey;
import net.morphismmc.lwjglx.api.SharedContext;
import net.morphismmc.lwjglx.api.VideoMode;
import net.morphismmc.lwjglx.api.WindowBridge;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.input.Controllers;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.ContextAttribs;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DisplayMode;
import org.lwjgl.opengl.Pbuffer;
import org.lwjgl.opengl.PixelFormat;
import org.lwjgl.opengl.SharedDrawable;
import org.lwjgl.util.glu.GLU;

class ShimWindowAndInputTest {

    private MockWindowBridge bridge;

    @BeforeEach
    void setUp() {
        bridge = new MockWindowBridge(800, 600);
        LWJGLX.setWindowBridge(bridge);
    }

    @AfterEach
    void tearDown() {
        if (Display.isCreated()) {
            Display.destroy();
        }
        if (Mouse.isCreated()) {
            Mouse.destroy();
        }
        if (Keyboard.isCreated()) {
            Keyboard.destroy();
        }
        LWJGLX.clearWindowBridge();
    }

    @Test
    void displayLifecycleAdoptAndWindowBridgeDelegation() throws Exception {
        Display.setTitle("LWJGLX Test");
        Display.setDisplayMode(new DisplayMode(1280, 720));
        Display.setResizable(true);
        Display.setLocation(50, 75);
        Display.setVSyncEnabled(true);

        Display.create(
                new PixelFormat(24, 8, 24, 8, 4),
                new ContextAttribs(3, 3).withProfileCore(true).withDebug(true));
        assertTrue(Display.isCreated());
        assertTrue(Keyboard.isCreated());
        assertTrue(Mouse.isCreated());
        assertTrue(Display.isCurrent());

        assertNotNull(bridge.lastAdoptedRequest);
        assertEquals(3, bridge.lastAdoptedRequest.majorVersion());
        assertEquals(3, bridge.lastAdoptedRequest.minorVersion());
        assertEquals(ContextRequest.Profile.CORE, bridge.lastAdoptedRequest.profile());
        assertTrue(bridge.lastAdoptedRequest.debug());
        assertEquals(24, bridge.lastAdoptedRequest.colorBits());
        assertEquals(8, bridge.lastAdoptedRequest.alphaBits());
        assertEquals(24, bridge.lastAdoptedRequest.depthBits());
        assertEquals(8, bridge.lastAdoptedRequest.stencilBits());
        assertEquals(4, bridge.lastAdoptedRequest.samples());

        assertEquals("LWJGLX Test", Display.getTitle());
        assertEquals(1280, Display.getWidth());
        assertEquals(720, Display.getHeight());
        assertEquals(50, Display.getX());
        assertEquals(75, Display.getY());
        assertTrue(Display.isResizable());
        assertTrue(bridge.vsync);

        bridge.resized = true;
        bridge.exposed = true;
        Display.update();
        assertEquals(1, bridge.swapCount);
        assertEquals(1, bridge.pumpCount);
        assertTrue(Display.wasResized());
        assertFalse(Display.wasResized());
        assertTrue(Display.isDirty());
        assertFalse(Display.isDirty());

        bridge.contentScaleX = 2.0f;
        assertEquals(2.0f, Display.getPixelScaleFactor());

        SharedDrawable shared = new SharedDrawable(Display.getDrawable());
        shared.makeCurrent();
        assertTrue(shared.isCurrent());
        shared.releaseContext();
        assertFalse(shared.isCurrent());
        shared.destroy();
        assertEquals(1, bridge.sharedClosedCount);

        Pbuffer pbuffer = new Pbuffer(64, 64, new PixelFormat(), Display.getDrawable());
        assertEquals(64, pbuffer.getWidth());
        assertEquals(64, pbuffer.getHeight());
        assertFalse(pbuffer.isBufferLost());
        pbuffer.destroy();
        assertEquals(2, bridge.sharedClosedCount);

        Display.destroy();
        assertFalse(Display.isCreated());
        assertFalse(Keyboard.isCreated());
        assertFalse(Mouse.isCreated());
    }

    @Test
    void displayCreateRejectsObsoleteLegacyAttributesBeforeHostAdopt() {
        assertThrows(LWJGLException.class, () -> Display.create(new PixelFormat().withAuxBuffers(1)));
        assertThrows(LWJGLException.class, () -> Display.create(new PixelFormat().withAccumulationBitsPerPixel(16)));
        assertThrows(LWJGLException.class, () -> Display.create(new PixelFormat().withFloatingPoint(true)));
        assertThrows(LWJGLException.class, () -> Display.create(new PixelFormat().withFloatingPointPacked(true)));
        assertThrows(LWJGLException.class, () -> Display.create(new PixelFormat().withCoverageSamples(2, 4)));
        assertThrows(LWJGLException.class, () -> Display.create(new PixelFormat(), new ContextAttribs().withLayer(1)));
        assertThrows(
                LWJGLException.class,
                () -> Display.create(new PixelFormat(), new ContextAttribs().withContextResetIsolation(true)));

        // None of the rejected requests should have reached the host bridge.
        assertNull(bridge.lastAdoptedRequest);

        // Host rejection should also surface as LWJGLException.
        bridge.nextAdoptResult = ContextResult.reject("Stereo unsupported");
        LWJGLException ex =
                assertThrows(LWJGLException.class, () -> Display.create(new PixelFormat().withStereo(true)));
        assertTrue(ex.getMessage().contains("Stereo unsupported"));
        assertFalse(Display.isCreated());
    }

    @Test
    void mouseCoordinateFlipDeltasWheelAndEvents() throws Exception {
        Display.create();

        // Top-left (100, 0) -> bottom-left (100, height - 1 = 599)
        bridge.mouseX = 100.0f;
        bridge.mouseY = 0.0f;
        assertEquals(100, Mouse.getX());
        assertEquals(599, Mouse.getY());

        // Top-left (250, 599) -> bottom-left (250, 0)
        bridge.mouseX = 250.0f;
        bridge.mouseY = 599.0f;
        assertEquals(250, Mouse.getX());
        assertEquals(0, Mouse.getY());

        // Top-left (300, 120) -> bottom-left (300, 479)
        bridge.mouseX = 300.0f;
        bridge.mouseY = 120.0f;
        assertEquals(300, Mouse.getX());
        assertEquals(479, Mouse.getY());

        // setCursorPosition converts bottom-left y=50 -> top-left y=549
        Mouse.setCursorPosition(400, 50);
        assertEquals(400.0f, bridge.mouseX);
        assertEquals(549.0f, bridge.mouseY);

        // Delta Y flips sign (down+ -> up+), wheel scales by 120
        bridge.deltaX = 14.0f;
        bridge.deltaY = 22.0f;
        bridge.wheel = 1.5f;
        Mouse.poll();
        assertEquals(14, Mouse.getDX());
        assertEquals(-22, Mouse.getDY());
        assertEquals(180, Mouse.getDWheel());
        // Consumed once -> subsequent reads are 0
        assertEquals(0, Mouse.getDX());
        assertEquals(0, Mouse.getDY());
        assertEquals(0, Mouse.getDWheel());

        // Event stream also flips Y, dY, and scales wheel by 120
        bridge.mouseEvents.add(new MouseEvent(MouseButton.RIGHT, true, 120.0f, 100.0f, 5.0f, -8.0f, -2.0f, 999L));
        assertTrue(Mouse.next());
        assertEquals(1, Mouse.getEventButton());
        assertTrue(Mouse.getEventButtonState());
        assertEquals(120, Mouse.getEventX());
        assertEquals(499, Mouse.getEventY());
        assertEquals(5, Mouse.getEventDX());
        assertEquals(8, Mouse.getEventDY());
        assertEquals(-240, Mouse.getEventDWheel());
        assertEquals(999L, Mouse.getEventNanoseconds());
        assertFalse(Mouse.next());

        // Grabbing resets pending deltas so camera doesn't snap
        bridge.deltaX = 50.0f;
        bridge.deltaY = 50.0f;
        Mouse.setGrabbed(true);
        assertTrue(Mouse.isGrabbed());
        assertEquals(0, Mouse.getDX());
        assertEquals(0, Mouse.getDY());

        bridge.buttonsDown.add(MouseButton.LEFT);
        assertTrue(Mouse.isButtonDown(0));
        assertFalse(Mouse.isButtonDown(1));
        assertEquals("BUTTON0", Mouse.getButtonName(0));
        assertEquals(2, Mouse.getButtonIndex("BUTTON2"));
    }

    @Test
    void keyboardMappingAndRepeatFiltering() throws Exception {
        Display.create();

        bridge.keysDown.add(PhysicalKey.W);
        bridge.keysDown.add(PhysicalKey.LEFT_SHIFT);
        assertTrue(Keyboard.isKeyDown(Keyboard.KEY_W));
        assertTrue(Keyboard.isKeyDown(Keyboard.KEY_LSHIFT));
        assertFalse(Keyboard.isKeyDown(Keyboard.KEY_S));

        bridge.keyEvents.add(new KeyEvent(PhysicalKey.A, 'a', true, false, 100L));
        bridge.keyEvents.add(new KeyEvent(PhysicalKey.A, 'a', true, true, 200L));
        bridge.keyEvents.add(new KeyEvent(PhysicalKey.ESCAPE, '\0', true, false, 300L));

        // Repeat events disabled by default: second event must be skipped
        assertFalse(Keyboard.areRepeatEventsEnabled());
        assertTrue(Keyboard.next());
        assertEquals(Keyboard.KEY_A, Keyboard.getEventKey());
        assertEquals('a', Keyboard.getEventCharacter());
        assertTrue(Keyboard.getEventKeyState());
        assertFalse(Keyboard.isRepeatEvent());
        assertEquals(100L, Keyboard.getEventNanoseconds());

        assertTrue(Keyboard.next());
        assertEquals(Keyboard.KEY_ESCAPE, Keyboard.getEventKey());
        assertEquals(300L, Keyboard.getEventNanoseconds());
        assertFalse(Keyboard.next());

        // Enable repeat events and verify delivery
        Keyboard.enableRepeatEvents(true);
        bridge.keyEvents.add(new KeyEvent(PhysicalKey.SPACE, ' ', true, true, 400L));
        assertTrue(Keyboard.next());
        assertEquals(Keyboard.KEY_SPACE, Keyboard.getEventKey());
        assertTrue(Keyboard.isRepeatEvent());
        assertEquals(' ', Keyboard.getEventCharacter());
    }

    @Test
    void shimUtilitiesMemoryUtilBufferChecksAndGluMath() throws Exception {
        assertEquals("2.9.4", Sys.getVersion());
        assertEquals(1000L, Sys.getTimerResolution());
        assertTrue(Sys.getTime() >= 0L);

        ByteBuffer utf8 = MemoryUtil.encodeUTF8("hello");
        assertEquals(6, utf8.remaining());
        BufferChecks.checkNullTerminated(utf8);
        utf8.limit(5);
        assertEquals("hello", MemoryUtil.decodeUTF8(utf8));

        assertThrows(IllegalStateException.class, () -> BufferChecks.checkFunctionAddress(0L));
        assertThrows(IllegalArgumentException.class, () -> BufferChecks.checkNotNull(null));

        Controllers.create();
        assertTrue(Controllers.isCreated());
        assertEquals(0, Controllers.getControllerCount());
        assertFalse(Controllers.next());
        Controllers.destroy();

        // GLU project/unProject round-trip with identity matrices
        FloatBuffer identity = BufferUtils.createFloatBuffer(16);
        identity.put(0, 1.0f).put(5, 1.0f).put(10, 1.0f).put(15, 1.0f);
        IntBuffer viewport = BufferUtils.createIntBuffer(4);
        viewport.put(new int[] {0, 0, 800, 600}).flip();
        FloatBuffer winPos = BufferUtils.createFloatBuffer(3);
        FloatBuffer objPos = BufferUtils.createFloatBuffer(3);

        assertTrue(GLU.gluProject(0.5f, -0.25f, 0.0f, identity, identity, viewport, winPos));
        assertEquals(600.0f, winPos.get(0), 0.01f);
        assertEquals(225.0f, winPos.get(1), 0.01f);
        assertEquals(0.5f, winPos.get(2), 0.01f);

        assertTrue(GLU.gluUnProject(winPos.get(0), winPos.get(1), winPos.get(2), identity, identity, viewport, objPos));
        assertEquals(0.5f, objPos.get(0), 0.001f);
        assertEquals(-0.25f, objPos.get(1), 0.001f);
        assertEquals(0.0f, objPos.get(2), 0.001f);

        assertEquals("1.3", GLU.gluGetString(GLU.GLU_VERSION));
        assertTrue(GLU.gluCheckExtension("GLU_EXT_nurbs_tessellator", GLU.gluGetString(GLU.GLU_EXTENSIONS)));
        assertNotNull(GLU.gluNewTess());
        assertEquals("Invalid enum (glu)", GLU.gluErrorString(GLU.GLU_INVALID_ENUM));
    }

    private static final class MockWindowBridge implements WindowBridge {
        int width;
        int height;
        float contentScaleX = 1.0f;
        float contentScaleY = 1.0f;
        int x;
        int y;
        String title = "";
        boolean closeRequested;
        boolean focused = true;
        boolean visible = true;
        boolean resizable;
        boolean resized;
        boolean exposed;
        boolean fullscreen;
        boolean vsync;
        boolean mouseGrabbed;
        boolean mouseInside = true;
        float mouseX;
        float mouseY;
        float deltaX;
        float deltaY;
        float wheel;
        int swapCount;
        int pumpCount;
        int sharedClosedCount;
        ContextRequest lastAdoptedRequest;
        ContextResult nextAdoptResult = ContextResult.accept();
        final Set<PhysicalKey> keysDown = EnumSet.noneOf(PhysicalKey.class);
        final Set<MouseButton> buttonsDown = EnumSet.noneOf(MouseButton.class);
        final Queue<KeyEvent> keyEvents = new ArrayDeque<KeyEvent>();
        final Queue<MouseEvent> mouseEvents = new ArrayDeque<MouseEvent>();

        MockWindowBridge(int width, int height) {
            this.width = width;
            this.height = height;
        }

        @Override
        public long handle() {
            return 1L;
        }

        @Override
        public int width() {
            return width;
        }

        @Override
        public int height() {
            return height;
        }

        @Override
        public void size(int w, int h) {
            this.width = w;
            this.height = h;
        }

        @Override
        public float contentScaleX() {
            return contentScaleX;
        }

        @Override
        public float contentScaleY() {
            return contentScaleY;
        }

        @Override
        public int x() {
            return x;
        }

        @Override
        public int y() {
            return y;
        }

        @Override
        public void position(int x, int y) {
            this.x = x;
            this.y = y;
        }

        @Override
        public String title() {
            return title;
        }

        @Override
        public void title(String title) {
            this.title = title;
        }

        @Override
        public boolean closeRequested() {
            return closeRequested;
        }

        @Override
        public boolean focused() {
            return focused;
        }

        @Override
        public boolean visible() {
            return visible;
        }

        @Override
        public boolean resizable() {
            return resizable;
        }

        @Override
        public void resizable(boolean resizable) {
            this.resizable = resizable;
        }

        @Override
        public boolean consumeResized() {
            boolean r = resized;
            resized = false;
            return r;
        }

        @Override
        public boolean consumeExposed() {
            boolean e = exposed;
            exposed = false;
            return e;
        }

        @Override
        public int applyIcons(ByteBuffer... rgbaIcons) {
            return rgbaIcons.length;
        }

        @Override
        public boolean fullscreen() {
            return fullscreen;
        }

        @Override
        public void fullscreen(boolean fullscreen) {
            this.fullscreen = fullscreen;
        }

        @Override
        public void fullscreen(VideoMode mode) {
            this.fullscreen = true;
            this.width = mode.width();
            this.height = mode.height();
        }

        @Override
        public List<VideoMode> videoModes() {
            return Arrays.asList(new VideoMode(width, height, 32, 60), new VideoMode(1920, 1080, 32, 144));
        }

        @Override
        public void vsync(boolean vsync) {
            this.vsync = vsync;
        }

        @Override
        public ContextResult adoptContext(ContextRequest request) {
            this.lastAdoptedRequest = request;
            return nextAdoptResult;
        }

        @Override
        public void makeCurrent() {}

        @Override
        public void releaseContext() {}

        @Override
        public void swapBuffers() {
            swapCount++;
        }

        @Override
        public SharedContext createSharedContext() {
            return new SharedContext() {
                @Override
                public long handle() {
                    return 2L;
                }

                @Override
                public void makeCurrent() {}

                @Override
                public void releaseContext() {}

                @Override
                public void close() {
                    sharedClosedCount++;
                }
            };
        }

        @Override
        public void pump() {
            pumpCount++;
        }

        @Override
        public KeyEvent pollKeyEvent() {
            return keyEvents.poll();
        }

        @Override
        public int queuedKeyEvents() {
            return keyEvents.size();
        }

        @Override
        public boolean keyDown(PhysicalKey key) {
            return keysDown.contains(key);
        }

        @Override
        public void textInput(boolean enabled) {}

        @Override
        public MouseEvent pollMouseEvent() {
            return mouseEvents.poll();
        }

        @Override
        public int queuedMouseEvents() {
            return mouseEvents.size();
        }

        @Override
        public boolean mouseButtonDown(MouseButton button) {
            return buttonsDown.contains(button);
        }

        @Override
        public float mouseX() {
            return mouseX;
        }

        @Override
        public float mouseY() {
            return mouseY;
        }

        @Override
        public void mousePosition(float x, float y) {
            this.mouseX = x;
            this.mouseY = y;
        }

        @Override
        public float consumeMouseDeltaX() {
            float d = deltaX;
            deltaX = 0.0f;
            return d;
        }

        @Override
        public float consumeMouseDeltaY() {
            float d = deltaY;
            deltaY = 0.0f;
            return d;
        }

        @Override
        public float consumeMouseWheel() {
            float w = wheel;
            wheel = 0.0f;
            return w;
        }

        @Override
        public boolean mouseGrabbed() {
            return mouseGrabbed;
        }

        @Override
        public void mouseGrabbed(boolean grabbed) {
            this.mouseGrabbed = grabbed;
        }

        @Override
        public boolean mouseInside() {
            return mouseInside;
        }
    }
}
