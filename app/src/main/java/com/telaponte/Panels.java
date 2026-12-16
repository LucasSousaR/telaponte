package com.telaponte;

import android.app.Notification;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.provider.Settings;
import android.service.notification.StatusBarNotification;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.List;
import java.util.Map;

/**
 * Painéis da bandeja, como os do Windows 11: volume, Wi-Fi, Bluetooth, calendário e central de notificações.
 * Abrem por cima da barra, na tela onde foi o clique, e fecham ao clicar fora. Nada abre as telas do Android.
 */
final class Panels {
    static final int TEXT = 0xFFF2F4F8, DIM = 0xFFA6ABB5, TILE = 0x1FFFFFFF, TILE_ON = 0xFF3D5AFE;

    private Panels() {}

    // ---------- volume ----------

    static void volume(Desk.Screen s) {
        LinearLayout l = column(s);
        l.addView(title(s, "Volume"));
        AudioManager am = s.ui.getSystemService(AudioManager.class);
        l.addView(stream(s, am, R.drawable.ic_volume, "Mídia", AudioManager.STREAM_MUSIC));
        l.addView(stream(s, am, R.drawable.ic_notif, "Toque e notificações", AudioManager.STREAM_RING));
        l.addView(stream(s, am, R.drawable.ic_info, "Alarmes", AudioManager.STREAM_ALARM));
        s.flyout(l, 360, false);
    }

    private static View stream(Desk.Screen s, AudioManager am, int ic, String name, int stream) {
        LinearLayout box = new LinearLayout(s.ui);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, s.px(6), 0, s.px(4));
        TextView t = text(s, name, 12, DIM);
        t.setPadding(s.px(4), 0, 0, 0);
        box.addView(t);
        LinearLayout r = new LinearLayout(s.ui);
        r.setGravity(Gravity.CENTER_VERTICAL);
        int max = am.getStreamMaxVolume(stream);
        ImageView mute = s.button(ic, 20, null);
        r.addView(mute);
        SeekBar bar = new SeekBar(s.ui);
        bar.setMax(max);
        bar.setProgress(am.getStreamVolume(stream));
        TextView val = text(s, pct(am.getStreamVolume(stream), max), 13, TEXT);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) {
                if (user) am.setStreamVolume(stream, v, 0);
                val.setText(pct(v, max));
            }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {}
        });
        mute.setOnClickListener(v -> { am.setStreamVolume(stream, 0, 0); bar.setProgress(0); val.setText(pct(0, max)); });
        r.addView(bar, new LinearLayout.LayoutParams(0, s.px(40), 1));
        r.addView(val, new LinearLayout.LayoutParams(s.px(44), ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(r);
        return box;
    }

    private static String pct(int v, int max) { return Math.round(v * 100f / Math.max(1, max)) + "%"; }

    // ---------- Wi-Fi ----------

    static void wifi(Desk.Screen s) {
        LinearLayout l = column(s);
        LinearLayout head = row(s);
        head.addView(title(s, "Wi-Fi"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        android.widget.Switch sw = new android.widget.Switch(s.ui);
        head.addView(sw);
        l.addView(head);
        TextView state = text(s, "Procurando redes…", 13, DIM);
        state.setPadding(s.px(4), s.px(4), 0, s.px(6));
        l.addView(state);
        LinearLayout list = new LinearLayout(s.ui);
        list.setOrientation(LinearLayout.VERTICAL);
        android.widget.ScrollView sc = new android.widget.ScrollView(s.ui);
        sc.addView(list);
        l.addView(sc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, s.px(330)));
        l.addView(link(s, "Mais configurações de Wi-Fi", () -> s.settings(5)));
        s.flyout(l, 380, true); // com campo de senha: precisa receber teclado

        Runnable[] load = new Runnable[1];
        load[0] = () -> {
            if (!Shell.ok()) { state.setText("Precisa do Shizuku ativo"); return; }
            state.setText("Procurando redes…");
            new Thread(() -> {
                Object[] r = Wifi.scan();
                String status = (String) r[0];
                @SuppressWarnings("unchecked") List<Wifi.Net> nets = (List<Wifi.Net>) r[1];
                @SuppressWarnings("unchecked") Map<String, Integer> saved = (Map<String, Integer>) r[2];
                String cur = Wifi.connected(status);
                list.post(() -> {
                    sw.setChecked(Wifi.enabled(status));
                    state.setText(!Wifi.enabled(status) ? "Wi-Fi desligado" : cur != null ? "Conectado a " + cur : "Não conectado");
                    list.removeAllViews();
                    for (Wifi.Net n : nets) list.addView(network(s, n, n.ssid.equals(cur), saved.get(n.ssid), load[0]));
                });
            }).start();
        };
        sw.setOnClickListener(v -> {
            Desk.sh("svc wifi " + (sw.isChecked() ? "enable" : "disable"));
            list.removeAllViews();
            list.postDelayed(load[0], 2500);
        });
        load[0].run();
    }

    private static View network(Desk.Screen s, Wifi.Net n, boolean on, Integer savedId, Runnable reload) {
        LinearLayout box = new LinearLayout(s.ui);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(s.px(8), s.px(8), s.px(8), s.px(8));
        s.hover(box);
        if (on) box.setBackground(s.round(0x26FFFFFF, 8));
        LinearLayout r = row(s);
        ImageView i = new ImageView(s.ui);
        i.setImageResource(R.drawable.ic_wifi);
        i.setAlpha(0.35f + n.bars() * 0.16f); // sinal mais forte, ícone mais forte
        r.addView(i, new LinearLayout.LayoutParams(s.px(20), s.px(20)));
        LinearLayout txt = new LinearLayout(s.ui);
        txt.setOrientation(LinearLayout.VERTICAL);
        txt.setPadding(s.px(12), 0, 0, 0);
        txt.addView(text(s, n.ssid, 14, TEXT));
        txt.addView(text(s, on ? "Conectado" : savedId != null ? "Salva" : n.secure ? "Protegida" : "Aberta", 12, DIM));
        r.addView(txt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        box.addView(r);
        box.setOnClickListener(v -> {
            if (on) return;
            if (savedId != null || !n.secure) { join(s, n.ssid, "", savedId == null ? -1 : savedId, reload); return; }
            if (box.getChildCount() > 1) return; // já pedindo senha
            LinearLayout ask = row(s);
            ask.setPadding(s.px(32), s.px(8), 0, 0);
            EditText pass = new EditText(s.ui);
            pass.setHint("Senha da rede");
            pass.setSingleLine();
            pass.setTextColor(TEXT);
            pass.setHintTextColor(DIM);
            pass.setTextSize(14);
            pass.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
            ask.addView(pass, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView go = pill(s, "Conectar", TILE_ON);
            go.setOnClickListener(x -> join(s, n.ssid, pass.getText().toString(), -1, reload));
            pass.setOnEditorActionListener((x, a, e) -> { join(s, n.ssid, pass.getText().toString(), -1, reload); return true; });
            ask.addView(go);
            box.addView(ask);
            pass.requestFocus();
        });
        return box;
    }

    private static void join(Desk.Screen s, String ssid, String pass, int id, Runnable reload) {
        new Thread(() -> {
            try {
                Wifi.connect(ssid, pass, id);
            } catch (Exception e) {
                android.util.Log.w(Desk.TAG, "wifi " + ssid, e);
                s.toast("Não deu para conectar em " + ssid);
            }
        }).start();
        s.toast("Conectando a " + ssid + "…");
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(reload, 5000);
    }

    // ---------- Bluetooth ----------

    static void bluetooth(Desk.Screen s) {
        LinearLayout l = column(s);
        LinearLayout head = row(s);
        head.addView(title(s, "Bluetooth"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        android.widget.Switch sw = new android.widget.Switch(s.ui);
        android.bluetooth.BluetoothAdapter bt = s.ui.getSystemService(android.bluetooth.BluetoothManager.class).getAdapter();
        sw.setChecked(bt != null && bt.isEnabled());
        sw.setOnClickListener(v -> Desk.sh("svc bluetooth " + (sw.isChecked() ? "enable" : "disable")));
        head.addView(sw);
        l.addView(head);
        LinearLayout list = new LinearLayout(s.ui);
        list.setOrientation(LinearLayout.VERTICAL);
        l.addView(list);
        l.addView(link(s, "Mais configurações de Bluetooth", () -> s.settings(6)));
        s.flyout(l, 360, false);
        new Thread(() -> {
            List<String[]> devs = bonded(Shell.ok() ? Shell.sh("dumpsys bluetooth_manager") : "");
            java.util.Set<String> live = inputNames(s);
            list.post(() -> {
                if (devs.isEmpty()) list.addView(text(s, Shell.ok() ? "Nenhum aparelho pareado" : "Precisa do Shizuku ativo", 13, DIM));
                for (String[] d : devs) {
                    LinearLayout r = row(s);
                    r.setPadding(s.px(8), s.px(8), s.px(8), s.px(8));
                    ImageView i = new ImageView(s.ui);
                    String low = d[1].toLowerCase(java.util.Locale.ROOT);
                    i.setImageResource(low.contains("mouse") ? R.drawable.ic_mouse : low.contains("keyboard") || low.contains("teclado") ? R.drawable.ic_keyboard : R.drawable.ic_bluetooth);
                    r.addView(i, new LinearLayout.LayoutParams(s.px(20), s.px(20)));
                    LinearLayout txt = new LinearLayout(s.ui);
                    txt.setOrientation(LinearLayout.VERTICAL);
                    txt.setPadding(s.px(12), 0, 0, 0);
                    txt.addView(text(s, d[1], 14, TEXT));
                    txt.addView(text(s, live.contains(d[1]) ? "Conectado" : "Pareado", 12, live.contains(d[1]) ? 0xFF7FD69B : DIM));
                    r.addView(txt);
                    list.addView(r);
                }
            });
        }).start();
    }

    /** "dumpsys bluetooth_manager" → aparelhos pareados {endereço, nome}. */
    static List<String[]> bonded(String dump) {
        List<String[]> l = new java.util.ArrayList<>();
        boolean in = false;
        for (String line : dump.split("\n")) {
            if (line.trim().startsWith("Bonded devices:")) { in = true; continue; }
            if (!in) continue;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\s+([0-9A-F:]{17})\\s+\\[[^]]*]\\s+(.+)$").matcher(line);
            if (!m.find()) break;
            l.add(new String[]{m.group(1), m.group(2).trim()});
        }
        return l;
    }

    private static java.util.Set<String> inputNames(Desk.Screen s) {
        java.util.Set<String> n = new java.util.HashSet<>();
        android.hardware.input.InputManager im = s.ui.getSystemService(android.hardware.input.InputManager.class);
        for (int id : im.getInputDeviceIds()) {
            android.view.InputDevice d = im.getInputDevice(id);
            if (d != null && d.isExternal()) n.add(d.getName());
        }
        return n;
    }

    // ---------- calendário ----------

    static void calendar(Desk.Screen s) {
        LinearLayout l = column(s);
        java.util.Date now = new java.util.Date();
        java.util.Locale br = new java.util.Locale("pt", "BR");
        TextView big = text(s, new java.text.SimpleDateFormat("HH:mm", br).format(now), 34, TEXT);
        l.addView(big);
        TextView day = text(s, new java.text.SimpleDateFormat("EEEE, d 'de' MMMM 'de' yyyy", br).format(now), 14, DIM);
        day.setPadding(0, 0, 0, s.px(8));
        l.addView(day);
        android.widget.CalendarView cal = new android.widget.CalendarView(new android.view.ContextThemeWrapper(s.ui, android.R.style.Theme_Material));
        l.addView(cal, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, s.px(320)));
        s.flyout(l, 360, false);
    }

    // ---------- central de notificações ----------

    static void notifications(Desk.Screen s) {
        LinearLayout l = column(s);
        LinearLayout tiles = new LinearLayout(s.ui); // atalhos rápidos, como no Windows 11
        android.net.wifi.WifiManager wm = s.ui.getSystemService(android.net.wifi.WifiManager.class);
        android.bluetooth.BluetoothAdapter bt = s.ui.getSystemService(android.bluetooth.BluetoothManager.class).getAdapter();
        boolean wifiOn = false;
        try { wifiOn = wm.isWifiEnabled(); } catch (Exception ignored) {}
        boolean plane = Settings.Global.getInt(s.ui.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) == 1;
        tiles.addView(tile(s, R.drawable.ic_wifi, "Wi-Fi", wifiOn, on -> Desk.sh("svc wifi " + (on ? "enable" : "disable")), () -> wifi(s)));
        tiles.addView(tile(s, R.drawable.ic_bluetooth, "Bluetooth", bt != null && bt.isEnabled(),
                on -> Desk.sh("svc bluetooth " + (on ? "enable" : "disable")), () -> bluetooth(s)));
        tiles.addView(tile(s, R.drawable.ic_status, "Modo avião", plane,
                on -> Desk.sh("cmd connectivity airplane-mode " + (on ? "enable" : "disable")), null));
        tiles.addView(tile(s, R.drawable.ic_settings, "Configurações", false, null, () -> s.settings(0)));
        l.addView(tiles);

        LinearLayout bri = row(s); // brilho
        bri.setPadding(0, s.px(10), 0, s.px(4));
        bri.addView(s.button(R.drawable.ic_status, 18, null));
        SeekBar sb = new SeekBar(s.ui);
        sb.setMax(255);
        sb.setProgress(Settings.System.getInt(s.ui.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean u) {}
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {
                Desk.sh("settings put system screen_brightness_mode 0; settings put system screen_brightness " + Math.max(1, b.getProgress()));
            }
        });
        bri.addView(sb, new LinearLayout.LayoutParams(0, s.px(40), 1));
        l.addView(bri);
        AudioManager am = s.ui.getSystemService(AudioManager.class);
        l.addView(stream(s, am, R.drawable.ic_volume, "Volume", AudioManager.STREAM_MUSIC));

        LinearLayout head = row(s);
        head.setPadding(0, s.px(12), 0, s.px(4));
        head.addView(title(s, "Notificações"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout list = new LinearLayout(s.ui);
        list.setOrientation(LinearLayout.VERTICAL);
        android.widget.ScrollView sc = new android.widget.ScrollView(s.ui);
        sc.addView(list);
        if (Notifs.instance != null) {
            TextView clear = pill(s, "Limpar tudo", TILE);
            clear.setOnClickListener(v -> { Notifs n = Notifs.instance; if (n != null) n.cancelAllNotifications(); });
            head.addView(clear);
        }
        l.addView(head);
        l.addView(sc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.min(s.px(360), s.sh / 2)));
        Runnable fill = () -> fillNotifs(s, list);
        fill.run();
        Notifs.changed = fill;
        s.flyout(l, 400, false);
    }

    private static void fillNotifs(Desk.Screen s, LinearLayout list) {
        list.removeAllViews();
        if (Notifs.instance == null) { // liberação única: o Android só permite pela tela dele
            // o Android bloqueia ("configuração restrita") o acesso a notificações de apps instalados fora da loja;
            // só o usuário desbloqueia, nas informações do app. São dois passos, uma vez só.
            TextView a1 = pill(s, "Abrir Informações do app", TILE_ON);
            a1.setOnClickListener(v -> s.open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + s.ui.getPackageName()))));
            TextView a2 = pill(s, "Abrir Acesso a notificações", TILE_ON);
            a2.setOnClickListener(v -> s.open(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
            for (View v : new View[]{
                    text(s, "Para as notificações aparecerem aqui, libere o acesso (uma vez só):", 13, DIM),
                    text(s, "1. Em Informações do app, toque em ⋮ (canto de cima) e em \"Permitir configurações restritas\".", 13, DIM), a1,
                    text(s, "2. Ligue o TelaPonte em Acesso a notificações.", 13, DIM), a2}) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = s.px(8);
                list.addView(v, lp);
            }
            return;
        }
        List<StatusBarNotification> all = Notifs.list();
        if (all.isEmpty()) list.addView(text(s, "Nenhuma notificação", 13, DIM));
        android.content.pm.PackageManager pm = s.ui.getPackageManager();
        for (StatusBarNotification n : all) {
            Notification no = n.getNotification();
            LinearLayout card = new LinearLayout(s.ui);
            card.setGravity(Gravity.TOP);
            card.setPadding(s.px(12), s.px(10), s.px(6), s.px(10));
            card.setBackground(s.round(TILE, 8));
            ImageView i = new ImageView(s.ui);
            Drawable d = null;
            try { d = pm.getApplicationIcon(n.getPackageName()); } catch (Exception ignored) {}
            i.setImageDrawable(d);
            card.addView(i, new LinearLayout.LayoutParams(s.px(28), s.px(28)));
            LinearLayout txt = new LinearLayout(s.ui);
            txt.setOrientation(LinearLayout.VERTICAL);
            txt.setPadding(s.px(12), 0, s.px(4), 0);
            CharSequence app = n.getPackageName();
            try { app = pm.getApplicationLabel(pm.getApplicationInfo(n.getPackageName(), 0)); } catch (Exception ignored) {}
            txt.addView(text(s, app + "  ·  " + android.text.format.DateFormat.format("HH:mm", n.getPostTime()), 11, DIM));
            CharSequence t = no.extras.getCharSequence(Notification.EXTRA_TITLE), b = no.extras.getCharSequence(Notification.EXTRA_TEXT);
            if (t != null) txt.addView(text(s, t.toString(), 14, TEXT));
            if (b != null) { TextView bt = text(s, b.toString(), 13, DIM); bt.setMaxLines(3); txt.addView(bt); }
            card.addView(txt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (n.isClearable()) {
                ImageView x = s.button(R.drawable.ic_close, 14, v -> { Notifs k = Notifs.instance; if (k != null) k.cancelNotification(n.getKey()); });
                card.addView(x, new LinearLayout.LayoutParams(s.px(28), s.px(28)));
            }
            card.setOnClickListener(v -> {
                try { if (no.contentIntent != null) no.contentIntent.send(); } catch (Exception ignored) {}
                s.closeFly();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = s.px(6);
            list.addView(card, lp);
        }
    }

    /** Botão quadrado de atalho rápido: clique liga/desliga; o "›" abre o painel completo. */
    private static View tile(Desk.Screen s, int ic, String name, boolean on, java.util.function.Consumer<Boolean> toggle, Runnable more) {
        LinearLayout t = new LinearLayout(s.ui);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        t.setPadding(s.px(4), s.px(10), s.px(4), s.px(8));
        boolean[] st = {on};
        t.setBackground(s.round(on ? TILE_ON : TILE, 8));
        ImageView i = new ImageView(s.ui);
        i.setImageResource(ic);
        t.addView(i, new LinearLayout.LayoutParams(s.px(20), s.px(20)));
        TextView l = text(s, name, 11, TEXT);
        l.setPadding(0, s.px(6), 0, 0);
        l.setSingleLine();
        t.addView(l);
        t.setOnClickListener(v -> {
            if (toggle == null) { if (more != null) more.run(); return; }
            st[0] = !st[0];
            t.setBackground(s.round(st[0] ? TILE_ON : TILE, 8));
            toggle.accept(st[0]);
        });
        if (more != null && toggle != null) t.setOnLongClickListener(v -> { more.run(); return true; });
        if (more != null && toggle != null) t.setOnContextClickListener(v -> { more.run(); return true; });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        lp.rightMargin = s.px(6);
        t.setLayoutParams(lp);
        return t;
    }

    // ---------- peças ----------

    private static LinearLayout column(Desk.Screen s) {
        LinearLayout l = new LinearLayout(s.ui);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private static LinearLayout row(Desk.Screen s) {
        LinearLayout l = new LinearLayout(s.ui);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static TextView text(Desk.Screen s, String str, float size, int color) {
        TextView t = new TextView(s.ui);
        t.setText(str);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private static TextView title(Desk.Screen s, String str) {
        TextView t = text(s, str, 16, TEXT);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setPadding(s.px(4), 0, 0, s.px(4));
        return t;
    }

    private static TextView pill(Desk.Screen s, String str, int color) {
        TextView t = text(s, str, 13, TEXT);
        t.setPadding(s.px(14), s.px(7), s.px(14), s.px(7));
        t.setBackground(s.round(color, 16));
        return t;
    }

    private static View link(Desk.Screen s, String str, Runnable go) {
        TextView t = text(s, str + "  ›", 13, 0xFF8AB4FF);
        t.setPadding(s.px(6), s.px(12), s.px(6), s.px(4));
        t.setOnClickListener(v -> { s.closeFly(); go.run(); });
        return t;
    }
}
