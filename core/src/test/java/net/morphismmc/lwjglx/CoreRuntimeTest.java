package net.morphismmc.lwjglx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import net.morphismmc.lwjglx.api.PhysicalKey;
import net.morphismmc.lwjglx.generated.KeyboardConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.Pointer;

class CoreRuntimeTest {

    @AfterEach
    void tearDown() {
        ALState.markDestroyed();
        DebugCallbacks.clearAll();
        GLClientArrays.clear();
    }

    @Test
    void keyMappingsRoundTripAndAliases() {
        assertEquals(PhysicalKey.ESCAPE, KeyMappings.toPhysicalKey(KeyboardConstants.KEY_ESCAPE));
        assertEquals(KeyboardConstants.KEY_ESCAPE, KeyMappings.toLwjgl2Key(PhysicalKey.ESCAPE));
        assertEquals(PhysicalKey.W, KeyMappings.toPhysicalKey(KeyboardConstants.KEY_W));
        assertEquals(KeyboardConstants.KEY_W, KeyMappings.toLwjgl2Key(PhysicalKey.W));
        assertEquals(PhysicalKey.LEFT_SHIFT, KeyMappings.toPhysicalKey(KeyboardConstants.KEY_LSHIFT));
        assertEquals(KeyboardConstants.KEY_LSHIFT, KeyMappings.toLwjgl2Key(PhysicalKey.LEFT_SHIFT));
        assertEquals(PhysicalKey.ENTER, KeyMappings.toPhysicalKey(KeyboardConstants.KEY_RETURN));
        assertEquals(KeyboardConstants.KEY_RETURN, KeyMappings.toLwjgl2Key(PhysicalKey.ENTER));
        assertEquals(PhysicalKey.LEFT_META, KeyMappings.toPhysicalKey(KeyboardConstants.KEY_LMETA));
        assertEquals(KeyboardConstants.KEY_LMETA, KeyMappings.toLwjgl2Key(PhysicalKey.LEFT_META));

        assertEquals("ESCAPE", KeyMappings.keyName(KeyboardConstants.KEY_ESCAPE));
        assertEquals("LMETA", KeyMappings.keyName(KeyboardConstants.KEY_LMETA));
        assertEquals(KeyboardConstants.KEY_LMETA, KeyMappings.keyIndex("LMETA"));
        assertEquals(KeyboardConstants.KEY_LWIN, KeyMappings.keyIndex("LWIN"));
        assertEquals(KeyboardConstants.KEY_RMETA, KeyMappings.keyIndex("RWIN"));
        assertEquals(KeyboardConstants.KEY_A, KeyMappings.keyIndex("a"));

        assertEquals(PhysicalKey.UNKNOWN, KeyMappings.toPhysicalKey(-1));
        assertEquals(PhysicalKey.UNKNOWN, KeyMappings.toPhysicalKey(999));
        assertEquals(KeyboardConstants.KEY_NONE, KeyMappings.toLwjgl2Key(null));
        assertNull(KeyMappings.keyName(-1));
        assertEquals(KeyboardConstants.KEY_NONE, KeyMappings.keyIndex(null));
    }

    @Test
    void alStateTracksLifecycleHandles() {
        assertFalse(ALState.isCreated());
        assertEquals(0L, ALState.deviceHandle());
        assertEquals(0L, ALState.contextHandle());

        ALState.markCreated(100L, 200L);
        assertTrue(ALState.isCreated());
        assertEquals(100L, ALState.deviceHandle());
        assertEquals(200L, ALState.contextHandle());

        ALState.updateCurrentContext(100L, 300L);
        assertEquals(300L, ALState.contextHandle());

        ALState.onContextDestroyed(300L);
        assertEquals(0L, ALState.contextHandle());
        assertEquals(100L, ALState.deviceHandle());

        ALState.onDeviceClosed(100L);
        assertEquals(0L, ALState.deviceHandle());

        ALState.markDestroyed();
        assertFalse(ALState.isCreated());
    }

    @Test
    void bufferBoundsValidatesDirectnessNullAndSize() {
        ByteBuffer direct = ByteBuffer.allocateDirect(16);
        BufferBounds.check(direct, 16);
        BufferBounds.checkSafe((ByteBuffer) null, 4);

        assertThrows(IllegalArgumentException.class, () -> BufferBounds.check((ByteBuffer) null, 1));
        assertThrows(IllegalArgumentException.class, () -> BufferBounds.check(ByteBuffer.allocate(16), 1));
        assertThrows(IllegalArgumentException.class, () -> BufferBounds.check(direct, 17));

        PointerBuffer pb = PointerBuffer.allocateDirect(2);
        BufferBounds.check(pb, 2);
        BufferBounds.checkSafe((PointerBuffer) null, 2);
        assertThrows(IllegalArgumentException.class, () -> BufferBounds.check(pb, 3));
    }

    @Test
    void glClientArraysAndDebugCallbacksRetainReferences() {
        FloatBuffer verts = BufferUtils.createFloatBuffer(12);
        GLClientArrays.keep(0, verts);
        GLClientArrays.keep(24, verts);
        GLClientArrays.keepVertexAttrib(3, verts);

        assertSame(verts, GLClientArrays.get(0));
        assertSame(verts, GLClientArrays.get(24));
        assertSame(verts, GLClientArrays.getVertexAttrib(3));

        GLClientArrays.clear();
        assertNull(GLClientArrays.get(0));
        assertNull(GLClientArrays.getVertexAttrib(3));

        Object cb = new Object();
        DebugCallbacks.set(DebugCallbacks.SLOT_KHR, cb);
        assertSame(cb, DebugCallbacks.get(DebugCallbacks.SLOT_KHR));
        DebugCallbacks.set(DebugCallbacks.SLOT_KHR, null);
        assertNull(DebugCallbacks.get(DebugCallbacks.SLOT_KHR));
        assertThrows(IllegalArgumentException.class, () -> DebugCallbacks.set(99, cb));
    }

    @Test
    void nativeViewsPointerBuffersAndDispatchHelpers() {
        assertNull(NativeViews.byteBufferSafe(0L, 16));
        assertThrows(IllegalArgumentException.class, () -> NativeViews.byteBufferSafe(1234L, -1L));

        ByteBuffer backing = PointerBuffers.allocate(3);
        assertEquals(3 * Pointer.POINTER_SIZE, backing.capacity());
        assertEquals(3, PointerBuffers.pointerCount(backing));

        PointerBuffer pb = PointerBuffer.create(backing);
        pb.put(0, 0x11223344L);
        pb.position(1);
        assertEquals(pb.address(), PointerBuffers.address(pb));
        assertEquals(0L, PointerBuffers.addressSafe(null));

        ByteBuffer view = PointerBuffers.backingByteBuffer(pb);
        assertEquals(Pointer.POINTER_SIZE, view.position());
        assertEquals(3 * Pointer.POINTER_SIZE, view.limit());

        long addr = MemoryUtil.memAddress(backing);
        ByteBuffer safe = NativeViews.byteBufferSafe(addr, 8);
        assertNotNull(safe);
        assertEquals(8, safe.capacity());

        assertNull(GLNativeDispatch.mapped(0L, 8, null));
        ByteBuffer reused = GLNativeDispatch.mapped(addr, backing.capacity(), backing);
        assertSame(backing, reused);
        assertEquals(0L, GLNativeDispatch.getFunctionAddress(null, "glFoo"));
        assertTrue(GLNativeDispatch.queryDriverExtensions(null).isEmpty());
    }
}
