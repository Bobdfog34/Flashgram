package org.telegram.ui.Effects;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.PointF;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RLottieDrawable;

import java.util.ArrayList;
import java.util.Random;

/**
 * Flashgram companion duck (Utyan). Uses the official Telegram Lottie duck set
 * (res/raw/utyan_*) rendered by RLottieDrawable, with a ported subset of the
 * iOS ChatCompanion behavior: greeting on appear, blinks of attention on
 * messages, happy reaction on taps, annoyance on repeated taps, an occasional
 * random life animation while idle.
 */
public final class CompanionDuck extends FrameLayout {

    private static final long SLEEP_DELAY_MS = 30_000;
    private static final long REACTION_SPACING_MS = 1_000;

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
            R.raw.utyan_cache
    };

    // On by default: Flashgram ships with the companion duck visible in chats.
    // Settings -> "Утюня" toggles it off.
    private static volatile boolean sEnabled = true;
    private static volatile int sMode = MODE_OFF;

    public static final int MODE_OFF = 0;

    public static boolean enabled() {
        return sEnabled;
    }

    public static void setEnabled(boolean value) {
        sEnabled = value;
    }

    private final Random random = new Random();

    private RLottieDrawable current;
    private int currentRes;
    private long lastReactionAt;
    private long lastActivityAt = System.currentTimeMillis();
    private boolean sleeping;
    private float duckAlpha;

    private final RLottieDrawable greeting = create(R.raw.utyan_newborn);
    private final RLottieDrawable awake = create(R.raw.utyan_empty);
    private final RLottieDrawable happy = create(R.raw.utyan_saved_messages);
    private final RLottieDrawable sad = create(R.raw.utyan_private);
    private final RLottieDrawable surprised = create(R.raw.utyan_empty2);
    private final RLottieDrawable[] life = createAll(LIFE_CLIPS);

    private Runnable lifeTask;

    public CompanionDuck(Context context) {
        super(context);
        setWillNotDraw(false);
        setAlpha(0f);
    }

    private RLottieDrawable create(int res) {
        int size = LayoutHelper.dp(120);
        RLottieDrawable d = new RLottieDrawable(res, "" + res, size, size);
        d.setAutoRepeat(1);
        d.setAllowDecodeSingleFrame(true);
        d.setCurrentParentViewOrImageView(this);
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
        play(greeting, false);
        scheduleLifeTick();
    }

    public void notifyHidden() {
        removeCallbacks(lifeTask);
        if (current != null) {
            current.stop();
        }
    }

    public void notifyIncomingMessage(boolean isSticker) {
        if (!react()) return;
        play(isSticker ? surprised : happy, false);
        postDelayed(() -> play(awake, true), 1600);
        lastActivityAt = System.currentTimeMillis();
        sleeping = false;
    }

    public void notifyOutgoingMessage(boolean isSticker) {
        if (!react()) return;
        play(isSticker ? happy : happy, false);
        postDelayed(() -> play(awake, true), 1500);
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
        long now = System.currentTimeMillis();
        if (now - lastActivityAt >= SLEEP_DELAY_MS) {
            if (!sleeping) {
                sleeping = true;
                play(sad, true); // sleepy face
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
            int size = LayoutHelper.dp(120);
            int x = (getWidth() - size) / 2;
            int y = (getHeight() - size) / 2;
            current.setBounds(x, y, x + size, y + size);
            current.draw(canvas);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            lastActivityAt = System.currentTimeMillis();
            sleeping = false;
            play(happy, false);
            postDelayed(() -> play(awake, true), 1700);
            performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
            return true;
        }
        return super.onTouchEvent(event);
    }

    /**
     * Attaches the duck to the top-right of a chat content view. Returns null
     * when the companion is disabled.
     */
    public static CompanionDuck attach(ViewGroup chatContentView) {
        if (!sEnabled || chatContentView == null) {
            return null;
        }
        Context context = chatContentView.getContext();
        CompanionDuck duck = new CompanionDuck(context);
        int size = LayoutHelper.dp(120);
        chatContentView.addView(duck, LayoutHelper.createFrame(size, size, Gravity.TOP | Gravity.RIGHT, 0, 56, 6, 0));
        duck.animate().alpha(1f).setDuration(220).start();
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
