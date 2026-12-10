package local.droplet.poc;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

final class NotchExpansion extends FrameLayout {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path outline = new Path();
    private final PathInterpolator easing = new PathInterpolator(0.24f, 0f, 0.18f, 1f);
    private final int compactWidth;
    private final int compactHeight;
    private final int expandedWidth;
    private final int expandedHeight;
    private final int firstHeight;
    private final float density;
    private final LinearLayout stack;
    private final ScrollView scroll;
    private final MediaPanel.PlayerCard player;
    private ValueAnimator motion;
    private float progress;

    NotchExpansion(Context context, LinearLayout stack, int compactWidth, int compactHeight,
            int expandedWidth, int maxHeight, int firstHeight) {
        super(context);
        this.stack = stack;
        this.compactWidth = compactWidth;
        this.compactHeight = compactHeight;
        this.expandedWidth = expandedWidth;
        int stackHeight = measuredStackHeight();
        expandedHeight = Math.min(stackHeight, maxHeight);
        this.firstHeight = firstHeight;
        density = getResources().getDisplayMetrics().density;
        player = stack.getChildAt(0) instanceof MediaPanel.PlayerCard
                ? (MediaPanel.PlayerCard) stack.getChildAt(0) : null;
        paint.setColor(Color.BLACK);

        View content = stack;
        if (expandedHeight < stackHeight) {
            scroll = new ScrollView(context);
            scroll.addView(stack);
            content = scroll;
        } else {
            scroll = null;
        }
        setWillNotDraw(false);
        // Keep the content at its final size, centered even inside the smaller window.
        addView(content, new LayoutParams(expandedWidth, expandedHeight,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        setProgress(0f);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        // The compact card passes touch to the overlay even if its stack can scroll when open.
        return !controlsReady() || super.onInterceptTouchEvent(event);
    }

    void reveal(boolean handoff) {
        setTranslationY(-compactHeight);
        animate().translationY(0f).setDuration(handoff ? 260 : 290)
                .setInterpolator(new DecelerateInterpolator(1.5f)).start();
    }

    int expandedWidth() { return expandedWidth; }

    int expandedHeight() { return expandedHeight; }

    void expand() {
        morphTo(1f, 420, null);
    }

    void dismiss(Runnable finish) {
        if (progress > 0f) {
            morphTo(0f, 340, () -> slideAway(finish));
        } else {
            stopMorph();
            slideAway(finish);
        }
    }

    boolean controlsReady() {
        return progress == 1f && motion == null;
    }

    private int measuredStackHeight() {
        int height = 0;
        for (int i = 0; i < stack.getChildCount(); i++) {
            LinearLayout.LayoutParams row = (LinearLayout.LayoutParams) stack.getChildAt(i).getLayoutParams();
            height += row.height + row.topMargin;
        }
        return height;
    }

    private void morphTo(float target, long duration, Runnable finish) {
        stopMorph();
        float start = progress;
        int scrollStart = scroll == null ? 0 : scroll.getScrollY();
        motion = ValueAnimator.ofFloat(start, target);
        motion.setDuration(Math.round(duration * Math.abs(target - start)));
        motion.setInterpolator(easing);
        motion.addUpdateListener(frame -> {
            setProgress((float) frame.getAnimatedValue());
            if (scrollStart > 0 && target == 0f) {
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
            LinearLayout recording = (LinearLayout) stack.getChildAt(0);
            recording.getChildAt(0).setTranslationX(inset);
            if (recording.getChildCount() > 1) {
                recording.getChildAt(1).setTranslationX(-inset);
            }
        }
        for (int i = 1; i < stack.getChildCount(); i++) {
            View row = stack.getChildAt(i);
            row.setAlpha(reveal);
            row.setVisibility(reveal > 0f ? VISIBLE : INVISIBLE);
            row.setImportantForAccessibility(progress == 1f ? IMPORTANT_FOR_ACCESSIBILITY_AUTO
                    : IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
        rebuildOutline();
        invalidate();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        rebuildOutline();
    }

    private void rebuildOutline() {
        float center = getWidth() / 2f;
        float halfWidth = interpolate(compactWidth, expandedWidth) / 2f;
        float bottom = interpolate(compactHeight, firstHeight);
        float inner = halfWidth - 5f * density;
        float corner = interpolate(18f, 23f) * density;
        float lip = 9f * density;
        outline.reset();
        outline.moveTo(center - halfWidth, 0f);
        outline.lineTo(center + halfWidth, 0f);
        outline.cubicTo(center + inner + density, 0f, center + inner, 4f * density, center + inner, lip);
        outline.lineTo(center + inner, bottom - corner);
        outline.quadTo(center + inner, bottom, center + inner - corner, bottom);
        outline.lineTo(center - inner + corner, bottom);
        outline.quadTo(center - inner, bottom, center - inner, bottom - corner);
        outline.lineTo(center - inner, lip);
        outline.cubicTo(center - inner, 4f * density, center - inner - density, 0f,
                center - halfWidth, 0f);
        outline.close();
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawPath(outline, paint);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        int save = canvas.save();
        float halfWidth = interpolate(compactWidth, expandedWidth) / 2f;
        float center = getWidth() / 2f;
        canvas.clipRect(center - halfWidth, 0, center + halfWidth,
                interpolate(compactHeight, expandedHeight));
        super.dispatchDraw(canvas);
        canvas.restoreToCount(save);
    }

    @Override protected void onDetachedFromWindow() {
        stopMorph();
        animate().cancel();
        super.onDetachedFromWindow();
    }

    private void stopMorph() {
        if (motion != null) {
            motion.removeAllListeners();
            motion.cancel();
            motion = null;
        }
    }

    private float interpolate(float start, float end) {
        return start + (end - start) * progress;
    }
}
