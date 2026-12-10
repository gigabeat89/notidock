package local.droplet.poc;

import android.accessibilityservice.AccessibilityService;
import android.app.ActivityOptions;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.media.session.MediaController;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;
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
    private static final long HANDOFF_IDLE_MS = 2550L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable idleDismiss = () -> closePanel("Idle timeout");
    private WindowManager windows;
    private FrameLayout surface;
    private NotchExpansion mediaNotch;
    private LinearLayout mediaCards;
    private MusicAppTransition musicTransition;
    private boolean open;
    private boolean expanded;
    private boolean handoff;
    private boolean canExpand;
    private String foregroundApp;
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
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || event.getPackageName() == null || event.getClassName() == null) {
            return;
        }
        String pkg = event.getPackageName().toString();
        String windowClass = event.getClassName().toString();
        // UI views can emit window-state events while their activity is already in PiP.
        if (getPackageName().equals(pkg) || "com.android.systemui".equals(pkg)
                || windowClass.startsWith("android.") || windowClass.startsWith("androidx.")) {
            return;
        }
        String previous = foregroundApp;
        foregroundApp = pkg;
        if (previous == null || previous.equals(pkg) || open || surface == null) {
            return;
        }
        main.postDelayed(() -> {
            if (!pkg.equals(foregroundApp) || open || surface == null
                    || MainActivity.selectedStyle(this) != IslandNotification.Style.NOTCH) {
                return;
            }
            NowPlaying.Track track = NowPlaying.playingFrom(this, previous);
            if (track != null) {
                showPanel(track);
                log("Media handoff");
            }
        }, 120);
    }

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

    private void showPanel(NowPlaying.Track departingTrack) {
        removeSurface();
        IslandNotification.Style style = MainActivity.selectedStyle(this);
        NowPlaying.Snapshot snapshot = NowPlaying.current(this);
        NowPlaying.Track track = departingTrack == null ? snapshot.summary() : departingTrack;
        FrameLayout panel = newSurface("Droplet. Tap for controls or swipe down for system notifications.");
        int height = style == IslandNotification.Style.NOTCH ? NOTCH_HEIGHT_DP : ISLAND_HEIGHT_DP;
        notch = style == IslandNotification.Style.NOTCH;
        canExpand = track.session != null || snapshot.recording != null;
        if (notch && canExpand) {
            if (departingTrack != null) {
                snapshot.tracks.removeIf(item ->
                        item.session.getPackageName().equals(departingTrack.session.getPackageName()));
                snapshot.tracks.add(0, departingTrack);
            }
            int expandedWidth = Math.min(dp(398), getResources().getDisplayMetrics().widthPixels);
            mediaCards = mediaStack(snapshot, panelWidth());
            int firstHeight = snapshot.tracks.isEmpty() ? MediaPanel.RECORDING_HEIGHT : MediaPanel.CARD_HEIGHT;
            mediaNotch = new NotchExpansion(this, mediaCards, panelWidth(), dp(NOTCH_HEIGHT_DP),
                    expandedWidth, maximumPanelHeight(), dp(firstHeight));
            panel.addView(mediaNotch, new FrameLayout.LayoutParams(-1, -1));
        }
        // Start at the final width so WindowManager never shifts the notch while growing it.
        int windowWidth = mediaNotch == null ? panelWidth() : mediaNotch.expandedWidth();
        if (!addSurface(panel, windowWidth, height)) {
            showHandle();
            return;
        }
        open = true;
        handoff = departingTrack != null;
        log("Panel opened");
        CharSequence title = snapshot.tracks.isEmpty() && snapshot.recording != null && departingTrack == null
                ? "Screen recording" : track.title;
        CharSequence detail = snapshot.tracks.isEmpty() && snapshot.recording != null && departingTrack == null
                ? "Tap for recording status" : track.detail;
        if (mediaNotch != null) {
            mediaNotch.reveal(handoff);
        } else {
            IslandNotification.showMediaPanel(panel,
                    track.artwork == null ? getDrawable(R.drawable.ic_now_playing) : track.artwork,
                    title, detail, track.playing ? new PlayingEqualizer() : null, style, handoff);
        }
        restartIdleTimeout();
    }

    private LinearLayout mediaStack(NowPlaying.Snapshot snapshot, int compactWidth) {
        LinearLayout stack = new LinearLayout(this);
        stack.setOrientation(LinearLayout.VERTICAL);
        MediaPanel.populate(stack, snapshot, compactWidth);
        return stack;
    }

    private int maximumPanelHeight() {
        return Math.max(dp(MediaPanel.RECORDING_HEIGHT),
                getResources().getDisplayMetrics().heightPixels - dp(24));
    }

    private void showControls() {
        if (mediaNotch != null) {
            expandNotch();
        } else {
            NowPlaying.Snapshot snapshot = NowPlaying.current(this);
            int contentHeight = MediaPanel.height(snapshot);
            if (contentHeight == 0) {
                closePanel("No active cards");
                return;
            }
            int visibleHeight = Math.min(contentHeight,
                    (int) (maximumPanelHeight() / getResources().getDisplayMetrics().density));
            LinearLayout stack = mediaStack(snapshot, 0);
            View controls = stack;
            if (contentHeight > visibleHeight) {
                ScrollView scroll = new ScrollView(this);
                scroll.addView(controls);
                controls = scroll;
            }
            int width = Math.min(dp(356), getResources().getDisplayMetrics().widthPixels);
            removeSurface();
            FrameLayout panel = newSurface("Droplet controls");
            panel.addView(controls, new FrameLayout.LayoutParams(-1, -1));
            if (!addSurface(panel, width, visibleHeight)) {
                showHandle();
                return;
            }
            mediaCards = stack;
            panel.setTranslationY(-dp(22));
            panel.setAlpha(0f);
            panel.animate().translationY(0f).alpha(1f).setDuration(200)
                    .setInterpolator(new DecelerateInterpolator()).start();
        }
        open = true;
        expanded = true;
        handoff = false;
        log("Controls opened");
        restartIdleTimeout();
    }

    private void expandNotch() {
        FrameLayout panel = surface;
        NotchExpansion expansion = mediaNotch;
        WindowManager.LayoutParams layout = (WindowManager.LayoutParams) panel.getLayoutParams();
        if (layout.height != expansion.expandedHeight()) {
            layout.height = expansion.expandedHeight();
            windows.updateViewLayout(panel, layout);
        }
        panel.setContentDescription("Droplet controls");
        panel.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                panel.getViewTreeObserver().removeOnPreDrawListener(this);
                if (surface == panel && !closing) {
                    expansion.expand();
                }
                return true;
            }
        });
    }

    private MediaPanel.PlayerCard playerAt(MotionEvent event) {
        if (!expanded || closing || mediaCards == null
                || (mediaNotch != null && !mediaNotch.controlsReady())) {
            return null;
        }
        for (int i = 0; i < mediaCards.getChildCount(); i++) {
            View row = mediaCards.getChildAt(i);
            if (row instanceof MediaPanel.PlayerCard) {
                MediaPanel.PlayerCard player = (MediaPanel.PlayerCard) row;
                if (player.canOpenAt(event.getRawX(), event.getRawY())) {
                    return player;
                }
            }
        }
        return null;
    }

    private void openMusicApp(MediaPanel.PlayerCard card) {
        Rect visible = new Rect();
        if (!card.getLocalVisibleRect(visible)) {
            restartIdleTimeout();
            return;
        }
        ActivityOptions animation = ActivityOptions.makeScaleUpAnimation(card,
                visible.left, visible.top, visible.width(), visible.height());
        if (Build.VERSION.SDK_INT >= 34) {
            animation.setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
        }
        MediaController session = card.session();
        Bundle options = animation.toBundle();
        closing = true;
        main.removeCallbacks(idleDismiss);
        FrameLayout panel = surface;
        Runnable finish = () -> {
            if (surface == panel) {
                showHandle();
            }
        };
        Runnable launch = () -> {
            if (!startMusicApp(session, options)) {
                removeMusicTransition();
                panel.setAlpha(1f);
                closing = false;
                Toast.makeText(this, "Can't open the music app", Toast.LENGTH_SHORT).show();
                restartIdleTimeout();
                return;
            }
            log("Music app launch requested: " + session.getPackageName());
            if (musicTransition == null) {
                panel.animate().alpha(0f).setDuration(190).withEndAction(finish).start();
            }
        };
        if (!startMusicTransition(card, visible, launch, finish)) {
            launch.run();
        }
    }

    private boolean startMusicTransition(MediaPanel.PlayerCard card, Rect visible,
            Runnable launch, Runnable finish) {
        MusicAppTransition transition;
        try {
            transition = new MusicAppTransition(card, visible);
        } catch (IllegalArgumentException unavailable) {
            // Some artwork can only be drawn on a hardware-accelerated canvas.
            return false;
        }
        WindowManager.LayoutParams layout = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        layout.setTitle("Droplet music app transition");
        if (Build.VERSION.SDK_INT >= 30) {
            layout.setFitInsetsTypes(0);
        }
        try {
            windows.addView(transition, layout);
        } catch (WindowManager.BadTokenException | WindowManager.InvalidDisplayException
                 | SecurityException unavailable) {
            return false;
        }
        FrameLayout panel = surface;
        musicTransition = transition;
        transition.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                transition.getViewTreeObserver().removeOnPreDrawListener(this);
                if (musicTransition == transition && surface == panel) {
                    panel.setAlpha(0f);
                    transition.play(launch, finish);
                }
                return true;
            }
        });
        return true;
    }

    private boolean startMusicApp(MediaController session, Bundle options) {
        String pkg = session.getPackageName();
        PendingIntent activity = session.getSessionActivity();
        if (activity != null && activity.isActivity() && pkg.equals(activity.getCreatorPackage())) {
            try {
                activity.send(this, 0, null, null, null, null, options);
                return true;
            } catch (PendingIntent.CanceledException | SecurityException unavailable) {
                log("Session activity unavailable: " + pkg);
            }
        }
        Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch != null) {
            try {
                startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), options);
                return true;
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                log("App launcher unavailable: " + pkg);
            }
        }
        return false;
    }

    private FrameLayout newSurface(String description) {
        FrameLayout frame = new FrameLayout(this) {
            private float gestureX;
            private float gestureY;
            private boolean trackSwipe;
            private MediaPanel.PlayerCard pressedCard;

            @Override public boolean onInterceptTouchEvent(MotionEvent event) {
                if (mediaNotch != null && expanded) {
                    if (closing || !mediaNotch.controlsReady()) {
                        return true;
                    }
                    float upward = gestureY - event.getRawY();
                    if (trackSwipe && event.getActionMasked() == MotionEvent.ACTION_MOVE
                            && upward >= dp(12) && upward > Math.abs(event.getRawX() - gestureX)) {
                        handleUpwardSwipe(this);
                        return true;
                    }
                }
                return super.onInterceptTouchEvent(event);
            }

            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    gestureX = event.getRawX();
                    gestureY = event.getRawY();
                    trackSwipe = true;
                    pressedCard = playerAt(event);
                } else if (action == MotionEvent.ACTION_POINTER_DOWN
                        || action == MotionEvent.ACTION_CANCEL) {
                    trackSwipe = false;
                    pressedCard = null;
                }
                if (pressedCard != null && (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP)) {
                    int slop = ViewConfiguration.get(StatusBarGestureService.this).getScaledTouchSlop();
                    if (Math.abs(event.getRawX() - gestureX) >= slop
                            || Math.abs(event.getRawY() - gestureY) >= slop) {
                        pressedCard = null;
                    } else if (action == MotionEvent.ACTION_UP && pressedCard == playerAt(event)) {
                        MediaPanel.PlayerCard card = pressedCard;
                        pressedCard = null;
                        // Cancel the old touch target before opening the app.
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                        openMusicApp(card);
                        return true;
                    }
                }
                if (action == MotionEvent.ACTION_DOWN && surface == this) {
                    main.removeCallbacks(idleDismiss);
                }
                boolean handled = super.dispatchTouchEvent(event);
                if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)
                        && surface == this) {
                    restartIdleTimeout();
                }
                return handled;
            }
        };
        frame.setContentDescription(description);
        frame.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        frame.setOnClickListener(view -> {
            if (!open) {
                showPanel(null);
            } else if (!expanded && canExpand) {
                showControls();
            } else {
                closePanel("Tap");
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
            main.postDelayed(idleDismiss, handoff ? HANDOFF_IDLE_MS : NOTCH_IDLE_MS);
        }
    }

    private void closePanel(String reason) {
        if (!open || closing) {
            return;
        }
        closing = true;
        main.removeCallbacks(idleDismiss);
        FrameLayout panel = surface;
        Runnable finish = () -> {
            if (surface == panel) {
                showHandle();
                log("Panel closed: " + reason);
            }
        };
        if (mediaNotch != null) {
            mediaNotch.dismiss(finish);
        } else if (expanded) {
            panel.animate().translationY(-dp(22)).alpha(0f).setDuration(150)
                    .withEndAction(finish).start();
        } else {
            IslandNotification.hideStatusPanel(panel, finish);
        }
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
                showPanel(null);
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
        expanded = false;
        canExpand = false;
        handoff = false;
        notch = false;
        closing = false;
        mediaNotch = null;
        mediaCards = null;
        removeMusicTransition();
        if (surface != null) {
            FrameLayout previous = surface;
            surface = null;
            previous.animate().cancel();
            windows.removeViewImmediate(previous);
        }
    }

    private void removeMusicTransition() {
        if (musicTransition != null) {
            MusicAppTransition transition = musicTransition;
            musicTransition = null;
            windows.removeViewImmediate(transition);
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
