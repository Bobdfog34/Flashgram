package org.telegram.ui.Stars;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;
import static org.telegram.messenger.AndroidUtilities.lerp;
import static org.telegram.ui.Stars.StarsController.findAttribute;

import android.animation.TimeInterpolator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Toast;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.browser.Browser;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_stars;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedEmojiDrawable;
import org.telegram.ui.Components.AnimatedFloat;
import org.telegram.ui.Components.ButtonBounce;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.ProfileActivity;
import org.telegram.ui.Stars.StarGiftSheet;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

public class ProfileGiftsView extends View implements NotificationCenter.NotificationCenterDelegate {

    private final int currentAccount;
    private final long dialogId;
    private final View avatarContainer;
    private final ProfileActivity.AvatarImageView avatarImage;
    private final Theme.ResourcesProvider resourcesProvider;

    private boolean active = true;
    public void setActive(boolean f) {
        this.active = f;
    }

    private final Runnable floatRunnable = new Runnable() {
        @Override
        public void run() {
            invalidate();
            if (isAttachedToWindow() && !ProfileGiftsView.this.gifts.isEmpty() && ProfileGiftsView.this.expandProgress < 1.0f && ProfileGiftsView.this.collapseProgress > 0f) {
                postDelayed(this, 33);
            }
        }
    };

    private void startFloatAnimation() {
        removeCallbacks(floatRunnable);
        postDelayed(floatRunnable, 33);
    }

    public ProfileGiftsView(Context context, int currentAccount, long dialogId, @NonNull View avatarContainer, ProfileActivity.AvatarImageView avatarImage, Theme.ResourcesProvider resourcesProvider) {
        super(context);

        this.currentAccount = currentAccount;
        this.dialogId = dialogId;

        this.avatarContainer = avatarContainer;
        this.avatarImage = avatarImage;

        this.resourcesProvider = resourcesProvider;
    }

    public float expandProgress, collapseProgress;
    public boolean isOpening;
    private String lastBubbleDrawLog;

    public void setExpandProgress(float progress) {
        if (this.expandProgress != progress) {
            this.expandProgress = progress;
            invalidate();
            startFloatAnimation();
        }
    }

    public void setCollapseProgress(float progress, boolean isOpening) {
        this.isOpening = isOpening;
        float newProgress = Utilities.clamp01((progress - 0.3f) / 0.7f);
        if (this.collapseProgress != newProgress) {
            this.collapseProgress = newProgress;
            invalidate();
            startFloatAnimation();
        }
    }

    private float actionBarProgress;

    public void setActionBarActionMode(float progress) {
//        if (Theme.isCurrentThemeDark()) {
//            return;
//        }
        actionBarProgress = progress;
        invalidate();
    }


    private float left, right, cy;
    private float expandY, maxExpandY;
    private final AnimatedFloat rightAnimated = new AnimatedFloat(this, 0, 350, CubicBezierInterpolator.EASE_OUT_QUINT);

    public void setBounds(float left, float right, float cy, boolean animated, int maxExpandY) {
        boolean changed = Math.abs(left - this.left) > 0.1f || Math.abs(right - this.right) > 0.1f || Math.abs(cy - this.cy) > 0.1f;
        this.left = left;
        this.right = right;
        if (!animated) {
            this.rightAnimated.set(this.right, true);
        }
        this.cy = cy;
        this.maxExpandY = maxExpandY + cy;
        if (changed) {
            invalidate();
        }
    }

    public void setExpandCoords(float y) {
        this.expandY = y;
        invalidate();
    }

    private float progressToInsets = 1f;

    public void setProgressToStoriesInsets(float progressToInsets) {
        if (this.progressToInsets == progressToInsets) {
            return;
        }
        this.progressToInsets = progressToInsets;
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();

        NotificationCenter.getInstance(currentAccount).addWeakObserver(this, NotificationCenter.starUserGiftsLoaded);

        for (Gift gift : gifts) {
            gift.emojiDrawable.addView(this);
        }

        update();
        startFloatAnimation();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();

        removeCallbacks(floatRunnable);
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.starUserGiftsLoaded);

        for (Gift gift : gifts) {
            gift.emojiDrawable.removeView(this);
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.starUserGiftsLoaded) {
            if ((long) args[0] == dialogId) {
                update();
            }
        }
    }

    public final class Gift {

        public final long id;
        public final TLRPC.Document document;
        public final long documentId;
        public final int color;
        public final String slug;
        public TL_stars.TL_starGiftUnique unique;
        private StarsReactionsSheet.Particles particles;

        public int position = -1;

        public Gift(TL_stars.TL_starGiftUnique gift) {
            id = gift.id;
            unique = gift;
            document = gift.getDocument();
            documentId = document == null ? 0 : document.id;
            final TL_stars.starGiftAttributeBackdrop backdrop = findAttribute(gift.attributes, TL_stars.starGiftAttributeBackdrop.class);
            color = (backdrop == null ? 0xFF222222 : backdrop.center_color) | 0xFF000000;
            slug = gift.slug;
            initParticles();
        }

        public Gift(TLRPC.TL_emojiStatusCollectible status) {
            id = status.collectible_id;
            document = null;
            documentId = status.document_id;
            color = status.center_color | 0xFF000000;
            slug = status.slug;
            initParticles();
        }

        private void initParticles() {
            particles = new StarsReactionsSheet.Particles(StarsReactionsSheet.Particles.TYPE_RADIAL, 6);
            final float gsz = dp(36);
            particles.bounds.set(-gsz / 2.0f, -gsz / 2.0f, gsz / 2.0f, gsz / 2.0f);
        }

        public boolean equals(Gift b) {
            return b != null && b.id == id;
        }

        public RadialGradient gradient;
        public final Matrix gradientMatrix = new Matrix();
        public Paint gradientPaint;
        public AnimatedEmojiDrawable emojiDrawable;
        public AnimatedFloat animatedFloat;

        public final RectF bounds = new RectF();
        public final ButtonBounce bounce = new ButtonBounce(ProfileGiftsView.this);

        public void copy(Gift b) {
            gradient = b.gradient;
            emojiDrawable = b.emojiDrawable;
            gradientPaint = b.gradientPaint;
            animatedFloat = b.animatedFloat;
            particles = b.particles;
            position = b.position;
        }

        public void draw(
                Canvas canvas,
                float cx, float cy,
                float ascale, float rotate,
                float alpha,
                float gradientAlpha
        ) {
            if (alpha <= 0.0f) return;
            final float gsz = dp(45);
            bounds.set(cx - gsz / 2, cy - gsz / 2, cx + gsz / 2, cy + gsz / 2);
            canvas.save();
            canvas.translate(cx, cy);
            canvas.rotate(rotate);
            final float scale = ascale * bounce.getScale(0.1f);
            canvas.scale(scale, scale);
            particles.process();
            particles.draw(canvas, color, alpha);
            if (gradientPaint != null) {
                gradientPaint.setAlpha((int) (0xFF * alpha * gradientAlpha));
                canvas.drawRect(-gsz / 2.0f, -gsz / 2.0f, gsz / 2.0f, gsz / 2.0f, gradientPaint);
            }
            if (emojiDrawable != null) {
                final int sz = dp(24);
                emojiDrawable.setBounds(-sz / 2, -sz / 2, sz / 2, sz / 2);
                emojiDrawable.setAlpha((int) (0xFF * alpha));
                emojiDrawable.draw(canvas);
            }
            canvas.restore();
        }
    }

    private StarsController.GiftsList list;

    public final ArrayList<Gift> oldGifts = new ArrayList<>();
    public final ArrayList<Gift> gifts = new ArrayList<>();
    public final HashSet<Long> giftIds = new HashSet<>();
    public int maxCount;

    public void update() {
        // Pinned collectible bubbles are a core Flashgram profile feature.
        // Don't let a stale appConfig preference suppress them; the loop below
        // still limits rendering strictly to pinned unique gifts.

        maxCount = MessagesController.getInstance(currentAccount).stargiftsPinnedToTopLimit;
        oldGifts.clear();
        oldGifts.addAll(gifts);
        gifts.clear();
        giftIds.clear();

        final TLRPC.EmojiStatus emojiStatus;
        if (dialogId >= 0) {
            final TLRPC.User user = MessagesController.getInstance(currentAccount).getUser(dialogId);
            emojiStatus = user == null ? null : user.emoji_status;
        } else {
            final TLRPC.User chat = MessagesController.getInstance(currentAccount).getUser(-dialogId);
            emojiStatus = chat == null ? null : chat.emoji_status;
        }
        if (emojiStatus instanceof TLRPC.TL_emojiStatusCollectible) {
            giftIds.add(((TLRPC.TL_emojiStatusCollectible) emojiStatus).collectible_id);
        }
        list = StarsController.getInstance(currentAccount).getProfileGiftsList(dialogId);
        try {
            android.util.Log.e("FlashgramBubbles", "update dialog=" + dialogId + " enable=" + MessagesController.getInstance(currentAccount).enableGiftsInProfile + " list=" + (list != null ? list.gifts.size() : -1));
        } catch (Throwable ignored) {}
        if (list != null) {
            for (int i = 0; i < list.gifts.size(); i++) {
                final TL_stars.SavedStarGift savedGift = list.gifts.get(i);
                if (i < 5) {
                    try {
                        android.util.Log.e("FlashgramBubbles", "gift[" + i + "] pinned=" + savedGift.pinned_to_top + " unsaved=" + savedGift.unsaved + " unique=" + (savedGift.gift instanceof TL_stars.TL_starGiftUnique) + " cls=" + (savedGift.gift == null ? "null" : savedGift.gift.getClass().getSimpleName()));
                    } catch (Throwable ignored) {}
                }
                if (!savedGift.unsaved && savedGift.pinned_to_top && savedGift.gift instanceof TL_stars.TL_starGiftUnique) {
                    try {
                        final Gift gift = new Gift((TL_stars.TL_starGiftUnique) savedGift.gift);
                        if (!giftIds.contains(gift.id)) {
                            gifts.add(gift);
                            giftIds.add(gift.id);
                        }
                    } catch (Throwable e) {
                        FileLog.e(e);
                    }
                }
            }
        }

        boolean changed = false;
        if (gifts.size() != oldGifts.size()) {
            changed = true;
        } else for (int i = 0; i < gifts.size(); i++) {
            if (!gifts.get(i).equals(oldGifts.get(i))) {
                changed = true;
                break;
            }
        }

        for (int i = 0; i < gifts.size(); i++) {
            final Gift g = gifts.get(i);
            Gift oldGift = null;
            for (int j = 0; j < oldGifts.size(); ++j) {
                if (oldGifts.get(j).id == g.id) {
                    oldGift = oldGifts.get(j);
                    break;
                }
            }

            if (oldGift != null) {
                g.copy(oldGift);
            } else {
                g.gradient = new RadialGradient(0, 0, dp(22.5f), new int[]{g.color, Theme.multAlpha(g.color, 0.0f)}, new float[]{0, 1}, Shader.TileMode.CLAMP);
                g.gradientPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                g.gradientPaint.setShader(g.gradient);
                if (g.document != null) {
                    g.emojiDrawable = AnimatedEmojiDrawable.make(currentAccount, AnimatedEmojiDrawable.CACHE_TYPE_MESSAGES, g.document);
                } else {
                    g.emojiDrawable = AnimatedEmojiDrawable.make(currentAccount, AnimatedEmojiDrawable.CACHE_TYPE_MESSAGES, g.documentId);
                }
                g.animatedFloat = new AnimatedFloat(this, 0, 320, null);
                g.animatedFloat.force(0.0f);
                if (isAttachedToWindow()) {
                    g.emojiDrawable.addView(this);
                }
            }
        }

        List<Integer> positions = new ArrayList<>();
        for (int i = 0; i < maxCount; i++) {
            positions.add(i);
        }

        for (int i = 0; i < oldGifts.size(); i++) {
            final Gift g = oldGifts.get(i);
            Gift newGift = null;
            for (int j = 0; j < gifts.size(); ++j) {
                if (gifts.get(j).id == g.id) {
                    newGift = gifts.get(j);
                    break;
                }
            }
            if (newGift == null) {
                g.emojiDrawable.removeView(this);
                g.emojiDrawable = null;
                g.gradient = null;
            } else {
                positions.remove((Object) g.position);
            }
        }

        if (!positions.isEmpty()) {
            BagRandomizer<Integer> bagRandomizer = new BagRandomizer<>(positions);
            for (int i = 0; i < gifts.size(); ++i) {
                final Gift g = gifts.get(i);
                if (g.position == -1) {
                    g.position = bagRandomizer.next();
                }
            }
        }

        if (changed)
            invalidate();
        startFloatAnimation();
    }

    private final TimeInterpolator giftCollapseXInterpolator = new DecelerateInterpolator();
    private final TimeInterpolator giftCollapseYInterpolator = new LinearInterpolator();

    @Override
    protected void dispatchDraw(@NonNull Canvas canvas) {
        if (gifts.isEmpty() || expandProgress >= 1.0f || collapseProgress <= 0f) {
            if (isAttachedToWindow()) {
                try {
                    final String state = "draw skipped count=" + gifts.size() + " expand=" + expandProgress + " collapse=" + collapseProgress + " bounds=" + getWidth() + "x" + getHeight() + " expandY=" + expandY + " maxY=" + maxExpandY;
                    if (!state.equals(lastBubbleDrawLog)) {
                        lastBubbleDrawLog = state;
                        android.util.Log.e("FlashgramBubbles", state);
                    }
                } catch (Throwable ignored) {}
            }
            return;
        }

        final float realX = avatarContainer.getX();
        final float realY = avatarContainer.getY();
        final float realW = (avatarContainer.getWidth()) * avatarContainer.getScaleX();
        final float realH = (avatarContainer.getHeight()) * avatarContainer.getScaleY();
        try {
            final String state = "draw count=" + gifts.size() + " expand=" + expandProgress + " collapse=" + collapseProgress + " real=" + realW + "x" + realH + " expandY=" + expandY + " maxY=" + maxExpandY;
            if (!state.equals(lastBubbleDrawLog)) {
                lastBubbleDrawLog = state;
                android.util.Log.e("FlashgramBubbles", state);
            }
        } catch (Throwable ignored) {}

        final float sz = dpf2(96);
        final float ax = Math.min(realX, (getWidth() - sz) / 2f);
        final float ay = Math.max(realY, (maxExpandY - sz) / 2f);
        final float aw = Math.max(realW, sz);
        final float ah = Math.max(realH, sz);


        canvas.save();
        canvas.clipRect(0, 0, getWidth(), expandY);

        final long now = System.currentTimeMillis();

        final float acx = ax + aw / 2.0f;
        final float acy = ay + ah / 2.0f;

        final float realCX = realX + realW / 2.0f;
        final float realCY = realY + realH / 2.0f;

        float expandScale = expandY / maxExpandY;
        float closedAlpha = Utilities.clamp01((expandY - (AndroidUtilities.statusBarHeight + ActionBar.getCurrentActionBarHeight())) / dp(50));

        for (int i = 0; i < gifts.size(); ++i) {
            final Gift gift = gifts.get(i);
            final float[] p = giftPosition(gift, ax, ay, aw, ah, acx, acy, realCX, realCY, expandScale, closedAlpha, now);
            gift.draw(canvas, p[0], p[1], p[2], p[4], p[3], 1f);
        }

        canvas.restore();
    }

    /** Returns {x, y, scale, alpha, rotation} for a gift at the current animation state. */
    private float[] giftPosition(Gift gift, float ax, float ay, float aw, float ah, float acx, float acy,
                                 float realCX, float realCY, float expandScale, float closedAlpha, long now) {
        final float enter = gift.animatedFloat == null ? 1f : gift.animatedFloat.set(1.0f);
        float scale = lerp(0.5f, 1.0f, enter);
        final float alpha = enter * (1.0f - expandProgress) * (1.0f - actionBarProgress) * closedAlpha;

        float gx, gy;
        float delayValue;
        switch (gift.position) {
            case 0: // left
                gx = acx / 2f - (dp(20) * expandScale);
                gy = acy - dp(13);
                delayValue = 1.6f;
                break;
            case 1: // top left
                gx = acx * 2f / 3f - (dp(6) * expandScale);
                gy = ay - dp(4);
                delayValue = 0;
                break;
            case 2: // bottom left
                gx = acx * 2f / 3f - (dp(12) * expandScale);
                gy = ay + ah - dp(16);
                delayValue = 0.9f;
                break;
            case 3: // right
                gx = acx * 1.5f + (dp(20) * expandScale);
                gy = acy - dp(13);
                delayValue = 1.6f;
                break;
            case 4: // top right
                gx = acx * 4f / 3f + (dp(12) * expandScale);
                gy = ay - dp(4);
                delayValue = 0.9f;
                break;
            default: // bottom right
                gx = acx * 4f / 3f + (dp(12) * expandScale);
                gy = ay + ah - dp(16);
                delayValue = 0;
                break;
        }

        final float collapseProgressWithEnter = isOpening || enter >= 1f
                ? collapseProgress
                : Math.min(enter, collapseProgress);
        final float delayFraction = 0.2f;
        final float maxDelayFraction = 1.6f * delayFraction;
        final float intervalFraction = 1f - maxDelayFraction;
        final float delay = delayValue * delayFraction;
        final float collapse = collapseProgressWithEnter >= 1f - delay ? 1f
                : Utilities.clamp01((collapseProgressWithEnter - maxDelayFraction + delay) / intervalFraction);
        if (collapse < 1f) {
            gx = AndroidUtilities.lerp(realCX, gx, giftCollapseXInterpolator.getInterpolation(collapse));
            gy = AndroidUtilities.lerp(realCY, gy, giftCollapseYInterpolator.getInterpolation(collapse));
            scale = AndroidUtilities.lerp(scale / 2f, scale, collapse);
        }

        final float floatPhase = now / 760f + gift.position * 1.7f;
        final float orbitPhase = now / 5200f * (float) (Math.PI * 2) + gift.position * ((float) (Math.PI * 2) / Math.max(1, maxCount));
        gx += (float) Math.sin(floatPhase) * dp(3) + (float) Math.cos(orbitPhase) * dp(2.5f);
        gy += (float) Math.cos(floatPhase * 0.83f) * dp(5) + (float) Math.sin(orbitPhase) * dp(2.5f);
        final float rotate = (float) Math.sin(floatPhase * 0.61f) * 8f;
        return new float[]{gx, gy, scale, alpha, rotate};
    }

    /** Recalculate clickable bounds even if the last frame was skipped. */
    private void updateBoundsForHit() {
        if (gifts.isEmpty()) return;
        final float realX = avatarContainer.getX();
        final float realY = avatarContainer.getY();
        final float realW = avatarContainer.getWidth() * avatarContainer.getScaleX();
        final float realH = avatarContainer.getHeight() * avatarContainer.getScaleY();
        final float sz = dpf2(96);
        final float ax = Math.min(realX, (getWidth() - sz) / 2f);
        final float ay = Math.max(realY, (maxExpandY - sz) / 2f);
        final float aw = Math.max(realW, sz);
        final float ah = Math.max(realH, sz);
        final float acx = ax + aw / 2f;
        final float acy = ay + ah / 2f;
        final float realCX = realX + realW / 2f;
        final float realCY = realY + realH / 2f;
        final float expandScale = expandY / Math.max(1f, maxExpandY);
        final float closedAlpha = Utilities.clamp01((expandY - (AndroidUtilities.statusBarHeight + ActionBar.getCurrentActionBarHeight())) / dp(50));
        final long now = System.currentTimeMillis();
        final float gsz = dp(45);
        for (int i = 0; i < gifts.size(); ++i) {
            final Gift gift = gifts.get(i);
            final float[] p = giftPosition(gift, ax, ay, aw, ah, acx, acy, realCX, realCY, expandScale, closedAlpha, now);
            if (p[3] <= 0) continue;
            gift.bounds.set(p[0] - gsz / 2f, p[1] - gsz / 2f, p[0] + gsz / 2f, p[1] + gsz / 2f);
        }
    }

    public Gift getGiftUnder(float x, float y) {
        updateBoundsForHit();
        for (int i = 0; i < gifts.size(); ++i) {
            if (gifts.get(i).bounds.contains(x, y))
                return gifts.get(i);
        }
        return null;
    }

    private Gift pressedGift;

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!active) return false;
        final Gift hit;
        try {
            hit = getGiftUnder(event.getX(), event.getY());
        } catch (Throwable e) {
            return false;
        }
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            pressedGift = hit;
            if (pressedGift != null) {
                pressedGift.bounce.setPressed(true);
            }
        } else if (event.getAction() == MotionEvent.ACTION_MOVE) {
            if (pressedGift != hit && pressedGift != null) {
                pressedGift.bounce.setPressed(false);
                pressedGift = null;
            }
        } else if (event.getAction() == MotionEvent.ACTION_UP) {
            if (pressedGift != null) {
                onGiftClick(pressedGift);
                pressedGift.bounce.setPressed(false);
                pressedGift = null;
            }
        } else if (event.getAction() == MotionEvent.ACTION_CANCEL) {
            if (pressedGift != null) {
                pressedGift.bounce.setPressed(false);
                pressedGift = null;
            }
        }
        return pressedGift != null;
    }

    public void onGiftClick(Gift gift) {
        try {
            TL_stars.SavedStarGift saved = null;
            if (list != null && gift.id != 0) {
                for (int i = 0; i < list.gifts.size(); ++i) {
                    final TL_stars.SavedStarGift candidate = list.gifts.get(i);
                    if (candidate.gift != null && candidate.gift.id == gift.id) {
                        saved = candidate;
                        break;
                    }
                }
            }
            final StarGiftSheet sheet = new StarGiftSheet(getContext(), currentAccount, dialogId, resourcesProvider);
            if (saved != null) {
                sheet.set(saved, list).show();
            } else if (gift.unique != null && !TextUtils.isEmpty(gift.slug)) {
                sheet.set(gift.slug, gift.unique, list).show();
            } else {
                Toast.makeText(getContext(), "\u041d\u0435 \u0443\u0434\u0430\u043b\u043e\u0441\u044c \u043e\u0442\u043a\u0440\u044b\u0442\u044c NFT: \u043f\u0443\u0441\u0442\u043e\u0439 \u043f\u043e\u0434\u0430\u0440\u043e\u043a", Toast.LENGTH_LONG).show();
            }
        } catch (Throwable e) {
            FileLog.e(e);
            StarGiftSheet.showGiftOpenError(getContext(), e, gift != null && gift.unique != null ? gift.unique : null);
        }
    }
}
