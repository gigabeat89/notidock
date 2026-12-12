package local.droplet.island;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewPropertyAnimator;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;

final class IslandCard extends View {
    static final int HEIGHT_DP = 58;
    static final int WIDTH_DP = 300;
    private static final int TOTAL_MS = 3700;
    private static final int OPEN_MS = 240;
    private static final int CLOSE_MS = 3450;
    private static final int NOTCH_OPEN_MS = 300;
    private static final int NOTCH_CLOSE_MS = 260;
    private static final int ICON_DP = 32;
    private static final int MAX_ICON_WIDTH_DP = 64;
    private static final int ARTWORK_HEIGHT_DP = 40;
    private static final int ARTWORK_WIDTH_DP = 112;
    private static final int STATUS_ICON_DP = 14;
    private static final int STATUS_GAP_DP = 4;
    private static final int PADDING_DP = 15;
    private static final int NOTCH_SHOULDER_DP = 5;

    private final TextPaint paint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final RectF card = new RectF();
    private final Path notchOutline = new Path();
    private final float density;
    private final Typeface titleFace = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Typeface bodyFace = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Drawable icon;
    private final Drawable statusIcon;
    private final boolean statusLayout;
    private final boolean isNotch;
    private final int iconWidth;
    private final int iconHeight;
    private final String title;
    private final String message;
    private CharSequence fittedTitle = "";
    private CharSequence fittedMessage = "";
    private Animator animator;
    private float spread;
    private float messageWidth;
    private boolean scrollMessage;
    private ValueAnimator messageMotion;
    private float messageOffset;
    private boolean trailingStatus;

    IslandCard(Context context, Drawable icon, CharSequence title, CharSequence message,
            IslandNotification.Style style, boolean statusLayout, Drawable statusIcon) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        this.icon = copyDrawable(icon);
        this.statusIcon = copyDrawable(statusIcon);
        this.statusLayout = statusLayout;
        isNotch = style == IslandNotification.Style.NOTCH;
        if (isNotch) {
            setTranslationY(-HEIGHT_DP * density);
            setLayerType(View.LAYER_TYPE_HARDWARE, null);
        }
        float aspect = icon != null && icon.getIntrinsicWidth() > 0 && icon.getIntrinsicHeight() > 0
                ? (float) icon.getIntrinsicWidth() / icon.getIntrinsicHeight() : 1f;
        int maxWidth = statusLayout ? ARTWORK_WIDTH_DP : MAX_ICON_WIDTH_DP;
        int maxHeight = statusLayout ? ARTWORK_HEIGHT_DP : ICON_DP;
        iconWidth = Math.max(1, Math.round(Math.min(maxWidth, maxHeight * aspect)));
        iconHeight = Math.max(1, Math.round(Math.min(maxHeight, iconWidth / aspect)));
        this.title = title == null ? "" : title.toString();
        this.message = message == null ? "" : message.toString();
        setContentDescription(this.title + ". " + this.message);
    }

    private Drawable copyDrawable(Drawable drawable) {
        Drawable.ConstantState state = drawable == null ? null : drawable.getConstantState();
        return state == null ? drawable : state.newDrawable(getResources()).mutate();
    }

    void enableMessageScroll() {
        scrollMessage = true;
    }

    void play(Runnable onEnd) {
        if (isNotch) {
            playNotch(onEnd);
            return;
        }
        ValueAnimator open = islandOpening();
        ValueAnimator close = islandClosing(1f);
        close.setStartDelay(CLOSE_MS - OPEN_MS);
        AnimatorSet sequence = new AnimatorSet();
        sequence.playSequentially(open, close);
        finishWith(sequence, onEnd);
    }

    private void finishWith(Animator motion, Runnable onEnd) {
        animator = motion;
        motion.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                animator = null;
                onEnd.run();
            }
        });
        motion.start();
    }

    void reveal() {
        if (isNotch) {
            setLayerType(View.LAYER_TYPE_NONE, null);
            ObjectAnimator slide = ObjectAnimator.ofFloat(this, View.TRANSLATION_Y, 0f);
            slide.setDuration(NOTCH_OPEN_MS);
            slide.setInterpolator(new DecelerateInterpolator(1.5f));
            animator = slide;
            slide.start();
        } else {
            animator = islandOpening();
            animator.start();
        }
    }

    void setTrailingStatus() {
        trailingStatus = true;
    }

    void arriveFromBelow() {
        setLayerType(View.LAYER_TYPE_NONE, null);
        setTranslationY(29 * density);
        setScaleX(0.77f);
        animate().translationY(0f).scaleX(1f).setDuration(320)
                .setInterpolator(new DecelerateInterpolator(1.7f)).start();
    }

    void conceal(Runnable onEnd) {
        cancelAnimator();
        if (isNotch) {
            animate().cancel();
            notchClosing(0L).withEndAction(onEnd).start();
        } else {
            finishWith(islandClosing(spread), onEnd);
        }
    }

    private ValueAnimator islandOpening() {
        return motion(0f, 1f, OPEN_MS, fraction -> {
            float remaining = 1f - fraction;
            return 1f - remaining * remaining * remaining;
        });
    }

    private ValueAnimator islandClosing(float from) {
        return motion(from, 0f, TOTAL_MS - CLOSE_MS,
                fraction -> fraction * fraction * (3f - 2f * fraction));
    }

    private void playNotch(Runnable onEnd) {
        // Move the complete hardware layer, keeping artwork and glyphs out of the redraw loop.
        notchOpening()
                .withEndAction(() -> notchClosing(TOTAL_MS - NOTCH_OPEN_MS - NOTCH_CLOSE_MS)
                        .withEndAction(onEnd).start())
                .start();
    }

    private ViewPropertyAnimator notchOpening() {
        return animate().translationY(0f).setDuration(NOTCH_OPEN_MS).setStartDelay(0L)
                .setInterpolator(new DecelerateInterpolator(1.5f));
    }

    private ViewPropertyAnimator notchClosing(long delay) {
        return animate().translationY(-HEIGHT_DP * density).setDuration(NOTCH_CLOSE_MS)
                .setStartDelay(delay).setInterpolator(new AccelerateDecelerateInterpolator());
    }

    private ValueAnimator motion(float from, float to, int duration,
            TimeInterpolator interpolator) {
        ValueAnimator motion = ValueAnimator.ofFloat(from, to);
        motion.setInterpolator(interpolator);
        motion.setDuration(duration);
        motion.addUpdateListener(frame -> {
            spread = (float) frame.getAnimatedValue();
            invalidate();
        });
        return motion;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (statusIcon instanceof Animatable) {
            statusIcon.setCallback(this);
            ((Animatable) statusIcon).start();
        }
    }

    @Override
    protected boolean verifyDrawable(Drawable who) {
        return who == statusIcon || super.verifyDrawable(who);
    }

    @Override
    public void invalidateDrawable(Drawable drawable) {
        if (drawable == statusIcon) {
            // Status artwork is drawn in the card's translated, density-scaled canvas.
            invalidate();
        } else {
            super.invalidateDrawable(drawable);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (statusIcon instanceof Animatable) {
            ((Animatable) statusIcon).stop();
            statusIcon.setCallback(null);
        }
        if (isNotch) {
            animate().cancel();
        }
        cancelAnimator();
        if (messageMotion != null) messageMotion.cancel();
        super.onDetachedFromWindow();
    }

    private void cancelAnimator() {
        if (animator != null) {
            animator.removeAllListeners();
            animator.cancel();
            animator = null;
        }
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        float cardWidth = Math.min(WIDTH_DP, width / density);
        if (isNotch) {
            buildNotchOutline(cardWidth / 2f);
        }
        float contentWidth = isNotch ? cardWidth - 2 * NOTCH_SHOULDER_DP : cardWidth * 0.94f;
        float available = Math.max(0, contentWidth
                - 2 * PADDING_DP - iconOffset());
        if (trailingStatus) {
            available = Math.max(0, available - tailOffset());
        }
        paint.setTypeface(titleFace);
        paint.setTextSize(14);
        fittedTitle = TextUtils.ellipsize(title, paint, available, TextUtils.TruncateAt.END);
        paint.setTypeface(bodyFace);
        paint.setTextSize(12);
        float messageSpace = Math.max(0, available - (trailingStatus ? 0 : statusOffset()));
        fittedMessage = scrollMessage ? message
                : TextUtils.ellipsize(message, paint, messageSpace, TextUtils.TruncateAt.END);
        messageWidth = paint.measureText(fittedMessage, 0, fittedMessage.length());
        if (scrollMessage) {
            if (messageMotion != null) messageMotion.cancel();
            messageOffset = 0f;
            float overflow = messageWidth - messageSpace;
            if (overflow > 0f) {
                messageMotion = ValueAnimator.ofFloat(0f, overflow);
                messageMotion.setStartDelay(600);
                messageMotion.setDuration(Math.min(2400L, Math.round(overflow * 25f)));
                messageMotion.setInterpolator(new LinearInterpolator());
                messageMotion.addUpdateListener(frame -> {
                    messageOffset = (float) frame.getAnimatedValue();
                    invalidate();
                });
                messageMotion.start();
            }
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!isNotch && spread <= 0f) {
            return;
        }

        float fullHalfWidth = Math.min(WIDTH_DP, getWidth() / density) / 2f;
        canvas.save();
        canvas.translate(getWidth() / 2f, 0);
        canvas.scale(density, density);
        paint.setColor(Color.BLACK);
        if (isNotch) {
            canvas.drawPath(notchOutline, paint);
            drawMessage(canvas, fullHalfWidth - NOTCH_SHOULDER_DP);
        } else {
            float halfWidth = fullHalfWidth * spread;
            float radius = Math.min(HEIGHT_DP / 2f, halfWidth);
            card.set(-halfWidth, 0, halfWidth, HEIGHT_DP);
            canvas.drawRoundRect(card, radius, radius, paint);
            if (spread >= 0.94f) {
                drawMessage(canvas, halfWidth);
            }
        }
        canvas.restore();
    }

    private void buildNotchOutline(float halfWidth) {
        float inner = halfWidth - Math.min(NOTCH_SHOULDER_DP, halfWidth / 3f);
        float corner = Math.min(18f, inner);
        notchOutline.reset();
        notchOutline.moveTo(-halfWidth, 0);
        notchOutline.lineTo(halfWidth, 0);
        notchOutline.cubicTo(inner + 1f, 0, inner, 4f, inner, 9f);
        notchOutline.lineTo(inner, HEIGHT_DP - corner);
        notchOutline.quadTo(inner, HEIGHT_DP, inner - corner, HEIGHT_DP);
        notchOutline.lineTo(-inner + corner, HEIGHT_DP);
        notchOutline.quadTo(-inner, HEIGHT_DP, -inner, HEIGHT_DP - corner);
        notchOutline.lineTo(-inner, 9f);
        notchOutline.cubicTo(-inner, 4f, -inner - 1f, 0, -halfWidth, 0);
        notchOutline.close();
    }

    private void drawMessage(Canvas canvas, float halfWidth) {
        float centerY = HEIGHT_DP / 2f;
        float left = -halfWidth + PADDING_DP;
        if (icon != null) {
            int iconLeft = Math.round(left);
            int iconTop = Math.round(centerY - iconHeight / 2f);
            icon.setBounds(iconLeft, iconTop, iconLeft + iconWidth, iconTop + iconHeight);
            icon.draw(canvas);
        }

        float textAnchor = statusLayout ? halfWidth - PADDING_DP - tailOffset() : left + iconOffset();
        paint.setTextAlign(statusLayout ? Paint.Align.RIGHT : Paint.Align.LEFT);
        paint.setColor(Color.WHITE);
        paint.setTypeface(titleFace);
        paint.setTextSize(14);
        float titleY = fittedMessage.length() == 0 ? centerY + 5 : centerY - 3;
        canvas.drawText(fittedTitle, 0, fittedTitle.length(), textAnchor, titleY, paint);

        paint.setTypeface(bodyFace);
        paint.setTextSize(12);
        paint.setColor(0xffbdc9cf);
        float messageY = fittedTitle.length() == 0 ? centerY + 4 : centerY + 13;
        if (statusIcon != null && trailingStatus) {
            int right = Math.round(halfWidth - PADDING_DP);
            int top = Math.round(centerY - 12);
            statusIcon.setBounds(right - 24, top, right, top + 24);
            statusIcon.draw(canvas);
        } else if (statusIcon != null && fittedMessage.length() != 0) {
            int iconLeft = Math.round(textAnchor - messageWidth - statusOffset());
            int iconTop = Math.round(messageY - 11f);
            statusIcon.setBounds(iconLeft, iconTop, iconLeft + STATUS_ICON_DP, iconTop + STATUS_ICON_DP);
            statusIcon.draw(canvas);
        }
        if (scrollMessage) {
            int save = canvas.save();
            canvas.clipRect(textAnchor, 0f, halfWidth - PADDING_DP, HEIGHT_DP);
            canvas.drawText(fittedMessage, 0, fittedMessage.length(), textAnchor - messageOffset, messageY, paint);
            canvas.restoreToCount(save);
        } else {
            canvas.drawText(fittedMessage, 0, fittedMessage.length(), textAnchor, messageY, paint);
        }
    }

    private int iconOffset() {
        return icon == null ? 0 : iconWidth + 12;
    }

    private int statusOffset() {
        return statusIcon == null ? 0 : STATUS_ICON_DP + STATUS_GAP_DP;
    }

    private int tailOffset() {
        return trailingStatus && statusIcon != null ? 31 : 0;
    }

}
