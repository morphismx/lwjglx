package org.lwjgl.opengl;

import org.lwjgl.PointerWrapperAbstract;
import org.lwjgl.system.MemoryUtil;

public final class ARBDebugOutputCallback extends PointerWrapperAbstract {

    private static final int GL_DEBUG_SEVERITY_HIGH_ARB = 0x9146;
    private static final int GL_DEBUG_SEVERITY_MEDIUM_ARB = 0x9147;
    private static final int GL_DEBUG_SEVERITY_LOW_ARB = 0x9148;

    private static final int GL_DEBUG_SOURCE_API_ARB = 0x8246;
    private static final int GL_DEBUG_SOURCE_WINDOW_SYSTEM_ARB = 0x8247;
    private static final int GL_DEBUG_SOURCE_SHADER_COMPILER_ARB = 0x8248;
    private static final int GL_DEBUG_SOURCE_THIRD_PARTY_ARB = 0x8249;
    private static final int GL_DEBUG_SOURCE_APPLICATION_ARB = 0x824A;
    private static final int GL_DEBUG_SOURCE_OTHER_ARB = 0x824B;

    private static final int GL_DEBUG_TYPE_ERROR_ARB = 0x824C;
    private static final int GL_DEBUG_TYPE_DEPRECATED_BEHAVIOR_ARB = 0x824D;
    private static final int GL_DEBUG_TYPE_UNDEFINED_BEHAVIOR_ARB = 0x824E;
    private static final int GL_DEBUG_TYPE_PORTABILITY_ARB = 0x824F;
    private static final int GL_DEBUG_TYPE_PERFORMANCE_ARB = 0x8250;
    private static final int GL_DEBUG_TYPE_OTHER_ARB = 0x8251;

    private final Handler handler;
    private final GLDebugMessageARBCallbackI callbackI;

    public interface Handler {
        void handleMessage(int source, int type, int id, int severity, String message);
    }

    public ARBDebugOutputCallback() {
        this(new Handler() {
            @Override
            public void handleMessage(int source, int type, int id, int severity, String message) {
                System.err.println("[LWJGL] ARB_debug_output message");
                System.err.println("\tID: " + id);
                System.err.println("\tSource: " + sourceName(source));
                System.err.println("\tType: " + typeName(type));
                System.err.println("\tSeverity: " + severityName(severity));
                System.err.println("\tMessage: " + message);
            }
        });
    }

    public ARBDebugOutputCallback(Handler handler) {
        super(1L);
        if (handler == null) {
            throw new IllegalArgumentException("Handler cannot be null");
        }
        this.handler = handler;
        this.callbackI = (source, type, id, severity, length, message, userParam) ->
                this.handler.handleMessage(source, type, id, severity, MemoryUtil.memUTF8(message, length));
    }

    Handler getHandler() {
        return handler;
    }

    GLDebugMessageARBCallbackI getCallbackI() {
        return callbackI;
    }

    private static String sourceName(int source) {
        switch (source) {
            case GL_DEBUG_SOURCE_API_ARB:
                return "API";
            case GL_DEBUG_SOURCE_WINDOW_SYSTEM_ARB:
                return "WINDOW SYSTEM";
            case GL_DEBUG_SOURCE_SHADER_COMPILER_ARB:
                return "SHADER COMPILER";
            case GL_DEBUG_SOURCE_THIRD_PARTY_ARB:
                return "THIRD PARTY";
            case GL_DEBUG_SOURCE_APPLICATION_ARB:
                return "APPLICATION";
            case GL_DEBUG_SOURCE_OTHER_ARB:
                return "OTHER";
            default:
                return "Unknown (0x" + Integer.toHexString(source) + ")";
        }
    }

    private static String typeName(int type) {
        switch (type) {
            case GL_DEBUG_TYPE_ERROR_ARB:
                return "ERROR";
            case GL_DEBUG_TYPE_DEPRECATED_BEHAVIOR_ARB:
                return "DEPRECATED BEHAVIOR";
            case GL_DEBUG_TYPE_UNDEFINED_BEHAVIOR_ARB:
                return "UNDEFINED BEHAVIOR";
            case GL_DEBUG_TYPE_PORTABILITY_ARB:
                return "PORTABILITY";
            case GL_DEBUG_TYPE_PERFORMANCE_ARB:
                return "PERFORMANCE";
            case GL_DEBUG_TYPE_OTHER_ARB:
                return "OTHER";
            default:
                return "Unknown (0x" + Integer.toHexString(type) + ")";
        }
    }

    private static String severityName(int severity) {
        switch (severity) {
            case GL_DEBUG_SEVERITY_HIGH_ARB:
                return "HIGH";
            case GL_DEBUG_SEVERITY_MEDIUM_ARB:
                return "MEDIUM";
            case GL_DEBUG_SEVERITY_LOW_ARB:
                return "LOW";
            default:
                return "Unknown (0x" + Integer.toHexString(severity) + ")";
        }
    }
}
