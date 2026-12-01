package net.morphismmc.lwjglx.fixture;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import org.lwjgl.BufferChecks;
import org.lwjgl.BufferUtils;
import org.lwjgl.LWJGLException;
import org.lwjgl.LWJGLUtil;
import org.lwjgl.MemoryUtil;
import org.lwjgl.PointerBuffer;
import org.lwjgl.PointerWrapper;
import org.lwjgl.Sys;
import org.lwjgl.input.Controllers;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.EFX10;
import org.lwjgl.openal.OpenALException;
import org.lwjgl.opencl.CL10;
import org.lwjgl.opencl.OpenCLException;
import org.lwjgl.opencl.api.CLBufferRegion;
import org.lwjgl.opengl.ARBBufferObject;
import org.lwjgl.opengl.ContextAttribs;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DisplayMode;
import org.lwjgl.opengl.PixelFormat;
import org.lwjgl.util.WaveData;
import org.lwjgl.util.glu.GLU;
import org.lwjgl.util.vector.Matrix4f;
import org.lwjgl.util.vector.Vector3f;

/**
 * Genuine LWJGL 2.9.4 bytecode fixture compiled solely against {@code lwjgl2ApiClasspath}
 * ({@code --release 8}), executed inside {@code LWJGLXTransformer}'s isolated classloader.
 */
public final class LegacyLwjgl2Exercise {

    private LegacyLwjgl2Exercise() {}

    public static String runCoreAndShimSmoke() throws Exception {
        // 1. Sys & vendored LWJGLUtil / BufferChecks / BufferUtils / MemoryUtil
        String version = Sys.getVersion();
        long res = Sys.getTimerResolution();
        int platform = LWJGLUtil.getPlatform();
        if (platform != LWJGLUtil.PLATFORM_WINDOWS
                && platform != LWJGLUtil.PLATFORM_LINUX
                && platform != LWJGLUtil.PLATFORM_MACOSX) {
            throw new AssertionError("Unexpected platform: " + platform);
        }

        ByteBuffer utf8 = MemoryUtil.encodeUTF8("lwjglx-e2e");
        BufferChecks.checkDirect(utf8);
        BufferChecks.checkNullTerminated(utf8);
        ByteBuffer withoutNull = utf8.duplicate();
        withoutNull.limit(withoutNull.limit() - 1);
        String decoded = MemoryUtil.decodeUTF8(withoutNull);
        if (!"lwjglx-e2e".equals(decoded)) {
            throw new AssertionError("MemoryUtil UTF-8 roundtrip mismatch: " + decoded);
        }

        FloatBuffer fb = BufferUtils.createFloatBuffer(4);
        fb.position(2);
        if (BufferUtils.getElementSizeExponent(fb) != 2 || BufferUtils.getOffset(fb) != 8) {
            throw new AssertionError("BufferUtils patched offset/exponent mismatch");
        }

        // 2. Patched PointerBuffer constructors, covariant returns, and PointerWrapper
        PointerBuffer pb = new PointerBuffer(4);
        pb.put(0x1111L).put(new PointerWrapper() {
            @Override
            public long getPointer() {
                return 0x2222L;
            }
        });
        PointerBuffer flipped = pb.flip();
        if (flipped != pb || flipped.get(0) != 0x1111L || flipped.get(1) != 0x2222L) {
            throw new AssertionError("PointerBuffer patch roundtrip failed");
        }
        int ptrSize = PointerBuffer.getPointerSize();
        if (ptrSize != 4 && ptrSize != 8) {
            throw new AssertionError("Invalid PointerBuffer.getPointerSize(): " + ptrSize);
        }

        // 3. Vendored OpenCL pure-Java utils (CLBufferRegion + opencl.Util reading STUB constants)
        CLBufferRegion region = new CLBufferRegion(16, 64);
        if (region.getOrigin() != 16 || region.getSize() != 64 || CLBufferRegion.STRUCT_SIZE != 2 * ptrSize) {
            throw new AssertionError("CLBufferRegion mismatch");
        }
        try {
            org.lwjgl.opencl.Util.checkCLError(CL10.CL_INVALID_VALUE);
            throw new AssertionError("Expected OpenCLException");
        } catch (OpenCLException expected) {
            if (!expected.getMessage().contains("CL_INVALID_VALUE")) {
                throw new AssertionError("Unexpected OpenCLException message: " + expected.getMessage());
            }
        }

        // 4. Vendored GLU + Vector math
        Vector3f sum = Vector3f.add(new Vector3f(1f, 2f, 3f), new Vector3f(4f, 5f, 6f), null);
        Matrix4f mat = new Matrix4f();
        mat.setIdentity();
        if (sum.x != 5f || sum.y != 7f || sum.z != 9f || mat.m00 != 1f) {
            throw new AssertionError("Vector/Matrix math mismatch");
        }
        String gluVer = GLU.gluGetString(GLU.GLU_VERSION);
        if (!"1.3".equals(gluVer)) {
            throw new AssertionError("Unexpected GLU version: " + gluVer);
        }

        // 5. Patched AL + FORWARD EFX10 constants + REBIND ARBBufferObject constants
        if (AL.isCreated()) {
            throw new AssertionError("Expected AL.isCreated() == false before AL.create()");
        }
        if (EFX10.AL_EFFECT_REVERB == 0 || ARBBufferObject.GL_BUFFER_SIZE_ARB == 0) {
            throw new AssertionError("Missing FORWARD/REBIND compile-time constants");
        }
        try {
            org.lwjgl.openal.EFXUtil.isEfxSupported();
            throw new AssertionError("Expected OpenALException from vendored EFXUtil when AL not created");
        } catch (OpenALException expected) {
            // Expected path through vendored EFXUtil -> patched AL.isCreated().
        }

        // 6. MANUAL WaveData (Java 9+ AudioSystem safe)
        WaveData wave = createTestWaveData();
        if (wave == null || wave.format != AL10.AL_FORMAT_MONO16 || wave.samplerate != 44100) {
            throw new AssertionError("WaveData decode failed");
        }
        wave.dispose();

        // 7. Display / Keyboard / Mouse / Controllers with WindowBridge + vendored
        // PixelFormat/ContextAttribs/DisplayMode
        // Verify legacy PixelFormat validation against vendored PixelFormat private fields
        try {
            Display.create(new PixelFormat().withFloatingPointPacked(true));
            throw new AssertionError("Expected LWJGLException for floating_point_packed");
        } catch (LWJGLException expected) {
            // Expected.
        }

        Display.setDisplayMode(new DisplayMode(1280, 720));
        Display.setTitle("LegacyFixture");
        Display.create(new PixelFormat(24, 8, 24, 8, 0), new ContextAttribs(3, 3).withProfileCore(true));
        if (!Display.isCreated() || Display.getWidth() != 1280 || Display.getHeight() != 720) {
            throw new AssertionError("Display creation mismatch");
        }

        Keyboard.create();
        Mouse.create();
        Controllers.create();
        if (!Keyboard.isCreated() || !Mouse.isCreated() || Controllers.getControllerCount() != 0) {
            throw new AssertionError("Input/Controllers setup mismatch");
        }

        Display.processMessages();
        boolean sawKeyEvent =
                Keyboard.next() && Keyboard.getEventKey() == Keyboard.KEY_W && Keyboard.getEventKeyState();
        boolean sawMouseEvent = Mouse.next() && Mouse.getEventY() == 719 - 100 && Mouse.getEventDWheel() == 120;
        if (!sawKeyEvent || !sawMouseEvent) {
            throw new AssertionError("Input event routing failed: key=" + sawKeyEvent + ", mouse=" + sawMouseEvent);
        }

        Controllers.destroy();
        Mouse.destroy();
        Keyboard.destroy();
        Display.destroy();

        return version + ":" + res + ":" + decoded + ":" + gluVer;
    }

    private static WaveData createTestWaveData() throws Exception {
        byte[] pcm = new byte[4];
        ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).putShort((short) 42).putShort((short) -42);
        AudioFormat fmt = new AudioFormat(44100f, 16, 1, true, false);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (AudioInputStream ais = new AudioInputStream(new ByteArrayInputStream(pcm), fmt, 2)) {
            AudioSystem.write(ais, AudioFileFormat.Type.WAVE, out);
        }
        return WaveData.create(out.toByteArray());
    }
}
