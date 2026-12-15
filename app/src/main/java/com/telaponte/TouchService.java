package com.telaponte;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.accessibilityservice.GestureDescription.StrokeDescription;
import android.graphics.Path;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.SparseArray;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

/**
 * Executa no tablet os toques que chegam do receptor (até vários dedos: pinça, rotação etc).
 * Ativar em Configurações > Acessibilidade.
 *
 * Cada envio é um gesto com um traço por dedo pressionado. Os traços "continuam" (continueStroke)
 * de um envio para o outro, então os dedos virtuais ficam pressionados e o arrasto é em tempo real.
 * Todo dedo ainda pressionado precisa estar em cada envio, senão o sistema o solta.
 */
public class TouchService extends AccessibilityService {
    static final int DOWN = 0, MOVE = 1, UP = 2;
    static final int SEGMENT_MS = 16;   // ajuste: duração de cada pedaço do gesto (~1 frame)
    static volatile TouchService instance;

    private static class Finger {
        StrokeDescription stroke;       // último pedaço enviado; null = ainda não enviado
        float lx, ly;                   // onde o último pedaço terminou
        float px, py;                   // posição mais recente
        boolean up, nudge;
    }

    private final SparseArray<Finger> fingers = new SparseArray<>();
    private boolean dirty, busy;
    private long busySince;

    @Override protected void onServiceConnected() { instance = this; }
    @Override public void onDestroy() { instance = null; super.onDestroy(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}

    /** id: dedo; nx, ny: 0..1 relativos à tela inteira. Chamar na main thread. */
    void touch(int action, int id, float nx, float ny) {
        DisplayMetrics m = new DisplayMetrics();
        getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(m);
        float x = Math.max(0, Math.min(1, nx)) * (m.widthPixels - 1);
        float y = Math.max(0, Math.min(1, ny)) * (m.heightPixels - 1);

        Finger f = fingers.get(id);
        if (action == DOWN) {
            if (f != null || fingers.size() >= GestureDescription.getMaxStrokeCount()) return;
            f = new Finger();
            f.lx = x;
            f.ly = y;
            fingers.put(id, f);
        } else if (f == null) {
            return;
        }
        f.px = x;
        f.py = y;
        if (action == UP) f.up = true;
        dirty = true;
        // ponytail: proteção caso o sistema não devolva o callback; 1s sem resposta = considera livre
        if (busy && SystemClock.uptimeMillis() - busySince > 1000) busy = false;
        if (!busy) flush(); // se ocupado, o callback envia o estado mais recente (movimentos acumulados viram um só)
    }

    private void flush() {
        if (!dirty || fingers.size() == 0) return;
        // O sistema só continua um gesto com o mesmo número de traços. Dedo novo entrando com outros já
        // pressionados: recomeça o gesto com todos (o app vê CANCEL + todos os dedos descendo juntos).
        boolean hasNew = false, hasOld = false;
        for (int i = 0; i < fingers.size(); i++) {
            if (fingers.valueAt(i).stroke == null) hasNew = true; else hasOld = true;
        }
        if (hasNew && hasOld) {
            for (int i = 0; i < fingers.size(); i++) fingers.valueAt(i).stroke = null;
        }

        GestureDescription.Builder g = new GestureDescription.Builder();
        for (int i = fingers.size() - 1; i >= 0; i--) {
            Finger f = fingers.valueAt(i);
            // traço de comprimento zero que "continua" é rejeitado pelo sistema: empurra 0,01px
            if (f.px == f.lx && f.py == f.ly) f.px += (f.nudge = !f.nudge) ? 0.01f : -0.01f; // alterna, não acumula
            Path p = segment(f.lx, f.ly, f.px, f.py);
            f.stroke = f.stroke == null
                    ? new StrokeDescription(p, 0, SEGMENT_MS, !f.up)
                    : f.stroke.continueStroke(p, 0, SEGMENT_MS, !f.up);
            g.addStroke(f.stroke);
            f.lx = f.px;
            f.ly = f.py;
            if (f.up) fingers.removeAt(i);
        }
        dirty = false;
        busy = true;
        busySince = SystemClock.uptimeMillis();
        boolean ok = dispatchGesture(g.build(), new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription d) {
                busy = false;
                flush();
            }
            @Override public void onCancelled(GestureDescription d) {
                busy = false;
                fingers.clear(); // sistema interrompeu (ex: toque real no tablet); espera novos dedos
            }
        }, null);
        if (!ok) { busy = false; fingers.clear(); }
    }

    private static Path segment(float x0, float y0, float x1, float y1) {
        Path p = new Path();
        p.moveTo(x0, y0);
        p.lineTo(x1, y1);
        return p;
    }
}
