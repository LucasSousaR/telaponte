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

    @Test public void moveTarefaDoTabletParaODesk() {
        assertEquals("6007", Desk.taskOf(LIST, "com.termux", 15, false));
        assertNull(Desk.taskOf(LIST, "com.android.chrome", 15, false)); // já está no desk
        assertEquals("7001", Desk.taskOf(LIST, "com.android.chrome", 15, true));
        assertNull(Desk.taskOf(LIST, "com.termux.x11", 15, false));     // não está aberto
    }
}
