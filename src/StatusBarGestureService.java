package local.droplet.poc;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.FrameLayout;

import local.droplet.island.IslandNotification;

public final class StatusBarGestureService extends AccessibilityService {
    private static final int HANDLE_HEIGHT_DP = 28;
    private static final float HANDLE_WIDTH_FRACTION = 0.8f;
    private static final int PANEL_WIDTH_DP = 300;
    private static final int NOTCH_HEIGHT_DP = 58;
    private static final int ISLAND_HEIGHT_DP = 78;
    private static final long NOTCH_IDLE_MS = 4000L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable idleDismiss = () -> closePanel("Idle timeout");
    private WindowManager windows;
    private FrameLayout surface;
    private boolean open;
    private boolean notch;
    private boolean closing;
    private boolean listeningForScreen;
    private float downX;
    private float downY;
    private boolean singlePointer;

    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                removeSurface();
            } else {
                showHandleWhenUnlocked();
            }
        }
    };

    @Override
    protected void onServiceConnected() {
        windows = getSystemService(WindowManager.class);
        if (!listeningForScreen) {
            IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screen, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(screen, filter);
            }
            listeningForScreen = true;
        }
        Log.i("DropletGestures", "Connected");
        showHandleWhenUnlocked();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {}

    @Override
    public void onInterrupt() {}

    @Override
    public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        removeSurface();
        if (listeningForScreen) {
            unregisterReceiver(screen);
            listeningForScreen = false;
        }
        super.onDestroy();
    }

    private void showHandleWhenUnlocked() {
        if (surface == null && getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            showHandle();
        }
    }

    private void showHandle() {
        removeSurface();
        FrameLayout handle = newSurface("Open Droplet");
        handle.setBackgroundColor(Color.TRANSPARENT);
        addSurface(handle, Math.round(panelWidth() * HANDLE_WIDTH_FRACTION), HANDLE_HEIGHT_DP);
    }

    private void showPanel() {
        removeSurface();
        IslandNotification.Style style = MainActivity.selectedStyle(this);
        FrameLayout panel = newSurface("Droplet. Swipe down for system notifications.");
        int batteryLevel = PencilMonitor.readBatteryLevel(getContentResolver());
        boolean charging = PencilMonitor.isAttached(getContentResolver());
        boolean hasLevel = batteryLevel >= 0 && batteryLevel <= 100;
        Drawable bolt = null;
        if (charging && hasLevel) {
            bolt = getDrawable(R.drawable.ic_pencil_monitor).mutate();
            bolt.setTint(0xff54df91);
        }
        int height = style == IslandNotification.Style.NOTCH ? NOTCH_HEIGHT_DP : ISLAND_HEIGHT_DP;
        if (!addSurface(panel, panelWidth(), height)) {
            showHandle();
            return;
        }
        open = true;
        notch = style == IslandNotification.Style.NOTCH;
        log("Panel opened");
        String detail = hasLevel
                ? (charging ? "Charging  ·  " : "Battery  ·  ") + batteryLevel + "%"
                : "M-Pencil battery unavailable";
        IslandNotification.showStatusPanel(panel, getDrawable(R.drawable.pen_widget_tip),
                hasLevel ? "M-Pencil" : "Droplet", detail, bolt, style);
        restartIdleTimeout();
    }

    private FrameLayout newSurface(String description) {
        FrameLayout frame = new FrameLayout(this);
        frame.setContentDescription(description);
        frame.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        frame.setOnClickListener(view -> {
            if (open) {
                closePanel("Tap");
            } else {
                showPanel();
            }
        });
        frame.setOnTouchListener(this::handleTouch);
        return frame;
    }

    private boolean handleTouch(View view, MotionEvent event) {
        if (closing) {
            return true;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                main.removeCallbacks(idleDismiss);
                downX = event.getRawX();
                downY = event.getRawY();
                singlePointer = true;
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                singlePointer = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (singlePointer && isDownward(event, 10)) {
                    handleDownwardSwipe(view);
                } else if (singlePointer && open && isUpward(event, 12)) {
                    handleUpwardSwipe(view);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                // Some Huawei builds transfer a status-bar swipe before ACTION_UP.
                if (singlePointer && isDownward(event, 6)) {
                    handleDownwardSwipe(view);
                } else if (singlePointer && open && isUpward(event, 6)) {
                    handleUpwardSwipe(view);
                }
                singlePointer = false;
                restartIdleTimeout();
                return true;
            case MotionEvent.ACTION_UP:
                if (singlePointer) {
                    float dx = Math.abs(event.getRawX() - downX);
                    float dy = event.getRawY() - downY;
                    if (dy >= dp(28) && dy > dx) {
                        handleDownwardSwipe(view);
                    } else if (open && dy <= -dp(28) && -dy > dx) {
                        handleUpwardSwipe(view);
                    } else if (dx < ViewConfiguration.get(this).getScaledTouchSlop()
                            && Math.abs(dy) < ViewConfiguration.get(this).getScaledTouchSlop()) {
                        view.performClick();
                    }
                }
                restartIdleTimeout();
                return true;
            default:
                return true;
        }
    }

    private boolean isDownward(MotionEvent event, int thresholdDp) {
        float dy = event.getRawY() - downY;
        float dx = Math.abs(event.getRawX() - downX);
        return dy >= dp(thresholdDp) && dy > dx;
    }

    private boolean isUpward(MotionEvent event, int thresholdDp) {
        float dy = downY - event.getRawY();
        float dx = Math.abs(event.getRawX() - downX);
        return dy >= dp(thresholdDp) && dy > dx;
    }

    private void handleUpwardSwipe(View source) {
        singlePointer = false;
        main.post(() -> {
            if (surface == source) {
                closePanel("Upward swipe");
            }
        });
    }

    private void restartIdleTimeout() {
        main.removeCallbacks(idleDismiss);
        if (open && notch && !closing) {
            main.postDelayed(idleDismiss, NOTCH_IDLE_MS);
        }
    }

    private void closePanel(String reason) {
        if (!open || closing) {
            return;
        }
        closing = true;
        main.removeCallbacks(idleDismiss);
        FrameLayout panel = surface;
        IslandNotification.hideStatusPanel(panel, () -> {
            if (surface == panel) {
                showHandle();
                log("Panel closed: " + reason);
            }
        });
    }

    private void handleDownwardSwipe(View source) {
        singlePointer = false;
        main.post(() -> {
            if (surface != source) {
                return;
            }
            if (open) {
                openNotifications();
            } else {
                showPanel();
            }
        });
    }

    private void openNotifications() {
        showHandle();
        log("Notification shade requested, opened=" + performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS));
    }

    private boolean addSurface(FrameLayout frame, int width, int heightDp) {
        WindowManager.LayoutParams layout = new WindowManager.LayoutParams(
                width, dp(heightDp),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        layout.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        layout.setTitle("Droplet status bar gestures");
        if (Build.VERSION.SDK_INT >= 30) {
            layout.setFitInsetsTypes(0);
        }
        try {
            windows.addView(frame, layout);
            surface = frame;
            return true;
        } catch (WindowManager.BadTokenException | WindowManager.InvalidDisplayException
                 | SecurityException error) {
            Log.w("DropletGestures", "System rejected the gesture window", error);
            return false;
        }
    }

    private void removeSurface() {
        main.removeCallbacks(idleDismiss);
        open = false;
        notch = false;
        closing = false;
        if (surface != null) {
            windows.removeViewImmediate(surface);
            surface = null;
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private int panelWidth() {
        return Math.min(dp(PANEL_WIDTH_DP), getResources().getDisplayMetrics().widthPixels);
    }

    private void log(String message) {
        Log.i("DropletGestures", message);
    }
}
