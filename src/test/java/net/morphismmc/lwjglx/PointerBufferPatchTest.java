package net.morphismmc.lwjglx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import net.morphismmc.lwjglx.api.LWJGLXTransformer;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.Pointer;

/**
 * End-to-end tests verifying real baked patches merged through {@link LWJGLXTransformer} in an
 * isolated transforming classloader (covering {@code PointerBufferPatch}, {@code BufferUtilsPatch},
 * {@code GLChecksPatch}, and {@code ALPatch}).
 */
class PointerBufferPatchTest {

    private static final class TransformingClassLoader extends ClassLoader {
        TransformingClassLoader(ClassLoader parent) {
            super(parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            boolean childFirst = name.startsWith("org.lwjgl.")
                    || (name.startsWith("net.morphismmc.lwjglx.")
                            && !name.startsWith("net.morphismmc.lwjglx.api.")
                            && !name.startsWith("net.morphismmc.lwjglx.patchtool.")
                            && !name.equals(PointerBufferPatchTest.class.getName()));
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

    @Test
    void pointerBufferBakedPatchConstructorsAndCovariantMethods() throws Exception {
        assertTrue(LWJGLXTransformer.handles("org/lwjgl/PointerBuffer"));
        TransformingClassLoader loader = new TransformingClassLoader(getClass().getClassLoader());
        Class<?> pbClass = loader.loadClass("org.lwjgl.PointerBuffer");
        Class<?> pwClass = loader.loadClass("org.lwjgl.PointerWrapper");

        // 1. Test restored public PointerBuffer(int) constructor
        Constructor<?> intCtor = pbClass.getConstructor(int.class);
        Object pb = intCtor.newInstance(4);

        Method putLong = pbClass.getMethod("put", long.class);
        Method getIndex = pbClass.getMethod("get", int.class);
        Method flip = pbClass.getMethod("flip");
        Method clear = pbClass.getMethod("clear");
        Method positionSet = pbClass.getMethod("position", int.class);
        Method positionByte = pbClass.getMethod("positionByte");
        Method remainingByte = pbClass.getMethod("remainingByte");
        Method limitSet = pbClass.getMethod("limit", int.class);
        Method mark = pbClass.getMethod("mark");
        Method reset = pbClass.getMethod("reset");
        Method rewind = pbClass.getMethod("rewind");
        Method slice = pbClass.getMethod("slice");
        Method duplicate = pbClass.getMethod("duplicate");
        Method compact = pbClass.getMethod("compact");
        Method getBuffer = pbClass.getMethod("getBuffer");
        Method order = pbClass.getMethod("order");
        Method isReadOnly = pbClass.getMethod("isReadOnly");
        Method putWrapper = pbClass.getMethod("put", pwClass);
        Method putIndexedWrapper = pbClass.getMethod("put", int.class, pwClass);
        Method putPb = pbClass.getMethod("put", pbClass);
        Method compareToObj = pbClass.getMethod("compareTo", Object.class);

        // Verify exact covariant return types (Lorg/lwjgl/PointerBuffer;)
        assertEquals(pbClass, flip.getReturnType());
        assertEquals(pbClass, clear.getReturnType());
        assertEquals(pbClass, positionSet.getReturnType());
        assertEquals(pbClass, limitSet.getReturnType());
        assertEquals(pbClass, mark.getReturnType());
        assertEquals(pbClass, reset.getReturnType());
        assertEquals(pbClass, rewind.getReturnType());
        assertEquals(pbClass, slice.getReturnType());
        assertEquals(pbClass, duplicate.getReturnType());
        assertEquals(pbClass, compact.getReturnType());
        assertEquals(pbClass, putPb.getReturnType());

        // Static helpers
        assertEquals(Pointer.BITS64, pbClass.getMethod("is64Bit").invoke(null));
        assertEquals(Pointer.POINTER_SIZE, pbClass.getMethod("getPointerSize").invoke(null));

        // Write via long and PointerWrapper
        putLong.invoke(pb, 0x1001L);
        putWrapper.invoke(pb, wrapper(loader, pwClass, 0x2002L));
        assertEquals(2 * Pointer.POINTER_SIZE, positionByte.invoke(pb));
        assertEquals(2 * Pointer.POINTER_SIZE, remainingByte.invoke(pb));

        assertSame(pb, flip.invoke(pb));
        assertEquals(0, positionByte.invoke(pb));
        assertEquals(2 * Pointer.POINTER_SIZE, remainingByte.invoke(pb));
        assertEquals(0x1001L, getIndex.invoke(pb, 0));
        assertEquals(0x2002L, getIndex.invoke(pb, 1));

        putIndexedWrapper.invoke(pb, 1, wrapper(loader, pwClass, 0x3003L));
        assertEquals(0x3003L, getIndex.invoke(pb, 1));

        // Mark / reset / rewind / duplicate / slice / order / getBuffer
        assertSame(pb, positionSet.invoke(pb, 1));
        assertSame(pb, mark.invoke(pb));
        assertSame(pb, positionSet.invoke(pb, 2));
        assertSame(pb, reset.invoke(pb));
        assertEquals(Pointer.POINTER_SIZE, positionByte.invoke(pb));

        Object sliced = slice.invoke(pb);
        assertEquals(0x3003L, getIndex.invoke(sliced, 0));

        assertSame(pb, rewind.invoke(pb));
        Object dup = duplicate.invoke(pb);
        assertEquals(0, compareToObj.invoke(pb, dup));
        assertEquals(ByteOrder.nativeOrder(), order.invoke(pb));
        assertFalse((Boolean) isReadOnly.invoke(pb));

        ByteBuffer rawView = (ByteBuffer) getBuffer.invoke(pb);
        assertNotNull(rawView);
        assertEquals(2 * Pointer.POINTER_SIZE, rawView.limit());

        // 2. Test restored public PointerBuffer(ByteBuffer) constructor & put(PointerBuffer)
        ByteBuffer backing = ByteBuffer.allocateDirect(2 * Pointer.POINTER_SIZE).order(ByteOrder.nativeOrder());
        Constructor<?> bbCtor = pbClass.getConstructor(ByteBuffer.class);
        Object pb2 = bbCtor.newInstance(backing);
        putPb.invoke(pb2, pb);
        flip.invoke(pb2);
        assertEquals(0x1001L, getIndex.invoke(pb2, 0));
        assertEquals(0x3003L, getIndex.invoke(pb2, 1));
    }

    @Test
    void bufferUtilsGlChecksAndAlBakedPatches() throws Exception {
        TransformingClassLoader loader = new TransformingClassLoader(getClass().getClassLoader());

        // BufferUtilsPatch
        Class<?> buClass = loader.loadClass("org.lwjgl.BufferUtils");
        Object buInstance = buClass.getConstructor().newInstance();
        assertNotNull(buInstance);
        Method exp = buClass.getMethod("getElementSizeExponent", Buffer.class);
        Method off = buClass.getMethod("getOffset", Buffer.class);
        FloatBuffer fb = ByteBuffer.allocateDirect(32).asFloatBuffer();
        fb.position(3);
        assertEquals(2, exp.invoke(null, fb));
        assertEquals(12, off.invoke(null, fb));

        // GLChecksPatch (GLChecks is package-private in org.lwjgl.opengl)
        Class<?> checksClass = loader.loadClass("org.lwjgl.opengl.GLChecks");
        Method calc = checksClass.getMethod(
                "calculateImageStorage", Buffer.class, int.class, int.class, int.class, int.class, int.class);
        calc.setAccessible(true);
        IntBuffer imgBuf = ByteBuffer.allocateDirect(64).asIntBuffer();
        int elements = (Integer) calc.invoke(
                null, imgBuf, org.lwjgl.opengl.GL11.GL_RGBA, org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE, 4, 4, 1);
        // 4 * 4 * 4 bytes = 64 bytes -> 16 ints
        assertEquals(16, elements);

        // ALPatch
        Class<?> alClass = loader.loadClass("org.lwjgl.openal.AL");
        assertFalse((Boolean) alClass.getMethod("isCreated").invoke(null));
        // destroy() was upgraded from package-private to public via @Replace
        Method destroy = alClass.getMethod("destroy");
        assertNotNull(destroy);

        // Vendored GLU + patched GL11 linkage (GL11.glMultMatrix / GL11.glGetInteger)
        Class<?> gl11Class = loader.loadClass("org.lwjgl.opengl.GL11");
        assertNotNull(gl11Class.getMethod("glMultMatrix", FloatBuffer.class));
        assertNotNull(gl11Class.getMethod("glGetInteger", int.class, IntBuffer.class));
        Class<?> gluClass = loader.loadClass("org.lwjgl.util.glu.GLU");
        assertEquals("1.3", gluClass.getMethod("gluGetString", int.class).invoke(null, 100800));
        assertNotNull(gluClass.getMethod("gluNewTess").invoke(null));
    }

    private static Object wrapper(ClassLoader loader, Class<?> pwClass, long addr) {
        return Proxy.newProxyInstance(loader, new Class<?>[] {pwClass}, (proxy, method, args) -> addr);
    }
}
