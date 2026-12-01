package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Stars.StarsController;
import org.telegram.ui.Wallet.GramWallet;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;

/**
 * Profile-header Gram balance card.
 *
 * Flashgram: the Stars card and Stars transfers were removed by request, so
 * only the Gram pill is drawn now. The old two-argument setBalances() signature
 * is kept so ProfileActivity can keep calling it with the full wallet state.
 */
public class ProfileBalanceCardsView extends ProfileMusicView {
    private final Drawable gramIcon;
    private final Text gramLabel;
    private final Text gramAmount;
    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint chevronPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF gramRect = new RectF();
    private Runnable onGramClick;
    private boolean gramPressed;
    private float ejectProgress;

    public ProfileBalanceCardsView(Context context, Theme.ResourcesProvider resourcesProvider, int currentAccount) {
        super(context, resourcesProvider);
        gramIcon = context.getResources().getDrawable(R.drawable.profile_balance_gram_color).mutate();
        gramLabel = new Text("Gram:", 11);
        gramAmount = new Text("0", 11, AndroidUtilities.bold());
        chevronPaint.setStyle(Paint.Style.STROKE);
        chevronPaint.setStrokeCap(Paint.Cap.ROUND);
        chevronPaint.setStrokeJoin(Paint.Join.ROUND);
        chevronPaint.setStrokeWidth(dpf2(1.16f));
        // The parent pill must stay invisible: this view draws the card itself.
        setButtonColor(Color.TRANSPARENT, false);
        setBalances(0, StarsController.getInstance(currentAccount).getBalance(false));
    }

    @Override
    public void setGlassFactory(@Nullable BlurredBackgroundDrawableViewFactory factory) {
        // Keep the card visually separate instead of sharing the parent pill.
        super.setGlassFactory(null);
    }

    public void setOnGramClick(Runnable listener) {
        onGramClick = listener;
    }

    public void setBalances(long nanograms, long stars) {
        final String gram = GramWallet.formatGramsBalance(nanograms, false);
        gramAmount.setText(gram);
        setContentDescription("Gram: " + gram);
        invalidate();
    }

    @Override
    public void setEjectProgress(float progress) {
        if (ejectProgress == progress) return;
        ejectProgress = progress;
        invalidate();
    }

    private float cardWidth(Text label, Text amount) {
        return label.getWidth() + dp(4 + 13 + 4) + amount.getWidth() + dp(8 + 4.8f + 8);
    }

    @Override
    protected float getContentWidth(float maxWidth) {
        final float reserved = dp(4 + 13 + 4 + 8 + 4.8f + 8);
        gramLabel.ellipsize(-1);
        gramAmount.ellipsize(Math.max(0, maxWidth - gramLabel.getWidth() - reserved));
        return cardWidth(gramLabel, gramAmount);
    }

    @Override
    protected void drawContent(@NonNull Canvas canvas, float alpha) {
        final float cy = getHeight() / 2f - dp(20) * ejectProgress;
        final float h = dp(17) * alpha;
        final float top = cy - h / 2f;
        final float radius = h / 2f;

        final float gramWidth = cardWidth(gramLabel, gramAmount);
        gramRect.set(0, top, gramWidth, top + h);

        cardPaint.setColor(textColor == Color.BLACK ? 0x58FFFFFF : 0x48000000);
        canvas.drawRoundRect(gramRect, radius, radius, cardPaint);

        drawCard(canvas, gramRect.left, cy, gramIcon, gramLabel, gramAmount, textColor, alpha);
    }

    private void drawCard(Canvas canvas, float left, float cy, Drawable icon, Text label, Text amount, int color, float alpha) {
        label.draw(canvas, left + dp(8), cy, Theme.multAlpha(color, 0.82f * alpha), alpha);
        final float iconLeft = left + dp(8) + label.getWidth() + dp(4);
        final int size = dp(13);
        icon.setBounds((int) iconLeft, (int) cy - size / 2, (int) iconLeft + size, (int) cy + size / 2);
        icon.setAlpha((int) (255 * alpha));
        icon.draw(canvas);
        float amountX = iconLeft + size + dp(4);
        amount.draw(canvas, amountX, cy, color, alpha);
        chevronPaint.setColor(Theme.multAlpha(color, 0.85f * alpha));
        final float x = left + cardWidth(label, amount) - dp(8 + 4.8f);
        canvas.drawLine(x, cy - dpf2(3.33f), x + dpf2(3.16f), cy, chevronPaint);
        canvas.drawLine(x + dpf2(3.16f), cy, x, cy + dpf2(3.33f), chevronPaint);
    }

    /** The parent pill rect is set in onDraw(); convert it to the card rect in local coordinates. */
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
        gramRect.set(left, top, left + gramWidth, top + h);
    }

    private float currentHeightOrOne() {
        return getHeight() == 0 ? dp(21) : getHeight();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        updateBoundsForHit();
        final boolean gramHit = gramRect.contains(event.getX(), event.getY());
        if (!gramHit) return false;
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            gramPressed = true;
        } else if (event.getAction() == MotionEvent.ACTION_MOVE) {
            if (!gramHit) gramPressed = false;
        } else if (event.getAction() == MotionEvent.ACTION_UP) {
            if (gramPressed && onGramClick != null) onGramClick.run();
            gramPressed = false;
        } else if (event.getAction() == MotionEvent.ACTION_CANCEL) {
            gramPressed = false;
        }
        return gramPressed;
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        if (visibility != VISIBLE) {
            gramPressed = false;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        gramPressed = false;
    }
}
