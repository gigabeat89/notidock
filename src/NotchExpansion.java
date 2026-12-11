package local.droplet.poc;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.Keyframe;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

final class NotchExpansion extends FrameLayout {
    private static final long PIN_FEEDBACK_MS = 1500L;
    private static final long CHIP_SLIDE_MS = 220L;
    private static final boolean LOCK_EDGE_LIGHT_ENABLED = false;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path outline = new Path();
    private final Paint lockLight = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path lockEdge = new Path();
    private final Path lockLightSegment = new Path();
    private final PathMeasure lockEdgeMeasure = new PathMeasure();
    private final LinearGradient lockLightGradient = new LinearGradient(0f, 0f, 1f, 0f,
            new int[]{Color.TRANSPARENT, 0x55ffffff, Color.WHITE},
            new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
    private final Matrix lockLightMatrix = new Matrix();
    private final float[] lockLightStart = new float[2];
    private final float[] lockLightEnd = new float[2];
    private final PathInterpolator easing = new PathInterpolator(0.24f, 0f, 0.18f, 1f);
    private final int compactWidth;
    private final int compactHeight;
    private final int expandedWidth;
    private final int maxHeight;
    private final int chipSize;
    private final int chipLane;
    private int expandedHeight;
    private int frameExpandedHeight;
    private float frameProgress;
    private float heightProgress;
    private final float density;
    private LinearLayout stack;
    private View content;
    private ScrollView scroll;
    private MediaPanel.PlayerCard player;
    private View chip;
    private ValueAnimator chipMotion;
    private float chipExtension;
    private int chipSide = 1;
    private ValueAnimator motion;
    private float progress;
    private ValueAnimator swapMotion;
    private ObjectAnimator pressMotion;
    private ValueAnimator lockLightMotion;
    private float lockLightProgress;
    private Drawable pinFeedback;
    private ValueAnimator pinFeedbackMotion;
    private float pinFeedbackReveal;
    private View outgoingContent;
    private View incomingChip;

    NotchExpansion(Context context, NotchEntry entry, int compactWidth, int compactHeight,
            int expandedWidth, int maxHeight, int chipLane) {
        super(context);
        this.compactWidth = compactWidth;
        this.compactHeight = compactHeight;
        this.expandedWidth = expandedWidth;
        this.maxHeight = maxHeight;
        this.chipLane = chipLane;
        density = getResources().getDisplayMetrics().density;
        chipSize = Math.min(Math.min(Math.round(44 * density), compactHeight - Math.round(8 * density)), chipLane);
        paint.setColor(Color.BLACK);
        lockLight.setColor(Color.WHITE);
        lockLight.setStyle(Paint.Style.STROKE);
        lockLight.setStrokeCap(Paint.Cap.ROUND);
        setWillNotDraw(false);
        setEntry(entry);
    }

    void setEntry(NotchEntry entry) {
        finishSwap();
        if (content != null) {
            removeView(content);
        }
        createContent(entry);
        frameExpandedHeight = expandedHeight;
        frameProgress = progress;
        heightProgress = progress;
        updateFrame();
    }

    private void createContent(NotchEntry entry) {
        stopMorph();
        stack = new LinearLayout(getContext());
        stack.setOrientation(LinearLayout.VERTICAL);
        entry.populate(stack, compactWidth);
        player = stack.getChildAt(0) instanceof MediaPanel.PlayerCard
                ? (MediaPanel.PlayerCard) stack.getChildAt(0) : null;
        int cardHeight = player == null ? compactHeight : Math.round(entry.height() * density);
        expandedHeight = Math.min(cardHeight, maxHeight);
        content = stack;
        scroll = null;
        if (cardHeight > maxHeight) {
            scroll = new ScrollView(getContext());
            scroll.addView(stack);
            content = scroll;
        }
        addView(content, 0, new LayoutParams(expandedWidth, expandedHeight,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        setProgress(entry.expanded ? 1f : 0f);
    }

    void setChip(NotchEntry entry, boolean left, Runnable tap) {
        finishSwap();
        stopChipMotion();
        if (chip != null) {
            removeView(chip);
        }
        createChip(entry, left, tap);
        chip.setVisibility(INVISIBLE);
        chip.setClickable(false);
        animateChipTo(chipSide * chipLane, () -> chip.setClickable(true));
    }

    private void createChip(NotchEntry entry, boolean left, Runnable tap) {
        chipSide = left ? -1 : 1;
        chip = entry.chip(getContext());
        chip.setContentDescription("Show " + entry.label());
        chip.setOnClickListener(view -> tap.run());
        LayoutParams layout = new LayoutParams(chipSize, chipSize, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        layout.topMargin = (compactHeight - chipSize) / 2;
        addView(chip, layout);
    }

    void swap(NotchEntry entry, NotchEntry previous, boolean left, Runnable tap, Runnable finish) {
        float chipStartX = chip.getTranslationX();
        float contentStartX = content.getTranslationX();
        stopChipMotion();
        outgoingContent = content;
        outgoingContent.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        incomingChip = chip;
        incomingChip.setClickable(false);
        incomingChip.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        createContent(entry);
        createChip(previous, left, tap);
        float contentEndX = contentOffset();
        float chipEndX = chipTargetX();
        chip.setAlpha(0f);
        content.setAlpha(0f);

        int slideDuration = 340;
        int collapseDuration = heightProgress > 0f ? 170 : 0;
        float heightStart = heightProgress;
        swapMotion = ValueAnimator.ofFloat(0f, slideDuration + collapseDuration);
        swapMotion.setDuration(slideDuration + collapseDuration);
        swapMotion.setInterpolator(input -> input);
        swapMotion.addUpdateListener(frame -> {
            float elapsed = (float) frame.getAnimatedValue();
            float amount = easing.getInterpolation(Math.min(1f, elapsed / slideDuration));
            outgoingContent.setTranslationX(lerp(contentStartX, chipEndX, amount * 0.53f));
            outgoingContent.setScaleX(1f - 0.18f * amount);
            outgoingContent.setScaleY(1f - 0.18f * amount);
            outgoingContent.setAlpha(1f - Math.min(1f, amount * 1.65f));

            incomingChip.setTranslationX(lerp(chipStartX, contentEndX, amount));
            incomingChip.setScaleX(1f + 0.35f * amount);
            incomingChip.setScaleY(1f + 0.35f * amount);
            incomingChip.setAlpha(1f - Math.min(1f, amount * 1.55f));

            content.setTranslationX(lerp(contentEndX, chipStartX, 0.34f * (1f - amount)));
            content.setAlpha(Math.max(0f, (amount - 0.24f) / 0.76f));
            chip.setTranslationX(lerp(contentStartX, chipEndX, 0.58f + 0.42f * amount));
            chip.setAlpha(Math.max(0f, (amount - 0.22f) / 0.78f));
            if (collapseDuration > 0 && elapsed >= slideDuration) {
                float shrink = easing.getInterpolation((elapsed - slideDuration) / collapseDuration);
                heightProgress = lerp(heightStart, 0f, shrink);
                rebuildOutline();
                invalidate();
            }
        });
        swapMotion.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animator) {
                swapMotion = null;
                clearSwapViews();
                finish.run();
            }
        });
        swapMotion.start();
    }

    boolean isSwapping() {
        return swapMotion != null;
    }

    private void finishSwap() {
        if (swapMotion != null) {
            // End at the final frame before applying a newer notification or dismissal.
            swapMotion.end();
        }
    }

    private void clearSwapViews() {
        removeView(outgoingContent);
        removeView(incomingChip);
        outgoingContent = null;
        incomingChip = null;
        content.setAlpha(1f);
        chip.setAlpha(1f);
        updateFrame();
    }

    void clearChip() {
        finishSwap();
        if (chip == null) {
            return;
        }
        chip.setClickable(false);
        animateChipTo(0f, () -> {
            removeView(chip);
            chip = null;
        });
    }

    private void animateChipTo(float target, Runnable finish) {
        stopChipMotion();
        chipMotion = ValueAnimator.ofFloat(chipExtension, target);
        chipMotion.setDuration(CHIP_SLIDE_MS);
        chipMotion.setInterpolator(easing);
        chipMotion.addUpdateListener(frame -> {
            chipExtension = (float) frame.getAnimatedValue();
            float reveal = Math.abs(chipExtension) / chipLane;
            chip.setVisibility(reveal > 0f ? VISIBLE : INVISIBLE);
            chip.setAlpha(reveal);
            updateFrame();
        });
        chipMotion.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animator) {
                chipMotion = null;
                if (finish != null) {
                    finish.run();
                }
            }
        });
        chipMotion.start();
    }

    MediaPanel.PlayerCard player() { return player; }

    int windowWidth() { return expandedWidth + 2 * chipLane; }

    void reveal(boolean handoff) {
        setTranslationY(-compactHeight);
        animate().translationY(0f).setDuration(handoff ? 260 : 290)
                .setInterpolator(new DecelerateInterpolator(1.5f)).start();
    }

    int expandedHeight() { return expandedHeight; }

    void expand() {
        frameExpandedHeight = expandedHeight;
        morphTo(1f, 420, null);
    }

    void collapse(Runnable finish) {
        morphTo(0f, 340, finish);
    }

    boolean containsPrimary(float x, float y) {
        float center = getWidth() / 2f + contentOffset();
        float top = getTranslationY();
        return Math.abs(x - center) < primaryHalfWidth() && y >= top && y < top + visibleHeight();
    }

    boolean containsPanel(float x, float y) {
        float top = getTranslationY();
        return x >= leftEdge() && x < rightEdge() && y >= top && y < top + visibleHeight();
    }

    void animatePress() {
        if (pressMotion != null) {
            pressMotion.cancel();
        }
        setPivotX(getWidth() / 2f);
        setPivotY(0f);
        pressMotion = ObjectAnimator.ofPropertyValuesHolder(this,
                pressScale(View.SCALE_X, getScaleX(), 0.92f, 1.018f),
                pressScale(View.SCALE_Y, getScaleY(), 0.76f, 1.035f));
        pressMotion.setDuration(380);
        pressMotion.setInterpolator(new LinearInterpolator());
        pressMotion.start();
    }

    void showPinFeedback(boolean pinned) {
        float start = pinFeedbackReveal;
        stopPinFeedbackMotion();
        pinFeedback = getContext().getDrawable(pinned ? R.drawable.ic_notch_pinned : R.drawable.ic_notch_unpinned);
        pinFeedbackMotion = ValueAnimator.ofFloat(0f, PIN_FEEDBACK_MS);
        pinFeedbackMotion.setInterpolator(new LinearInterpolator());
        pinFeedbackMotion.setDuration(PIN_FEEDBACK_MS);
        pinFeedbackMotion.addUpdateListener(frame -> {
            float elapsed = (float) frame.getAnimatedValue();
            if (elapsed < CHIP_SLIDE_MS) {
                pinFeedbackReveal = lerp(start, 1f, easing.getInterpolation(elapsed / CHIP_SLIDE_MS));
            } else {
                float remaining = Math.min(1f, (PIN_FEEDBACK_MS - elapsed) / CHIP_SLIDE_MS);
                pinFeedbackReveal = 1f - easing.getInterpolation(1f - remaining);
            }
            rebuildOutline();
            invalidate();
        });
        pinFeedbackMotion.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                pinFeedbackMotion = null;
                pinFeedback = null;
                pinFeedbackReveal = 0f;
                rebuildOutline();
                invalidate();
            }
        });
        pinFeedbackMotion.start();
        if (LOCK_EDGE_LIGHT_ENABLED && pinned) {
            flashLockEdge();
        }
    }

    private void flashLockEdge() {
        if (lockLightMotion != null) {
            lockLightMotion.cancel();
        }
        lockLightProgress = 0f;
        lockLightMotion = ValueAnimator.ofFloat(0f, 1f);
        lockLightMotion.setDuration(300L);
        lockLightMotion.setInterpolator(new LinearInterpolator());
        lockLightMotion.addUpdateListener(frame -> {
            lockLightProgress = (float) frame.getAnimatedValue();
            invalidate();
        });
        lockLightMotion.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                lockLightMotion = null;
                invalidate();
            }
        });
        lockLightMotion.start();
    }

    private static PropertyValuesHolder pressScale(android.util.Property<View, Float> property,
            float start, float pressed, float rebound) {
        AccelerateDecelerateInterpolator ease = new AccelerateDecelerateInterpolator();
        Keyframe down = Keyframe.ofFloat(0.30f, pressed);
        Keyframe up = Keyframe.ofFloat(0.74f, rebound);
        Keyframe rest = Keyframe.ofFloat(1f, 1f);
        down.setInterpolator(ease);
        up.setInterpolator(ease);
        rest.setInterpolator(ease);
        return PropertyValuesHolder.ofKeyframe(property, Keyframe.ofFloat(0f, start), down, up, rest);
    }

    void dismiss(Runnable finish) {
        finishSwap();
        if (chipExtension != 0f) {
            animateChipTo(0f, () -> collapseAndSlide(finish));
        } else {
            stopChipMotion();
            collapseAndSlide(finish);
        }
    }

    private void collapseAndSlide(Runnable finish) {
        if (progress > 0f || frameProgress > 0f || heightProgress > 0f) {
            morphTo(0f, 340, () -> slideAway(finish));
        } else {
            stopMorph();
            slideAway(finish);
        }
    }

    boolean controlsReady() {
        return progress == 1f && motion == null;
    }

    private void morphTo(float target, long duration, Runnable finish) {
        stopMorph();
        float start = progress;
        float frameStart = frameProgress;
        float heightStart = heightProgress;
        int scrollStart = scroll == null ? 0 : scroll.getScrollY();
        motion = ValueAnimator.ofFloat(0f, 1f);
        float maxTravel = Math.max(Math.abs(target - start),
                Math.max(Math.abs(target - frameStart), Math.abs(target - heightStart)));
        motion.setDuration(Math.round(duration * maxTravel));
        motion.setInterpolator(easing);
        motion.addUpdateListener(frame -> {
            float amount = (float) frame.getAnimatedValue();
            frameProgress = lerp(frameStart, target, amount);
            heightProgress = lerp(heightStart, target, amount);
            setProgress(lerp(start, target, amount));
            updateFrame();
            if (scrollStart > 0 && start > 0f && target == 0f) {
                scroll.scrollTo(0, Math.round(scrollStart * progress / start));
            }
        });
        motion.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animator) {
                motion = null;
                if (finish != null) {
                    finish.run();
                }
            }
        });
        motion.start();
    }

    private void slideAway(Runnable finish) {
        animate().cancel();
        animate().translationY(-compactHeight).setDuration(230)
                .setInterpolator(new AccelerateDecelerateInterpolator())
                .withEndAction(finish).start();
    }

    private void setProgress(float value) {
        progress = value;
        float revealed = Math.max(0f, (progress - 0.16f) / 0.84f);
        float reveal = revealed * revealed * (3f - 2f * revealed);
        float inset = (expandedWidth - compactWidth) * (1f - progress) / 2f;
        if (player != null) {
            float offset = (compactHeight / 2f - player.getPaddingTop() - Math.round(MediaPanel.HEADER_HEIGHT * density) / 2f)
                    * (1f - progress);
            player.setExpansion(inset, offset, reveal, progress == 1f);
        } else {
            View row = stack.getChildAt(0);
            row.setTranslationX(inset);
            ViewGroup.LayoutParams layout = row.getLayoutParams();
            if (layout.width != compactWidth || layout.height != compactHeight) {
                layout.width = compactWidth;
                layout.height = compactHeight;
                row.setLayoutParams(layout);
            }
        }
    }

    private void updateFrame() {
        content.setTranslationX(contentOffset());
        if (chip != null) {
            chip.setTranslationX(chipTargetX());
        }
        rebuildOutline();
        invalidate();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        rebuildOutline();
    }

    // The extension belongs to the frame. A swap only moves the content into the other lane.
    private float contentOffset() {
        return (chipExtension - chipSide * Math.abs(chipExtension)) / 2f;
    }

    private float chipTargetX() {
        return contentOffset() + chipSide * (primaryHalfWidth()
                + Math.abs(chipExtension) / 2f - 2f * density);
    }

    private float primaryHalfWidth() {
        return lerp(compactWidth, expandedWidth, frameProgress) / 2f;
    }

    private float visibleHeight() {
        return lerp(compactHeight, frameExpandedHeight, heightProgress);
    }

    private float leftEdge() {
        return getWidth() / 2f - primaryHalfWidth() + Math.min(0f, chipExtension);
    }

    private float rightEdge() {
        return getWidth() / 2f + primaryHalfWidth() + Math.max(0f, chipExtension);
    }

    private void rebuildOutline() {
        float pinExtension = chipLane * pinFeedbackReveal * pinFeedbackSide();
        float left = leftEdge() + Math.min(0f, pinExtension);
        float right = rightEdge() + Math.max(0f, pinExtension);
        float bottom = visibleHeight();
        float innerLeft = left + 5f * density;
        float innerRight = right - 5f * density;
        float corner = lerp(18f, 23f, heightProgress) * density;
        float lip = 9f * density;
        outline.reset();
        // Put the anti-aliased top edge outside the surface so its first visible row is solid.
        outline.moveTo(left, -1f);
        outline.lineTo(right, -1f);
        outline.lineTo(right, 0f);
        outline.cubicTo(innerRight + density, 0f, innerRight, 4f * density, innerRight, lip);
        outline.lineTo(innerRight, bottom - corner);
        outline.quadTo(innerRight, bottom, innerRight - corner, bottom);
        outline.lineTo(innerLeft + corner, bottom);
        outline.quadTo(innerLeft, bottom, innerLeft, bottom - corner);
        outline.lineTo(innerLeft, lip);
        outline.cubicTo(innerLeft, 4f * density, innerLeft - density, 0f, left, 0f);
        outline.close();

        if (LOCK_EDGE_LIGHT_ENABLED) {
            lockEdge.reset();
            lockEdge.moveTo(innerLeft, lip);
            lockEdge.lineTo(innerLeft, bottom - corner);
            lockEdge.quadTo(innerLeft, bottom, innerLeft + corner, bottom);
            lockEdge.lineTo((left + right) / 2f, bottom);
            lockEdgeMeasure.setPath(lockEdge, false);
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawPath(outline, paint);
        if (lockLightMotion != null) {
            drawLockEdge(canvas);
        }
        if (pinFeedback != null) {
            drawPinFeedback(canvas);
        }
    }

    private void drawPinFeedback(Canvas canvas) {
        int direction = pinFeedbackSide();
        float edge = direction < 0 ? leftEdge() : rightEdge();
        float extent = chipLane * pinFeedbackReveal * direction;
        int size = Math.min(Math.round(22f * density), chipLane);
        int x = Math.round(edge + extent / 2f - size / 2f);
        int y = (compactHeight - size) / 2;
        pinFeedback.setBounds(x, y, x + size, y + size);
        pinFeedback.setAlpha(Math.round(255f * pinFeedbackReveal));
        int save = canvas.save();
        canvas.clipPath(outline);
        canvas.clipRect(edge + Math.min(0f, extent), 0f, edge + Math.max(0f, extent), visibleHeight());
        pinFeedback.draw(canvas);
        canvas.restoreToCount(save);
    }

    private int pinFeedbackSide() {
        return chip == null ? 1 : -chipSide;
    }

    private void drawLockEdge(Canvas canvas) {
        float center = (leftEdge() + rightEdge()) / 2f;
        float length = lockEdgeMeasure.getLength();
        float trail = Math.min(55f * density, 0.6f * length);
        float travel = Math.min(1f, lockLightProgress / 0.8f);
        float head = lerp(4f * density, length, travel);
        float alpha = Math.min(1f, Math.min(lockLightProgress / 0.10f, (1f - lockLightProgress) / 0.22f));

        float start = Math.max(0f, head - trail);
        lockLightSegment.reset();
        if (!lockEdgeMeasure.getSegment(start, head, lockLightSegment, true)) {
            return;
        }
        lockEdgeMeasure.getPosTan(start, lockLightStart, null);
        lockEdgeMeasure.getPosTan(head, lockLightEnd, null);
        float dx = lockLightEnd[0] - lockLightStart[0];
        float dy = lockLightEnd[1] - lockLightStart[1];
        lockLightMatrix.setScale((float) Math.hypot(dx, dy), 1f);
        lockLightMatrix.postRotate((float) Math.toDegrees(Math.atan2(dy, dx)));
        lockLightMatrix.postTranslate(lockLightStart[0], lockLightStart[1]);
        lockLightGradient.setLocalMatrix(lockLightMatrix);
        lockLight.setShader(lockLightGradient);

        int save = canvas.save();
        canvas.clipPath(outline);
        drawLockLightTrail(canvas, alpha);
        canvas.scale(-1f, 1f, center, 0f);
        drawLockLightTrail(canvas, alpha);
        canvas.restoreToCount(save);
    }

    private void drawLockLightTrail(Canvas canvas, float opacity) {
        drawLockLightStroke(canvas, 13f, 28f * opacity);
        drawLockLightStroke(canvas, 6f, 95f * opacity);
        drawLockLightStroke(canvas, 2.6f, 255f * opacity);
    }

    private void drawLockLightStroke(Canvas canvas, float widthDp, float alpha) {
        lockLight.setStrokeWidth(widthDp * density);
        lockLight.setAlpha(Math.round(alpha));
        canvas.drawPath(lockLightSegment, lockLight);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        int save = canvas.save();
        canvas.clipRect(leftEdge(), 0, rightEdge(), visibleHeight());
        super.dispatchDraw(canvas);
        canvas.restoreToCount(save);
    }

    @Override protected void onDetachedFromWindow() {
        stopPinFeedbackMotion();
        pinFeedback = null;
        pinFeedbackReveal = 0f;
        if (lockLightMotion != null) {
            lockLightMotion.cancel();
        }
        if (pressMotion != null) {
            pressMotion.cancel();
            pressMotion = null;
        }
        stopMorph();
        stopChipMotion();
        if (swapMotion != null) {
            swapMotion.removeAllListeners();
            swapMotion.cancel();
            swapMotion = null;
        }
        animate().cancel();
        super.onDetachedFromWindow();
    }

    private void stopPinFeedbackMotion() {
        if (pinFeedbackMotion != null) {
            pinFeedbackMotion.removeAllListeners();
            pinFeedbackMotion.cancel();
            pinFeedbackMotion = null;
        }
    }

    private void stopChipMotion() {
        if (chipMotion != null) {
            chipMotion.removeAllListeners();
            chipMotion.cancel();
            chipMotion = null;
        }
    }

    private void stopMorph() {
        if (motion != null) {
            motion.removeAllListeners();
            motion.cancel();
            motion = null;
        }
    }

    private static float lerp(float start, float end, float fraction) {
        return start + (end - start) * fraction;
    }
}
