package local.droplet.poc;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.animation.LinearInterpolator;

final class PlayingEqualizer extends Drawable implements Animatable {
    private static final int COLOR = 0xffa9f0ca;
    private static final long MIN_FRAME_INTERVAL_MS = 50L;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
    private float progress;
    private int alpha = 255;
    private long lastDrawMs;

    PlayingEqualizer() {
        animator.setDuration(3600);
        animator.setInterpolator(new LinearInterpolator());
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.addUpdateListener(frame -> {
            long now = SystemClock.uptimeMillis();
            if (now - lastDrawMs < MIN_FRAME_INTERVAL_MS) {
                return;
            }
            lastDrawMs = now;
            progress = (float) frame.getAnimatedValue();
            invalidateSelf();
        });
    }

    @Override
    public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        canvas.save();
        canvas.translate(bounds.left, bounds.top);
        canvas.scale(bounds.width() / 14f, bounds.height() / 14f);
        for (int i = 0; i < 5; i++) {
            float x = 2.2f + i * 2.4f;
            int distance = Math.abs(2 - i);
            double phase = 2 * Math.PI * (progress * (4 + i) + i * 0.19);
            float height = 1.6f + (8f - 2.25f * distance)
                    * (float) ((1 + Math.sin(phase)) / 2);
            paint.setColor(COLOR);
            paint.setAlpha(alpha);
            canvas.drawRoundRect(x - 0.7f, 7 - height / 2f,
                    x + 0.7f, 7 + height / 2f, 0.7f, 0.7f, paint);
        }
        canvas.restore();
    }

    @Override
    public void start() {
        lastDrawMs = 0L;
        if (!animator.isRunning()) {
            animator.start();
        }
    }

    @Override
    public void stop() { animator.cancel(); }

    @Override
    public boolean isRunning() { return animator.isRunning(); }

    @Override
    public void setAlpha(int alpha) {
        this.alpha = alpha;
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
        paint.setColorFilter(filter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
