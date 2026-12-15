package local.tower.player;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.view.accessibility.AccessibilityEvent;

public class Touch extends AccessibilityService {
    static volatile Touch current;
    private volatile long telegramAt, otherAt;

    protected void onServiceConnected() { current = this; }
    public void onAccessibilityEvent(AccessibilityEvent e) {
        String pkg = String.valueOf(e.getPackageName());
        long now = android.os.SystemClock.elapsedRealtime();
        if ("org.telegram.messenger".equals(pkg)) {
            telegramAt = now;
            otherAt = 0;
        } else if (!"local.tower.player".equals(pkg) && !"com.android.systemui".equals(pkg)
                && !"android".equals(pkg) && !"null".equals(pkg)) {
            // System dialogs and our own windows must not look like leaving the game.
            otherAt = now;
        }
    }
    boolean active() {
        // The focused application window is authoritative: window events alone
        // go stale during steady gameplay and misreport leaving the game.
        try {
            for (android.view.accessibility.AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
                        && (w.isFocused() || w.isActive())) {
                    android.view.accessibility.AccessibilityNodeInfo root = w.getRoot();
                    String pkg = root == null ? null : String.valueOf(root.getPackageName());
                    if (root != null) root.recycle();
                    if (pkg != null) return "org.telegram.messenger".equals(pkg);
                }
            }
        } catch (Exception ignored) {
        }
        long now = android.os.SystemClock.elapsedRealtime();
        return telegramAt > 0 && (otherAt == 0 || telegramAt >= otherAt || now - otherAt < 2000);
    }
    public void onInterrupt() { telegramAt = 0; }
    public void onDestroy() {
        telegramAt = 0;
        current = null;
        super.onDestroy();
    }
    void press(float x, float y, int ms) {
        Path p = new Path();
        p.moveTo(x, y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build();
        if (!active() || !dispatchGesture(gesture, null, null))
            throw new IllegalStateException("Касание отменено");
    }
}
