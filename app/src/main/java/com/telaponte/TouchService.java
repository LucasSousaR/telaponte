package com.telaponte;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.accessibilityservice.GestureDescription.StrokeDescription;
import android.graphics.Path;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

/**
 * Executa no tablet os toques que chegam do receptor. Ativar em Configurações > Acessibilidade.
 * O arrasto é em tempo real: cada movimento vira um pedaço de traço "que continua" (continueStroke),
 * então o dedo virtual fica pressionado entre um pedaço e outro.
 */
public class TouchService extends AccessibilityService {
    static final int DOWN = 0, MOVE = 1, UP = 2;
    static final int SEGMENT_MS = 16;   // ajuste: duração de cada pedaço do arrasto (~1 frame)
    static volatile TouchService instance;

    private StrokeDescription stroke;   // último pedaço enviado; null = dedo levantado
    private float lx, ly;               // onde o último pedaço terminou
    private float px, py;               // posição mais recente ainda não enviada
    private boolean pending, pendingUp, busy;
    private int gen;                    // invalida callbacks de um toque anterior

    @Override protected void onServiceConnected() { instance = this; }
    @Override public void onDestroy() { instance = null; super.onDestroy(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}

    /** nx, ny: 0..1 relativos à tela inteira. Chamar na main thread. */
    void touch(int action, float nx, float ny) {
        DisplayMetrics m = new DisplayMetrics();
        getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(m);
        float x = Math.max(0, Math.min(1, nx)) * (m.widthPixels - 1);
        float y = Math.max(0, Math.min(1, ny)) * (m.heightPixels - 1);

        if (action == DOWN) {
            gen++;
            pending = pendingUp = false;
            lx = x;
            ly = y;
            stroke = new StrokeDescription(segment(x, y, x, y), 0, 1, true);
            dispatch(stroke);
            return;
        }
        if (stroke == null) return;
        px = x;
        py = y;
        pending = true;
        if (action == UP) pendingUp = true;
        if (!busy) flush(); // se ocupado, o callback envia a posição mais recente (movimentos acumulados viram um só)
    }

    private void flush() {
        if (!pending || stroke == null) return;
        boolean last = pendingUp;
        stroke = stroke.continueStroke(segment(lx, ly, px, py), 0, SEGMENT_MS, !last);
        lx = px;
        ly = py;
        pending = false;
        dispatch(stroke);
        if (last) stroke = null;
    }

    private void dispatch(StrokeDescription sd) {
        busy = true;
        int g = gen;
        boolean ok = dispatchGesture(new GestureDescription.Builder().addStroke(sd).build(),
                new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription d) {
                        if (g != gen) return;
                        busy = false;
                        flush();
                    }
                    @Override public void onCancelled(GestureDescription d) {
                        if (g != gen) return;
                        busy = false;
                        stroke = null; // sistema interrompeu (ex: toque real no tablet); espera o próximo DOWN
                    }
                }, null);
        if (!ok) { busy = false; stroke = null; }
    }

    private static Path segment(float x0, float y0, float x1, float y1) {
        Path p = new Path();
        p.moveTo(x0, y0);
        p.lineTo(x1, y1);
        return p;
    }
}
