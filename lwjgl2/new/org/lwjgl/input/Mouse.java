package org.lwjgl.input;

import java.util.ArrayDeque;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.Display;

/** The mouse of LWJGL 2 on GLFW's: positions count from the bottom left corner, movement adds up until it is asked for. */
public class Mouse {
    private static class Event {
        final int button, x, y, wheel;
        final boolean down;
        final long time = System.nanoTime();
        /** Since the event before it. */
        int dx, dy;

        Event(int button, boolean down, int x, int y, int wheel) {
            this.button = button;
            this.down = down;
            this.x = x;
            this.y = y;
            this.wheel = wheel;
        }
    }

    private static final ArrayDeque<Event> events = new ArrayDeque<>();
    private static Event now = new Event(-1, false, 0, 0, 0);
    private static final boolean[] buttons = new boolean[8];
    private static double x, y, seenX, seenY;
    private static int wheel;

    /** From Display, once the window is there. */
    public static void listen(long window) {
        GLFW.glfwSetCursorPosCallback(window, (w, newX, newY) -> {
            x = newX * Display.scaleX();
            y = Display.getHeight() - 1 - newY * Display.scaleY();
            add(-1, false, 0);
        });
        GLFW.glfwSetMouseButtonCallback(window, (w, button, action, mods) -> {
            if (button >= buttons.length) return;
            buttons[button] = action != GLFW.GLFW_RELEASE;
            add(button, buttons[button], 0);
        });
        GLFW.glfwSetScrollCallback(window, (w, dx, dy) -> {
            wheel += (int) (dy * 120);
            add(-1, false, (int) (dy * 120));
        });
    }

    private static void add(int button, boolean down, int wheel) {
        // nobody reads them while a world loads
        if (events.size() > 500) events.removeFirst();
        events.add(new Event(button, down, (int) x, (int) y, wheel));
    }

    public static void create() {}

    public static void destroy() {}

    public static boolean isCreated() {
        return Display.isCreated();
    }

    public static boolean isInsideWindow() {
        return true;
    }

    /**
     * Also while the game has not yet read about the press: a tap can be over before the next picture, and lists of old games
     * throw away everything that waits once no button is down.
     */
    public static boolean isButtonDown(int button) {
        if (button < 0 || button >= buttons.length) return false;
        if (buttons[button]) return true;
        for (Event e : events) if (e.button == button && e.down) return true;
        return false;
    }

    public static boolean next() {
        Event e = events.poll();
        if (e != null) {
            e.dx = e.x - now.x;
            e.dy = e.y - now.y;
            now = e;
        }
        return e != null;
    }

    public static int getEventButton() {
        return now.button;
    }

    public static boolean getEventButtonState() {
        return now.down;
    }

    public static int getEventX() {
        return now.x;
    }

    public static int getEventY() {
        return now.y;
    }

    public static int getEventDX() {
        return now.dx;
    }

    public static int getEventDY() {
        return now.dy;
    }

    public static long getEventNanoseconds() {
        return now.time;
    }

    public static int getEventDWheel() {
        return now.wheel;
    }

    public static int getX() {
        return (int) x;
    }

    public static int getY() {
        return (int) y;
    }

    public static int getDX() {
        int d = (int) (x - seenX);
        seenX += d;
        return d;
    }

    public static int getDY() {
        int d = (int) (y - seenY);
        seenY += d;
        return d;
    }

    public static int getDWheel() {
        int d = wheel;
        wheel = 0;
        return d;
    }

    public static void setCursorPosition(int newX, int newY) {
        GLFW.glfwSetCursorPos(Display.window(), newX / Display.scaleX(), (Display.getHeight() - 1 - newY) / Display.scaleY());
        seenX = x = newX;
        seenY = y = newY;
    }

    public static boolean isGrabbed() {
        return GLFW.glfwGetInputMode(Display.window(), GLFW.GLFW_CURSOR) == GLFW.GLFW_CURSOR_DISABLED;
    }

    public static int getButtonCount() {
        return buttons.length;
    }

    public static boolean hasWheel() {
        return true;
    }

    public static String getButtonName(int button) {
        return button < 0 || button >= buttons.length ? null : "BUTTON" + button;
    }

    public static int getButtonIndex(String name) {
        for (int i = 0; i < buttons.length; i++) if (("BUTTON" + i).equals(name)) return i;
        return -1;
    }

    public static void poll() {}

    public static void setGrabbed(boolean grabbed) {
        GLFW.glfwSetInputMode(Display.window(), GLFW.GLFW_CURSOR, grabbed ? GLFW.GLFW_CURSOR_DISABLED : GLFW.GLFW_CURSOR_NORMAL);
        // else the view jumps by how far the finger was on the screen before
        seenX = x;
        seenY = y;
    }
}
