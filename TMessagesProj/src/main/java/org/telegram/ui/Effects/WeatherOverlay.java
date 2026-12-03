package org.telegram.ui.Effects;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

import org.telegram.messenger.ApplicationLoader;

import java.util.ArrayList;
import java.util.Random;

/**
 * Flashgram decorative overlay: falling snow over the chat. Pure Canvas, no
 * external assets, no server dependency. Settings persist in a dedicated prefs
 * file so the core SharedConfig serialization stays untouched.
 */
public class WeatherOverlay extends View {

    public static final int OFF = 0;
    public static final int SNOW = 1;

    private static final String PREFS = "flashgram_fx";
    private static final String KEY_MODE = "weather_mode";

    public static int getMode() {
        int mode = ApplicationLoader.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_MODE, OFF);
        // Rain and leaves were removed: anything that is not plain snow is off.
        return mode == SNOW ? SNOW : OFF;
    }

    public static void setMode(int mode) {
        ApplicationLoader.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_MODE, mode)
                .apply();
    }

    public static boolean enabled() {
        return getMode() != OFF;
    }

    private static class Particle {
        float x, y, speed, drift, size;
        int color;
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ArrayList<Particle> particles = new ArrayList<>();
    private final Random random = new Random();
    private int mode = OFF;
    private long lastFrame;

    public WeatherOverlay(Context context) {
        super(context);
        mode = getMode();
        setLayerType(LAYER_TYPE_HARDWARE, null);
        // Snow is decorative: let touches pass through to the chat.
        setOnTouchListener((v, event) -> false);
        setClickable(false);
        setFocusable(false);
    }

    @Override
    protected void onVisibilityChanged(android.view.View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) {
            lastFrame = SystemClock.uptimeMillis();
        }
    }

    private Particle spawn(boolean initial) {
        Particle p = new Particle();
        p.x = random.nextFloat() * Math.max(1, getWidth());
        p.y = initial ? random.nextFloat() * Math.max(1, getHeight()) : -dp(20);
        p.speed = dp(30) + random.nextFloat() * dp(40);
        p.drift = (random.nextFloat() - 0.5f) * dp(18);
        p.size = dp(3) + random.nextFloat() * dp(5);
        p.color = 0xE6FFFFFF;
        return p;
    }

    private void ensurePopulation() {
        int target = mode == SNOW ? 70 : 0;
        while (particles.size() < target) {
            particles.add(spawn(true));
        }
        while (particles.size() > target) {
            particles.remove(particles.size() - 1);
        }
    }

    @Override
    public void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (mode == OFF) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        float dt = lastFrame == 0 ? 0.016f : Math.min(0.05f, (now - lastFrame) / 1000f);
        lastFrame = now;

        if (getWidth() == 0 || getHeight() == 0) {
            return;
        }
        ensurePopulation();

        for (int i = 0; i < particles.size(); i++) {
            Particle p = particles.get(i);
            p.y += p.speed * dt;
            p.x += p.drift * dt;
            if (p.y > getHeight() + dp(30) || p.x < -dp(60) || p.x > getWidth() + dp(60)) {
                particles.set(i, spawn(false));
                continue;
            }
            paint.setColor(p.color);
            canvas.drawCircle(p.x, p.y, p.size, paint);
        }

        if (mode != OFF) {
            postInvalidateOnAnimation();
        }
    }

    private static float density;

    private static float dp(float value) {
        if (density == 0) {
            density = ApplicationLoader.applicationContext.getResources().getDisplayMetrics().density;
        }
        return value * density;
    }
}
