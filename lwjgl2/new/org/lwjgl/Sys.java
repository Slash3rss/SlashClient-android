package org.lwjgl;

public final class Sys {
    public static long getTimerResolution() {
        return 1000;
    }

    public static long getTime() {
        return System.nanoTime() / 1_000_000;
    }

    public static String getVersion() {
        return "2.9.4";
    }

    /** The game then says itself that it could not open the page. */
    public static boolean openURL(String url) {
        return false;
    }
}
