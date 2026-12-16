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
    @Test public void coresDoEstilo() {
        assertEquals(0xFF000000, Style.argb(100, 0x000000));
        assertEquals(0x80123456, Style.argb(50, 0x123456));   // 50% → 0x80
        assertEquals(0x00FFFFFF, Style.argb(-5, 0xFFFFFF));   // fora da faixa: limita
        assertEquals(0x808080, Style.mix(0x000000, 0xFFFFFF, 0.5f));
        assertEquals(0x0000FF, Style.mix(0xFF0000, 0x0000FF, 1f));
    }
    @Test public void redesWifi() {
        String scan = "    BSSID              Frequency      RSSI           Age(sec)     SSID                                 Flags\n"
                + "  ae:a7:f1:c0:b2:e2       5765        -97              0,387                                      [WPA2-PSK-CCMP][ESS]\n"
                + "  78:c5:7d:98:d1:d2       5220        -70              0,130    Wanderson 5G                      [WPA2-PSK-CCMP][RSN-PSK+SAE-CCMP][ESS]\n"
                + "  38:6b:1c:35:6a:fc       2462        -51              0,130    MERCUSYS_6AFC                     [WPA-PSK-CCMP][ESS]\n"
                + "  38:6b:1c:35:6a:fd       2462        -80              0,130    MERCUSYS_6AFC                     [WPA-PSK-CCMP][ESS]\n"
                + "  11:22:33:44:55:66       2412        -60              0,1      Cafe Livre                        [ESS]\n";
        java.util.List<Wifi.Net> l = Wifi.parseScan(scan);
        assertEquals(3, l.size());                 // oculta fora, repetida uma vez só
        assertEquals("MERCUSYS_6AFC", l.get(0).ssid); // mais forte primeiro
        assertEquals(-51, l.get(0).rssi);
        assertEquals("Wanderson 5G", l.get(2).ssid);
        assertEquals(false, l.get(1).secure);      // Cafe Livre é aberta
        java.util.Map<String, Integer> saved = Wifi.parseSaved("Network Id      SSID                         Security type\n"
                + "0            ANGELA CUNHA                     wpa2-psk\n6            Wanderson 5G                     wpa3-sae^\n");
        assertEquals(Integer.valueOf(6), saved.get("Wanderson 5G"));
        assertEquals(Integer.valueOf(0), saved.get("ANGELA CUNHA"));
        assertEquals("Wanderson 5G", Wifi.connected("Wifi is enabled\nWifi is connected to \"Wanderson 5G\"\nWifiInfo: x"));
    }
}
