package org.lwjgl.opengl;

import net.morphismmc.lwjglx.api.LWJGLX;
import net.morphismmc.lwjglx.api.WindowBridge;
import org.lwjgl.LWJGLException;

public final class SharedDrawable extends DrawableGL {

    public SharedDrawable(Drawable drawable) throws LWJGLException {
        WindowBridge bridge = LWJGLX.findWindowBridge();
        if (bridge == null) {
            throw new LWJGLException("WindowBridge has not been registered");
        }
        this.sharedContext = bridge.createSharedContext();
    }

    @Override
    public ContextGL createSharedContext() {
        throw new UnsupportedOperationException("Cannot create shared context from SharedDrawable");
    }
}
