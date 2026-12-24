package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import org.lwjgl.LWJGLException;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWErrorCallback;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

/** The one window of LWJGL 2, made by GLFW. A phone always gives it the whole screen. */
public final class Display {
    private static long window;
    private static DisplayMode mode = new DisplayMode(854, 480);
    private static int width, height, windowWidth, windowHeight;
    private static boolean resized, active = true;
    private static long next;
    private static java.awt.Canvas parent;

    /** For Mouse. */
    public static long window() {
        return window;
    }

    /** Pixels of the picture for one of the window's: the player can have the game draw a smaller one. */
    public static double scaleX() {
        return (double) width / windowWidth;
    }

    public static double scaleY() {
        return (double) height / windowHeight;
    }

    public static void create() throws LWJGLException {
        if (window != 0) return;
        GLFWErrorCallback.createPrint(System.err).set();
        if (!GLFW.glfwInit()) throw new LWJGLException("GLFW did not start");
        window = GLFW.glfwCreateWindow(mode.getWidth(), mode.getHeight(), "Minecraft", 0, 0);
        if (window == 0) throw new LWJGLException("no window");
        int[] w = new int[1], h = new int[1];
        GLFW.glfwGetWindowSize(window, w, h);
        windowWidth = Math.max(1, w[0]);
        windowHeight = Math.max(1, h[0]);
        GLFW.glfwGetFramebufferSize(window, w, h);
        width = Math.max(1, w[0]);
        height = Math.max(1, h[0]);
        GLFW.glfwSetWindowSizeCallback(window, (id, x, y) -> {
            if (x <= 0 || y <= 0) return;
            windowWidth = x;
            windowHeight = y;
        });
        GLFW.glfwSetFramebufferSizeCallback(window, (id, x, y) -> {
            if (x <= 0 || y <= 0 || x == width && y == height) return;
            width = x;
            height = y;
            resized = true;
            fit();
        });
        GLFW.glfwSetWindowFocusCallback(window, (id, on) -> active = on);
        fit();
        Keyboard.listen(window);
        Mouse.listen(window);
        GLFW.glfwMakeContextCurrent(window);
        GLContext.capabilities = new ContextCapabilities(GL.createCapabilities());
    }

    public static void create(PixelFormat format) throws LWJGLException {
        create();
    }

    public static void destroy() {
        if (window == 0) return;
        GLFW.glfwDestroyWindow(window);
        window = 0;
        GLFW.glfwTerminate();
    }

    public static boolean isCreated() {
        return window != 0;
    }

    public static boolean isActive() {
        return active;
    }

    public static boolean isCloseRequested() {
        return window != 0 && GLFW.glfwWindowShouldClose(window);
    }

    public static void update() {
        resized = false;
        swapBuffers();
        GLFW.glfwPollEvents();
    }

    public static void processMessages() {
        GLFW.glfwPollEvents();
    }

    /** For Forge and its mods. */
    public static Drawable getDrawable() {
        return new Drawable() {
            @Override
            public boolean isCurrent() {
                return GLFW.glfwGetCurrentContext() == window;
            }

            @Override
            public void makeCurrent() {
                GLFW.glfwMakeContextCurrent(window);
            }

            @Override
            public void releaseContext() {
                GLFW.glfwMakeContextCurrent(0);
            }

            @Override
            public void destroy() {
                Display.destroy();
            }
        };
    }

    public static void swapBuffers() {
        GLFW.glfwSwapBuffers(window);
    }

    /** Waits so that there are at most `fps` pictures a second. */
    public static void sync(int fps) {
        if (fps <= 0) return;
        long now = System.nanoTime(), step = 1_000_000_000L / fps;
        // after a slow picture the next ones do not hurry to make up for it
        next = Math.max(next + step, now - step);
        while (next > now) {
            java.util.concurrent.locks.LockSupport.parkNanos(next - now);
            now = System.nanoTime();
        }
    }

    public static void setVSyncEnabled(boolean on) {
        if (window != 0) GLFW.glfwSwapInterval(on ? 1 : 0);
    }

    public static int getWidth() {
        return window == 0 ? mode.getWidth() : width;
    }

    public static int getHeight() {
        return window == 0 ? mode.getHeight() : height;
    }

    public static boolean wasResized() {
        return resized;
    }

    public static DisplayMode getDisplayMode() {
        return window == 0 ? mode : new DisplayMode(width, height);
    }

    public static DisplayMode getDesktopDisplayMode() {
        return getDisplayMode();
    }

    public static DisplayMode[] getAvailableDisplayModes() {
        return new DisplayMode[] {getDisplayMode()};
    }

    public static void setDisplayMode(DisplayMode wanted) {
        mode = wanted;
    }

    public static void setFullscreen(boolean on) {}

    public static void setResizable(boolean on) {}

    public static void setTitle(String title) {}

    public static int setIcon(ByteBuffer[] icons) {
        return 0;
    }

    public static void setParent(java.awt.Canvas canvas) {
        parent = canvas;
        fit();
    }

    /** Games up to 1.5.2 draw as big as their part of the web page, which nothing else gives a size to. */
    private static void fit() {
        if (parent != null && window != 0) parent.setSize(width, height);
    }
}
