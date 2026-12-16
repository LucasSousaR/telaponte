package com.telaponte;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class DeskTest {
    static final String LIST =
            "RootTask id=6007 bounds=[0,0][1920,1200] displayId=0 userId=0\n"
            + " configuration={1.0 ...}\n"
            + "  taskId=6007: com.termux/com.termux.app.TermuxActivity bounds=[0,0][1920,1200] userId=0 visible=true\n"
            + "\n"
            + "RootTask id=7001 bounds=[0,0][1920,1080] displayId=15 userId=0\n"
            + "  taskId=7001: com.android.chrome/com.google.android.apps.chrome.Main bounds=[0,0][1920,1080]\n";

    @Test public void lêMouseBruto() {
        String list = "add device 3: /dev/input/event6\n  name:     \"BT5.2 Mouse Keyboard\"\n"
                + "add device 4: /dev/input/event5\n  name:     \"BT5.2 Mouse\"\n    REL (0002): REL_X   REL_Y\n";
        assertEquals(java.util.Collections.singleton("/dev/input/event5"), RawMouse.mouseNodes(list));
        RawMouse.State s = new RawMouse.State();
        s.line("/dev/input/event5: EV_REL       REL_X                fffffffd");
        s.line("/dev/input/event5: EV_REL       REL_Y                00000004");
        s.line("/dev/input/event5: EV_KEY       BTN_LEFT             DOWN"); // como o getevent -l escreve
        s.line("/dev/input/event5: EV_KEY       BTN_RIGHT            UP");
        s.line("/dev/input/event5: EV_MSC       MSC_SCAN             ???");     // ignorada, sem quebrar
        org.junit.Assert.assertTrue(s.line("/dev/input/event5: EV_SYN       SYN_REPORT           00000000"));
        assertEquals(-3, s.dx);
        assertEquals(4, s.dy);
        assertEquals(1, s.pressed);  // MotionEvent.BUTTON_PRIMARY
        assertEquals(2, s.released); // MotionEvent.BUTTON_SECONDARY
    }

    @Test public void appsAbertosPorTela() {
        String list = "RootTask id=5 bounds=[0,0][1,1] displayId=0 userId=0\n"
                + "  taskId=5: com.android.chrome/com.google.Main bounds=[0,0][1,1]\n"
                + "RootTask id=6 bounds=[0,0][1,1] displayId=16 userId=0\n"
                + "  taskId=6: com.termux/.app.TermuxActivity bounds=[0,0][1,1]\n"
                + "RootTask id=2 bounds=[0,0][1,1] displayId=0 userId=0\n"
                + "  taskId=3: unknown bounds=[0,0][1,1]\n"
                + "  taskId=7: com.android.chrome/com.google.Other bounds=[0,0][1,1]\n";
        assertEquals(java.util.Collections.singletonList("com.android.chrome"), Desk.running(list, 0));
        assertEquals(java.util.Collections.singletonList("com.termux"), Desk.running(list, 16));
    }

    @Test public void bordaDeVoltaAoTablet() {
        // monitor à direita: o tablet fica à esquerda, voltar = passar de x 0
        assertEquals(3f, Desk.overEdge(Desk.RIGHT, 2, 500, -5, 0, 1920, 1080), 0);
        assertEquals(-7f, Desk.overEdge(Desk.RIGHT, 2, 500, 5, 0, 1920, 1080), 0);
        // monitor acima: o tablet fica embaixo, voltar = passar de y 1079
        assertEquals(1f, Desk.overEdge(Desk.TOP, 900, 1078, 0, 2, 1920, 1080), 0);
        assertEquals(1f, Desk.overEdge(Desk.LEFT, 1918, 9, 2, 0, 1920, 1080), 0);
        assertEquals(4f, Desk.overEdge(Desk.BOTTOM, 9, 1, 0, -5, 1920, 1080), 0);
    }

    @Test public void moveTarefaDoTabletParaODesk() {
        assertEquals("6007", Desk.taskOf(LIST, "com.termux", 15, false));
        assertNull(Desk.taskOf(LIST, "com.android.chrome", 15, false)); // já está no desk
        assertEquals("7001", Desk.taskOf(LIST, "com.android.chrome", 15, true));
        assertNull(Desk.taskOf(LIST, "com.termux.x11", 15, false));     // não está aberto
    }
}
