package org.lwjgl.openal;

import java.util.HashMap;
import java.util.concurrent.ConcurrentHashMap;
import net.morphismmc.lwjglx.ALState;

public final class ALCdevice {

    private static final ConcurrentHashMap<Long, ALCdevice> CACHE = new ConcurrentHashMap<>();

    final long device;
    private volatile boolean valid;
    private final HashMap<Long, ALCcontext> contexts = new HashMap<>();

    ALCdevice(long device) {
        this.device = device;
        this.valid = device != 0L;
    }

    static ALCdevice wrap(long handle) {
        if (handle == 0L) {
            return null;
        }
        return CACHE.computeIfAbsent(handle, ALCdevice::new);
    }

    static void invalidate(long handle) {
        if (handle == 0L) {
            return;
        }
        ALCdevice removed = CACHE.remove(handle);
        if (removed != null) {
            removed.setInvalid();
        }
        ALState.onDeviceClosed(handle);
    }

    @Override
    public boolean equals(Object device) {
        if (device instanceof ALCdevice) {
            return ((ALCdevice) device).device == this.device;
        }
        return this == device;
    }

    @Override
    public int hashCode() {
        return (int) (device ^ (device >>> 32));
    }

    @Override
    public String toString() {
        return "ALCdevice[0x" + Long.toHexString(device) + "]";
    }

    void addContext(ALCcontext context) {
        if (context == null) {
            return;
        }
        synchronized (contexts) {
            contexts.put(context.context, context);
        }
    }

    void removeContext(ALCcontext context) {
        if (context == null) {
            return;
        }
        synchronized (contexts) {
            contexts.remove(context.context);
        }
    }

    void setInvalid() {
        valid = false;
        synchronized (contexts) {
            for (ALCcontext context : contexts.values()) {
                ALCcontext.invalidate(context.context);
            }
            contexts.clear();
        }
    }

    public boolean isValid() {
        return valid;
    }
}
