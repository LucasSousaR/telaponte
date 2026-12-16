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
