package org.lwjgl;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import net.morphismmc.lwjglx.PointerBuffers;
import net.morphismmc.lwjglx.patchtool.Patch;
import net.morphismmc.lwjglx.patchtool.PatchConstructor;
import net.morphismmc.lwjglx.patchtool.Replace;
import org.lwjgl.system.CustomBuffer;
import org.lwjgl.system.Pointer;

@Patch(PointerBuffer.class)
public abstract class PointerBufferPatch extends CustomBuffer<PointerBuffer> {

    @PatchConstructor
    public PointerBufferPatch(int capacity) {
        this(PointerBuffers.allocate(capacity));
    }

    @PatchConstructor
    public PointerBufferPatch(ByteBuffer source) {
        super(
                PointerBuffers.currentAddress(source),
                PointerBuffers.requireDirect(source),
                -1,
                0,
                PointerBuffers.pointerCount(source),
                PointerBuffers.pointerCount(source));
    }

    public ByteBuffer getBuffer() {
        return PointerBuffers.backingByteBuffer((PointerBuffer) (Object) this);
    }

    public static boolean is64Bit() {
        return Pointer.BITS64;
    }

    public static int getPointerSize() {
        return Pointer.POINTER_SIZE;
    }

    public final int positionByte() {
        return position() * Pointer.POINTER_SIZE;
    }

    public final int remainingByte() {
        return remaining() * Pointer.POINTER_SIZE;
    }

    protected PointerBuffer newInstance(ByteBuffer source) {
        return PointerBuffer.create(PointerBuffers.requireDirect(source));
    }

    @Override
    public PointerBuffer position(int newPosition) {
        return super.position(newPosition);
    }

    @Override
    public PointerBuffer limit(int newLimit) {
        return super.limit(newLimit);
    }

    @Override
    public PointerBuffer mark() {
        return super.mark();
    }

    @Override
    public PointerBuffer reset() {
        return super.reset();
    }

    @Override
    public PointerBuffer clear() {
        return super.clear();
    }

    @Override
    public PointerBuffer flip() {
        return super.flip();
    }

    @Override
    public PointerBuffer rewind() {
        return super.rewind();
    }

    @Override
    public PointerBuffer slice() {
        return super.slice();
    }

    @Override
    public PointerBuffer duplicate() {
        return super.duplicate();
    }

    @Override
    public PointerBuffer compact() {
        return super.compact();
    }

    @Override
    public PointerBuffer put(PointerBuffer src) {
        return super.put(src);
    }

    public PointerBuffer asReadOnlyBuffer() {
        return super.duplicate();
    }

    public boolean isReadOnly() {
        return false;
    }

    public ByteOrder order() {
        return ByteOrder.nativeOrder();
    }

    public PointerBuffer put(PointerWrapper pointer) {
        return ((PointerBuffer) (Object) this).put(pointer.getPointer());
    }

    public PointerBuffer put(int index, PointerWrapper pointer) {
        return ((PointerBuffer) (Object) this).put(index, pointer.getPointer());
    }

    @Replace
    public int compareTo(Object o) {
        return ((PointerBuffer) (Object) this).compareTo((PointerBuffer) o);
    }
}
