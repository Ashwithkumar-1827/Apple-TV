package com.ashwithkumar.tvcursor;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Provides a vsync-interpolated remote mouse cursor inside Chrome, plus a Menu-toggled Button Select
 * mode that snaps directionally across web inputs, side buttons, and Chrome tabs. Automatically pauses
 * while the on-screen keyboard (IME) is open so the user can type normally.
 */
public class CursorService extends AccessibilityService {
    private static final String CHROME_PKG = "com.android.chrome";
    private static final String ACTION_TEST = "com.ashwithkumar.tvcursor.TEST";
    private static final long HOLD_GRACE_MS = 160L;
    private static final long LONG_PRESS_MS = 450L;
    private static final long SCROLL_COOLDOWN_MS = 280L;

    private static CursorService instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Choreographer choreographer;
    private WindowManager windowManager;
    private CursorOverlayView overlay;
    private boolean overlayAttached;

    private int screenW = 1920;
    private int screenH = 1080;
    private float density = 2f;

    private float targetX = 960f;
    private float targetY = 540f;
    private float renderX = 960f;
    private float renderY = 540f;

    private boolean chromeInForeground;
    private boolean imeVisible;
    private boolean buttonSelectMode;
    private boolean manualForced;
    private boolean shownHintThisSession;
    private final Rect selectedRect = new Rect();

    private int holdDirX;
    private int holdDirY;
    private long holdStartMs;
    private long lastFrameNs;
    private boolean animating;
    private boolean centerDown;
    private boolean centerLongFired;
    private long lastScrollMs;

    private BroadcastReceiver testReceiver;

    static boolean isRunning() {
        return instance != null;
    }

    private final Choreographer.FrameCallback frameLoop = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!isCursorActive()) {
                animating = false;
                return;
            }
            float dt = lastFrameNs > 0
                    ? Math.max(0.25f, Math.min(2.5f, (frameTimeNanos - lastFrameNs) / 16_666_667f))
                    : 1f;
            lastFrameNs = frameTimeNanos;

            boolean holding = !buttonSelectMode && (holdDirX != 0 || holdDirY != 0);
            if (holding) {
                long heldMs = SystemClock.uptimeMillis() - holdStartMs;
                if (heldMs >= HOLD_GRACE_MS) {
                    float t = Math.min(1f, (heldMs - HOLD_GRACE_MS) / 420f);
                    float eased = t * (2f - t);
                    float step = (3.0f + 10.5f * eased) * density * dt;
                    advanceTarget(holdDirX * step, holdDirY * step, true);
                }
            }

            float lerp = 1f - (float) Math.pow(0.54, dt);
            float dx = targetX - renderX;
            float dy = targetY - renderY;
            if (Math.abs(dx) < 0.35f && Math.abs(dy) < 0.35f) {
                renderX = targetX;
                renderY = targetY;
            } else {
                renderX += dx * lerp;
                renderY += dy * lerp;
            }

            if (overlay != null) {
                ensureOverlayAttached();
                overlay.setCursorPosition(renderX, renderY, true);
            }

            boolean settled = !holding && renderX == targetX && renderY == targetY;
            if (settled) {
                animating = false;
                lastFrameNs = 0L;
            } else if (choreographer != null) {
                choreographer.postFrameCallback(this);
            }
        }
    };

    private final Runnable longPressTask = () -> {
        if (!centerDown || !isCursorActive()) return;
        centerLongFired = true;
        overlay.triggerClickPulse();
        dispatchTap(targetX, targetY, 620L);
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        choreographer = Choreographer.getInstance();
        windowManager = getSystemService(WindowManager.class);
        refreshDisplaySize();
        overlay = new CursorOverlayView(this);
        registerTestReceiver();
        refreshWindowState(null);
    }

    private void refreshDisplaySize() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        screenW = Math.max(1, dm.widthPixels);
        screenH = Math.max(1, dm.heightPixels);
        density = dm.density > 0f ? dm.density : 2f;
        targetX = clampX(targetX);
        targetY = clampY(targetY);
        renderX = targetX;
        renderY = targetY;
    }

    private void registerTestReceiver() {
        if (testReceiver != null) return;
        testReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                refreshWindowState(null);
                if (intent.getBooleanExtra("toggle_button_mode", false)) {
                    toggleButtonSelectMode();
                    return;
                }
                if (intent.hasExtra("step_dx") || intent.hasExtra("step_dy")) {
                    stepButtonFocus(intent.getIntExtra("step_dx", 0), intent.getIntExtra("step_dy", 0));
                    return;
                }
                if (intent.hasExtra("x") && intent.hasExtra("y")) {
                    targetX = clampX(intent.getFloatExtra("x", targetX));
                    targetY = clampY(intent.getFloatExtra("y", targetY));
                    startFrameLoop();
                } else if (intent.hasExtra("dx") || intent.hasExtra("dy")) {
                    advanceTarget(intent.getFloatExtra("dx", 0f), intent.getFloatExtra("dy", 0f), true);
                    startFrameLoop();
                }
                if (intent.getBooleanExtra("click", false)) {
                    if (overlay != null) overlay.triggerClickPulse();
                    dispatchTap(targetX, targetY, 50L);
                } else if (intent.hasExtra("scroll_down")) {
                    dispatchScroll(intent.getBooleanExtra("scroll_down", true));
                }
            }
        };
        IntentFilter filter = new IntentFilter(ACTION_TEST);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(testReceiver, filter, android.Manifest.permission.WRITE_SECURE_SETTINGS, null, RECEIVER_EXPORTED);
        } else {
            registerReceiver(testReceiver, filter, android.Manifest.permission.WRITE_SECURE_SETTINGS, null);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        CharSequence pkg = event.getPackageName();
        refreshWindowState(pkg != null ? pkg.toString() : null);
    }

    private void refreshWindowState(String eventPkg) {
        boolean foundIme = false;
        String activeAppPkg = null;
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null) {
                for (AccessibilityWindowInfo w : windows) {
                    int type = w.getType();
                    if (type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                        foundIme = true;
                    } else if (type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                        AccessibilityNodeInfo root = w.getRoot();
                        if (root != null && root.getPackageName() != null) {
                            String p = root.getPackageName().toString();
                            if (CHROME_PKG.equals(p) || w.isActive()) {
                                activeAppPkg = p;
                            }
                            root.recycle();
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }

        if (activeAppPkg == null) {
            try {
                AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root != null && root.getPackageName() != null) {
                    activeAppPkg = root.getPackageName().toString();
                    root.recycle();
                }
            } catch (Exception ignored) {
            }
        }
        if (activeAppPkg == null && eventPkg != null
                && !"com.android.systemui".equals(eventPkg)
                && !eventPkg.contains("inputmethod")) {
            activeAppPkg = eventPkg;
        }

        boolean wasIme = imeVisible;
        imeVisible = foundIme;
        boolean nowChrome = CHROME_PKG.equals(activeAppPkg);
        if (nowChrome != chromeInForeground) {
            chromeInForeground = nowChrome;
            if (!nowChrome) {
                buttonSelectMode = false;
                shownHintThisSession = false;
                selectedRect.setEmpty();
                stopHold();
            } else if (!shownHintThisSession && overlay != null) {
                shownHintThisSession = true;
                ensureOverlayAttached();
                overlay.showBadge("Cursor Mode · Press Menu for Buttons");
            }
        }
        if (wasIme && !imeVisible && buttonSelectMode) {
            handler.postDelayed(this::snapToNearestTarget, 150L);
        }
        updateOverlay();
    }

    private boolean isCursorActive() {
        return !imeVisible && (chromeInForeground || manualForced);
    }

    private void ensureOverlayAttached() {
        if (overlayAttached || overlay == null || windowManager == null) return;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        try {
            windowManager.addView(overlay, lp);
            overlayAttached = true;
        } catch (Exception ignored) {
        }
    }

    private void updateOverlay() {
        if (overlay == null) return;
        boolean active = isCursorActive();
        if (active) {
            ensureOverlayAttached();
            overlay.setCursorPosition(renderX, renderY, true);
            overlay.setHighlightRect(selectedRect, buttonSelectMode);
        } else {
            stopHold();
            if (overlayAttached) {
                overlay.setCursorPosition(renderX, renderY, false);
            }
        }
    }

    private void startFrameLoop() {
        if (animating || choreographer == null) return;
        animating = true;
        lastFrameNs = 0L;
        choreographer.postFrameCallback(frameLoop);
    }

    private static boolean isModeToggleKey(int code) {
        return code == KeyEvent.KEYCODE_MENU
                || code == KeyEvent.KEYCODE_INFO
                || code == KeyEvent.KEYCODE_GUIDE
                || code == KeyEvent.KEYCODE_BOOKMARK;
    }

    private void toggleButtonSelectMode() {
        ensureOverlayAttached();
        buttonSelectMode = !buttonSelectMode;
        stopHold();
        if (buttonSelectMode) {
            snapToNearestTarget();
            overlay.showBadge("Button Select Mode");
        } else {
            selectedRect.setEmpty();
            overlay.setHighlightRect(null, false);
            overlay.showBadge("Cursor Mode");
        }
        updateOverlay();
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (event == null) return false;
        int code = event.getKeyCode();
        int action = event.getAction();

        if (!imeVisible && isModeToggleKey(code) && (chromeInForeground || manualForced)) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                toggleButtonSelectMode();
            }
            return true;
        }

        if (!isCursorActive()) return false;

        int dx = 0;
        int dy = 0;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP: dy = -1; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: dy = 1; break;
            case KeyEvent.KEYCODE_DPAD_LEFT: dx = -1; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: dx = 1; break;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (action == KeyEvent.ACTION_DOWN) {
                    if (event.getRepeatCount() == 0) {
                        centerDown = true;
                        centerLongFired = false;
                        handler.removeCallbacks(longPressTask);
                        handler.postDelayed(longPressTask, LONG_PRESS_MS);
                    }
                    return true;
                } else if (action == KeyEvent.ACTION_UP) {
                    handler.removeCallbacks(longPressTask);
                    if (centerDown && !centerLongFired) {
                        overlay.triggerClickPulse();
                        dispatchTap(targetX, targetY, 50L);
                        if (buttonSelectMode) {
                            handler.postDelayed(this::snapToNearestTarget, 380L);
                        }
                    }
                    centerDown = false;
                    centerLongFired = false;
                    return true;
                }
                return true;
            case KeyEvent.KEYCODE_CHANNEL_UP:
            case KeyEvent.KEYCODE_PAGE_UP:
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    dispatchScroll(false);
                    if (buttonSelectMode) handler.postDelayed(this::snapToNearestTarget, 320L);
                }
                return true;
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
            case KeyEvent.KEYCODE_PAGE_DOWN:
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    dispatchScroll(true);
                    if (buttonSelectMode) handler.postDelayed(this::snapToNearestTarget, 320L);
                }
                return true;
            default:
                return false;
        }

        if (buttonSelectMode) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                stepButtonFocus(dx, dy);
            }
            return true;
        }

        if (action == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0) {
                holdDirX = dx;
                holdDirY = dy;
                holdStartMs = SystemClock.uptimeMillis();
                advanceTarget(dx * 5f * density, dy * 5f * density, true);
                startFrameLoop();
            }
            return true;
        } else if (action == KeyEvent.ACTION_UP) {
            if (holdDirX == dx && holdDirY == dy) {
                holdDirX = 0;
                holdDirY = 0;
            }
            return true;
        }
        return true;
    }

    private void snapToNearestTarget() {
        List<Rect> targets = collectTargets();
        if (targets.isEmpty()) {
            selectedRect.setEmpty();
            if (overlay != null) overlay.setHighlightRect(null, false);
            return;
        }
        Rect best = null;
        float bestDist = Float.MAX_VALUE;
        for (Rect r : targets) {
            float dx = r.centerX() - targetX;
            float dy = r.centerY() - targetY;
            float d = dx * dx + dy * dy;
            if (d < bestDist) {
                bestDist = d;
                best = r;
            }
        }
        if (best != null) {
            selectTargetRect(best);
        }
    }

    private void stepButtonFocus(int dx, int dy) {
        if (dx == 0 && dy == 0) return;
        List<Rect> targets = collectTargets();
        if (targets.isEmpty()) {
            if (dy != 0) {
                dispatchScroll(dy > 0);
                handler.postDelayed(this::snapToNearestTarget, 320L);
            }
            return;
        }

        float curX = !selectedRect.isEmpty() ? selectedRect.centerX() : targetX;
        float curY = !selectedRect.isEmpty() ? selectedRect.centerY() : targetY;
        Rect bestAligned = null;
        float bestAlignedScore = Float.MAX_VALUE;
        Rect bestAny = null;
        float bestAnyScore = Float.MAX_VALUE;

        for (Rect cand : targets) {
            if (!selectedRect.isEmpty()
                    && Math.abs(cand.centerX() - selectedRect.centerX()) <= 6
                    && Math.abs(cand.centerY() - selectedRect.centerY()) <= 6) {
                continue;
            }
            float cx = cand.centerX();
            float cy = cand.centerY();
            if (dx > 0 && cx <= curX + 8f) continue;
            if (dx < 0 && cx >= curX - 8f) continue;
            if (dy > 0 && cy <= curY + 8f) continue;
            if (dy < 0 && cy >= curY - 8f) continue;

            boolean aligned = !selectedRect.isEmpty() && (dx != 0
                    ? (cand.top < selectedRect.bottom && cand.bottom > selectedRect.top)
                    : (cand.left < selectedRect.right && cand.right > selectedRect.left));

            // Do not treat an element strictly below/above a wide box as "left/right" of it.
            if (!aligned && !selectedRect.isEmpty()) {
                if (dx > 0 && cx < selectedRect.right - 8f) continue;
                if (dx < 0 && cx > selectedRect.left + 8f) continue;
                if (dy > 0 && cy < selectedRect.bottom - 8f) continue;
                if (dy < 0 && cy > selectedRect.top + 8f) continue;
            }

            float primary = dx != 0 ? Math.abs(cx - curX) : Math.abs(cy - curY);
            float cross = dx != 0 ? Math.abs(cy - curY) : Math.abs(cx - curX);
            if (!aligned && dx != 0 && cross > 72f * density) continue;
            float score = primary + (aligned ? 0.35f : 3.5f) * cross;
            if (aligned && score < bestAlignedScore) {
                bestAlignedScore = score;
                bestAligned = cand;
            }
            if (score < bestAnyScore) {
                bestAnyScore = score;
                bestAny = cand;
            }
        }

        Rect best = bestAligned != null ? bestAligned : bestAny;

        if (best != null) {
            selectTargetRect(best);
        } else if (dy != 0) {
            dispatchScroll(dy > 0);
            handler.postDelayed(this::snapToNearestTarget, 320L);
        }
    }

    private void selectTargetRect(Rect r) {
        selectedRect.set(r);
        targetX = clampX(r.centerX());
        targetY = clampY(r.centerY());
        if (overlay != null) {
            ensureOverlayAttached();
            overlay.setHighlightRect(selectedRect, true);
        }
        startFrameLoop();
    }

    private List<Rect> collectTargets() {
        List<Rect> out = new ArrayList<>();
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null) {
                for (AccessibilityWindowInfo w : windows) {
                    if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                    AccessibilityNodeInfo root = w.getRoot();
                    if (root != null) {
                        traverseTargets(root, out);
                        root.recycle();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        if (out.isEmpty()) {
            try {
                AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root != null) {
                    traverseTargets(root, out);
                    root.recycle();
                }
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private void traverseTargets(AccessibilityNodeInfo node, List<Rect> out) {
        if (node == null || !node.isVisibleToUser()) return;
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        boolean onScreen = r.left < screenW && r.top < screenH && r.right > 0 && r.bottom > 0;
        if (!onScreen || r.width() < 16 || r.height() < 16) return;

        int beforeCount = out.size();
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                traverseTargets(child, out);
                child.recycle();
            }
        }
        boolean addedChild = out.size() > beforeCount;

        CharSequence clsCs = node.getClassName();
        String cls = clsCs == null ? "" : clsCs.toString();
        boolean largeContainer = r.width() > screenW * 0.85f && r.height() > screenH * 0.42f;
        boolean interactiveClass = cls.endsWith("Button")
                || cls.endsWith("ImageButton")
                || cls.endsWith("ToggleButton")
                || cls.endsWith("EditText")
                || cls.endsWith("Spinner")
                || cls.endsWith("CheckBox")
                || cls.endsWith("Switch");

        // Skip generic clickable wrapper views that already contain specific interactive children.
        if (!largeContainer && (!addedChild || interactiveClass)
                && (node.isClickable() || node.isEditable() || interactiveClass)) {
            if (!isDuplicateTarget(out, r)) {
                out.add(r);
            }
        }
    }

    private static boolean isDuplicateTarget(List<Rect> existing, Rect cand) {
        for (int i = 0; i < existing.size(); i++) {
            Rect e = existing.get(i);
            if (Math.abs(e.centerX() - cand.centerX()) <= 12
                    && Math.abs(e.centerY() - cand.centerY()) <= 12
                    && Math.abs(e.width() - cand.width()) <= 24
                    && Math.abs(e.height() - cand.height()) <= 24) {
                return true;
            }
        }
        return false;
    }

    private void stopHold() {
        holdDirX = 0;
        holdDirY = 0;
        animating = false;
        lastFrameNs = 0L;
        if (choreographer != null) choreographer.removeFrameCallback(frameLoop);
        handler.removeCallbacks(longPressTask);
        centerDown = false;
        centerLongFired = false;
    }

    private float clampX(float x) {
        return Math.max(2f, Math.min(screenW - 3f, x));
    }

    private float clampY(float y) {
        return Math.max(2f, Math.min(screenH - 3f, y));
    }

    private void advanceTarget(float dx, float dy, boolean allowEdgeScroll) {
        float nextX = clampX(targetX + dx);
        float nextY = clampY(targetY + dy);
        float edge = 24f * density;
        if (allowEdgeScroll) {
            if (targetY >= screenH - edge && dy > 0) {
                dispatchScroll(true);
            } else if (targetY <= edge && dy < 0) {
                dispatchScroll(false);
            }
        }
        targetX = nextX;
        targetY = nextY;
    }

    private void dispatchTap(float x, float y, long durationMs) {
        float cx = clampX(x);
        float cy = clampY(y);
        Path p = new Path();
        p.moveTo(cx, cy);
        p.lineTo(cx + 0.5f, cy + 0.5f);
        GestureDescription.Builder builder = new GestureDescription.Builder();
        builder.addStroke(new GestureDescription.StrokeDescription(p, 0L, durationMs));
        dispatchGesture(builder.build(), null, null);
    }

    private void dispatchScroll(boolean down) {
        long now = SystemClock.uptimeMillis();
        if (now - lastScrollMs < SCROLL_COOLDOWN_MS) return;
        lastScrollMs = now;
        float x = screenW * 0.5f;
        float startY = down ? screenH * 0.68f : screenH * 0.30f;
        float endY = down ? screenH * 0.28f : screenH * 0.70f;
        Path p = new Path();
        p.moveTo(x, startY);
        p.lineTo(x, endY);
        GestureDescription.Builder builder = new GestureDescription.Builder();
        builder.addStroke(new GestureDescription.StrokeDescription(p, 0L, 240L));
        dispatchGesture(builder.build(), null, null);
    }

    @Override
    public void onInterrupt() {
        stopHold();
    }

    @Override
    public void onDestroy() {
        instance = null;
        stopHold();
        if (testReceiver != null) {
            try { unregisterReceiver(testReceiver); } catch (Exception ignored) {}
            testReceiver = null;
        }
        if (overlayAttached && windowManager != null && overlay != null) {
            try { windowManager.removeView(overlay); } catch (Exception ignored) {}
            overlayAttached = false;
        }
        super.onDestroy();
    }
}
