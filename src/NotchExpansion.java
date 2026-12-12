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
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

final class NotchExpansion extends FrameLayout {
    static final long STYLE_TRANSITION_MS = 350L;
    static final OvershootInterpolator STYLE_TRANSITION_EASING = new OvershootInterpolator(1.35f);
    private static final float CIRCLE_CONTROL = 0.55228475f;
    private static final long PIN_FEEDBACK_MS = 1500L;
    private static final long CHIP_SLIDE_MS = 220L;
    private static final int DROP_MORPH_MS = 480;
    private static final float DROP_RELEASE = 0.73f;
    private static final float DROP_DIAMETER_FRACTION = 0.90f;
    private static final boolean LOCK_EDGE_LIGHT_ENABLED = false;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path outline = new Path();
    private final Path musicDrop = new Path();
    private final Path squeezedContentClip = new Path();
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
    private final PathInterpolator dropEasing = new PathInterpolator(0.45f, 0f, 0.37f, 1f);
    private final int compactWidth;
    private final int compactHeight;
    private final int expandedWidth;
    private final int maxHeight;
    private final int chipSize;
    private final int chipLane;
    private float islandAmount;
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
    private float musicDropProgress;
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

    static float styleTransitionScale(float startScale, float progress) {
        float overshoot = Math.max(0f, progress - 1f);
        return lerp(startScale, 1f, Math.min(1f, progress)) + 0.65f * overshoot;
    }

    float islandAmount() { return islandAmount; }

    void setIslandAmount(float amount) {
        if (islandAmount != amount) {
            islandAmount = amount;
            if (isSwapping()) {
                rebuildOutline();
                invalidate();
            } else {
                updateFrame();
            }
        }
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
        musicDropProgress = 0f;
        createChip(entry, left, tap);
        chip.setVisibility(INVISIBLE);
        chip.setClickable(false);
        animateChipTo(chipSide * chipLane, () -> chip.setClickable(true));
    }

    void prepareIncomingChip(NotchEntry entry, boolean left, Runnable tap) {
        setChip(entry, left, tap);
        chip.setTranslationX(chipTargetX());
        chip.setVisibility(VISIBLE);
    }

    void setDetachedMusic(NotchEntry entry, Runnable tap) {
        finishSwap();
        stopChipMotion();
        removeView(chip);
        createChip(entry, false, tap);
        chipExtension = 0f;
        musicDropProgress = 1f;
        updateFrame();
    }

    boolean isMusicDetached() { return musicDropProgress > 0f; }

    private void createChip(NotchEntry entry, boolean left, Runnable tap) {
        chipSide = left ? -1 : 1;
        chip = entry.chip(getContext(), left);
        chip.setContentDescription("Show " + entry.label());
        chip.setOnClickListener(view -> tap.run());
        LayoutParams layout = new LayoutParams(chipSize, chipSize, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        layout.topMargin = (compactHeight - chipSize) / 2;
        addView(chip, layout);
    }

    void swap(NotchEntry entry, NotchEntry previous, boolean left, boolean detachMusic, boolean removeOutgoing,
            Runnable tap, Runnable finish) {
        float chipStartX = chip.getTranslationX();
        float dropStart = musicDropProgress;
        float contentStartX = content.getTranslationX();
        stopChipMotion();
        outgoingContent = content;
        outgoingContent.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        incomingChip = chip;
        incomingChip.setClickable(false);
        incomingChip.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (detachMusic) {
            incomingChip.setAlpha(0f);
        }
        createContent(entry);
        createChip(previous, left, tap);
        float extensionStart = chipExtension;
        float extensionEnd = detachMusic || removeOutgoing ? 0f
                : dropStart > 0f ? chipSide * chipLane : extensionStart;
        float dropEnd = detachMusic ? 1f : 0f;
        float contentEndX = (extensionEnd - chipSide * Math.abs(extensionEnd)) / 2f;
        float chipEndX = contentEndX + chipSide * (compactWidth / 2f
                + Math.abs(extensionEnd) / 2f - 2f * density);
        chip.setAlpha(0f);
        if (removeOutgoing) {
            chip.setVisibility(INVISIBLE);
        }
        content.setAlpha(0f);

        boolean movingDrop = detachMusic || dropStart > 0f;
        int slideDuration = movingDrop ? DROP_MORPH_MS : 340;
        float frameStart = frameProgress;
        float heightStart = heightProgress;
        int collapseDuration = frameStart > 0f || heightStart > 0f ? 170 : 0;
        swapMotion = ValueAnimator.ofFloat(0f, slideDuration + collapseDuration);
        swapMotion.setDuration(slideDuration + collapseDuration);
        swapMotion.setInterpolator(input -> input);
        swapMotion.addUpdateListener(frame -> {
            float elapsed = (float) frame.getAnimatedValue();
            float fraction = Math.min(1f, elapsed / slideDuration);
            float amount = (movingDrop ? dropEasing : easing).getInterpolation(fraction);
            if (movingDrop || removeOutgoing) {
                chipExtension = lerp(extensionStart, extensionEnd, amount);
                musicDropProgress = lerp(dropStart, dropEnd, amount);
                rebuildOutline();
                invalidate();
            }
            if (!removeOutgoing) {
                outgoingContent.setTranslationX(lerp(contentStartX, chipEndX, amount * 0.53f));
            }
            outgoingContent.setScaleX(1f - 0.18f * amount);
            outgoingContent.setScaleY(1f - 0.18f * amount);
            outgoingContent.setAlpha(1f - Math.min(1f, amount * 1.65f));

            incomingChip.setTranslationX(dropStart > 0f && musicDropProgress > 0f
                    ? musicDropCenterX() - getWidth() / 2f : lerp(chipStartX, contentEndX, amount));
            incomingChip.setTranslationY(dropStart > 0f ? musicDropOffsetY() : 0f);
            incomingChip.setScaleX(1f + 0.35f * amount);
            incomingChip.setScaleY(1f + 0.35f * amount);
            if (!detachMusic) {
                incomingChip.setAlpha(1f - Math.min(1f, amount * 1.55f));
            }

            content.setTranslationX(lerp(contentEndX, chipStartX, 0.34f * (1f - amount)));
            content.setAlpha(Math.max(0f, (amount - 0.24f) / 0.76f));
            chip.setTranslationX(detachMusic ? musicDropCenterX() - getWidth() / 2f
                    : lerp(contentStartX, chipEndX, 0.58f + 0.42f * amount));
            chip.setTranslationY(detachMusic ? musicDropOffsetY() : 0f);
            if (!removeOutgoing) {
                float visible = detachMusic ? (musicDropProgress - 0.38f) / 0.35f
                        : (amount - 0.22f) / 0.78f;
                chip.setAlpha(Math.max(0f, Math.min(1f, visible)));
            }
            if (collapseDuration > 0 && elapsed >= slideDuration) {
                float shrink = easing.getInterpolation((elapsed - slideDuration) / collapseDuration);
                frameProgress = lerp(frameStart, 0f, shrink);
                heightProgress = lerp(heightStart, 0f, shrink);
                rebuildOutline();
                invalidate();
            }
        });
        swapMotion.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animator) {
                swapMotion = null;
                frameProgress = heightProgress = 0f;
                frameExpandedHeight = expandedHeight;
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
        musicDropProgress = 0f;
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

    int compactHeight() { return compactHeight; }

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
        float top = getY();
        return Math.abs(x - center) < primaryHalfWidth() && y >= top && y < top + visibleHeight();
    }

    boolean containsPanel(float x, float y) {
        float top = getY();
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
        slideUp(compactHeight, finish);
    }

    void slideOutToMusicApp(Runnable finish) {
        stopMorph();
        stopChipMotion();
        slideUp(getHeight() * Math.max(1f, getScaleY()), finish);
    }

    private void slideUp(float distance, Runnable finish) {
        animate().cancel();
        animate().translationY(-distance).setDuration(230)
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
            chip.setTranslationX(musicDropProgress > 0f ? musicDropCenterX() - getWidth() / 2f : chipTargetX());
            chip.setTranslationY(musicDropOffsetY());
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

    private float musicDropRadius() {
        return compactHeight * DROP_DIAMETER_FRACTION / 2f;
    }

    private float musicDropCenterX() {
        float radius = musicDropRadius();
        float edge = getWidth() / 2f + primaryHalfWidth() - 5f * density;
        float releaseX = radius + 4f * density;
        if (musicDropProgress <= DROP_RELEASE) {
            float travel = musicDropProgress / DROP_RELEASE;
            return edge + lerp(-1.10f * radius, releaseX, travel * (2f - travel));
        }
        float away = (musicDropProgress - DROP_RELEASE) / (1f - DROP_RELEASE);
        return edge + releaseX + 10f * density * away;
    }

    private float musicDropOffsetY() {
        return -2.5f * density * (float) Math.sin(Math.PI * musicDropProgress);
    }

    private float bodySqueeze() {
        if (musicDropProgress <= 0f || musicDropProgress >= DROP_RELEASE) {
            return 0f;
        }
        return (float) Math.sin(Math.PI * musicDropProgress / DROP_RELEASE);
    }

    private void rebuildMusicDrop(float innerRight) {
        musicDrop.reset();
        if (musicDropProgress <= 0f) {
            return;
        }
        float x = musicDropCenterX();
        float y = compactHeight / 2f + musicDropOffsetY();
        float radius = musicDropRadius();
        float stretchPhase = Math.min(1f, musicDropProgress / DROP_RELEASE);
        float stretch = 0.29f * (1f - 0.48f * stretchPhase) * (float) Math.sin(Math.PI * stretchPhase);
        float settlePhase = Math.max(0f, (musicDropProgress - DROP_RELEASE) / (1f - DROP_RELEASE));
        float wobble = 0.19f * (1f - settlePhase) * (float) Math.sin(2 * Math.PI * settlePhase);
        float rx = radius * (1f + stretch + wobble);
        float ry = radius * (1f - stretch * 0.68f - wobble);
        ry = Math.min(ry, Math.min(y, compactHeight - y));
        float pinch = 1f - stretchPhase;
        float joinDegrees = 64f * (float) Math.sqrt(pinch);
        double joinAngle = Math.toRadians(joinDegrees);
        float joinX = x - rx * (float) Math.cos(joinAngle);
        float joinY = ry * (float) Math.sin(joinAngle);
        float root = innerRight - density;
        if (pinch <= 0f || joinX <= innerRight) {
            musicDrop.addOval(x - rx, y - ry, x + rx, y + ry, Path.Direction.CW);
            return;
        }

        // Continue into the ellipse along its tangent so the neck reads as part of one shape.
        float tangentX = rx * (float) Math.sin(joinAngle) * 0.5f;
        float tangentY = ry * (float) Math.cos(joinAngle) * 0.5f * pinch;
        float shoulder = Math.max(joinY + 4f * density * pinch, 16f * density * pinch);
        float span = joinX - root;
        musicDrop.moveTo(root, y - shoulder);
        musicDrop.cubicTo(root + span * 0.28f, y - shoulder, joinX - tangentX, y - joinY + tangentY,
                joinX, y - joinY);
        musicDrop.arcTo(x - rx, y - ry, x + rx, y + ry, 180f + joinDegrees, 360f - 2f * joinDegrees, false);
        musicDrop.cubicTo(joinX - tangentX, y + joinY - tangentY, root + span * 0.28f, y + shoulder,
                root, y + shoulder);
        musicDrop.close();
    }

    private void rebuildOutline() {
        float pinExtension = chipLane * pinFeedbackReveal * pinFeedbackSide();
        float left = leftEdge() + Math.min(0f, pinExtension);
        float squeeze = bodySqueeze();
        float right = rightEdge() + Math.max(0f, pinExtension) - 16f * density * squeeze;
        float bottom = visibleHeight();
        float rightBottom = bottom - 13f * density * squeeze * (1f - islandAmount);
        float bottomCenter = bottom - 5f * density * squeeze * (1f - islandAmount);
        float innerLeft = left + 5f * density * (1f - islandAmount);
        float innerRight = right - 5f * density * (1f - islandAmount);
        float notchCorner = lerp(18f, 23f, heightProgress) * density;
        float radius = Math.min(bottom / 2f, lerp(compactHeight / 2f, 30f * density, heightProgress));
        float corner = lerp(notchCorner, radius, islandAmount);
        float bottomControl = corner * lerp(2f / 3f, CIRCLE_CONTROL, islandAmount);
        float topInset = radius * islandAmount;
        float lip = lerp(9f * density, radius, islandAmount);
        float upperControlY = lerp(4f * density, radius * (1f - CIRCLE_CONTROL), islandAmount);
        float upperControlX = lerp(density, -radius * (1f - CIRCLE_CONTROL), islandAmount);
        // Keep the attached style's first row solid while its shoulder rounds into the pill.
        float top = islandAmount - 1f;
        outline.reset();
        outline.moveTo(left + topInset, top);
        outline.lineTo(right - topInset, top);
        outline.lineTo(right - topInset, 0f);
        outline.cubicTo(innerRight + upperControlX, 0f, innerRight, upperControlY, innerRight, lip);
        outline.lineTo(innerRight, rightBottom - corner);
        outline.cubicTo(innerRight, rightBottom - corner + bottomControl,
                innerRight - corner + bottomControl, rightBottom, innerRight - corner, rightBottom);
        if (squeeze > 0f && islandAmount < 1f) {
            float middle = (innerLeft + innerRight) / 2f;
            outline.cubicTo(middle + corner, rightBottom, middle, bottomCenter, innerLeft + corner, bottom);
        } else {
            outline.lineTo(innerLeft + corner, bottom);
        }
        outline.cubicTo(innerLeft + corner - bottomControl, bottom,
                innerLeft, bottom - corner + bottomControl, innerLeft, bottom - corner);
        outline.lineTo(innerLeft, lip);
        outline.cubicTo(innerLeft, upperControlY, innerLeft - upperControlX, 0f, left + topInset, 0f);
        outline.close();
        rebuildMusicDrop(innerRight);
        if (islandAmount > 0f || squeeze > 0f) {
            squeezedContentClip.set(outline);
            squeezedContentClip.addPath(musicDrop);
        }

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
        canvas.drawPath(musicDrop, paint);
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
        float right = musicDropProgress > 0f
                ? Math.max(rightEdge(), musicDropCenterX() + musicDropRadius()) : rightEdge();
        canvas.clipRect(leftEdge(), 0, right, visibleHeight());
        if (islandAmount > 0f || bodySqueeze() > 0f) {
            canvas.clipPath(squeezedContentClip);
        }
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
