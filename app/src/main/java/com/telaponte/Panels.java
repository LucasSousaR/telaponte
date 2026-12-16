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

    // ---------- modelo aprovado (Windows 11): configurações rápidas e central de notificações ----------

    static final int ACCENT = 0xFF4AA3FF, ON_FG = 0xFF08121F, CARD = 0x0FFFFFFF, LINE = 0x14FFFFFF;

    /** Grupo Wi-Fi / volume / bateria da barra: botões 3x2, brilho, volume e rodapé com a bateria. */
    static void quick(Desk.Screen s) {
        LinearLayout l = column(s);
        android.net.wifi.WifiManager wm = s.ui.getSystemService(android.net.wifi.WifiManager.class);
        android.bluetooth.BluetoothAdapter bt = s.ui.getSystemService(android.bluetooth.BluetoothManager.class).getAdapter();
        boolean wifiOn = false;
        try { wifiOn = wm.isWifiEnabled(); } catch (Exception ignored) {}
        String ssid = null;
        try {
            android.net.wifi.WifiInfo wi = wm.getConnectionInfo();
            if (wi != null && wi.getSSID() != null && !wi.getSSID().contains("unknown")) ssid = wi.getSSID().replace("\"", "");
        } catch (Exception ignored) {}
        android.content.ContentResolver cr = s.ui.getContentResolver();
        boolean plane = Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON, 0) == 1;
        boolean saver = s.ui.getSystemService(android.os.PowerManager.class).isPowerSaveMode();
        boolean dnd = s.ui.getSystemService(android.app.NotificationManager.class).getCurrentInterruptionFilter()
                > android.app.NotificationManager.INTERRUPTION_FILTER_ALL;

        android.widget.GridLayout g = new android.widget.GridLayout(s.ui);
        g.setColumnCount(3);
        g.setPadding(s.px(16), s.px(18), s.px(16), s.px(6));
        View wt = qtile(s, R.drawable.ic_wifi, ssid != null ? ssid : "Wi-Fi", wifiOn,
                on -> Desk.sh("svc wifi " + (on ? "enable" : "disable")), () -> wifi(s));
        g.addView(wt);
        if (ssid == null && Shell.ok()) new Thread(() -> { // o Android só dá o nome da rede com localização; o shell dá
            String name = Wifi.connected(Shell.sh("cmd wifi status"));
            if (name != null) wt.post(() -> ((TextView) ((LinearLayout) wt).getChildAt(1)).setText(name));
        }).start();
        g.addView(qtile(s, R.drawable.ic_bluetooth, "Bluetooth", bt != null && bt.isEnabled(),
                on -> Desk.sh("svc bluetooth " + (on ? "enable" : "disable")), () -> bluetooth(s)));
        g.addView(qtile(s, R.drawable.ic_plane, "Modo avião", plane,
                on -> Desk.sh("cmd connectivity airplane-mode " + (on ? "enable" : "disable")), null));
        g.addView(qtile(s, R.drawable.ic_saver, "Economia", saver,
                on -> Desk.sh("cmd power set-mode " + (on ? 1 : 0)), null));
        g.addView(qtile(s, R.drawable.ic_moon, "Não perturbe", dnd,
                on -> Desk.sh("cmd notification set_dnd " + (on ? "priority" : "off")), null));
        g.addView(qtile(s, R.drawable.ic_monitor, "Modo desktop", SendService.desk, null, () -> s.settings(2)));
        l.addView(g);

        LinearLayout sliders = column(s);
        sliders.setPadding(s.px(18), s.px(4), s.px(12), s.px(12));
        SeekBar br = slider(s, sliders, R.drawable.ic_sun, 255,
                Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128), null);
        br.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean u) {}
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {
                Desk.sh("settings put system screen_brightness_mode 0; settings put system screen_brightness " + Math.max(1, b.getProgress()));
            }
        });
        AudioManager am = s.ui.getSystemService(AudioManager.class);
        SeekBar vol = slider(s, sliders, R.drawable.ic_volume, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
                am.getStreamVolume(AudioManager.STREAM_MUSIC), () -> volume(s));
        vol.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean u) { if (u) am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0); }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {}
        });
        l.addView(sliders);

        LinearLayout foot = row(s); // rodapé mais escuro: bateria, editar, configurações
        foot.setPadding(s.px(18), s.px(6), s.px(8), s.px(6));
        foot.setBackgroundColor(0x2E000000);
        Intent bat = s.ui.registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int lvl = bat == null ? 0 : bat.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, 0) * 100
                / Math.max(1, bat.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100));
        boolean chg = bat != null && bat.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0;
        BatteryIcon bi = new BatteryIcon(s.ui);
        bi.set(lvl, chg);
        foot.addView(bi, new LinearLayout.LayoutParams(s.px(24), s.px(14)));
        TextView bt2 = text(s, lvl + "%" + (chg ? " · carregando" : ""), 12, TEXT);
        bt2.setPadding(s.px(8), 0, 0, 0);
        foot.addView(bt2, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        foot.addView(s.button(R.drawable.ic_edit, 16, v -> { s.closeFly(); s.settings(1); }));
        foot.addView(s.button(R.drawable.ic_settings, 16, v -> { s.closeFly(); s.settings(0); }));
        l.addView(foot);
        s.flyout(l, 364, false, false);
    }

    /** Botão do modelo: quadrado arredondado com ícone (azul se ligado), "›" separado se abre uma lista; nome embaixo. */
    private static View qtile(Desk.Screen s, int ic, String name, boolean on, java.util.function.Consumer<Boolean> toggle, Runnable more) {
        LinearLayout cell = column(s);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout b = row(s);
        boolean[] st = {on};
        ImageView i = new ImageView(s.ui);
        i.setImageResource(ic);
        ImageView arrow = new ImageView(s.ui);
        arrow.setImageResource(R.drawable.ic_go);
        View split = new View(s.ui);
        Runnable paint = () -> {
            android.graphics.drawable.GradientDrawable d = s.round(st[0] ? ACCENT : CARD, 6);
            d.setStroke(Math.max(1, s.px(1)), st[0] ? ACCENT : LINE);
            b.setBackground(d);
            int fg = st[0] ? ON_FG : TEXT;
            i.setColorFilter(fg);
            arrow.setColorFilter(fg);
            split.setBackgroundColor(st[0] ? 0x40081218 : 0x1AFFFFFF);
        };
        paint.run();
        LinearLayout main = row(s);
        main.setGravity(Gravity.CENTER);
        main.addView(i, new LinearLayout.LayoutParams(s.px(18), s.px(18)));
        b.addView(main, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        main.setOnClickListener(v -> {
            if (toggle == null) { if (more != null) { s.closeFly(); more.run(); } return; }
            st[0] = !st[0];
            paint.run();
            toggle.accept(st[0]);
        });
        if (more != null && toggle != null) {
            b.addView(split, new LinearLayout.LayoutParams(Math.max(1, s.px(1)), ViewGroup.LayoutParams.MATCH_PARENT));
            LinearLayout m = row(s);
            m.setGravity(Gravity.CENTER);
            m.addView(arrow, new LinearLayout.LayoutParams(s.px(12), s.px(12)));
            m.setOnClickListener(v -> { s.closeFly(); more.run(); });
            b.addView(m, new LinearLayout.LayoutParams(s.px(30), ViewGroup.LayoutParams.MATCH_PARENT));
        }
        cell.addView(b, new LinearLayout.LayoutParams(s.px(100), s.px(48)));
        TextView t = text(s, name, 12, 0xFFE8EAEE);
        t.setSingleLine();
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, s.px(7), 0, s.px(12));
        cell.addView(t, new LinearLayout.LayoutParams(s.px(100), ViewGroup.LayoutParams.WRAP_CONTENT));
        android.widget.GridLayout.LayoutParams lp = new android.widget.GridLayout.LayoutParams();
        lp.setMargins(s.px(1), 0, s.px(5), 0);
        cell.setLayoutParams(lp);
        return cell;
    }

    /** Linha com ícone e barra azul; {@code more} acrescenta um "›" no fim. */
    private static SeekBar slider(Desk.Screen s, LinearLayout parent, int ic, int max, int value, Runnable more) {
        LinearLayout r = row(s);
        ImageView i = new ImageView(s.ui);
        i.setImageResource(ic);
        r.addView(i, new LinearLayout.LayoutParams(s.px(18), s.px(18)));
        SeekBar b = new SeekBar(s.ui);
        b.setMax(max);
        b.setProgress(value);
        b.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        b.setThumbTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        b.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x66FFFFFF));
        r.addView(b, new LinearLayout.LayoutParams(0, s.px(40), 1));
        if (more != null) r.addView(s.button(R.drawable.ic_go, 12, v -> { s.closeFly(); more.run(); }));
        else r.addView(new View(s.ui), new LinearLayout.LayoutParams(s.px(40), 1));
        parent.addView(r);
        return b;
    }

    /** Relógio e sino da barra: notificações em cima, calendário embaixo, em dois painéis. */
    static void center(Desk.Screen s) {
        // notificações
        LinearLayout up = column(s);
        LinearLayout head = row(s);
        head.setPadding(s.px(16), s.px(14), s.px(12), s.px(10));
        TextView h = text(s, "Notificações", 14, TEXT);
        h.setTypeface(null, android.graphics.Typeface.BOLD);
        head.addView(h, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (Notifs.instance != null) {
            TextView clear = text(s, "Limpar tudo", 12, TEXT);
            clear.setPadding(s.px(10), s.px(5), s.px(10), s.px(5));
            android.graphics.drawable.GradientDrawable cb = s.round(0x14FFFFFF, 5);
            cb.setStroke(Math.max(1, s.px(1)), LINE);
            clear.setBackground(cb);
            clear.setOnClickListener(v -> { Notifs n = Notifs.instance; if (n != null) n.cancelAllNotifications(); });
            head.addView(clear);
        }
        up.addView(head);
        LinearLayout list = column(s);
        list.setPadding(s.px(10), 0, s.px(10), s.px(12));
        android.widget.ScrollView sc = new android.widget.ScrollView(s.ui) {
            @Override protected void onMeasure(int w, int hm) { // cresce com o conteúdo até metade da tela
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(s.sh / 2 - s.px(60), View.MeasureSpec.AT_MOST));
            }
        };
        sc.addView(list);
        up.addView(sc);
        Runnable fill = () -> fillCards(s, list);
        fill.run();

        // calendário
        LinearLayout low = column(s);
        java.util.Locale br = new java.util.Locale("pt", "BR");
        java.util.Calendar today = java.util.Calendar.getInstance();
        TextView day = text(s, new java.text.SimpleDateFormat("EEEE, d 'de' MMMM", br).format(today.getTime()), 14, TEXT);
        day.setTypeface(null, android.graphics.Typeface.BOLD);
        day.setPadding(s.px(16), s.px(12), s.px(16), s.px(12));
        low.addView(day);
        View line = new View(s.ui);
        line.setBackgroundColor(0x12FFFFFF);
        low.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, s.px(1))));
        LinearLayout month = column(s);
        month.setPadding(s.px(16), s.px(12), s.px(16), s.px(14));
        low.addView(month);
        java.util.Calendar shown = (java.util.Calendar) today.clone();
        Runnable[] draw = new Runnable[1];
        draw[0] = () -> {
            month.removeAllViews();
            LinearLayout top = row(s);
            String m = new java.text.SimpleDateFormat("MMMM 'de' yyyy", br).format(shown.getTime());
            TextView mt = text(s, Character.toUpperCase(m.charAt(0)) + m.substring(1), 13, TEXT);
            mt.setTypeface(null, android.graphics.Typeface.BOLD);
            top.addView(mt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            top.addView(s.button(R.drawable.ic_up, 14, v -> { shown.add(java.util.Calendar.MONTH, -1); draw[0].run(); }));
            top.addView(s.button(R.drawable.ic_down, 14, v -> { shown.add(java.util.Calendar.MONTH, 1); draw[0].run(); }));
            month.addView(top);
            LinearLayout wk = row(s);
            for (String w : new String[]{"D", "S", "T", "Q", "Q", "S", "S"}) {
                TextView t = text(s, w, 12, 0xFFC9CCD3);
                t.setGravity(Gravity.CENTER);
                wk.addView(t, new LinearLayout.LayoutParams(0, s.px(30), 1));
            }
            month.addView(wk);
            java.util.Calendar c = (java.util.Calendar) shown.clone();
            c.set(java.util.Calendar.DAY_OF_MONTH, 1);
            int skip = c.get(java.util.Calendar.DAY_OF_WEEK) - 1, days = c.getActualMaximum(java.util.Calendar.DAY_OF_MONTH);
            boolean thisMonth = c.get(java.util.Calendar.YEAR) == today.get(java.util.Calendar.YEAR)
                    && c.get(java.util.Calendar.MONTH) == today.get(java.util.Calendar.MONTH);
            LinearLayout r = null;
            for (int i = 0; i < skip + days; i++) {
                if (i % 7 == 0) { r = row(s); month.addView(r); }
                int d = i - skip + 1;
                TextView t = text(s, d > 0 ? String.valueOf(d) : "", 12, TEXT);
                t.setGravity(Gravity.CENTER);
                if (thisMonth && d == today.get(java.util.Calendar.DAY_OF_MONTH)) {
                    t.setTextColor(ON_FG);
                    t.setTypeface(null, android.graphics.Typeface.BOLD);
                    t.setBackground(s.round(ACCENT, 15));
                }
                LinearLayout cell = row(s);
                cell.setGravity(Gravity.CENTER);
                cell.addView(t, new LinearLayout.LayoutParams(s.px(30), s.px(30)));
                r.addView(cell, new LinearLayout.LayoutParams(0, s.px(34), 1));
            }
            for (int i = (skip + days) % 7; i > 0 && i < 7; i++) r.addView(new View(s.ui), new LinearLayout.LayoutParams(0, 1, 1));
        };
        draw[0].run();
        s.flyout2(up, low, 364);
        Notifs.changed = fill;
    }

    /** Cartões de notificação do modelo: [ícone] app ··· hora ✕ / título / texto, tudo na mesma margem. */
    private static void fillCards(Desk.Screen s, LinearLayout list) {
        if (Notifs.instance == null) { fillNotifs(s, list); return; } // pede a liberação (dois passos)
        list.removeAllViews();
        List<StatusBarNotification> all = Notifs.list();
        if (all.isEmpty()) {
            TextView none = text(s, "Nenhuma notificação nova", 13, DIM);
            none.setPadding(s.px(6), s.px(4), 0, s.px(6));
            list.addView(none);
        }
        android.content.pm.PackageManager pm = s.ui.getPackageManager();
        for (StatusBarNotification n : all) {
            Notification no = n.getNotification();
            LinearLayout card = column(s);
            card.setPadding(s.px(12), s.px(10), s.px(8), s.px(10));
            android.graphics.drawable.GradientDrawable bg = s.round(CARD, 8);
            bg.setStroke(Math.max(1, s.px(1)), 0x0FFFFFFF);
            card.setBackground(bg);
            LinearLayout top = row(s);
            ImageView i = new ImageView(s.ui);
            try { i.setImageDrawable(pm.getApplicationIcon(n.getPackageName())); } catch (Exception ignored) {}
            top.addView(i, new LinearLayout.LayoutParams(s.px(16), s.px(16)));
            CharSequence app = n.getPackageName();
            try { app = pm.getApplicationLabel(pm.getApplicationInfo(n.getPackageName(), 0)); } catch (Exception ignored) {}
            TextView an = text(s, app.toString(), 12, 0xFFC9CCD3);
            an.setPadding(s.px(8), 0, 0, 0);
            an.setSingleLine();
            top.addView(an, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            top.addView(text(s, android.text.format.DateFormat.format("HH:mm", n.getPostTime()).toString(), 11, DIM));
            if (n.isClearable()) {
                ImageView x = new ImageView(s.ui);
                x.setImageResource(R.drawable.ic_close);
                x.setPadding(s.px(6), s.px(2), s.px(2), s.px(2));
                x.setOnClickListener(v -> { Notifs k = Notifs.instance; if (k != null) k.cancelNotification(n.getKey()); });
                top.addView(x, new LinearLayout.LayoutParams(s.px(22), s.px(18)));
            }
            card.addView(top);
            CharSequence t = no.extras.getCharSequence(Notification.EXTRA_TITLE), b = no.extras.getCharSequence(Notification.EXTRA_TEXT);
            if (t != null) {
                TextView tt = text(s, t.toString(), 13, TEXT);
                tt.setTypeface(null, android.graphics.Typeface.BOLD);
                tt.setPadding(0, s.px(6), 0, 0);
                card.addView(tt);
            }
            if (b != null) {
                TextView bt = text(s, b.toString(), 12, 0xFFD4D7DD);
                bt.setMaxLines(3);
                bt.setPadding(0, s.px(3), 0, 0);
                card.addView(bt);
            }
            card.setOnClickListener(v -> {
                try { if (no.contentIntent != null) no.contentIntent.send(); } catch (Exception ignored) {}
                s.closeFly();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = s.px(8);
            list.addView(card, lp);
        }
    }

    /** Ícone de bateria desenhado (contorno, nível e raio se carregando), como o da bandeja do Windows. */
    static final class BatteryIcon extends View {
        private int level;
        private boolean charging;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        BatteryIcon(android.content.Context c) { super(c); }

        void set(int level, boolean charging) {
            this.level = level;
            this.charging = charging;
            invalidate();
        }

        @Override protected void onDraw(android.graphics.Canvas c) {
            float w = getWidth(), h = getHeight(), sw = Math.max(1.5f, h / 9), r = h / 4;
            p.setColor(0xFFFFFFFF);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeWidth(sw);
            c.drawRoundRect(sw / 2, sw / 2, w - h / 5 - sw, h - sw / 2, r, r, p);
            p.setStyle(android.graphics.Paint.Style.FILL);
            c.drawRect(w - h / 5, h * 0.33f, w, h * 0.67f, p);
            float in = sw * 2, right = in + (w - h / 5 - sw - in * 2) * Math.max(0.08f, level / 100f);
            p.setColor(level <= 15 && !charging ? 0xFFFF6B6B : 0xFFFFFFFF);
            c.drawRoundRect(in, in, right, h - in, r / 2, r / 2, p);
            if (charging) { // raio por cima
                p.setColor(ACCENT);
                android.graphics.Path z = new android.graphics.Path();
                float cx = (w - h / 5) / 2;
                z.moveTo(cx + h * 0.1f, h * 0.05f);
                z.lineTo(cx - h * 0.25f, h * 0.55f);
                z.lineTo(cx, h * 0.55f);
                z.lineTo(cx - h * 0.1f, h * 0.95f);
                z.lineTo(cx + h * 0.25f, h * 0.45f);
                z.lineTo(cx, h * 0.45f);
                z.close();
                c.drawPath(z, p);
            }
        }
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
