package org.lwjgl.openal;

import java.nio.IntBuffer;
import net.morphismmc.lwjglx.ALState;
import net.morphismmc.lwjglx.patchtool.Patch;
import net.morphismmc.lwjglx.patchtool.Replace;
import org.lwjgl.LWJGLException;

@Patch(AL.class)
public final class ALPatch {

    private ALPatch() {}

    public static boolean isCreated() {
        return ALState.isCreated();
    }

    public static ALCcontext getContext() {
        return ALCcontext.wrap(ALState.contextHandle());
    }

    public static ALCdevice getDevice() {
        return ALCdevice.wrap(ALState.deviceHandle());
    }

    public static void create() throws LWJGLException {
        create(null, 44100, 60, false);
    }

    public static void create(
            String deviceArguments, int contextFrequency, int contextRefresh, boolean contextSynchronized)
            throws LWJGLException {
        create(deviceArguments, contextFrequency, contextRefresh, contextSynchronized, true);
    }

    public static void create(
            String deviceArguments,
            int contextFrequency,
            int contextRefresh,
            boolean contextSynchronized,
            boolean openDevice)
            throws LWJGLException {
        if (ALState.isCreated()) {
            throw new IllegalStateException("Only one OpenAL context may be instantiated at any one time.");
        }
        if (!openDevice) {
            ALState.markCreated(0L, 0L);
            return;
        }
        long device = ALC10.alcOpenDevice(deviceArguments);
        if (device == 0L) {
            throw new LWJGLException(
                    "Could not open OpenAL device" + (deviceArguments != null ? ": " + deviceArguments : ""));
        }
        ALCCapabilities alcCaps = ALC.createCapabilities(device);
        IntBuffer attribs = contextFrequency > 0
                ? ALCcontext.createAttributeList(
                        contextFrequency, contextRefresh, contextSynchronized ? ALC10.ALC_TRUE : ALC10.ALC_FALSE)
                : null;
        long context = ALC10.alcCreateContext(device, attribs);
        if (context == 0L) {
            ALC10.alcCloseDevice(device);
            throw new LWJGLException("Could not create OpenAL context");
        }
        if (!ALC10.alcMakeContextCurrent(context)) {
            ALC10.alcDestroyContext(context);
            ALC10.alcCloseDevice(device);
            throw new LWJGLException("Could not make OpenAL context current");
        }
        AL.createCapabilities(alcCaps);

        ALCdevice devObj = ALCdevice.wrap(device);
        ALCcontext ctxObj = ALCcontext.wrap(context);
        if (devObj != null && ctxObj != null) {
            devObj.addContext(ctxObj);
        }
        ALState.markCreated(device, context);
    }

    @Replace
    public static void destroy() {
        AL.setCurrentThread(null);
        AL.setCurrentProcess(null);
        long ctx = ALState.contextHandle();
        long dev = ALState.deviceHandle();
        if (ctx != 0L) {
            ALC10.alcMakeContextCurrent(0L);
            ALC10.alcDestroyContext(ctx);
            ALCcontext.invalidate(ctx);
        }
        if (dev != 0L) {
            ALC10.alcCloseDevice(dev);
            ALCdevice.invalidate(dev);
        }
        ALState.markDestroyed();
    }
}
