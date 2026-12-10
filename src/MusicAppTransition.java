package local.droplet.poc;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.PathInterpolator;

final class MusicAppTransition extends View {
    private final Bitmap snapshot;
    private final RectF screenOrigin;
    private final RectF start = new RectF();
    private final RectF frame = new RectF();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final float radius;
    private ValueAnimator animation;
    private float expansion;
    private float elapsed;

    MusicAppTransition(View card, Rect visible) {
        super(card.getContext());
        int[] position = new int[2];
        card.getLocationOnScreen(position);
        screenOrigin = new RectF(visible);
        screenOrigin.offset(position[0], position[1]);
        radius = 20f * getResources().getDisplayMetrics().density;

        snapshot = Bitmap.createBitmap(visible.width(), visible.height(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(snapshot);
        canvas.translate(-visible.left, -visible.top);
        card.draw(canvas);
    }

    void play(Runnable launch, Runnable finish) {
        int[] position = new int[2];
        getLocationOnScreen(position);
        start.set(screenOrigin);
        start.offset(-position[0], -position[1]);
        PathInterpolator easing = new PathInterpolator(0.25f, 0f, 0.2f, 1f);
        animation = ValueAnimator.ofFloat(0f, 1f);
        animation.setDuration(340);
        animation.setInterpolator(input -> input);
        animation.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            private boolean launched;

            @Override public void onAnimationUpdate(ValueAnimator value) {
                elapsed = value.getAnimatedFraction();
                expansion = easing.getInterpolation(elapsed);
                invalidate();
                if (!launched && elapsed >= 0.27f) {
                    launched = true;
                    launch.run();
                }
            }
        });
        animation.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animator) {
                animation = null;
                finish.run();
            }
        });
        animation.start();
    }

    @Override protected void onDraw(Canvas canvas) {
        frame.set(start.left * (1f - expansion), start.top * (1f - expansion),
                start.right + (getWidth() - start.right) * expansion,
                start.bottom + (getHeight() - start.bottom) * expansion);
        float corner = radius * (1f - expansion);
        paint.setColor(Color.BLACK);
        paint.setAlpha(opacityUntil(0.30f, 0.92f));
        canvas.drawRoundRect(frame, corner, corner, paint);

        paint.setAlpha(opacityUntil(0f, 0.48f));
        canvas.drawBitmap(snapshot, start.left, start.top, paint);
    }

    private int opacityUntil(float fadeStart, float fadeEnd) {
        float fade = Math.max(0f, Math.min(1f, (elapsed - fadeStart) / (fadeEnd - fadeStart)));
        return Math.round(255f * (1f - fade));
    }

    @Override protected void onDetachedFromWindow() {
        if (animation != null) {
            animation.removeAllListeners();
            animation.cancel();
            animation = null;
        }
        super.onDetachedFromWindow();
    }
}
