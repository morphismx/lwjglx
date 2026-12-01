package net.morphismmc.lwjglx;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import net.morphismmc.lwjglx.api.ContextRequest;
import net.morphismmc.lwjglx.api.ContextResult;
import net.morphismmc.lwjglx.api.KeyEvent;
import net.morphismmc.lwjglx.api.LWJGLX;
import net.morphismmc.lwjglx.api.LWJGLXTransformer;
import net.morphismmc.lwjglx.api.MouseButton;
import net.morphismmc.lwjglx.api.MouseEvent;
import net.morphismmc.lwjglx.api.PhysicalKey;
import net.morphismmc.lwjglx.api.SharedContext;
import net.morphismmc.lwjglx.api.VideoMode;
import net.morphismmc.lwjglx.api.WindowBridge;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * End-to-end test loading real LWJGL 2.9.4 compiled bytecode ({@code src/legacyFixture}) inside
 * an isolated {@link LWJGLXTransformer} classloader backed by LWJGL 3, baked patches, shims, and
 * a mock {@link WindowBridge}.
 */
class LegacyFixtureEndToEndTest {

    @AfterEach
    void resetBridge() {
        LWJGLX.clearWindowBridge();
    }

    @Test
    void legacyLwjgl2FixtureLinksAndRunsAcrossShimsVendorForwardRebindAndBakedPatches() throws Exception {
        MockWindowBridge bridge = new MockWindowBridge();
        bridge.keys.add(new KeyEvent(PhysicalKey.W, 'w', true, false, 1L));
        bridge.mice.add(new MouseEvent(null, false, 50f, 100f, 10f, -5f, 1.0f, 2L));
        LWJGLX.setWindowBridge(bridge);

        FixtureTransformingClassLoader loader =
                new FixtureTransformingClassLoader(getClass().getClassLoader());
        Class<?> fixture = loader.loadClass("net.morphismmc.lwjglx.fixture.LegacyLwjgl2Exercise");
        Method smoke = fixture.getMethod("runCoreAndShimSmoke");
        String result = (String) smoke.invoke(null);
        assertEquals("2.9.4:1000:lwjglx-e2e:1.3", result);
    }

    private static final class FixtureTransformingClassLoader extends ClassLoader {
        FixtureTransformingClassLoader(ClassLoader parent) {
            super(parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            boolean childFirst = name.startsWith("org.lwjgl.")
                    || name.startsWith("net.morphismmc.lwjglx.fixture.")
                    || (name.startsWith("net.morphismmc.lwjglx.")
                            && !name.startsWith("net.morphismmc.lwjglx.api.")
                            && !name.startsWith("net.morphismmc.lwjglx.patchtool.")
                            && !name.equals(LegacyFixtureEndToEndTest.class.getName()));
            if (childFirst) {
                synchronized (getClassLoadingLock(name)) {
                    Class<?> loaded = findLoadedClass(name);
                    if (loaded == null) {
                        String internal = name.replace('.', '/');
                        byte[] bytes = readResource(internal + ".class");
                        if (LWJGLXTransformer.handles(internal)) {
                            bytes = LWJGLXTransformer.transform(internal, bytes, this);
                        }
                        loaded = defineClass(name, bytes, 0, bytes.length);
                    }
                    if (resolve) {
                        resolveClass(loaded);
                    }
                    return loaded;
                }
            }
            return super.loadClass(name, resolve);
        }

        private byte[] readResource(String path) throws ClassNotFoundException {
            try (InputStream in = getParent().getResourceAsStream(path)) {
                if (in == null) {
                    throw new ClassNotFoundException(path);
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    out.write(buf, 0, n);
                }
                return out.toByteArray();
            } catch (IOException e) {
                throw new ClassNotFoundException(path, e);
            }
        }
    }

    private static final class MockWindowBridge implements WindowBridge {
        final Queue<KeyEvent> keys = new ArrayDeque<>();
        final Queue<MouseEvent> mice = new ArrayDeque<>();
        int w = 1280;
        int h = 720;
        String currentTitle = "";
        boolean isResizable = true;
        boolean isFullscreen;
        boolean isGrabbed;

        @Override
        public long handle() {
            return 1L;
        }

        @Override
        public int width() {
            return w;
        }

        @Override
        public int height() {
            return h;
        }

        @Override
        public void size(int width, int height) {
            this.w = width;
            this.h = height;
        }

        @Override
        public int x() {
            return 0;
        }

        @Override
        public int y() {
            return 0;
        }

        @Override
        public void position(int x, int y) {}

        @Override
        public String title() {
            return currentTitle;
        }

        @Override
        public void title(String title) {
            this.currentTitle = title;
        }

        @Override
        public boolean closeRequested() {
            return false;
        }

        @Override
        public boolean focused() {
            return true;
        }

        @Override
        public boolean visible() {
            return true;
        }

        @Override
        public boolean resizable() {
            return isResizable;
        }

        @Override
        public void resizable(boolean resizable) {
            this.isResizable = resizable;
        }

        @Override
        public boolean consumeResized() {
            return false;
        }

        @Override
        public boolean consumeExposed() {
            return false;
        }

        @Override
        public int applyIcons(ByteBuffer... rgbaIcons) {
            return rgbaIcons.length;
        }

        @Override
        public boolean fullscreen() {
            return isFullscreen;
        }

        @Override
        public void fullscreen(boolean fullscreen) {
            this.isFullscreen = fullscreen;
        }

        @Override
        public void fullscreen(VideoMode mode) {
            this.w = mode.width();
            this.h = mode.height();
            this.isFullscreen = true;
        }

        @Override
        public List<VideoMode> videoModes() {
            return List.of(new VideoMode(1280, 720, 32, 60));
        }

        @Override
        public void vsync(boolean vsync) {}

        @Override
        public ContextResult adoptContext(ContextRequest request) {
            return ContextResult.accept();
        }

        @Override
        public void makeCurrent() {}

        @Override
        public void releaseContext() {}

        @Override
        public void swapBuffers() {}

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
                public void close() {}
            };
        }

        @Override
        public void pump() {}

        @Override
        public KeyEvent pollKeyEvent() {
            return keys.poll();
        }

        @Override
        public int queuedKeyEvents() {
            return keys.size();
        }

        @Override
        public boolean keyDown(PhysicalKey key) {
            return false;
        }

        @Override
        public void textInput(boolean enabled) {}

        @Override
        public MouseEvent pollMouseEvent() {
            return mice.poll();
        }

        @Override
        public int queuedMouseEvents() {
            return mice.size();
        }

        @Override
        public boolean mouseButtonDown(MouseButton button) {
            return false;
        }

        @Override
        public float mouseX() {
            return 50f;
        }

        @Override
        public float mouseY() {
            return 100f;
        }

        @Override
        public void mousePosition(float x, float y) {}

        @Override
        public float consumeMouseDeltaX() {
            return 0f;
        }

        @Override
        public float consumeMouseDeltaY() {
            return 0f;
        }

        @Override
        public float consumeMouseWheel() {
            return 0f;
        }

        @Override
        public boolean mouseGrabbed() {
            return isGrabbed;
        }

        @Override
        public void mouseGrabbed(boolean grabbed) {
            this.isGrabbed = grabbed;
        }

        @Override
        public boolean mouseInside() {
            return true;
        }
    }
}
