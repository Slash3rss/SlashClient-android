package org.lwjgl.input;

import java.util.ArrayDeque;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.Display;

/** The keyboard of LWJGL 2 on GLFW's: keys have the numbers of DirectInput, and a key brings its letter with it. */
public class Keyboard {
    private static final class Event {
        final int key;
        final boolean down, repeat;
        char letter;

        Event(int key, char letter, boolean down, boolean repeat) {
            this.key = key;
            this.letter = letter;
            this.down = down;
            this.repeat = repeat;
        }
    }

    private static final String[] names = new String[256];
    private static final int[] numbers = new int[GLFW.GLFW_KEY_LAST + 1];

    private static void key(int number, String name, int glfw) {
        names[number] = name;
        if (glfw > 0) numbers[glfw] = number;
    }

    /** Keys one after another, as they lie on the keyboard. */
    private static void row(int first, String letters) {
        for (int i = 0; i < letters.length(); i++) key(first + i, letters.substring(i, i + 1), letters.charAt(i));
    }

    static {
        names[0] = "NONE";
        row(2, "1234567890");
        row(16, "QWERTYUIOP");
        row(30, "ASDFGHJKL");
        row(44, "ZXCVBNM");
        for (int i = 0; i < 10; i++) key(59 + i, "F" + (i + 1), GLFW.GLFW_KEY_F1 + i);
        key(87, "F11", GLFW.GLFW_KEY_F11);
        key(88, "F12", GLFW.GLFW_KEY_F12);
        int[] pad = {82, 79, 80, 81, 75, 76, 77, 71, 72, 73};
        for (int i = 0; i < 10; i++) key(pad[i], "NUMPAD" + i, GLFW.GLFW_KEY_KP_0 + i);
        key(1, "ESCAPE", GLFW.GLFW_KEY_ESCAPE);
        key(12, "MINUS", GLFW.GLFW_KEY_MINUS);
        key(13, "EQUALS", GLFW.GLFW_KEY_EQUAL);
        key(14, "BACK", GLFW.GLFW_KEY_BACKSPACE);
        key(15, "TAB", GLFW.GLFW_KEY_TAB);
        key(26, "LBRACKET", GLFW.GLFW_KEY_LEFT_BRACKET);
        key(27, "RBRACKET", GLFW.GLFW_KEY_RIGHT_BRACKET);
        key(28, "RETURN", GLFW.GLFW_KEY_ENTER);
        key(29, "LCONTROL", GLFW.GLFW_KEY_LEFT_CONTROL);
        key(39, "SEMICOLON", GLFW.GLFW_KEY_SEMICOLON);
        key(40, "APOSTROPHE", GLFW.GLFW_KEY_APOSTROPHE);
        key(41, "GRAVE", GLFW.GLFW_KEY_GRAVE_ACCENT);
        key(42, "LSHIFT", GLFW.GLFW_KEY_LEFT_SHIFT);
        key(43, "BACKSLASH", GLFW.GLFW_KEY_BACKSLASH);
        key(51, "COMMA", GLFW.GLFW_KEY_COMMA);
        key(52, "PERIOD", GLFW.GLFW_KEY_PERIOD);
        key(53, "SLASH", GLFW.GLFW_KEY_SLASH);
        key(54, "RSHIFT", GLFW.GLFW_KEY_RIGHT_SHIFT);
        key(55, "MULTIPLY", GLFW.GLFW_KEY_KP_MULTIPLY);
        key(56, "LMENU", GLFW.GLFW_KEY_LEFT_ALT);
        key(57, "SPACE", GLFW.GLFW_KEY_SPACE);
        key(58, "CAPITAL", GLFW.GLFW_KEY_CAPS_LOCK);
        key(69, "NUMLOCK", GLFW.GLFW_KEY_NUM_LOCK);
        key(70, "SCROLL", GLFW.GLFW_KEY_SCROLL_LOCK);
        key(74, "SUBTRACT", GLFW.GLFW_KEY_KP_SUBTRACT);
        key(78, "ADD", GLFW.GLFW_KEY_KP_ADD);
        key(83, "DECIMAL", GLFW.GLFW_KEY_KP_DECIMAL);
        key(141, "NUMPADEQUALS", GLFW.GLFW_KEY_KP_EQUAL);
        key(156, "NUMPADENTER", GLFW.GLFW_KEY_KP_ENTER);
        key(157, "RCONTROL", GLFW.GLFW_KEY_RIGHT_CONTROL);
        key(181, "DIVIDE", GLFW.GLFW_KEY_KP_DIVIDE);
        key(183, "SYSRQ", GLFW.GLFW_KEY_PRINT_SCREEN);
        key(184, "RMENU", GLFW.GLFW_KEY_RIGHT_ALT);
        key(197, "PAUSE", GLFW.GLFW_KEY_PAUSE);
        key(199, "HOME", GLFW.GLFW_KEY_HOME);
        key(200, "UP", GLFW.GLFW_KEY_UP);
        key(201, "PRIOR", GLFW.GLFW_KEY_PAGE_UP);
        key(203, "LEFT", GLFW.GLFW_KEY_LEFT);
        key(205, "RIGHT", GLFW.GLFW_KEY_RIGHT);
        key(207, "END", GLFW.GLFW_KEY_END);
        key(208, "DOWN", GLFW.GLFW_KEY_DOWN);
        key(209, "NEXT", GLFW.GLFW_KEY_PAGE_DOWN);
        key(210, "INSERT", GLFW.GLFW_KEY_INSERT);
        key(211, "DELETE", GLFW.GLFW_KEY_DELETE);
        key(219, "LMETA", GLFW.GLFW_KEY_LEFT_SUPER);
        key(220, "RMETA", GLFW.GLFW_KEY_RIGHT_SUPER);
        key(221, "APPS", GLFW.GLFW_KEY_MENU);
    }

    private static final ArrayDeque<Event> events = new ArrayDeque<>();
    private static Event now = new Event(0, '\0', false, false);
    /** A key that still waits for its letter; GLFW tells it right after. */
    private static Event waiting;
    private static final boolean[] down = new boolean[256];
    private static boolean repeats;

    /** From Display, once the window is there. */
    public static void listen(long window) {
        GLFW.glfwSetKeyCallback(window, (w, key, scancode, action, mods) -> {
            int n = key < 0 ? 0 : numbers[key];
            boolean pressed = action != GLFW.GLFW_RELEASE;
            down[n] = pressed && n != 0;
            if (action == GLFW.GLFW_REPEAT && !repeats) return;
            Event e = new Event(n, pressed ? letter(key, mods) : '\0', pressed, action == GLFW.GLFW_REPEAT);
            waiting = pressed && e.letter == '\0' ? e : null;
            add(e);
        });
        GLFW.glfwSetCharCallback(window, (w, code) -> {
            for (char c : Character.toChars(code)) {
                if (waiting != null) waiting.letter = c;
                else add(new Event(0, c, true, false));
                waiting = null;
            }
        });
    }

    private static void add(Event e) {
        if (events.size() > 500) events.removeFirst();
        events.add(e);
    }

    /** What a desktop sends as a letter for keys that have none; chats and text fields of old games look at it. */
    private static char letter(int key, int mods) {
        if ((mods & GLFW.GLFW_MOD_CONTROL) != 0 && key >= 'A' && key <= 'Z') return (char) (key - 'A' + 1);
        switch (key) {
            case GLFW.GLFW_KEY_BACKSPACE: return '\b';
            case GLFW.GLFW_KEY_TAB: return '\t';
            case GLFW.GLFW_KEY_ENTER: case GLFW.GLFW_KEY_KP_ENTER: return '\r';
            case GLFW.GLFW_KEY_ESCAPE: return 27;
            default: return '\0';
        }
    }

    public static void create() {}

    public static void destroy() {}

    public static boolean isCreated() {
        return Display.isCreated();
    }

    public static void enableRepeatEvents(boolean on) {
        repeats = on;
    }

    public static boolean isKeyDown(int key) {
        return key > 0 && key < down.length && down[key];
    }

    public static String getKeyName(int key) {
        return key < 0 || key >= names.length ? null : names[key];
    }

    public static boolean next() {
        Event e = events.poll();
        if (e != null) now = e;
        return e != null;
    }

    public static int getEventKey() {
        return now.key;
    }

    public static char getEventCharacter() {
        return now.letter;
    }

    public static boolean getEventKeyState() {
        return now.down;
    }

    public static boolean isRepeatEvent() {
        return now.repeat;
    }
}
