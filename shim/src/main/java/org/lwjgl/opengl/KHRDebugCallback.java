package org.lwjgl.opengl;

import org.lwjgl.PointerWrapperAbstract;
import org.lwjgl.system.MemoryUtil;

public final class KHRDebugCallback extends PointerWrapperAbstract {

    private static final int GL_DEBUG_SEVERITY_HIGH = 0x9146;
    private static final int GL_DEBUG_SEVERITY_MEDIUM = 0x9147;
    private static final int GL_DEBUG_SEVERITY_LOW = 0x9148;
    private static final int GL_DEBUG_SEVERITY_NOTIFICATION = 0x826B;

    private static final int GL_DEBUG_SOURCE_API = 0x8246;
    private static final int GL_DEBUG_SOURCE_WINDOW_SYSTEM = 0x8247;
    private static final int GL_DEBUG_SOURCE_SHADER_COMPILER = 0x8248;
    private static final int GL_DEBUG_SOURCE_THIRD_PARTY = 0x8249;
    private static final int GL_DEBUG_SOURCE_APPLICATION = 0x824A;
    private static final int GL_DEBUG_SOURCE_OTHER = 0x824B;

    private static final int GL_DEBUG_TYPE_ERROR = 0x824C;
    private static final int GL_DEBUG_TYPE_DEPRECATED_BEHAVIOR = 0x824D;
    private static final int GL_DEBUG_TYPE_UNDEFINED_BEHAVIOR = 0x824E;
    private static final int GL_DEBUG_TYPE_PORTABILITY = 0x824F;
    private static final int GL_DEBUG_TYPE_PERFORMANCE = 0x8250;
    private static final int GL_DEBUG_TYPE_OTHER = 0x8251;
    private static final int GL_DEBUG_TYPE_MARKER = 0x8268;

    private final Handler handler;
    private final GLDebugMessageCallbackI callbackI;

    public interface Handler {
        void handleMessage(int source, int type, int id, int severity, String message);
    }

    public KHRDebugCallback() {
        this(new Handler() {
            @Override
            public void handleMessage(int source, int type, int id, int severity, String message) {
                System.err.println("[LWJGL] KHR_debug message");
                System.err.println("\tID: " + id);
                System.err.println("\tSource: " + sourceName(source));
                System.err.println("\tType: " + typeName(type));
                System.err.println("\tSeverity: " + severityName(severity));
                System.err.println("\tMessage: " + message);
            }
        });
    }

    public KHRDebugCallback(Handler handler) {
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

    GLDebugMessageCallbackI getCallbackI() {
        return callbackI;
    }

    private static String sourceName(int source) {
        switch (source) {
            case GL_DEBUG_SOURCE_API:
                return "API";
            case GL_DEBUG_SOURCE_WINDOW_SYSTEM:
                return "WINDOW SYSTEM";
            case GL_DEBUG_SOURCE_SHADER_COMPILER:
                return "SHADER COMPILER";
            case GL_DEBUG_SOURCE_THIRD_PARTY:
                return "THIRD PARTY";
            case GL_DEBUG_SOURCE_APPLICATION:
                return "APPLICATION";
            case GL_DEBUG_SOURCE_OTHER:
                return "OTHER";
            default:
                return "Unknown (0x" + Integer.toHexString(source) + ")";
        }
    }

    private static String typeName(int type) {
        switch (type) {
            case GL_DEBUG_TYPE_ERROR:
                return "ERROR";
            case GL_DEBUG_TYPE_DEPRECATED_BEHAVIOR:
                return "DEPRECATED BEHAVIOR";
            case GL_DEBUG_TYPE_UNDEFINED_BEHAVIOR:
                return "UNDEFINED BEHAVIOR";
            case GL_DEBUG_TYPE_PORTABILITY:
                return "PORTABILITY";
            case GL_DEBUG_TYPE_PERFORMANCE:
                return "PERFORMANCE";
            case GL_DEBUG_TYPE_OTHER:
                return "OTHER";
            case GL_DEBUG_TYPE_MARKER:
                return "MARKER";
            default:
                return "Unknown (0x" + Integer.toHexString(type) + ")";
        }
    }

    private static String severityName(int severity) {
        switch (severity) {
            case GL_DEBUG_SEVERITY_HIGH:
                return "HIGH";
            case GL_DEBUG_SEVERITY_MEDIUM:
                return "MEDIUM";
            case GL_DEBUG_SEVERITY_LOW:
                return "LOW";
            case GL_DEBUG_SEVERITY_NOTIFICATION:
                return "NOTIFICATION";
            default:
                return "Unknown (0x" + Integer.toHexString(severity) + ")";
        }
    }
}
