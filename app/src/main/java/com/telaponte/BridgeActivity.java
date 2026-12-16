package com.telaponte;

import android.app.Activity;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

/**
 * Invisível, aberta no tablet enquanto o mouse está no monitor: captura o mouse Bluetooth
 * (movimento relativo) e o teclado e repassa ao desk. Sair pela borda esquerda do monitor
 * (ou tocar no tablet) fecha e o ponteiro volta ao tablet de onde saiu.
 */
public class BridgeActivity extends Activity {
    static final float MOUSE_SPEED = 1.2f; // ajuste: velocidade do cursor no monitor

    private View v;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        v = new View(this);
        v.setFocusable(true);
        v.setOnCapturedPointerListener((x, e) -> { captured(e); return true; });
        v.setOnTouchListener((x, e) -> { finish(); return true; }); // tocou no tablet: volta para ele
        setContentView(v);
        Desk.cursor(true);
    }

    @Override public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has) v.requestPointerCapture();
    }

    @Override public void onPointerCaptureChanged(boolean has) {
        if (!has && hasWindowFocus()) finish(); // o sistema tirou o mouse (ex.: notificação)
    }

    @Override protected void onPause() {
        super.onPause();
        finish();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        Desk.cursor(false);
    }

    private void captured(MotionEvent e) {
        if (Desk.display < 0) { finish(); return; }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_HOVER_MOVE: {
                float dx = e.getX() * MOUSE_SPEED, dy = e.getY() * MOUSE_SPEED;
                if (Desk.cx + dx < 0 && Desk.idle()) { finish(); return; } // saiu pela esquerda: volta ao tablet
                Desk.move(dx, dy);
                break;
            }
            case MotionEvent.ACTION_BUTTON_PRESS:
                Desk.press(e.getActionButton(), true);
                break;
            case MotionEvent.ACTION_BUTTON_RELEASE:
                Desk.press(e.getActionButton(), false);
                break;
            case MotionEvent.ACTION_SCROLL:
                Desk.scroll(e.getAxisValue(MotionEvent.AXIS_VSCROLL), e.getAxisValue(MotionEvent.AXIS_HSCROLL));
                break;
        }
    }

    /** Teclado Bluetooth: com o mouse no monitor, tudo vai para o desk. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        Desk.key(e);
        return true;
    }
}
