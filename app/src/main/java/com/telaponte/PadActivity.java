package com.telaponte;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Tela do tablet no modo desk: touchpad + teclado para o monitor. Mouse/teclado Bluetooth também passam por aqui. */
public class PadActivity extends Activity {
    // ajuste: velocidade do cursor (touchpad) e do mouse Bluetooth
    static final float PAD_SPEED = 1.6f, MOUSE_SPEED = 1.2f;
    static final long TAP_MS = 220;
    static final float TAP_SLOP = 18, SCROLL_STEP = 60;

    private View pad;
    private EditText typing;
    private float lx, ly, travel, scrollAcc;
    private long downAt, lastTap;
    private int maxFingers;
    private boolean dragging;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(getColor(R.color.bg));

        TextView hint = new TextView(this);
        hint.setText("Touchpad do monitor\n\n1 dedo: mover · toque: clicar\n2 dedos: rolar · toque com 2: botão direito\n"
                + "toque duplo e arraste: arrastar janelas");
        hint.setTextColor(getColor(R.color.muted));
        hint.setGravity(Gravity.CENTER);
        hint.setTextSize(15);
        root.addView(hint, new FrameLayout.LayoutParams(-1, -1));

        pad = new View(this);
        pad.setOnTouchListener((v, e) -> { touch(e); return true; });
        pad.setFocusable(true);
        pad.setOnCapturedPointerListener((v, e) -> { captured(e); return true; });
        root.addView(pad, new FrameLayout.LayoutParams(-1, -1));

        typing = new EditText(this); // invisível: recebe o teclado virtual e repassa ao monitor
        typing.setAlpha(0);
        typing.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) {}
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) {}
            @Override public void afterTextChanged(Editable s) {
                if (s.length() == 0) return;
                // ponytail: só caracteres com tecla no mapa virtual (sem acentos); acentos pediriam um IME próprio no desk
                KeyEvent[] ev = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(s.toString().toCharArray());
                if (ev != null) for (KeyEvent k : ev) Desk.key(k);
                s.clear();
            }
        });
        typing.setOnEditorActionListener((v, a, e) -> { Desk.tapKey(KeyEvent.KEYCODE_ENTER); return true; });
        root.addView(typing, new FrameLayout.LayoutParams(1, 1));

        LinearLayout row = new LinearLayout(this);
        row.setPadding(16, 16, 16, 16);
        row.addView(button("Iniciar", v -> Desk.toggleMenu()));
        row.addView(button("Voltar", v -> Desk.tapKey(KeyEvent.KEYCODE_BACK)));
        row.addView(button("Teclado", v -> {
            typing.requestFocus();
            getSystemService(InputMethodManager.class).showSoftInput(typing, 0);
        }));
        row.addView(button("Sair do desk", v -> {
            stopService(new Intent(this, SendService.class));
            finish();
        }));
        root.addView(row, new FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        setContentView(root);
    }

    private Button button(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(getColor(R.color.text));
        b.setBackgroundResource(R.drawable.btn_outline);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 140, 1);
        lp.setMargins(8, 0, 8, 0);
        b.setLayoutParams(lp);
        return b;
    }

    @Override public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has) pad.requestPointerCapture(); // mouse Bluetooth vira movimento relativo para o cursor do monitor
    }

    @Override protected void onResume() {
        super.onResume();
        if (Desk.display < 0) finish(); // desk encerrado
    }

    private void touch(MotionEvent e) {
        long now = SystemClock.uptimeMillis();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downAt = now;
                travel = 0;
                maxFingers = 1;
                lx = e.getX();
                ly = e.getY();
                dragging = now - lastTap < TAP_MS * 2; // toque duplo e segura: arrasta
                if (dragging) Desk.press(MotionEvent.BUTTON_PRIMARY, true);
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_POINTER_UP:
                maxFingers = Math.max(maxFingers, e.getPointerCount());
                lx = e.getX(0);
                ly = e.getY(0);
                scrollAcc = 0;
                break;
            case MotionEvent.ACTION_MOVE: {
                float dx = e.getX(0) - lx, dy = e.getY(0) - ly;
                lx = e.getX(0);
                ly = e.getY(0);
                travel += Math.abs(dx) + Math.abs(dy);
                if (e.getPointerCount() >= 2) {
                    scrollAcc += dy;
                    int steps = (int) (scrollAcc / SCROLL_STEP);
                    if (steps != 0) { Desk.scroll(steps, 0); scrollAcc -= steps * SCROLL_STEP; }
                } else {
                    float acc = PAD_SPEED * (1 + (Math.abs(dx) + Math.abs(dy)) / 40); // aceleração simples
                    Desk.move(dx * acc, dy * acc);
                }
                break;
            }
            case MotionEvent.ACTION_UP:
                if (dragging) {
                    Desk.press(MotionEvent.BUTTON_PRIMARY, false);
                    lastTap = 0;
                } else if (travel < TAP_SLOP && now - downAt < TAP_MS) {
                    if (maxFingers >= 2) { Desk.click(MotionEvent.BUTTON_SECONDARY); lastTap = 0; }
                    else { Desk.click(MotionEvent.BUTTON_PRIMARY); lastTap = now; }
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                if (dragging) Desk.press(MotionEvent.BUTTON_PRIMARY, false);
                break;
        }
    }

    private void captured(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_HOVER_MOVE:
                Desk.move(e.getX() * MOUSE_SPEED, e.getY() * MOUSE_SPEED);
                break;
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

    /** Teclado físico (Bluetooth) e Apagar/Enter do teclado virtual vão para o monitor. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        boolean external = e.getDevice() != null && e.getDevice().isExternal();
        boolean imeKey = e.getDeviceId() == KeyCharacterMap.VIRTUAL_KEYBOARD
                && (e.getKeyCode() == KeyEvent.KEYCODE_DEL || e.getKeyCode() == KeyEvent.KEYCODE_ENTER);
        if (external || imeKey) {
            Desk.key(e);
            return true;
        }
        return super.dispatchKeyEvent(e);
    }
}
