package org.lwjgl.openal;

import java.nio.IntBuffer;
import net.morphismmc.lwjglx.ALState;
import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(ALC10.class)
public final class ALC10Patch {

    private ALC10Patch() {}

    public static ALCdevice alcOpenDevice(String devicename) {
        return ALCdevice.wrap(ALC10.alcOpenDevice((CharSequence) devicename));
    }

    public static boolean alcCloseDevice(ALCdevice device) {
        long handle = device == null ? 0L : device.device;
        boolean closed = ALC10.alcCloseDevice(handle);
        if (closed && handle != 0L) {
            ALCdevice.invalidate(handle);
        }
        return closed;
    }

    public static ALCcontext alcCreateContext(ALCdevice device, IntBuffer attrList) {
        long devHandle = device == null ? 0L : device.device;
        long ctxHandle = ALC10.alcCreateContext(devHandle, attrList);
        ALCcontext ctx = ALCcontext.wrap(ctxHandle);
        if (device != null && ctx != null) {
            device.addContext(ctx);
        }
        return ctx;
    }

    public static void alcDestroyContext(ALCcontext context) {
        if (context == null) {
            return;
        }
        long handle = context.context;
        long devHandle = handle != 0L ? ALC10.alcGetContextsDevice(handle) : 0L;
        if (devHandle != 0L) {
            ALCdevice dev = ALCdevice.wrap(devHandle);
            if (dev != null) {
                dev.removeContext(context);
            }
        }
        ALC10.alcDestroyContext(handle);
        ALCcontext.invalidate(handle);
    }

    public static int alcMakeContextCurrent(ALCcontext context) {
        long handle = context == null ? 0L : context.context;
        boolean ok = ALC10.alcMakeContextCurrent(handle);
        if (ok) {
            if (handle != 0L) {
                long dev = ALC10.alcGetContextsDevice(handle);
                ALState.updateCurrentContext(dev, handle);
                if (dev != 0L) {
                    try {
                        AL.getCapabilities();
                    } catch (IllegalStateException missingCaps) {
                        AL.createCapabilities(ALC.createCapabilities(dev));
                    }
                }
            } else {
                ALState.updateCurrentContext(0L, 0L);
            }
        }
        return ok ? ALC10.ALC_TRUE : ALC10.ALC_FALSE;
    }
}
