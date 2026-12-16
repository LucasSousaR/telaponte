package com.telaponte;

import android.app.Activity;
import android.os.Bundle;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.PointerIcon;
import android.view.View;

/**
 * Invisível e em tela cheia no tablet enquanto o mouse está no monitor: esconde o ponteiro do tablet,
 * engole os cliques dele (o movimento real vem do RawMouse) e repassa o teclado ao desk.
 * Empurrar a borda do monitor do lado do tablet (ou tocar na tela do tablet) fecha e o mouse volta.
 */
public class BridgeActivity extends Activity {
    static BridgeActivity current;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        View v = new View(this);
        v.setPointerIcon(PointerIcon.getSystemIcon(this, PointerIcon.TYPE_NULL)); // some o ponteiro do tablet
        v.setOnTouchListener((x, e) -> {
            if (!e.isFromSource(InputDevice.SOURCE_MOUSE)) finish(); // dedo na tela do tablet: volta para ele
            return true;                                              // clique do mouse: já foi pelo RawMouse
        });
        v.setOnGenericMotionListener((x, e) -> true);
        setContentView(v);
        current = this;
        Desk.cursorShown();
    }

    @Override protected void onPause() {
        super.onPause();
        finish();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (current == this) current = null;
        Desk.left();
    }

    /** Teclado Bluetooth: com o mouse no monitor, tudo vai para o desk. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        Desk.key(e);
        return true;
    }
}
