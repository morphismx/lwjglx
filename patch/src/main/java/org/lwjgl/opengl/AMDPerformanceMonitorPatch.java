package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import net.morphismmc.lwjglx.patchtool.Patch;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

@Patch(AMDPerformanceMonitor.class)
public final class AMDPerformanceMonitorPatch {

    private AMDPerformanceMonitorPatch() {}

    public static int glGetPerfMonitorCounterDataAMD(int monitor, int pname) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer data = stack.mallocInt(1);
            AMDPerformanceMonitor.nglGetPerfMonitorCounterDataAMD(monitor, pname, 4, MemoryUtil.memAddress(data), 0L);
            return data.get(0);
        }
    }

    public static String glGetPerfMonitorGroupStringAMD(int group, int bufSize) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer length = stack.callocInt(1);
            ByteBuffer buf = stack.malloc(bufSize);
            AMDPerformanceMonitor.glGetPerfMonitorGroupStringAMD(group, length, buf);
            return MemoryUtil.memASCII(buf, length.get(0));
        }
    }

    public static String glGetPerfMonitorCounterStringAMD(int group, int counter, int bufSize) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer length = stack.callocInt(1);
            ByteBuffer buf = stack.malloc(bufSize);
            AMDPerformanceMonitor.glGetPerfMonitorCounterStringAMD(group, counter, length, buf);
            return MemoryUtil.memASCII(buf, length.get(0));
        }
    }
}
