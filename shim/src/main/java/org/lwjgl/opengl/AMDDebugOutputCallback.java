package org.lwjgl.opengl;

import org.lwjgl.PointerWrapperAbstract;
import org.lwjgl.system.MemoryUtil;

public final class AMDDebugOutputCallback extends PointerWrapperAbstract {

    private static final int GL_DEBUG_SEVERITY_HIGH_AMD = 0x9146;
    private static final int GL_DEBUG_SEVERITY_MEDIUM_AMD = 0x9147;
    private static final int GL_DEBUG_SEVERITY_LOW_AMD = 0x9148;

    private static final int GL_DEBUG_CATEGORY_API_ERROR_AMD = 0x9149;
    private static final int GL_DEBUG_CATEGORY_WINDOW_SYSTEM_AMD = 0x914A;
    private static final int GL_DEBUG_CATEGORY_DEPRECATION_AMD = 0x914B;
    private static final int GL_DEBUG_CATEGORY_UNDEFINED_BEHAVIOR_AMD = 0x914C;
    private static final int GL_DEBUG_CATEGORY_PERFORMANCE_AMD = 0x914D;
    private static final int GL_DEBUG_CATEGORY_SHADER_COMPILER_AMD = 0x914E;
    private static final int GL_DEBUG_CATEGORY_APPLICATION_AMD = 0x914F;
    private static final int GL_DEBUG_CATEGORY_OTHER_AMD = 0x9150;

    private final Handler handler;
    private final GLDebugMessageAMDCallbackI callbackI;

    public interface Handler {
        void handleMessage(int id, int category, int severity, String message);
    }

    public AMDDebugOutputCallback() {
        this(new Handler() {
            @Override
            public void handleMessage(int id, int category, int severity, String message) {
                System.err.println("[LWJGL] AMD_debug_output message");
                System.err.println("\tID: " + id);
                System.err.println("\tCategory: " + categoryName(category));
                System.err.println("\tSeverity: " + severityName(severity));
                System.err.println("\tMessage: " + message);
            }
        });
    }

    public AMDDebugOutputCallback(Handler handler) {
        super(1L);
        if (handler == null) {
            throw new IllegalArgumentException("Handler cannot be null");
        }
        this.handler = handler;
        this.callbackI = (id, category, severity, length, message, userParam) ->
                this.handler.handleMessage(id, category, severity, MemoryUtil.memUTF8(message, length));
    }

    Handler getHandler() {
        return handler;
    }

    GLDebugMessageAMDCallbackI getCallbackI() {
        return callbackI;
    }

    private static String categoryName(int category) {
        switch (category) {
            case GL_DEBUG_CATEGORY_API_ERROR_AMD:
                return "API ERROR";
            case GL_DEBUG_CATEGORY_WINDOW_SYSTEM_AMD:
                return "WINDOW SYSTEM";
            case GL_DEBUG_CATEGORY_DEPRECATION_AMD:
                return "DEPRECATION";
            case GL_DEBUG_CATEGORY_UNDEFINED_BEHAVIOR_AMD:
                return "UNDEFINED BEHAVIOR";
            case GL_DEBUG_CATEGORY_PERFORMANCE_AMD:
                return "PERFORMANCE";
            case GL_DEBUG_CATEGORY_SHADER_COMPILER_AMD:
                return "SHADER COMPILER";
            case GL_DEBUG_CATEGORY_APPLICATION_AMD:
                return "APPLICATION";
            case GL_DEBUG_CATEGORY_OTHER_AMD:
                return "OTHER";
            default:
                return "Unknown (0x" + Integer.toHexString(category) + ")";
        }
    }

    private static String severityName(int severity) {
        switch (severity) {
            case GL_DEBUG_SEVERITY_HIGH_AMD:
                return "HIGH";
            case GL_DEBUG_SEVERITY_MEDIUM_AMD:
                return "MEDIUM";
            case GL_DEBUG_SEVERITY_LOW_AMD:
                return "LOW";
            default:
                return "Unknown (0x" + Integer.toHexString(severity) + ")";
        }
    }
}
