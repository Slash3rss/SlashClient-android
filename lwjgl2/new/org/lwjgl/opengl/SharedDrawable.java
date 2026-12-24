package org.lwjgl.opengl;

import org.lwjgl.LWJGLException;

/** Drawing from a second thread, which the phone does not do; Forge wants it only for its first window, switched off in Loaders.calm. */
public class SharedDrawable implements Drawable {
    public SharedDrawable(Drawable first) throws LWJGLException {
        throw new LWJGLException("no second OpenGL context on a phone");
    }

    @Override
    public boolean isCurrent() {
        return false;
    }

    @Override
    public void makeCurrent() {}

    @Override
    public void releaseContext() {}

    @Override
    public void destroy() {}
}
