package org.lwjgl.openal;

import java.nio.IntBuffer;
import java.util.concurrent.ConcurrentHashMap;
import net.morphismmc.lwjglx.ALState;
import org.lwjgl.BufferUtils;

public final class ALCcontext {

    private static final ConcurrentHashMap<Long, ALCcontext> CACHE = new ConcurrentHashMap<>();

    final long context;
    private volatile boolean valid;

    ALCcontext(long context) {
        this.context = context;
        this.valid = context != 0L;
    }

    static ALCcontext wrap(long handle) {
        if (handle == 0L) {
            return null;
        }
        return CACHE.computeIfAbsent(handle, ALCcontext::new);
    }

    static void invalidate(long handle) {
        if (handle == 0L) {
            return;
        }
        ALCcontext removed = CACHE.remove(handle);
        if (removed != null) {
            removed.setInvalid();
        }
        ALState.onContextDestroyed(handle);
    }

    @Override
    public boolean equals(Object context) {
        if (context instanceof ALCcontext) {
            return ((ALCcontext) context).context == this.context;
        }
        return this == context;
    }

    @Override
    public int hashCode() {
        return (int) (context ^ (context >>> 32));
    }

    @Override
    public String toString() {
        return "ALCcontext[0x" + Long.toHexString(context) + "]";
    }

    static IntBuffer createAttributeList(int contextFrequency, int contextRefresh, int contextSync) {
        IntBuffer attribList = BufferUtils.createIntBuffer(7);
        attribList.put(ALC10.ALC_FREQUENCY);
        attribList.put(contextFrequency);
        attribList.put(ALC10.ALC_REFRESH);
        attribList.put(contextRefresh);
        attribList.put(ALC10.ALC_SYNC);
        attribList.put(contextSync);
        attribList.put(0);
        attribList.flip();
        return attribList;
    }

    void setInvalid() {
        valid = false;
    }

    public boolean isValid() {
        return valid;
    }
}
