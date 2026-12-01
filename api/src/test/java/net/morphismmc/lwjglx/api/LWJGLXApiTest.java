package net.morphismmc.lwjglx.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.morphismmc.lwjglx.patchtool.ClassPatcher;
import net.morphismmc.lwjglx.patchtool.PatchApplier;
import net.morphismmc.lwjglx.patchtool.PatchManifest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

class LWJGLXApiTest {

    @AfterEach
    void tearDown() {
        LWJGLX.clearWindowBridge();
    }

    @Test
    void windowBridgeRegistrationLifecycle() {
        assertFalse(LWJGLX.hasWindowBridge());
        assertNull(LWJGLX.findWindowBridge());
        assertThrows(IllegalStateException.class, LWJGLX::windowBridge);

        WindowBridge stub = new StubWindowBridge();
        LWJGLX.setWindowBridge(stub);
        assertTrue(LWJGLX.hasWindowBridge());
        assertSame(stub, LWJGLX.windowBridge());
        assertSame(stub, LWJGLX.findWindowBridge());

        LWJGLX.clearWindowBridge();
        assertFalse(LWJGLX.hasWindowBridge());
    }

    @Test
    void valueTypesAndEnumsHonorContracts() {
        VideoMode mode = new VideoMode(1920, 1080, 32, 144);
        assertEquals(1920, mode.width());
        assertEquals(1080, mode.height());
        assertEquals(32, mode.bitsPerPixel());
        assertEquals(144, mode.refreshRate());
        assertEquals(mode, new VideoMode(1920, 1080, 32, 144));
        assertThrows(IllegalArgumentException.class, () -> new VideoMode(0, 1080, 32, 60));

        ContextRequest req = ContextRequest.builder()
                .version(3, 3)
                .profile(ContextRequest.Profile.COMPATIBILITY)
                .forwardCompatible(false)
                .debug(true)
                .robustAccess(true)
                .colorBits(24)
                .alphaBits(8)
                .depthBits(24)
                .stencilBits(8)
                .samples(4)
                .srgb(true)
                .stereo(false)
                .build();
        assertEquals(3, req.majorVersion());
        assertEquals(3, req.minorVersion());
        assertEquals(ContextRequest.Profile.COMPATIBILITY, req.profile());
        assertTrue(req.debug());
        assertTrue(req.robustAccess());
        assertEquals(24, req.colorBits());
        assertEquals(8, req.alphaBits());
        assertEquals(24, req.depthBits());
        assertEquals(8, req.stencilBits());
        assertEquals(4, req.samples());
        assertTrue(req.srgb());
        assertFalse(req.stereo());

        ContextResult ok = ContextResult.accept();
        assertTrue(ok.accepted());
        assertNull(ok.rejectionReason());

        ContextResult rejected = ContextResult.reject("Core profile mismatch");
        assertFalse(rejected.accepted());
        assertEquals("Core profile mismatch", rejected.rejectionReason());
        assertThrows(IllegalArgumentException.class, () -> ContextResult.reject("   "));

        KeyEvent keyEvent = new KeyEvent(PhysicalKey.LEFT_ALT, '\0', true, false, 12345L);
        assertEquals(PhysicalKey.LEFT_ALT, keyEvent.key());
        assertEquals('\0', keyEvent.character());
        assertTrue(keyEvent.pressed());
        assertFalse(keyEvent.repeat());
        assertEquals(12345L, keyEvent.timestampNanos());

        MouseEvent moveEvent = new MouseEvent(null, false, 100.5f, 200.5f, 3.0f, -2.0f, 1.0f, 99L);
        assertNull(moveEvent.button());
        assertEquals(100.5f, moveEvent.x());
        assertEquals(1.0f, moveEvent.wheelDelta());

        assertEquals(MouseButton.LEFT, MouseButton.fromIndex(0));
        assertEquals(MouseButton.BUTTON_8, MouseButton.fromIndex(7));
        assertNull(MouseButton.fromIndex(-1));
        assertNull(MouseButton.fromIndex(8));
    }

    @Test
    void transformerEnforcesOrgLwjglPrefixAndAppliesPatches() throws Exception {
        String target = "org/lwjgl/opengl/TestGL";
        String nonLwjgl = "com/example/Other";

        ClassWriter targetCw = new ClassWriter(0);
        targetCw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, target, null, "java/lang/Object", null);
        emitDefaultCtor(targetCw);
        targetCw.visitEnd();
        byte[] targetBytes = targetCw.toByteArray();

        ClassWriter patchCw = new ClassWriter(0);
        patchCw.visit(
                Opcodes.V1_8,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL,
                "org/lwjgl/opengl/TestGLPatch",
                null,
                "java/lang/Object",
                null);
        AnnotationVisitor av = patchCw.visitAnnotation(ClassPatcher.PATCH_DESC, false);
        av.visit("value", Type.getObjectType(target));
        av.visitEnd();
        patchCw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "GL_TEST", "I", null, 777)
                .visitEnd();
        patchCw.visitEnd();

        ClassPatcher.BakedPatch baked = ClassPatcher.bake(target, Collections.singletonList(patchCw.toByteArray()));

        Map<String, String> manifest = new HashMap<>();
        manifest.put(target, baked.digest());
        manifest.put(nonLwjgl, baked.digest());

        Map<String, byte[]> resources = new HashMap<>();
        resources.put(
                PatchManifest.INDEX_RESOURCE, PatchManifest.write(manifest).getBytes(StandardCharsets.UTF_8));
        resources.put(PatchManifest.patchResourcePath(target), baked.bytes());

        PatchApplier applier = PatchApplier.fromSource(resources::get, "memory");

        assertTrue(LWJGLXTransformer.handles(applier, target));
        assertFalse(LWJGLXTransformer.handles(applier, nonLwjgl));
        assertFalse(LWJGLXTransformer.handles(applier, null));

        byte[] untouched = LWJGLXTransformer.transform(applier, nonLwjgl, targetBytes, null);
        assertSame(targetBytes, untouched);

        byte[] transformed = LWJGLXTransformer.transform(applier, target, targetBytes, null);
        Class<?> loaded = new ClassLoader(LWJGLXApiTest.class.getClassLoader()) {
            Class<?> load() {
                return defineClass(target.replace('/', '.'), transformed, 0, transformed.length);
            }
        }.load();
        assertEquals(777, loaded.getField("GL_TEST").getInt(null));
    }

    private static void emitDefaultCtor(ClassWriter cw) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(1, 1);
        mv.visitEnd();
    }

    private static final class StubWindowBridge implements WindowBridge {
        @Override
        public long handle() {
            return 1L;
        }

        @Override
        public int width() {
            return 800;
        }

        @Override
        public int height() {
            return 600;
        }

        @Override
        public void size(int width, int height) {}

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
            return "test";
        }

        @Override
        public void title(String title) {}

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
            return false;
        }

        @Override
        public void resizable(boolean resizable) {}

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
            return false;
        }

        @Override
        public void fullscreen(boolean fullscreen) {}

        @Override
        public void fullscreen(VideoMode mode) {}

        @Override
        public List<VideoMode> videoModes() {
            return Collections.singletonList(new VideoMode(800, 600, 32, 60));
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
            throw new UnsupportedOperationException();
        }

        @Override
        public void pump() {}

        @Override
        public KeyEvent pollKeyEvent() {
            return null;
        }

        @Override
        public int queuedKeyEvents() {
            return 0;
        }

        @Override
        public boolean keyDown(PhysicalKey key) {
            return false;
        }

        @Override
        public void textInput(boolean enabled) {}

        @Override
        public MouseEvent pollMouseEvent() {
            return null;
        }

        @Override
        public int queuedMouseEvents() {
            return 0;
        }

        @Override
        public boolean mouseButtonDown(MouseButton button) {
            return false;
        }

        @Override
        public float mouseX() {
            return 0;
        }

        @Override
        public float mouseY() {
            return 0;
        }

        @Override
        public void mousePosition(float x, float y) {}

        @Override
        public float consumeMouseDeltaX() {
            return 0;
        }

        @Override
        public float consumeMouseDeltaY() {
            return 0;
        }

        @Override
        public float consumeMouseWheel() {
            return 0;
        }

        @Override
        public boolean mouseGrabbed() {
            return false;
        }

        @Override
        public void mouseGrabbed(boolean grabbed) {}

        @Override
        public boolean mouseInside() {
            return true;
        }
    }
}
