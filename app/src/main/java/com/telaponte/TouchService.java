package com.telaponte;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

/** Executa no tablet os toques que chegam do receptor. Ativar em Configurações > Acessibilidade. */
public class TouchService extends AccessibilityService {
    static final int DOWN = 0, MOVE = 1, UP = 2;
    static volatile TouchService instance;

    private Path path;
    private long t0;

    @Override protected void onServiceConnected() { instance = this; }
    @Override public void onDestroy() { instance = null; super.onDestroy(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}

    /** nx, ny: 0..1 relativos à tela inteira. Chamar na main thread. */
    // ponytail: o gesto só é executado no UP (arrastar aparece no fim); trocar por continueStroke se precisar arrasto ao vivo
    void touch(int action, float nx, float ny) {
        DisplayMetrics m = new DisplayMetrics();
        getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(m);
        float x = Math.max(0, Math.min(1, nx)) * (m.widthPixels - 1);
        float y = Math.max(0, Math.min(1, ny)) * (m.heightPixels - 1);
        if (action == DOWN) {
            path = new Path();
            path.moveTo(x, y);
            t0 = SystemClock.uptimeMillis();
            return;
        }
        if (path == null) return;
        path.lineTo(x, y);
        if (action == UP) {
            long dur = Math.max(1, Math.min(SystemClock.uptimeMillis() - t0, GestureDescription.getMaxGestureDuration()));
            dispatchGesture(new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, dur)).build(), null, null);
            path = null;
        }
    }
}
