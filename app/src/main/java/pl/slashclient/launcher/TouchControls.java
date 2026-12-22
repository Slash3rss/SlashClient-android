package pl.slashclient.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import org.libsdl.app.MouseMode;
import org.libsdl.app.SDLActivity;

/**
 * Trial controls, used only while the player walks around a world: the left half of the screen walks, the right half
 * looks around, a short tap there uses or places, holding breaks. Menus get plain touches.
 * shortcut: fixed layout with three buttons; the real, movable one comes with the first version of the launcher.
 */
class TouchControls extends View {
    private static final int LEFT = MotionEvent.BUTTON_PRIMARY, RIGHT = MotionEvent.BUTTON_SECONDARY;
    private static final int[] WALK = {KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_D};
    private static final int[] BUTTONS = {KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_ESCAPE};
    private static final String[] NAMES = {"\u2191", "E", "II"};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp = getResources().getDisplayMetrics().density;
    private final boolean[] walking = new boolean[4];
    private int walkFinger = -1, lookFinger = -1, buttonFinger = -1, button;
    private float walkX, walkY, lookX, lookY, moved;
    private long lookStart;
    private boolean breaking, shown;
    private final Runnable startBreaking = () -> {
        breaking = true;
        SDLActivity.onNativeMouse(LEFT, MotionEvent.ACTION_DOWN, 0, 0, true);
    };

    TouchControls(Context context) {
        super(context);
        paint.setTextAlign(Paint.Align.CENTER);
        watch();
    }

    /** Shows the buttons when a world is played and hides them in menus. */
    private void watch() {
        boolean now = MouseMode.inGame();
        if (now != shown) {
            shown = now;
            invalidate();
        }
        postDelayed(this::watch, 100);
    }

    /** True when the touch was ours; the game must not see it as a click then. */
    boolean handle(MotionEvent e) {
        boolean holding = walkFinger != -1 || lookFinger != -1 || buttonFinger != -1;
        if (!MouseMode.inGame() && !holding) return false;
        int i = e.getActionIndex(), id = e.getPointerId(i);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                down(id, e.getX(i), e.getY(i));
                break;
            case MotionEvent.ACTION_MOVE:
                for (int p = 0; p < e.getPointerCount(); p++) move(e.getPointerId(p), e.getX(p), e.getY(p));
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                up(id, true);
                break;
            case MotionEvent.ACTION_CANCEL:
                for (int p = 0; p < e.getPointerCount(); p++) up(e.getPointerId(p), false);
                break;
        }
        return true;
    }

    private float buttonX(int b) { return getWidth() - (b == 0 ? 90 : 40 + 60 * (b - 1)) * dp; }
    private float buttonY(int b) { return b == 0 ? getHeight() - 90 * dp : 40 * dp; }
    private float radius(int b) { return (b == 0 ? 38 : 24) * dp; }

    private void down(int id, float x, float y) {
        for (int b = 0; b < BUTTONS.length; b++) {
            if (buttonFinger == -1 && Math.hypot(x - buttonX(b), y - buttonY(b)) < radius(b)) {
                buttonFinger = id;
                button = b;
                SDLActivity.onNativeKeyDown(BUTTONS[b]);
                return;
            }
        }
        if (x < getWidth() / 2f && walkFinger == -1) {
            walkFinger = id;
            walkX = x;
            walkY = y;
        } else if (lookFinger == -1) {
            lookFinger = id;
            lookX = x;
            lookY = y;
            moved = 0;
            lookStart = SystemClock.uptimeMillis();
            postDelayed(startBreaking, 350);
        }
    }

    private void move(int id, float x, float y) {
        if (id == walkFinger) {
            float dead = 14 * dp;
            walk(y < walkY - dead, y > walkY + dead, x < walkX - dead, x > walkX + dead);
        } else if (id == lookFinger) {
            float dx = x - lookX, dy = y - lookY;
            lookX = x;
            lookY = y;
            moved += Math.abs(dx) + Math.abs(dy);
            if (moved > 12 * dp) removeCallbacks(startBreaking);
            SDLActivity.onNativeMouse(0, MotionEvent.ACTION_MOVE, dx, dy, true);
        }
    }

    private void up(int id, boolean click) {
        if (id == buttonFinger) {
            buttonFinger = -1;
            SDLActivity.onNativeKeyUp(BUTTONS[button]);
        } else if (id == walkFinger) {
            walkFinger = -1;
            walk(false, false, false, false);
        } else if (id == lookFinger) {
            lookFinger = -1;
            removeCallbacks(startBreaking);
            if (breaking) {
                breaking = false;
                SDLActivity.onNativeMouse(0, MotionEvent.ACTION_UP, 0, 0, true);
            } else if (click && moved < 12 * dp && SystemClock.uptimeMillis() - lookStart < 350) {
                SDLActivity.onNativeMouse(RIGHT, MotionEvent.ACTION_DOWN, 0, 0, true);
                SDLActivity.onNativeMouse(0, MotionEvent.ACTION_UP, 0, 0, true);
            }
        }
    }

    private void walk(boolean... now) {
        for (int k = 0; k < 4; k++) {
            if (now[k] == walking[k]) continue;
            walking[k] = now[k];
            if (now[k]) SDLActivity.onNativeKeyDown(WALK[k]);
            else SDLActivity.onNativeKeyUp(WALK[k]);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!shown) return;
        for (int b = 0; b < BUTTONS.length; b++) {
            paint.setColor(0x66111522);
            canvas.drawCircle(buttonX(b), buttonY(b), radius(b), paint);
            paint.setColor(0xCCFFFFFF);
            paint.setTextSize(radius(b) * 0.8f);
            canvas.drawText(NAMES[b], buttonX(b), buttonY(b) + radius(b) * 0.28f, paint);
        }
    }
}
