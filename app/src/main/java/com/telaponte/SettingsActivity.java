package com.telaponte;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * Configurações do launcher no formato das do DroidX: janela de vidro sobre o papel de parede, menu lateral com
 * ícones, páginas de cartões com subpáginas ("Personalização › Gaveta") e prévia ao vivo da barra e da gaveta.
 * Cada mudança salva nas preferências "desk" e refaz a barra e a gaveta na hora (Desk.restyle).
 */
public class SettingsActivity extends Activity {
    static SettingsActivity instance; // a engrenagem da barra fecha esta se estiver aberta na outra tela
    private static final int WINDOW = 0xF0202124, CARD = 0xFF2B2C2F, CARD_HOVER = 0xFF34353A, LINE = 0x1AFFFFFF,
            CHIP = 0xFF2E2F33, CHIP_ON = 0xFF5B5E66, TEXT = 0xFFF2F4F8, DIM = 0xFFA6ABB5, ACCENT = 0xFF8AB4FF, SEL = 0x14FFFFFF;

    private SharedPreferences p;
    private LinearLayout content, nav;
    private ScrollView scroll;
    private TextView crumbs;
    private final List<Preview> previews = new ArrayList<>(); // prévias da página atual: redesenham a cada mudança
    private int page = -1;
    private Runnable deskState; // atualiza o cartão do monitor na página Modo Desktop
    private float d;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        d = getResources().getDisplayMetrics().density;
        p = getSharedPreferences("desk", MODE_PRIVATE);

        FrameLayout root = new FrameLayout(this); // fundo: papel de parede (tema Glass); clicar fora fecha
        root.setOnClickListener(v -> finish());
        LinearLayout win = new LinearLayout(this);
        win.setOrientation(LinearLayout.VERTICAL);
        win.setBackground(round(WINDOW, 12, LINE));
        win.setClickable(true);
        win.setElevation(px(24));
        win.setClipToOutline(true);
        FrameLayout.LayoutParams wlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        wlp.setMargins(px(40), px(28), px(40), px(72)); // deixa a barra de tarefas à vista
        root.addView(win, wlp);

        LinearLayout title = new LinearLayout(this); // barra de título, como uma janela do Windows 11
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(px(8), 0, px(8), 0);
        title.addView(icon(R.drawable.ic_nav_back, 18, v -> back()));
        title.addView(icon(R.drawable.ic_settings, 16, null));
        TextView t = text("Configurações do TelaPonte", 13, TEXT);
        t.setPadding(px(4), 0, 0, 0);
        title.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        title.addView(icon(R.drawable.ic_close, 18, v -> finish()));
        win.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(44)));

        LinearLayout body = new LinearLayout(this);
        win.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.VERTICAL);
        nav.setPadding(px(12), px(8), px(12), px(12));
        LinearLayout who = new LinearLayout(this);
        who.setGravity(Gravity.CENTER_VERTICAL);
        who.setPadding(px(8), 0, 0, px(18));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_monitor);
        logo.setPadding(px(10), px(10), px(10), px(10));
        logo.setBackground(round(0xFF3D5AFE, 22, 0));
        who.addView(logo, new LinearLayout.LayoutParams(px(44), px(44)));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(px(12), 0, 0, 0);
        TextView model = text(Build.MODEL, 16, TEXT);
        model.setTypeface(null, android.graphics.Typeface.BOLD);
        names.addView(model);
        names.addView(text("TelaPonte Launcher", 13, DIM));
        who.addView(names);
        nav.addView(who);
        navItem(R.drawable.ic_home, "Início", 0);
        navItem(R.drawable.ic_settings, "Sistema", 3);
        navItem(R.drawable.ic_wifi, "Rede e internet", 5);
        navItem(R.drawable.ic_bluetooth, "Bluetooth e dispositivos", 6);
        navItem(R.drawable.ic_palette, "Personalização", 1);
        navItem(R.drawable.ic_drawer, "Aplicativos", 7);
        navItem(R.drawable.ic_monitor, "Modo Desktop", 2);
        navItem(R.drawable.ic_shield, "Privacidade e segurança", 8);
        navItem(R.drawable.ic_info, "Sobre", 4);
        body.addView(nav, new LinearLayout.LayoutParams(px(250), ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        crumbs = text("", 28, TEXT);
        crumbs.setTypeface(null, android.graphics.Typeface.BOLD);
        crumbs.setPadding(px(28), px(6), px(28), 0);
        right.addView(crumbs);
        scroll = new ScrollView(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(px(28), px(2), px(28), px(28));
        scroll.addView(content);
        right.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        body.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));

        setContentView(root);
        getWindow().getInsetsController().hide(android.view.WindowInsets.Type.systemBars()); // sem a linha dos gestos
        getWindow().getInsetsController().setSystemBarsBehavior(
                android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        instance = this;
        show(page(getIntent()));
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (instance == this) instance = null;
    }

    /** Página pedida: plugar o monitor (aviso de USB do Android) abre em Modo Desktop. */
    private static int page(Intent i) {
        if (android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(i.getAction())) return 2;
        return i.getIntExtra("page", 0);
    }

    @Override protected void onNewIntent(Intent i) { // já aberta (singleTask): só troca de página
        super.onNewIntent(i);
        if (i.hasExtra("page") || i.getAction() != null) show(page(i));
    }

    @Override protected void onResume() {
        super.onResume();
        tick.run();
    }

    @Override protected void onPause() {
        super.onPause();
        getWindow().getDecorView().removeCallbacks(tick);
    }

    /** Enquanto aberta: atualiza o estado do monitor e do modo desk a cada segundo (plugar/desplugar aparece sozinho). */
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (deskState != null) deskState.run();
            getWindow().getDecorView().postDelayed(this, 1000);
        }
    };

    @Override public void onBackPressed() { back(); }

    /** Voltar: de uma subpágina para Personalização; de uma página, fecha. */
    private void back() {
        if (page >= 10) show(1);
        else finish();
    }

    // ---------- navegação ----------

    private void navItem(int ic, String label, int target) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(px(12), 0, px(12), 0);
        ImageView i = new ImageView(this);
        i.setImageResource(ic);
        r.addView(i, new LinearLayout.LayoutParams(px(20), px(20)));
        TextView t = text(label, 15, TEXT);
        t.setPadding(px(16), 0, 0, 0);
        r.addView(t);
        r.setTag(target);
        r.setOnClickListener(v -> show(target));
        hover(r, 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(40));
        lp.bottomMargin = px(2);
        nav.addView(r, lp);
    }

    private void show(int target) {
        page = target;
        int top = target >= 10 ? 1 : target; // subpáginas acendem "Personalização"
        for (int i = 0; i < nav.getChildCount(); i++) {
            View v = nav.getChildAt(i);
            if (!(v.getTag() instanceof Integer)) continue;
            boolean on = (int) v.getTag() == top;
            v.setBackground(round(on ? SEL : 0, 6, 0));
            v.setSelected(on); // o realce do mouse volta para esta cor
        }
        content.removeAllViews();
        previews.clear();
        deskState = null;
        scroll.scrollTo(0, 0);
        switch (target) {
            case 0: home(); break;
            case 1: personalization(); break;
            case 2: desktop(); break;
            case 3: system(); break;
            case 4: about(); break;
            case 5: network(); break;
            case 6: devices(); break;
            case 7: apps(); break;
            case 8: privacy(); break;
            case 10: colors(); break;
            case 11: taskbar(); break;
            case 12: drawer(); break;
            default: statusBar();
        }
    }

    private void title(String parent, String t, String sub) {
        android.text.SpannableStringBuilder s = new android.text.SpannableStringBuilder();
        if (parent != null) {
            s.append(parent).append("  ›  ");
            s.setSpan(new android.text.style.ForegroundColorSpan(DIM), 0, s.length(), 0);
        }
        s.append(t);
        crumbs.setText(s);
        TextView v = text(sub, 14, DIM);
        v.setPadding(0, px(4), 0, px(8));
        content.addView(v);
    }

    // ---------- páginas ----------

    private void home() {
        title(null, "Início", "Visão geral do aparelho e atalhos");
        Style cur = Style.load(p);
        LinearLayout dev = new LinearLayout(this); // cartão do aparelho, com a prévia da área de trabalho
        dev.setGravity(Gravity.CENTER_VERTICAL);
        dev.setPadding(px(16), px(16), px(16), px(16));
        dev.setBackground(round(CARD, 8, LINE));
        dev.addView(preview(cur), new LinearLayout.LayoutParams(px(240), px(150)));
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(px(22), 0, 0, 0);
        TextView name = text(Build.MANUFACTURER + " " + Build.MODEL, 20, TEXT);
        name.setTypeface(null, android.graphics.Typeface.BOLD);
        info.addView(name);
        info.addView(text("Android " + Build.VERSION.RELEASE + "  ·  modelo " + Style.TEMPLATES[cur.template], 13, DIM));
        android.app.role.RoleManager rm = getSystemService(android.app.role.RoleManager.class);
        info.addView(status(rm != null && rm.isRoleHeld(android.app.role.RoleManager.ROLE_HOME), "Launcher padrão"));
        info.addView(status(Shell.ok(), "Shizuku"));
        info.addView(status(DeskAccess.instance != null, "Barra por cima da linha de gestos"));
        dev.addView(info);
        content.addView(dev, cardLp());

        section("Acesso rápido");
        card(R.drawable.ic_palette, "Personalização", "Modelo, cores, barra de tarefas e gaveta", v -> show(1));
        card(R.drawable.ic_monitor, "Modo Desktop", "Monitor USB, lado do monitor e mouse", v -> show(2));
        card(R.drawable.ic_image, "Papel de parede", "Escolher no aparelho", v -> wallpaper());
        card(R.drawable.ic_taskbar, "Espelhar e transmitir", "Espelhar a tela no monitor USB, transmitir e receber por Wi-Fi",
                v -> startActivity(new Intent(this, MainActivity.class)));
    }

    private void personalization() {
        title(null, "Personalização", "Escolha um modelo e ajuste os detalhes; a barra e a gaveta mudam na hora");
        section("Modelo");
        LinearLayout gallery = new LinearLayout(this);
        int cur = p.getInt("template", Style.DEX);
        List<View> frames = new ArrayList<>();
        for (int i = 0; i < Style.TEMPLATES.length; i++) {
            int idx = i;
            LinearLayout c = new LinearLayout(this);
            c.setOrientation(LinearLayout.VERTICAL);
            c.setPadding(px(8), px(8), px(8), px(10));
            c.setBackground(round(CARD, 8, i == cur ? ACCENT : LINE));
            Style s = Style.load(p);
            s.template = i;
            s.left = i == Style.WIN10;
            c.addView(preview(s), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(140)));
            TextView t = text(Style.TEMPLATES[i], 14, TEXT);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, px(8), 0, 0);
            c.addView(t);
            c.setOnClickListener(v -> {
                for (int j = 0; j < frames.size(); j++) frames.get(j).setBackground(round(CARD, 8, j == idx ? ACCENT : LINE));
                p.edit().putInt("template", idx).putBoolean("left", idx == Style.WIN10).apply();
                changed();
            });
            frames.add(c);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            if (i < Style.TEMPLATES.length - 1) lp.rightMargin = px(10);
            gallery.addView(c, lp);
        }
        content.addView(gallery);
        note("Samsung DeX: gaveta de vidro grande no centro, busca embaixo.  Windows 11: botão Iniciar e gaveta compacta "
                + "com busca em cima.  Windows 10: Iniciar no canto e lista de apps colada à esquerda.");

        section("Aparência");
        card(R.drawable.ic_palette, "Cores e transparência", "Cor da barra e da gaveta, opacidade", v -> show(10));
        card(R.drawable.ic_taskbar, "Barra de tarefas", "Posição e tamanho dos ícones", v -> show(11));
        card(R.drawable.ic_drawer, "Gaveta de aplicativos", "Tamanho dos ícones e nomes dos apps", v -> show(12));
        card(R.drawable.ic_status, "Barra de status do Android", "Esconder relógio e ícones de cima", v -> show(13));
        card(R.drawable.ic_image, "Papel de parede", "Escolher no aparelho", v -> wallpaper());
    }

    private void colors() {
        title("Personalização", "Cores e transparência", "Cor de fundo da barra de tarefas e da gaveta");
        livePreview();
        section("COR DO FUNDO");
        chips(Style.COLORS, p.getInt("color", 0), i -> set("color", i));
        section("OPACIDADE DA BARRA");
        slider(p.getInt("opacity", 75), 20, 100, v -> set("opacity", v));
    }

    private void taskbar() {
        title("Personalização", "Barra de tarefas", "Onde ficam os ícones e de que tamanho");
        livePreview();
        section("POSIÇÃO DOS ÍCONES");
        chips(new String[]{"No centro", "À esquerda"}, p.getBoolean("left", false) ? 1 : 0, i -> setBool("left", i == 1));
        section("TAMANHO DOS ÍCONES");
        chips(Style.SIZES, p.getInt("iconSize", 1), i -> set("iconSize", i));
    }

    private void drawer() {
        title("Personalização", "Gaveta de aplicativos", "O formato da gaveta vem do modelo; aqui, ícones e nomes");
        livePreview();
        section("TAMANHO DOS ÍCONES");
        chips(Style.SIZES, p.getInt("iconSize", 1), i -> set("iconSize", i));
        section("NOMES DOS APLICATIVOS");
        chips(new String[]{"Mostrar", "Ocultar"}, p.getBoolean("names", true) ? 0 : 1, i -> setBool("names", i == 0));
    }

    private void statusBar() {
        title("Personalização", "Barra de status", "A faixa de cima que aparece ao encostar o mouse na borda");
        section("RELÓGIO E ÍCONES");
        chips(new String[]{"Esconder", "Mostrar"}, p.getBoolean("lockStatus", true) ? 0 : 1, i -> setBool("lockStatus", i == 0));
        note("Como no DroidX: a faixa fica vazia; as notificações continuam no sino da barra de tarefas. Precisa do Shizuku.");
    }

    private void desktop() {
        title(null, "Modo Desktop", "Área de trabalho no monitor, com o tablet como segunda tela");
        LinearLayout c = new LinearLayout(this); // estado do monitor + botão ligar/desligar
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(px(18), px(16), px(16), px(16));
        c.setBackground(round(CARD, 8, LINE));
        ImageView i = new ImageView(this);
        i.setImageResource(R.drawable.ic_monitor);
        c.addView(i, new LinearLayout.LayoutParams(px(28), px(28)));
        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        txt.setPadding(px(18), 0, px(12), 0);
        TextView head = text("", 16, TEXT);
        TextView sub = text("", 13, DIM);
        sub.setPadding(0, px(3), 0, 0);
        txt.addView(head);
        txt.addView(sub);
        c.addView(txt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView btn = text("", 15, TEXT);
        btn.setGravity(Gravity.CENTER);
        btn.setTypeface(null, android.graphics.Typeface.BOLD);
        btn.setPadding(px(22), px(11), px(22), px(11));
        c.addView(btn);
        content.addView(c, cardLp());
        btn.setOnClickListener(v -> {
            if (SendService.desk) stopService(new Intent(this, SendService.class));
            else if (!SendService.running) startDesk();
            else toast("Pare a transmissão/espelhamento antes de ligar o modo desk");
            deskState.run();
        });
        deskState = () -> {
            String mon = monitor();
            boolean on = SendService.desk;
            head.setText(on ? "Modo desk ligado" : mon != null ? "Monitor conectado" : "Nenhum monitor conectado");
            sub.setText(on ? (mon != null ? mon + "  ·  " : "") + "o mouse passa pela borda " + Desk.SIDES[p.getInt("side", Desk.RIGHT)] + " do tablet"
                    : mon != null ? mon : "Ligue o monitor USB (ou o adaptador) no tablet");
            btn.setText(on ? "Desligar" : "Ligar modo desk");
            btn.setBackground(round(on ? 0xFF8E2F2F : mon != null ? 0xFF3D5AFE : CHIP, 6, 0));
            btn.setTextColor(on || mon != null ? TEXT : DIM);
        };
        deskState.run();

        section("LADO DO MONITOR");
        String[] sides = new String[Desk.SIDES.length];
        for (int k = 0; k < sides.length; k++) sides[k] = Character.toUpperCase(Desk.SIDES[k].charAt(0)) + Desk.SIDES[k].substring(1);
        chips(sides, p.getInt("side", Desk.RIGHT), Desk::setSide);
        note("O mouse passa para o monitor pela borda do tablet desse lado e volta pela borda do monitor que dá para o tablet.");
    }

    /** Nome do monitor ligado no tablet (USB do MacroSilicon ou tela externa do sistema), ou null. */
    private String monitor() {
        android.hardware.usb.UsbDevice d = UsbMonitor.quiet(getSystemService(android.hardware.usb.UsbManager.class));
        if (d != null) return (d.getProductName() != null ? d.getProductName() : "Monitor USB") + " (USB)";
        for (android.view.Display x : getSystemService(android.hardware.display.DisplayManager.class)
                .getDisplays(android.hardware.display.DisplayManager.DISPLAY_CATEGORY_PRESENTATION))
            if (x.getDisplayId() != Desk.display && !x.getName().startsWith("TelaPonte")) return x.getName();
        return null;
    }

    /** Liga o desk daqui mesmo (Shizuku e permissão do USB pedidos na hora), sem abrir a tela antiga. */
    private void startDesk() {
        if (!rikka.shizuku.Shizuku.pingBinder()) { toast("Abra o Shizuku e inicie o serviço"); return; }
        if (rikka.shizuku.Shizuku.checkSelfPermission() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            rikka.shizuku.Shizuku.addRequestPermissionResultListener(new rikka.shizuku.Shizuku.OnRequestPermissionResultListener() {
                @Override public void onRequestPermissionResult(int code, int result) {
                    rikka.shizuku.Shizuku.removeRequestPermissionResultListener(this);
                    if (result == android.content.pm.PackageManager.PERMISSION_GRANTED) startDesk();
                }
            });
            rikka.shizuku.Shizuku.requestPermission(7);
            return;
        }
        android.hardware.usb.UsbManager um = getSystemService(android.hardware.usb.UsbManager.class);
        android.hardware.usb.UsbDevice dev = UsbMonitor.find(um);
        if (dev != null && !um.hasPermission(dev)) {
            String action = getPackageName() + ".USB_PERMISSION";
            registerReceiver(new android.content.BroadcastReceiver() {
                @Override public void onReceive(Context ctx, Intent i) {
                    unregisterReceiver(this);
                    if (um.hasPermission(dev)) startDesk();
                    else toast("Sem permissão, o monitor USB não pode ser usado");
                }
            }, new android.content.IntentFilter(action), Context.RECEIVER_NOT_EXPORTED);
            um.requestPermission(dev, android.app.PendingIntent.getBroadcast(this, 0, new Intent(action).setPackage(getPackageName()),
                    android.app.PendingIntent.FLAG_MUTABLE)); // o sistema precisa preencher extras
            return;
        }
        startForegroundService(new Intent(this, SendService.class).setAction("desk").putExtra("sharp", true));
    }

    private void toast(String s) { android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show(); }

    private void system() {
        title(null, "Sistema", "Tela, som, bateria, armazenamento e o launcher");
        section("TELA");
        int bri = android.provider.Settings.System.getInt(getContentResolver(), android.provider.Settings.System.SCREEN_BRIGHTNESS, 128);
        slider("Brilho", Math.round(bri * 100 / 255f), 1, 100, "%", v ->
                shizuku("settings put system screen_brightness_mode 0; settings put system screen_brightness " + Math.round(v * 2.55f)));
        section("SOM");
        android.media.AudioManager am = getSystemService(android.media.AudioManager.class);
        volume(am, "Mídia", android.media.AudioManager.STREAM_MUSIC);
        volume(am, "Toque e notificações", android.media.AudioManager.STREAM_RING);
        volume(am, "Alarmes", android.media.AudioManager.STREAM_ALARM);
        section("Mais configurações");
        Intent bat = registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int lvl = bat == null ? -1 : bat.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, 0) * 100 / Math.max(1, bat.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100));
        android.os.StatFs fs = new android.os.StatFs(android.os.Environment.getDataDirectory().getPath());
        card(R.drawable.ic_monitor, "Tela", "Brilho automático, tempo da tela, tamanho da fonte", v -> android(Settings.ACTION_DISPLAY_SETTINGS));
        card(R.drawable.ic_volume, "Som e vibração", "Toques, modo silencioso, não perturbe", v -> android(Settings.ACTION_SOUND_SETTINGS));
        card(R.drawable.ic_status, "Bateria", (lvl >= 0 ? lvl + "%" : "") + "  ·  uso e economia de bateria", v -> android(Intent.ACTION_POWER_USAGE_SUMMARY));
        card(R.drawable.ic_drawer, "Armazenamento", String.format(java.util.Locale.ROOT, "%.1f GB livres de %.1f GB",
                fs.getAvailableBytes() / 1e9, fs.getTotalBytes() / 1e9).replace('.', ','), v -> android(Settings.ACTION_INTERNAL_STORAGE_SETTINGS));
        card(R.drawable.ic_notif, "Notificações", "Quais apps podem notificar", v -> android("android.settings.NOTIFICATION_SETTINGS"));
        card(R.drawable.ic_info, "Data e hora", "Fuso horário e formato", v -> android(Settings.ACTION_DATE_SETTINGS));
        card(R.drawable.ic_palette, "Idioma e teclado", "Idiomas, teclado na tela e físico", v -> android(Settings.ACTION_LOCALE_SETTINGS));
        card(R.drawable.ic_settings, "Todas as configurações do Android", "Abre o app Configurações do sistema", v -> android(Settings.ACTION_SETTINGS));
        section("Launcher");
        card(R.drawable.ic_home, "Usar como launcher padrão", "O Android pergunta qual launcher usar: escolha TelaPonte", v -> {
            android.app.role.RoleManager rm = getSystemService(android.app.role.RoleManager.class);
            if (rm.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME) && !rm.isRoleHeld(android.app.role.RoleManager.ROLE_HOME))
                startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME), 9);
            else android(Settings.ACTION_HOME_SETTINGS);
        });
        card(R.drawable.ic_taskbar, "Barra por cima da linha de gestos", (DeskAccess.instance != null ? "Ligada" : "Desligada")
                        + "  ·  ligue \"Barra do TelaPonte\" em Acessibilidade", v -> android(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }

    private void network() {
        title(null, "Rede e internet", "Wi-Fi, modo avião, ponto de acesso e VPN");
        android.net.wifi.WifiManager wm = getSystemService(android.net.wifi.WifiManager.class);
        toggle(R.drawable.ic_wifi, "Wi-Fi", wm::isWifiEnabled, on -> "svc wifi " + (on ? "enable" : "disable"));
        toggle(R.drawable.ic_status, "Modo avião", () -> Settings.Global.getInt(getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) == 1,
                on -> "cmd connectivity airplane-mode " + (on ? "enable" : "disable"));
        section("Mais configurações");
        card(R.drawable.ic_wifi, "Redes Wi-Fi", "Escolher rede, senhas salvas", v -> android(Settings.ACTION_WIFI_SETTINGS));
        card(R.drawable.ic_wifi, "Internet", "Painel rápido de conexão", v -> android(Settings.Panel.ACTION_INTERNET_CONNECTIVITY));
        card(R.drawable.ic_taskbar, "Ponto de acesso e compartilhamento", "Hotspot e ancoragem", v -> android(Settings.ACTION_WIRELESS_SETTINGS));
        card(R.drawable.ic_shield, "VPN", "Conexões VPN", v -> android(Settings.ACTION_VPN_SETTINGS));
        card(R.drawable.ic_drawer, "Uso de dados", "Quanto cada app usou", v -> android(Settings.ACTION_DATA_USAGE_SETTINGS));
    }

    private void devices() {
        title(null, "Bluetooth e dispositivos", "Bluetooth, mouse, teclado e outros aparelhos");
        android.bluetooth.BluetoothAdapter bt = getSystemService(android.bluetooth.BluetoothManager.class).getAdapter();
        if (bt != null) toggle(R.drawable.ic_bluetooth, "Bluetooth", bt::isEnabled, on -> "svc bluetooth " + (on ? "enable" : "disable"));
        section("CONECTADOS AGORA");
        android.hardware.input.InputManager im = getSystemService(android.hardware.input.InputManager.class);
        int n = 0;
        for (int id : im.getInputDeviceIds()) {
            android.view.InputDevice d = im.getInputDevice(id);
            if (d == null || !d.isExternal()) continue;
            boolean mouse = d.supportsSource(android.view.InputDevice.SOURCE_MOUSE);
            boolean kb = d.getKeyboardType() == android.view.InputDevice.KEYBOARD_TYPE_ALPHABETIC;
            card(mouse ? R.drawable.ic_mouse : R.drawable.ic_keyboard, d.getName(),
                    mouse && kb ? "Mouse e teclado" : mouse ? "Mouse" : kb ? "Teclado" : "Controle ou outro aparelho", null);
            n++;
        }
        if (n == 0) note("Nenhum mouse ou teclado conectado.");
        section("PONTEIRO DO MOUSE");
        int speed = Settings.System.getInt(getContentResolver(), "pointer_speed", 0);
        slider("Velocidade", speed, -7, 7, "", v -> shizuku("settings put system pointer_speed " + v));
        section("Mais configurações");
        card(R.drawable.ic_bluetooth, "Parear novo aparelho", "Lista de aparelhos Bluetooth", v -> android(Settings.ACTION_BLUETOOTH_SETTINGS));
        card(R.drawable.ic_keyboard, "Teclado físico", "Layout e atalhos do teclado", v -> android(Settings.ACTION_HARD_KEYBOARD_SETTINGS));
        card(R.drawable.ic_taskbar, "Aparelhos conectados", "USB, transmissão, impressão", v -> android("android.settings.CONNECTED_DEVICE_SETTINGS"));
    }

    private void apps() {
        title(null, "Aplicativos", "Apps instalados, apps padrão e permissões");
        card(R.drawable.ic_drawer, "Apps instalados", "Desinstalar, forçar parada, limpar dados", v -> android(Settings.ACTION_APPLICATION_SETTINGS));
        card(R.drawable.ic_home, "Apps padrão", "Navegador, launcher, SMS, telefone", v -> android(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
        card(R.drawable.ic_notif, "Notificações dos apps", "Quais apps podem notificar", v -> android("android.settings.ALL_APPS_NOTIFICATION_SETTINGS"));
        card(R.drawable.ic_shield, "Acesso especial", "Sobrepor outros apps, otimização de bateria", v -> android("android.settings.SPECIAL_ACCESS_SETTINGS"));
    }

    private void privacy() {
        title(null, "Privacidade e segurança", "Bloqueio de tela, permissões e localização");
        card(R.drawable.ic_shield, "Segurança", "Bloqueio de tela, biometria", v -> android(Settings.ACTION_SECURITY_SETTINGS));
        card(R.drawable.ic_info, "Privacidade", "Gerenciador de permissões", v -> android(Settings.ACTION_PRIVACY_SETTINGS));
        card(R.drawable.ic_monitor, "Localização", "GPS e apps com acesso", v -> android(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
        card(R.drawable.ic_taskbar, "Acessibilidade", "Leitor de tela, ampliação, serviços", v -> android(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }

    /** Abre uma tela das configurações do Android na mesma tela (tablet ou monitor) desta janela. */
    private void android(String action) {
        android.app.ActivityOptions o = android.app.ActivityOptions.makeBasic().setLaunchDisplayId(getDisplay().getDisplayId());
        try {
            startActivity(new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), o.toBundle());
        } catch (Exception e) { // esta ROM não tem essa tela: abre a principal
            startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), o.toBundle());
        }
    }

    /** Comando de shell pelo Shizuku, fora da thread da tela. */
    private void shizuku(String cmd) {
        if (!Shell.ok()) { toast("Precisa do Shizuku ativo"); return; }
        new Thread(() -> Shell.sh(cmd)).start();
    }

    private void volume(android.media.AudioManager am, String label, int stream) {
        int max = am.getStreamMaxVolume(stream);
        slider(label, Math.round(am.getStreamVolume(stream) * 100f / max), 0, 100, "%",
                v -> am.setStreamVolume(stream, Math.round(v * max / 100f), android.media.AudioManager.FLAG_SHOW_UI));
    }

    /** Linha com chave liga/desliga; o estado é relido 1,5 s depois do comando (o sistema demora a aplicar). */
    private void toggle(int ic, String label, java.util.function.BooleanSupplier state, java.util.function.Function<Boolean, String> cmd) {
        LinearLayout c = new LinearLayout(this);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(px(18), px(8), px(14), px(8));
        c.setBackground(round(CARD, 6, LINE));
        ImageView i = new ImageView(this);
        i.setImageResource(ic);
        c.addView(i, new LinearLayout.LayoutParams(px(22), px(22)));
        TextView t = text(label, 15, TEXT);
        t.setPadding(px(18), 0, 0, 0);
        c.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        android.widget.Switch sw = new android.widget.Switch(this);
        Runnable read = () -> { try { sw.setChecked(state.getAsBoolean()); } catch (Exception e) { sw.setEnabled(false); } };
        read.run();
        sw.setOnClickListener(v -> {
            shizuku(cmd.apply(sw.isChecked()));
            sw.postDelayed(read, 1500);
        });
        c.addView(sw);
        content.addView(c, cardLp());
    }

    private void about() {
        title(null, "Sobre", "Launcher, espelhamento e modo desk para tablets Android");
        String ver = "";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
        card(R.drawable.ic_info, "TelaPonte " + ver, "Android " + Build.VERSION.RELEASE + "  ·  " + Build.MANUFACTURER + " " + Build.MODEL, null);
    }

    // ---------- salvar ----------

    private void set(String key, int v) {
        p.edit().putInt(key, v).apply();
        changed();
    }

    private void setBool(String key, boolean v) {
        p.edit().putBoolean(key, v).apply();
        changed();
    }

    private void changed() {
        Desk.restyle();
        for (Preview v : previews) {
            Style s = Style.load(p);
            if (v.fixedTemplate >= 0) { s.template = v.fixedTemplate; s.left = s.template == Style.WIN10; } // miniaturas da galeria
            v.st = s;
            v.invalidate();
        }
    }

    private void wallpaper() {
        startActivity(Intent.createChooser(new Intent(Intent.ACTION_SET_WALLPAPER), "Papel de parede"));
    }

    // ---------- peças da tela ----------

    private int px(float dp) { return Math.round(dp * d); }

    private GradientDrawable round(int color, float r, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(px(r));
        if (stroke != 0) g.setStroke(Math.max(1, px(1)), stroke);
        return g;
    }

    private TextView text(String s, float size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private ImageView icon(int res, float size, View.OnClickListener click) {
        ImageView i = new ImageView(this);
        i.setImageResource(res);
        int pad = px((40 - size) / 2);
        i.setPadding(pad, pad, pad, pad);
        i.setLayoutParams(new LinearLayout.LayoutParams(px(40), px(40)));
        if (click != null) { i.setOnClickListener(click); hover(i, 0); }
        return i;
    }

    /** Realce ao passar o mouse; ao sair volta à cor de repouso ({@code base}, ou a de selecionado no menu lateral). */
    private void hover(View v, int base) {
        int line = base == CARD ? LINE : 0;
        if (v.getBackground() == null) v.setBackground(round(base, 6, line));
        v.setOnHoverListener((x, e) -> {
            if (e.getAction() == MotionEvent.ACTION_HOVER_ENTER) x.setBackground(round(base == CARD ? CARD_HOVER : 0x1FFFFFFF, 6, line));
            else if (e.getAction() == MotionEvent.ACTION_HOVER_EXIT) x.setBackground(round(x.isSelected() ? SEL : base, 6, line));
            return false;
        });
    }

    private TextView status(boolean ok, String what) {
        TextView t = text((ok ? "●  " : "○  ") + what + (ok ? "" : " — desligado"), 13, ok ? 0xFF7FD69B : 0xFFE5A13B);
        t.setPadding(0, px(5), 0, 0);
        return t;
    }

    private LinearLayout.LayoutParams cardLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px(4);
        return lp;
    }

    /** Título de seção; em MAIÚSCULAS vira o rótulo pequeno das opções, como no DroidX. */
    private void section(String s) {
        boolean caps = s.equals(s.toUpperCase());
        TextView t = text(s, caps ? 12 : 15, caps ? DIM : TEXT);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setPadding(px(2), px(caps ? 16 : 22), 0, px(8));
        content.addView(t);
    }

    private void note(String s) {
        TextView t = text(s, 12, DIM);
        t.setPadding(px(2), px(8), 0, 0);
        content.addView(t);
    }

    /** Cartão como os do Windows 11: ícone, título, descrição e seta. */
    private void card(int ic, String t, String sub, View.OnClickListener click) {
        LinearLayout c = new LinearLayout(this);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(px(18), px(14), px(14), px(14));
        c.setBackground(round(CARD, 6, LINE));
        ImageView i = new ImageView(this);
        i.setImageResource(ic);
        c.addView(i, new LinearLayout.LayoutParams(px(22), px(22)));
        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        txt.setPadding(px(18), 0, px(8), 0);
        txt.addView(text(t, 15, TEXT));
        TextView s = text(sub, 13, DIM);
        s.setPadding(0, px(2), 0, 0);
        txt.addView(s);
        c.addView(txt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (click != null) {
            ImageView chev = new ImageView(this);
            chev.setImageResource(R.drawable.ic_go);
            chev.setAlpha(0.7f);
            c.addView(chev, new LinearLayout.LayoutParams(px(16), px(16)));
            c.setOnClickListener(click);
            hover(c, CARD);
        }
        content.addView(c, cardLp());
    }

    /** Opções lado a lado (até 4 por linha); a escolhida fica destacada. */
    private void chips(String[] opts, int selected, IntConsumer pick) {
        List<TextView> all = new ArrayList<>();
        int per = Math.min(4, opts.length);
        LinearLayout row = null;
        for (int i = 0; i < opts.length; i++) {
            if (i % per == 0) {
                row = new LinearLayout(this);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = px(8);
                content.addView(row, rlp);
            }
            int idx = i;
            TextView c = text(opts[i], 14, TEXT);
            c.setGravity(Gravity.CENTER);
            c.setPadding(px(8), px(10), px(8), px(10));
            mark(c, i == selected);
            c.setOnClickListener(v -> {
                for (int j = 0; j < all.size(); j++) mark(all.get(j), j == idx);
                pick.accept(idx);
            });
            all.add(c);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            lp.rightMargin = px(8);
            row.addView(c, lp);
        }
        for (int i = opts.length % per; i != 0 && i < per; i++) row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1)); // completa a linha
    }

    private void mark(TextView c, boolean on) {
        c.setBackground(round(on ? CHIP_ON : CHIP, 6, on ? 0x33FFFFFF : LINE));
        c.setTypeface(null, on ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
    }

    /** Controle deslizante em %; aplica ao soltar. */
    private void slider(int value, int min, int max, IntConsumer done) { slider(null, value, min, max, "%", done); }

    /** Controle deslizante com rótulo opcional à esquerda; aplica ao soltar. */
    private void slider(String name, int value, int min, int max, String unit, IntConsumer done) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(px(name != null ? 18 : 4), 0, 0, 0);
        r.setBackground(round(CARD, 6, LINE));
        if (name != null) r.addView(text(name, 15, TEXT), new LinearLayout.LayoutParams(px(190), ViewGroup.LayoutParams.WRAP_CONTENT));
        SeekBar s = new SeekBar(this);
        s.setMax(max - min);
        s.setProgress(value - min);
        TextView label = text(value + unit, 14, TEXT);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) { label.setText((v + min) + unit); }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) { done.accept(b.getProgress() + min); }
        });
        r.addView(s, new LinearLayout.LayoutParams(0, px(52), 1));
        r.addView(label, new LinearLayout.LayoutParams(px(60), ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(r, cardLp());
    }

    /** Prévia grande que segue todas as opções (inclusive o modelo). */
    private void livePreview() {
        Preview v = preview(Style.load(p));
        v.fixedTemplate = -1;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(250));
        lp.bottomMargin = px(4);
        content.addView(v, lp);
    }

    private Preview preview(Style s) {
        Preview v = new Preview(this, s);
        previews.add(v);
        return v;
    }

    /** Miniatura da área de trabalho desenhada com o estilo: fundo, barra de tarefas e gaveta aberta. */
    static final class Preview extends View {
        private static final int[] APPS = {0xFF4F8DF7, 0xFFEA4335, 0xFF34A853, 0xFFFBBC05, 0xFF9C6ADE, 0xFF20B2AA};
        Style st;
        int fixedTemplate; // >= 0: miniatura da galeria (o modelo não muda com a escolha)
        private final Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private Canvas c;

        Preview(Context ctx, Style s) {
            super(ctx);
            st = s;
            fixedTemplate = s.template;
            float rad = 6 * ctx.getResources().getDisplayMetrics().density;
            setClipToOutline(true);
            setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v, android.graphics.Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), rad); }
            });
        }

        private void box(float l, float t, float rr, float b, float rad, int color) {
            f.setColor(color);
            r.set(l, t, rr, b);
            c.drawRoundRect(r, rad, rad, f);
        }

        @Override protected void onDraw(Canvas canvas) {
            c = canvas;
            float w = getWidth(), h = getHeight();
            f.setShader(new LinearGradient(0, 0, w, h, new int[]{0xFF3B4A6B, 0xFF6B4A7A, 0xFF1C2333}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, f); // "papel de parede"
            f.setShader(null);

            float bh = h * 0.1f, by = h - bh, is = bh * 0.55f * new float[]{0.8f, 1f, 1.2f}[st.size], cy = by + bh / 2;
            box(0, by, w, h, 0, st.bar());
            float x = w * 0.02f;
            if (st.template == Style.WIN10) { start(x, cy, is); x += is * 1.4f; }
            for (int i = 0; i < 3; i++) { box(x, cy - is * 0.18f, x + is * 0.36f, cy + is * 0.18f, is * 0.18f, 0x99FFFFFF); x += is * 0.8f; } // navegação
            int n = APPS.length;
            float step = is * 1.3f, first = st.iconsLeft() ? x + is * 0.4f : (w - (n + 1) * step) / 2;
            if (st.template == Style.WIN11) start(first, cy, is);
            else if (st.template == Style.DEX) for (int i = 0; i < 9; i++) { // 9 pontos da gaveta
                float dx = first + is * 0.15f + (i % 3) * is * 0.3f, dy = cy - is * 0.35f + (i / 3) * is * 0.3f;
                box(dx, dy, dx + is * 0.12f, dy + is * 0.12f, is, 0xDDFFFFFF);
            }
            if (st.template == Style.WIN10) first -= step;
            for (int i = 0; i < n; i++) {
                float ax = first + (i + 1) * step;
                box(ax, cy - is / 2, ax + is, cy + is / 2, is * 0.22f, APPS[i]);
            }
            box(w * 0.86f, cy - is * 0.12f, w * 0.98f, cy + is * 0.12f, is * 0.12f, 0x99FFFFFF); // bandeja e relógio

            int panel = st.panel(); // gaveta aberta, no formato do modelo
            if (st.template == Style.WIN10) {
                box(0, h * 0.06f, w * 0.32f, by, 0, panel);
                float row = (by - h * 0.12f) / 7, ic = Math.min(row * 0.6f, is);
                for (int i = 0; i < 7; i++) {
                    float ry = h * 0.1f + i * row;
                    box(w * 0.025f, ry, w * 0.025f + ic, ry + ic, ic * 0.22f, APPS[i % n]);
                    box(w * 0.025f + ic * 1.5f, ry + ic * 0.35f, w * (0.16f + (i % 3) * 0.04f), ry + ic * 0.62f, ic * 0.12f, 0xAAFFFFFF);
                }
            } else {
                boolean w11 = st.template == Style.WIN11;
                float pw = w * (w11 ? 0.46f : 0.62f), ph = h * (w11 ? 0.66f : 0.74f), pl = (w - pw) / 2, pt = by - h * 0.03f - ph;
                box(pl, pt, pl + pw, pt + ph, w * (w11 ? 0.012f : 0.025f), panel);
                float sh = ph * 0.09f, sy = w11 ? pt + ph * 0.05f : pt + ph - sh - ph * 0.05f;
                box(pl + pw * 0.06f, sy, pl + pw * 0.94f, sy + sh, sh / 2, 0x33FFFFFF); // busca
                int cols = w11 ? 6 : 8, rows = w11 ? 3 : 4;
                float cell = pw * 0.88f / cols, ic = Math.min(cell * 0.55f, is * 1.1f) * new float[]{0.85f, 1f, 1.15f}[st.size];
                float gx = pl + pw * 0.06f, gy = w11 ? sy + sh + ph * 0.08f : pt + ph * 0.07f, rowH = ph * (w11 ? 0.24f : 0.19f);
                for (int i = 0; i < cols * rows; i++) {
                    float ix = gx + (i % cols) * cell + (cell - ic) / 2, iy = gy + (i / cols) * rowH;
                    box(ix, iy, ix + ic, iy + ic, ic * 0.22f, APPS[i % n]);
                    if (st.names) box(ix, iy + ic * 1.2f, ix + ic, iy + ic * 1.34f, ic * 0.07f, 0x88FFFFFF);
                }
            }
        }

        private void start(float x, float cy, float is) { // quatro quadrados do botão Iniciar
            float q = is * 0.34f, g = is * 0.06f;
            for (int i = 0; i < 4; i++) {
                float l = x + (i % 2) * (q + g), t = cy - q - g / 2 + (i / 2) * (q + g);
                box(l, t, l + q, t + q, q * 0.15f, 0xFF5AA8FF);
            }
        }
    }
}
