package com.telaponte;

import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Wi-Fi pelo Shizuku (como shell, que tem NETWORK_SETTINGS): listar, conectar e esquecer redes sem abrir o Android. */
final class Wifi {
    static final class Net {
        final String ssid;
        final int rssi;
        final boolean secure;
        Net(String ssid, int rssi, boolean secure) { this.ssid = ssid; this.rssi = rssi; this.secure = secure; }
        /** 0 a 4 barras. */
        int bars() { return rssi >= -55 ? 4 : rssi >= -65 ? 3 : rssi >= -75 ? 2 : rssi >= -85 ? 1 : 0; }
    }

    private static final Pattern SCAN = Pattern.compile("^\\s*([0-9a-f]{2}(?::[0-9a-f]{2}){5})\\s+\\d+\\s+(-?\\d+)\\s+\\S+\\s+(.*?)\\s*(\\[.*)?$");
    private static final Pattern SAVED = Pattern.compile("^(\\d+)\\s+(.+?)\\s+(wpa2-psk|wpa3-sae\\^?|open|owe|wep|wpa2-eap|wpa3-eap|\\S+)\\s*$");
    private static final Pattern CONNECTED = Pattern.compile("Wifi is connected to \"(.*)\"");

    /** "cmd wifi list-scan-results" → redes com nome, a mais forte de cada nome, da mais forte para a mais fraca. */
    static List<Net> parseScan(String out) {
        Map<String, Net> best = new LinkedHashMap<>();
        for (String line : out.split("\n")) {
            Matcher m = SCAN.matcher(line);
            if (!m.find()) continue;
            String ssid = m.group(3).trim();
            if (ssid.isEmpty()) continue; // rede oculta
            int rssi = Integer.parseInt(m.group(2));
            String flags = m.group(4) == null ? "" : m.group(4);
            Net old = best.get(ssid);
            if (old == null || rssi > old.rssi) best.put(ssid, new Net(ssid, rssi, flags.contains("PSK") || flags.contains("SAE") || flags.contains("EAP") || flags.contains("WEP")));
        }
        List<Net> l = new ArrayList<>(best.values());
        l.sort((a, b) -> b.rssi - a.rssi);
        return l;
    }

    /** "cmd wifi list-networks" → nome da rede salva → id. */
    static Map<String, Integer> parseSaved(String out) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (String line : out.split("\n")) {
            Matcher x = SAVED.matcher(line.trim());
            if (x.find() && !line.startsWith("Network Id")) m.put(x.group(2).trim(), Integer.parseInt(x.group(1)));
        }
        return m;
    }

    /** "cmd wifi status" → nome da rede conectada, ou null. */
    static String connected(String status) {
        Matcher m = CONNECTED.matcher(status);
        return m.find() ? m.group(1) : null;
    }

    static boolean enabled(String status) { return status.contains("Wifi is enabled"); }

    /** Varre e devolve {status, lista, salvas}. Bloqueia ~2 s: chamar fora da thread da tela. */
    static Object[] scan() {
        String status = Shell.sh("cmd wifi status");
        if (!enabled(status)) return new Object[]{status, new ArrayList<Net>(), new LinkedHashMap<String, Integer>()};
        Shell.sh("cmd wifi start-scan");
        try { Thread.sleep(1800); } catch (InterruptedException ignored) {}
        return new Object[]{status, parseScan(Shell.sh("cmd wifi list-scan-results")), parseSaved(Shell.sh("cmd wifi list-networks"))};
    }

    /** Conecta numa rede salva (netId ≥ 0) ou numa nova com senha (vazia = aberta). Fora da thread da tela. */
    @SuppressWarnings("deprecation")
    static void connect(String ssid, String pass, int netId) throws Exception {
        Object wm = Shell.service("android.net.wifi.IWifiManager", "wifi");
        android.net.wifi.WifiConfiguration c = null;
        if (netId < 0) {
            c = new android.net.wifi.WifiConfiguration();
            c.SSID = "\"" + ssid + "\"";
            if (pass.isEmpty()) c.setSecurityParams(android.net.wifi.WifiConfiguration.SECURITY_TYPE_OPEN);
            else {
                c.setSecurityParams(android.net.wifi.WifiConfiguration.SECURITY_TYPE_PSK);
                c.preSharedKey = "\"" + pass + "\"";
            }
        }
        // o sistema exige um ouvinte; um Binder vazio basta (não precisamos da resposta)
        Object listener = Class.forName("android.net.wifi.IActionListener$Stub")
                .getMethod("asInterface", IBinder.class).invoke(null, new Binder());
        for (java.lang.reflect.Method m : wm.getClass().getMethods()) { // a assinatura muda entre versões e ROMs
            if (!m.getName().equals("connect")) continue;
            Class<?>[] t = m.getParameterTypes();
            Object[] args = new Object[t.length];
            for (int i = 0; i < t.length; i++) {
                if (t[i] == int.class) args[i] = netId;
                else if (t[i] == String.class) args[i] = "com.android.shell";
                else if (t[i] == Bundle.class) args[i] = new Bundle();
                else if (t[i].isInstance(listener)) args[i] = listener;
                else if (t[i] == android.net.wifi.WifiConfiguration.class) args[i] = c;
                else if (t[i] == boolean.class) args[i] = false;
            }
            android.util.Log.i(Desk.TAG, "wifi connect" + java.util.Arrays.toString(t));
            m.invoke(wm, args);
            return;
        }
        throw new IllegalStateException("sem connect no IWifiManager");
    }
}
