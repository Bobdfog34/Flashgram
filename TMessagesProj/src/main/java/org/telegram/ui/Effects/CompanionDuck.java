package org.telegram.ui.Effects;

import android.content.Context;
import android.graphics.Canvas;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import org.telegram.messenger.R;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import android.content.SharedPreferences;
import org.telegram.ui.Components.RLottieDrawable;

import java.util.Random;

/**
 * Flashgram companion duck (Utyan). Uses the official Telegram Lottie duck set
 * (res/raw/utyan_*) rendered by RLottieDrawable, with a ported subset of the
 * iOS ChatCompanion behavior: greeting on appear, reactions on messages,
 * happy reaction on taps, sleepy state after a long idle, occasional random
 * life animation.
 */
public final class CompanionDuck extends FrameLayout {

    private static final long SLEEP_DELAY_MS = 30_000;
    private static final long REACTION_SPACING_MS = 1_000;
    private static final int DUCK_SIZE = 88;

    // Lottie duck clips available in the app (res/raw).
    private static final int[] LIFE_CLIPS = {
            R.raw.utyan_draw,
            R.raw.utyan_call,
            R.raw.utyan_gallery,
            R.raw.utyan_gigagroup,
            R.raw.utyan_schedule,
            R.raw.utyan_streaming,
            R.raw.utyan_passcode,
            R.raw.utyan_change_number,
            R.raw.utyan_cache,
            R.raw.utyanbirthday,
            R.raw.utyandisappear,
            R.raw.utyandiscussion,
            R.raw.utyanlinks,
            R.raw.utyanpasscode,
            R.raw.utyanrestricted,
            R.raw.utyansearch,
            R.raw.utyanstories
    };

    // On by default: Flashgram ships with the companion duck visible in chats.
    // Settings -> "Утюня" toggles it off. The choice survives app restarts.
    private static final String PREFS = "flashgram_fx";
    private static final String KEY_DUCK = "duck_enabled";
    // This build ships without the companion duck; it is enabled in a separate build.
    private static volatile boolean sEnabled = false;
    private static volatile boolean sUse3D = true;

    private static boolean loadEnabled() {
        try {
            return ApplicationLoader.applicationContext
                    .getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                    .getBoolean(KEY_DUCK, true);
        } catch (Throwable ignore) {
            return true;
        }
    }

    public static boolean enabled() {
        return sEnabled;
    }

    public static void setDuckEnabled(boolean value) {
        sEnabled = value;
        try {
            SharedPreferences.Editor editor = ApplicationLoader.applicationContext
                    .getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit();
            editor.putBoolean(KEY_DUCK, value);
            editor.apply();
        } catch (Throwable ignore) {
        }
    }

    public static void setUse3D(boolean value) {
        sUse3D = value;
    }

    private final Random random = new Random();

    private RLottieDrawable current;
    private long lastReactionAt;
    private long lastActivityAt = System.currentTimeMillis();
    private boolean sleeping;

    private final RLottieDrawable greeting = create(R.raw.utyan_newborn);
    private final RLottieDrawable awake = create(R.raw.utyan_empty);
    private final RLottieDrawable happy = create(R.raw.utyan_saved_messages);
    private final RLottieDrawable sleepy = create(R.raw.utyan_call);
    private final RLottieDrawable surprised = create(R.raw.utyan_empty2);
    private final RLottieDrawable[] life = createAll(LIFE_CLIPS);

    private Runnable lifeTask;
    private Duck3DView glView;

    public CompanionDuck(Context context) {
        super(context);
        setWillNotDraw(false);
        setAlpha(0f);
        setClickable(true);
        // The duck is decorative: it must not swallow chat scrolls/taps.
        setOnTouchListener((v, event) -> {
            onTouchEvent(event);
            return false;
        });
    }

    private RLottieDrawable create(int res) {
        int size = AndroidUtilities.dp(DUCK_SIZE);
        RLottieDrawable d = new RLottieDrawable(res, size, size);
        d.setAllowDecodeSingleFrame(true);
        d.setAutoRepeat(1);
        return d;
    }

    private RLottieDrawable[] createAll(int[] res) {
        RLottieDrawable[] arr = new RLottieDrawable[res.length];
        for (int i = 0; i < res.length; i++) {
            arr[i] = create(res[i]);
        }
        return arr;
    }

    private void play(RLottieDrawable next, boolean loop) {
        if (next == null) {
            return;
        }
        next.setAutoRepeat(loop ? 1 : 0);
        if (current != null && current != next) {
            current.stop();
        }
        current = next;
        next.start();
        invalidate();
    }

    public void notifyAppeared() {
        lastActivityAt = System.currentTimeMillis();
        sleeping = false;
        setAlpha(1f);
        bringToFront();
        if (glView != null) {
            glView.playWave();
        } else {
            play(greeting, false);
            postDelayed(() -> play(awake, true), 2600);
        }
        scheduleLifeTick();
    }

    public void notifyHidden() {
        if (lifeTask != null) {
            removeCallbacks(lifeTask);
        }
        if (glView != null) {
            glView.onPause();
        }
        if (current != null) {
            current.stop();
        }
    }

    public void notifyIncomingMessage(boolean isSticker) {
        if (glView != null) {
            glView.playWave();
            wakeUp();
            return;
        }
        if (!react()) return;
        wakeUp();
        play(isSticker ? surprised : happy, false);
        postDelayed(() -> play(awake, true), 1600);
    }

    public void notifyOutgoingMessage(boolean isSticker) {
        if (glView != null) {
            glView.playWave();
            wakeUp();
            return;
        }
        if (!react()) return;
        wakeUp();
        play(happy, false);
        postDelayed(() -> play(awake, true), 1500);
    }

    private void wakeUp() {
        lastActivityAt = System.currentTimeMillis();
        sleeping = false;
    }

    private boolean react() {
        long now = System.currentTimeMillis();
        if (now - lastReactionAt < REACTION_SPACING_MS) {
            return false;
        }
        lastReactionAt = now;
        return true;
    }

    private void scheduleLifeTick() {
        if (lifeTask == null) {
            lifeTask = this::onLifeTick;
        }
        removeCallbacks(lifeTask);
        postDelayed(lifeTask, 6_000 + random.nextInt(9_000));
    }

    private void onLifeTick() {
        if (glView != null) {
            scheduleLifeTick();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastActivityAt >= SLEEP_DELAY_MS) {
            if (!sleeping) {
                sleeping = true;
                play(sleepy, true);
            }
        } else if (!sleeping) {
            if (current == null || current == awake) {
                play(life[random.nextInt(life.length)], false);
                postDelayed(() -> play(awake, true), 2600);
            }
        }
        scheduleLifeTick();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (current != null) {
            int size = AndroidUtilities.dp(DUCK_SIZE);
            int x = (getWidth() - size) / 2;
            int y = (getHeight() - size) / 2;
            current.setBounds(x, y, x + size, y + size);
            current.draw(canvas);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            wakeUp();
            if (glView != null) {
                glView.playWave();
            } else {
                play(happy, false);
                postDelayed(() -> play(awake, true), 1700);
            }
            performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
            return true;
        }
        return super.onTouchEvent(event);
    }

    /**
     * Attaches the duck to the top-right of a chat content view. Returns null
     * when the companion is disabled. Prefers the 3D duck when the glb assets
     * are packaged, falls back to the 2D Lottie duck.
     */
    public static CompanionDuck attach(ViewGroup chatContentView) {
        if (!sEnabled || chatContentView == null) {
            return null;
        }
        Context context = chatContentView.getContext();
        CompanionDuck duck = new CompanionDuck(context);
        int size = AndroidUtilities.dp(DUCK_SIZE);
        chatContentView.addView(duck, LayoutHelper.createFrame(size, size, Gravity.TOP | Gravity.RIGHT, 0, 52, 4, 0));
        duck.bringToFront();
        duck.animate().alpha(1f).setDuration(220).start();
        // 3D duck is the default. setUse3D(false) falls back to Lottie.
        if (Duck3DView.assetsAvailable() && sUse3D) {
            Duck3DView gl = new Duck3DView(context);
            duck.addView(gl, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
            duck.glView = gl;
            gl.onResume();
        }
        duck.bringToFront();
        duck.notifyAppeared();
        return duck;
    }

    public void detach(ViewGroup chatContentView) {
        notifyHidden();
        animate().alpha(0f).setDuration(180).withEndAction(() -> {
            if (chatContentView != null) {
                chatContentView.removeView(this);
            }
        }).start();
    }
}
