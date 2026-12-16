package com.telaponte;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.MotionEvent;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.HashSet;
import java.util.Set;

/**
 * Lê o mouse Bluetooth direto do /dev/input (getevent, como shell via Shizuku). A captura de ponteiro do
 * Android não funciona com esse mouse na ROM do E19 ("device is not in MODE_POINTER": ele é mouse,
 * teclado e joystick ao mesmo tempo). Os movimentos só valem enquanto o mouse está no monitor (Desk.bridged).
 */
final class RawMouse {
    private static volatile Process proc;


    /** Acumula um relatório do getevent (até o SYN_REPORT). */
    static final class State {
        int dx, dy, wheel, hwheel;
        int pressed, released; // botões (MotionEvent.BUTTON_*) que mudaram neste relatório

        /** Processa uma linha "  /dev/input/eventN: EV_REL REL_X 00000003"; true no fim do relatório. */
        boolean line(String l) {
            String[] p = l.trim().split("\\s+");
            if (p.length < 4) return false;
            String code = p[2];
            int v;
            switch (p[3]) { // botões: o "-l" escreve DOWN/UP/REPEAT; eixos: hexadecimal de 32 bits com sinal
                case "DOWN": case "REPEAT": v = 1; break;
                case "UP": v = 0; break;
                default:
                    try { v = (int) Long.parseLong(p[3], 16); } catch (NumberFormatException e) { return false; } // linha estranha: ignora
            }
            switch (code) {
                case "REL_X": dx += v; break;
                case "REL_Y": dy += v; break;
                case "REL_WHEEL": wheel += v; break;
                case "REL_HWHEEL": hwheel += v; break;
                case "BTN_LEFT": button(MotionEvent.BUTTON_PRIMARY, v); break;
                case "BTN_RIGHT": button(MotionEvent.BUTTON_SECONDARY, v); break;
                case "BTN_MIDDLE": button(MotionEvent.BUTTON_TERTIARY, v); break;
                case "SYN_REPORT": return true;
            }
            return false;
        }

        private void button(int b, int v) {
            if (v != 0) pressed |= b; else released |= b;
        }

        void clear() { dx = dy = wheel = hwheel = pressed = released = 0; }
    }

    /** Começa a ler (se ainda não estiver lendo). Qualquer thread. */
    static synchronized void start() {
        if (proc != null) return;
        new Thread(() -> {
            try {
                Set<String> mice = mouseNodes(Shell.sh("getevent -pl"));
                Log.i(Desk.TAG, "mouse bruto: " + mice);
                if (mice.isEmpty()) return;
                Process p = proc = Shell.process("getevent -l");
                Handler main = new Handler(Looper.getMainLooper());
                State s = new State();
                try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                    for (String l; (l = in.readLine()) != null; ) {
                        int c = l.indexOf(':');
                        if (c < 0 || !mice.contains(l.substring(0, c).trim())) continue;
                        if (!s.line(l)) continue;
                        if (Desk.bridged) {
                            int dx = s.dx, dy = s.dy, wh = s.wheel, hw = s.hwheel, pr = s.pressed, rl = s.released;
                            main.post(() -> Desk.raw(dx, dy, wh, hw, pr, rl));
                        }
                        s.clear();
                    }
                }
            } catch (Exception e) {
                Log.w(Desk.TAG, "leitura do mouse parou", e);
            } finally {
                proc = null;
            }
        }, "raw-mouse").start();
    }

    static synchronized void stop() {
        if (proc != null) proc.destroy();
        proc = null;
    }

    /** Dispositivos de "getevent -pl" que têm REL_X (mouses). */
    static Set<String> mouseNodes(String list) {
        Set<String> out = new HashSet<>();
        String node = null;
        for (String l : list.split("\n")) {
            if (l.startsWith("add device")) node = l.substring(l.indexOf(':') + 1).trim();
            else if (node != null && l.contains("REL_X")) out.add(node);
        }
        return out;
    }
}
