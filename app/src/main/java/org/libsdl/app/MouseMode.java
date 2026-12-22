package org.libsdl.app;

/** SlashClient: lets the launcher ask whether the game holds the mouse, i.e. a world is on screen and no menu. */
public class MouseMode {
    public static boolean inGame() {
        return SDLActivity.getMotionListener().inRelativeMode();
    }
}
