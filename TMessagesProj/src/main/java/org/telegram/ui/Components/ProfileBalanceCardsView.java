package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Stars.StarsController;
import org.telegram.ui.Wallet.GramWallet;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;

/**
 * Two separate profile-header cards: Gram balance and Stars balance.
 * The cards share the pill row with saved music but are always drawn as two
 * distinct cards, not as a profile tab.
 */
public class ProfileBalanceCardsView extends ProfileMusicView {
    private final Drawable gramIcon;
    private final Drawable starIcon;
    private final Text gramLabel;
    private final Text starLabel;
    private final Text gramAmount;
    private final Text starAmount;
    private final Text starSuffix;
    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starGradientPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.LinearGradient[] starGradient = new android.graphics.LinearGradient[1];
    private final RectF starGradientRect = new RectF();
    private final Paint chevronPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF gramRect = new RectF();
    private final RectF starRect = new RectF();
    private Runnable onGramClick;
    private Runnable onStarsClick;
    private boolean gramPressed, starPressed;
    private float ejectProgress;

    public ProfileBalanceCardsView(Context context, Theme.ResourcesProvider resourcesProvider, int currentAccount) {
        super(context, resourcesProvider);
        gramIcon = context.getResources().getDrawable(R.drawable.profile_balance_gram_color).mutate();
        starIcon = context.getResources().getDrawable(R.drawable.star_small_inner).mutate();
        starIcon.setColorFilter(new PorterDuffColorFilter(0xFFEFA612, PorterDuff.Mode.SRC_IN));
        gramLabel = new Text("Gram:", 11);
        starLabel = new Text(LocaleController.getString(R.string.StarsBalance) + ":", 11);
        starSuffix = new Text("STARS", 11);
        gramAmount = new Text("0", 11, AndroidUtilities.bold());
        starAmount = new Text("0", 11, AndroidUtilities.bold());
        starBorderPaint.setStyle(Paint.Style.STROKE);
        starBorderPaint.setStrokeWidth(dpf2(0.8f));
        chevronPaint.setStyle(Paint.Style.STROKE);
        chevronPaint.setStrokeCap(Paint.Cap.ROUND);
        chevronPaint.setStrokeJoin(Paint.Join.ROUND);
        chevronPaint.setStrokeWidth(dpf2(1.16f));
        // The parent pill must stay invisible: this view draws two pills itself.
        setButtonColor(Color.TRANSPARENT, false);
        setBalances(0, StarsController.getInstance(currentAccount).getBalance(false));
    }

    @Override
    public void setGlassFactory(@Nullable BlurredBackgroundDrawableViewFactory factory) {
        // Keep the two cards visually separate instead of sharing one glass pill.
        super.setGlassFactory(null);
    }

    public void setOnGramClick(Runnable listener) {
        onGramClick = listener;
    }

    public void setOnStarsClick(Runnable listener) {
        onStarsClick = listener;
    }

    public void setBalances(long nanograms, long stars) {
        final String gram = GramWallet.formatGramsBalance(nanograms, false);
        final String star = LocaleController.formatNumber(stars, ',');
        gramAmount.setText(gram);
        starAmount.setText(star);
        setContentDescription("Gram: " + gram + ", " + LocaleController.getString(R.string.StarsBalance) + ": " + star);
        invalidate();
    }

    @Override
    public void setEjectProgress(float progress) {
        if (ejectProgress == progress) return;
        ejectProgress = progress;
        invalidate();
    }

    private float cardWidth(Text label, Text amount) {
        return cardWidth(label, amount, null);
    }

    private float cardWidth(Text label, Text amount, Text suffix) {
        float w = label.getWidth() + dp(4 + 13 + 4) + amount.getWidth();
        if (suffix != null) {
            w += dp(4) + suffix.getWidth();
        }
        return w + dp(8 + 4.8f + 8);
    }

    @Override
    protected float getContentWidth(float maxWidth) {
        final float gap = dp(6);
        final float half = Math.max(dp(84), (maxWidth - gap) / 2f);
        final float reserved = dp(4 + 13 + 4 + 8 + 4.8f + 8);
        gramLabel.ellipsize(-1);
        starLabel.ellipsize(-1);
        gramAmount.ellipsize(Math.max(0, half - gramLabel.getWidth() - reserved));
        starAmount.ellipsize(Math.max(0, half - starLabel.getWidth() - reserved));
        // Flashgram: keep the Stars pill the same compact width as the Gram pill
        // (no extra "STARS" suffix) so it does not take more space in the header.
        return cardWidth(gramLabel, gramAmount) + gap + cardWidth(starLabel, starAmount);
    }

    @Override
    protected void drawContent(@NonNull Canvas canvas, float alpha) {
        final float cy = getHeight() / 2f - dp(20) * ejectProgress;
        final float h = dp(17) * alpha;
        final float top = cy - h / 2f;
        final float radius = h / 2f;

        final float gramWidth = cardWidth(gramLabel, gramAmount);
        final float starWidth = cardWidth(starLabel, starAmount);
        gramRect.set(0, top, gramWidth, top + h);
        starRect.set(gramWidth + dp(6), top, gramWidth + dp(6) + starWidth, top + h);

        cardPaint.setColor(textColor == Color.BLACK ? 0x58FFFFFF : 0x48000000);
        canvas.drawRoundRect(gramRect, radius, radius, cardPaint);

        final boolean dark = textColor == Color.BLACK;
        final int goldTop = dark ? 0xFFF6C244 : 0xFFFFE1A0;
        final int goldBottom = dark ? 0xFFE0952B : 0xFFEBB25A;
        if (starGradient[0] == null || !starGradientRect.equals(starRect)) {
            starGradientRect.set(starRect);
            starGradient[0] = new android.graphics.LinearGradient(
                    starRect.left, starRect.top, starRect.right, starRect.bottom,
                    goldTop, goldBottom, android.graphics.Shader.TileMode.CLAMP);
        }
        starGradientPaint.setShader(starGradient[0]);
        canvas.drawRoundRect(starRect, radius, radius, starGradientPaint);
        starGlowPaint.setColor(0x33FFFFFF);
        canvas.drawRoundRect(starRect.left, starRect.top, starRect.right, starRect.top + h * 0.5f, radius, radius, starGlowPaint);
        starBorderPaint.setColor(dark ? 0xFFFFD77A : 0xFFFFF0C8);
        canvas.drawRoundRect(starRect, radius, radius, starBorderPaint);

        final int gramColor = textColor;
        final int starColor = 0xFF6B4300;
        drawCard(canvas, gramRect.left, cy, gramIcon, gramLabel, gramAmount, null, gramColor, alpha);
        drawCard(canvas, starRect.left, cy, starIcon, starLabel, starAmount, null, starColor, alpha);
    }

    private void drawCard(Canvas canvas, float left, float cy, Drawable icon, Text label, Text amount, int color, float alpha) {
        drawCard(canvas, left, cy, icon, label, amount, null, color, alpha);
    }

    private void drawCard(Canvas canvas, float left, float cy, Drawable icon, Text label, Text amount, Text suffix, int color, float alpha) {
        label.draw(canvas, left + dp(8), cy, Theme.multAlpha(color, 0.82f * alpha), alpha);
        final float iconLeft = left + dp(8) + label.getWidth() + dp(4);
        final int size = dp(13);
        icon.setBounds((int) iconLeft, (int) cy - size / 2, (int) iconLeft + size, (int) cy + size / 2);
        icon.setAlpha((int) (255 * alpha));
        icon.draw(canvas);
        float amountX = iconLeft + size + dp(4);
        amount.draw(canvas, amountX, cy, color, alpha);
        if (suffix != null) {
            suffix.draw(canvas, amountX + amount.getWidth() + dp(4), cy, Theme.multAlpha(color, 0.82f * alpha), alpha);
        }
        chevronPaint.setColor(Theme.multAlpha(color, 0.85f * alpha));
        final float x = left + cardWidth(label, amount) - dp(8 + 4.8f);
        canvas.drawLine(x, cy - dpf2(3.33f), x + dpf2(3.16f), cy, chevronPaint);
        canvas.drawLine(x + dpf2(3.16f), cy, x, cy + dpf2(3.33f), chevronPaint);
    }

    /** The parent pill rect is set in onDraw(); convert it to card rects in local coordinates. */
    private void updateBoundsForHit() {
        final RectF pill = new RectF();
        getButtonBoundsOnScreen(pill);
        if (pill.isEmpty()) return;
        final int[] location = new int[2];
        getLocationOnScreen(location);
        pill.offset(-location[0], -location[1]);

        final float cy = getHeight() / 2f - dp(20) * ejectProgress;
        final float h = dp(17) * Utilities.clamp01(currentHeightOrOne() / dp(21));
        final float top = cy - h / 2f;
        final float left = pill.left + dp(8);
        final float gramWidth = cardWidth(gramLabel, gramAmount);
        final float starWidth = cardWidth(starLabel, starAmount);
        gramRect.set(left, top, left + gramWidth, top + h);
        starRect.set(gramRect.right + dp(6), top, gramRect.right + dp(6) + starWidth, top + h);
    }

    private float currentHeightOrOne() {
        return getHeight() == 0 ? dp(21) : getHeight();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        updateBoundsForHit();
        final boolean gramHit = gramRect.contains(event.getX(), event.getY());
        final boolean starHit = starRect.contains(event.getX(), event.getY());
        if (!gramHit && !starHit) return false;
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            gramPressed = gramHit;
            starPressed = starHit;
        } else if (event.getAction() == MotionEvent.ACTION_MOVE) {
            if (!gramHit) gramPressed = false;
            if (!starHit) starPressed = false;
        } else if (event.getAction() == MotionEvent.ACTION_UP) {
            if (gramPressed && onGramClick != null) onGramClick.run();
            if (starPressed && onStarsClick != null) onStarsClick.run();
            gramPressed = false;
            starPressed = false;
        } else if (event.getAction() == MotionEvent.ACTION_CANCEL) {
            gramPressed = false;
            starPressed = false;
        }
        return gramPressed || starPressed;
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        if (visibility != VISIBLE) {
            gramPressed = false;
            starPressed = false;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        gramPressed = false;
        starPressed = false;
    }
}
