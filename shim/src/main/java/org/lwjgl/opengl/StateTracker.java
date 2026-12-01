package org.lwjgl.opengl;

import java.nio.IntBuffer;

final class StateTracker {

    private static final ThreadLocal<References> REFERENCES = ThreadLocal.withInitial(References::new);

    private StateTracker() {}

    static References getReferences(ContextCapabilities caps) {
        return REFERENCES.get();
    }

    static void bindBuffer(ContextCapabilities caps, int target, int buffer) {
        // Deliberate no-op: avoid VBO shadow-state divergence with LWJGL 3 GL15.glBindBuffer.
    }

    static void setBeginEnd(ContextCapabilities caps, boolean inside) {}

    static void popAttrib(ContextCapabilities caps) {}

    static void pushAttrib(ContextCapabilities caps, int mask) {}

    static void bindVAO(ContextCapabilities caps, int array) {}

    static void deleteVAO(ContextCapabilities caps, IntBuffer arrays) {}

    static void deleteVAO(ContextCapabilities caps, int array) {}

    static int getElementArrayBufferBound(ContextCapabilities caps) {
        return 0;
    }
}
