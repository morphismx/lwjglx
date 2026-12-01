package org.lwjgl.openal;

import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(ALC11.class)
public final class ALC11Patch {

    private ALC11Patch() {}

    public static ALCdevice alcCaptureOpenDevice(String devicename, int frequency, int format, int buffersize) {
        return ALCdevice.wrap(ALC11.alcCaptureOpenDevice((CharSequence) devicename, frequency, format, buffersize));
    }

    public static boolean alcCaptureCloseDevice(ALCdevice device) {
        long handle = device == null ? 0L : device.device;
        boolean closed = ALC11.alcCaptureCloseDevice(handle);
        if (closed && handle != 0L) {
            ALCdevice.invalidate(handle);
        }
        return closed;
    }
}
