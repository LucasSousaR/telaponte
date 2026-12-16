package com.telaponte;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Modo desk: área de trabalho estendida em duas telas — o monitor USB (tela criada pelo Shell via Shizuku)
 * e o próprio tablet. Cada tela tem barra de tarefas e menu iniciar (janelas sobrepostas). O mouse Bluetooth
 * anda no tablet normalmente; ao encostar na borda do lado do monitor, o ponteiro do próprio Android passa para
 * o monitor (pointerOn, como no DroidX); a borda do monitor do lado do tablet o traz de volta. Tudo estático e na thread principal: só existe um desk por vez.
 */
final class Desk {
    static final String TAG = "TelaPonteDesk";
    static final String[] DEFAULT_PINS = {"com.termux", "com.termux.x11", "com.google.android.apps.nbu.files",
            "com.android.chrome", "com.android.settings"};
    /** Lado do monitor em relação ao tablet. */
    static final int RIGHT = 0, LEFT = 1, TOP = 2, BOTTOM = 3;
    static final String[] SIDES = {"à direita", "à esquerda", "acima", "abaixo"};
    static final long REENTER_MS = 700;  // depois de voltar, o ponteiro está na borda: não reentrar logo

    static int display = -1, w, h;       // monitor
    static volatile boolean bridged;      // mouse está no monitor
    private static int cascade;
    private static long backAt;
    private static Context app;
    private static Screen mon, tab; // monitor (só no modo desk) e tablet (sempre, é o launcher)
    private static final List<Screen> screens = new ArrayList<>();
    private static View edge, monEdge;
    private static WindowManager wm0;
    private static Handler main() { return new Handler(Looper.getMainLooper()); }

    /** Desliga o monitor do desk (a barra do tablet continua: é o launcher). Qualquer thread. */
    static void stop() {
        bridged = false;
        Shell.release();
        int was = display;
        main().post(() -> {
            try { if (monEdge != null) mon.wm.removeView(monEdge); } catch (Exception ignored) {} // a tela já pode ter sumido
            if (mon != null) { mon.remove(); screens.remove(mon); }
            try { if (edge != null) wm0.removeView(edge); } catch (Exception ignored) {}
            edge = monEdge = null;
            mon = null;
            display = -1;
            if (was >= 0) new Thread(Desk::cleanup).start(); // mouse de volta ao tablet, opção como era
        });
    }

    /** Barra de tarefas e menu do launcher no tablet (uma vez por processo). Thread principal. */
    static void showTablet(Context ctx) {
        app = ctx.getApplicationContext();
        if (tab != null) return;
        Display d = app.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        DisplayMetrics t = new DisplayMetrics();
        d.getRealMetrics(t);
        tab = new Screen(d, t.widthPixels, t.heightPixels, t.density, false);
        screens.add(tab);
        statusBar();
        main().postDelayed(Desk::poll, 500);
    }

    /** Botão direito no fundo da tela inicial: menu de aplicativos. */
    static void toggleTabletMenu() {
        if (tab != null) tab.toggleMenu();
    }

    /** O serviço de acessibilidade ligou (ou desligou): refaz a barra do tablet com ele. */
    static void rebuildTablet(Context ctx) {
        if (tab == null) return; // ainda não é o launcher: HomeActivity monta depois
        tab.remove();
        screens.remove(tab);
        tab = null;
        showTablet(ctx);
    }

    /** Monta o desk no monitor (tela {@code id}); o tablet vira a outra tela. Thread principal. */
    static void show(Context ctx, int id, int width, int height, int dpi) {
        showTablet(ctx);
        display = id;
        w = width;
        h = height;
        DisplayManager dm = app.getSystemService(DisplayManager.class);
        mon = new Screen(dm.getDisplay(id), w, h, dpi / 160f, true);
        screens.add(mon);
        // a mesma área de trabalho do tablet (atalhos), por baixo das janelas do monitor
        new Thread(() -> {
            Shell.sh("am start --display " + id + " --windowingMode 1 -n " + app.getPackageName() + "/.MonitorHome");
            SystemClock.sleep(500);
            Windows.toBottom("com.telaponte.MonitorHome", id); // tela cheia (sem barra de título) e atrás das janelas
        }).start();
        Display tablet = dm.getDisplay(Display.DEFAULT_DISPLAY);

        wm0 = app.createWindowContext(tablet, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
                .getSystemService(WindowManager.class);
        addEdge();
        String[] edge = {"direita", "esquerda", "de cima", "de baixo"};
        android.widget.Toast.makeText(app, "Monitor " + SIDES[side()] + " do tablet: leve o mouse para a borda " + edge[side()]
                + " do tablet. Para mudar: gaveta de apps → \"Monitor … do tablet\"", android.widget.Toast.LENGTH_LONG).show();
    }

    static int side() { return prefs().getInt("side", RIGHT); }

    /** Faixa invisível na borda do tablet do lado do monitor: o ponteiro encostou → passa para o monitor. */
    private static void addEdge() {
        try { if (edge != null) wm0.removeView(edge); } catch (Exception ignored) {}
        int s = side();
        boolean vertical = s == RIGHT || s == LEFT;
        Context tc = tab.ui;
        edge = new View(tc);
        edge.setOnHoverListener((v, e) -> {
            int a = e.getAction();
            if ((a == MotionEvent.ACTION_HOVER_ENTER || a == MotionEvent.ACTION_HOVER_MOVE) && !bridged
                    && SystemClock.uptimeMillis() - backAt > REENTER_MS) {
                float f = vertical ? e.getY() / Math.max(1, v.getHeight()) : e.getX() / Math.max(1, v.getWidth());
                enter(f);
            }
            return true;
        });
        // topo e base ficam dentro das barras do sistema (que ficam por cima das sobreposições): faixa mais grossa
        WindowManager.LayoutParams lp = vertical
                ? overlay(2, ViewGroup.LayoutParams.MATCH_PARENT, (s == RIGHT ? Gravity.END : Gravity.START) | Gravity.TOP, false)
                : overlay(ViewGroup.LayoutParams.MATCH_PARENT, 8, (s == TOP ? Gravity.TOP : Gravity.BOTTOM), false);
        if (!vertical) lp.setFitInsetsTypes(WindowInsets.Type.systemBars());
        lp.flags |= WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        wm0.addView(edge, lp);

        // no monitor, a borda do lado do tablet: o ponteiro encostou → volta para o tablet
        try { if (monEdge != null) mon.wm.removeView(monEdge); } catch (Exception ignored) {}
        monEdge = new View(mon.ui);
        monEdge.setOnHoverListener((v, e) -> {
            int a = e.getAction();
            if ((a == MotionEvent.ACTION_HOVER_ENTER || a == MotionEvent.ACTION_HOVER_MOVE) && bridged
                    && SystemClock.uptimeMillis() - backAt > REENTER_MS) backToTablet();
            return true;
        });
        int far = s == RIGHT ? Gravity.START : s == LEFT ? Gravity.END : s == TOP ? Gravity.BOTTOM : Gravity.TOP;
        WindowManager.LayoutParams mlp = vertical
                ? overlay(2, ViewGroup.LayoutParams.MATCH_PARENT, far | Gravity.TOP, false)
                : overlay(ViewGroup.LayoutParams.MATCH_PARENT, 2, far, false);
        mlp.flags |= WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        mon.wm.addView(monEdge, mlp);
    }

    /** O ponteiro encostou na borda do tablet: mouse e teclado passam para o monitor (ponteiro nativo). */
    private static void enter(float f) {
        if (bridged) return;
        bridged = true;
        backAt = SystemClock.uptimeMillis();
        new Thread(() -> pointerOn(true)).start();
    }

    /** O ponteiro encostou na borda do monitor do lado do tablet: mouse e teclado voltam. */
    private static void backToTablet() {
        bridged = false;
        backAt = SystemClock.uptimeMillis();
        if (mon != null) mon.hideMenu();
        new Thread(() -> pointerOn(false)).start();
    }

    /** Configurações → Modo Desktop: de que lado do tablet o monitor fica. */
    static void setSide(int side) {
        prefs().edit().putInt("side", side).apply();
        if (display >= 0) addEdge();
    }

    /** Configurações mudaram: refaz barra e gaveta de todas as telas com o novo estilo. Thread principal. */
    static void restyle() {
        if (app == null) return; // o launcher ainda não montou nada
        for (int i = 0; i < screens.size(); i++) {
            Screen o = screens.get(i);
            o.remove();
            Screen n = new Screen(o.disp, o.sw, o.sh, o.dp, o.monitor);
            screens.set(i, n);
            if (o == tab) tab = n;
            if (o == mon) mon = n;
        }
        statusBar();
    }

    /** Como o DroidX: esconde relógio e ícones da barra de status (ela ainda abre pelo botão de notificações). */
    static void statusBar() {
        boolean lock = Style.load(prefs()).lockStatus;
        new Thread(() -> Shell.statusBarLock(lock)).start();
    }

    private static WindowManager.LayoutParams overlay(int width, int height, int gravity, boolean focusable) {
        return overlay(width, height, gravity, focusable, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
    }

    private static WindowManager.LayoutParams overlay(int width, int height, int gravity, boolean focusable, int type) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(width, height, type,
                (focusable ? 0 : WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = gravity;
        lp.setFitInsetsTypes(0); // encosta na borda (o monitor não tem barras do sistema)
        return lp;
    }

    // ---------- barra e menu (um conjunto por tela) ----------

    static final class Screen {
        final Display disp;
        final int id, sw, sh;
        final float dp;
        final Style st = Style.load(prefs());
        final boolean monitor;
        final Context ui;
        final WindowManager wm;
        final int type, barH;
        final DeskAccess access; // no tablet, se o serviço estiver ligado: janelas acima da barra de gestos
        View bar, menu;
        LinearLayout tasks;
        Panels.BatteryIcon battery;
        TextView badge; // número de notificações no sino
        String tasksKey = "";
        WindowManager.LayoutParams menuLp;
        long hiddenAt;
        boolean popup; // menu do app aberto
        View pop;

        Screen(Display d, int sw, int sh, float dp, boolean monitor) {
            this.disp = d;
            this.id = d.getDisplayId();
            this.sw = sw;
            this.sh = sh;
            this.dp = dp;
            this.monitor = monitor;
            access = monitor ? null : DeskAccess.instance;
            type = access != null ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY : WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
            Context dc = access != null ? access : app.createWindowContext(d, type, null);
            ui = new android.view.ContextThemeWrapper(dc, R.style.App);
            wm = dc.getSystemService(WindowManager.class);
            barH = px(st.template == Style.DEX ? 44 : 48);

            bar = taskbar();
            WindowManager.LayoutParams blp = overlay(ViewGroup.LayoutParams.MATCH_PARENT, barH, Gravity.BOTTOM, false, type);
            blp.flags |= WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS; // cobre a barra de gestos
            wm.addView(bar, blp);

            menu = startMenu();
            menu.setVisibility(View.GONE);
            if (st.template == Style.WIN10) { // coluna colada no canto, como o Iniciar do Windows 10
                menuLp = overlay(Math.min(px(400), sw), sh - barH, Gravity.BOTTOM | Gravity.START, false, type);
                menuLp.y = barH;
            } else {
                menuLp = overlay(menuWidth(), Math.min(px(560), sh - barH - px(24)),
                        Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, false, type);
                menuLp.y = barH + px(8);
            }
            menuLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            wm.addView(menu, menuLp);
            acrylic(menu, st.panel(), st.template == Style.WIN10 ? 0 : st.template == Style.WIN11 ? 12 : 24);
            refresh();
        }

        void remove() {
            closePopup();
            closeFly();
            for (View v : new View[]{menu, bar}) {
                try { if (v != null) wm.removeView(v); } catch (Exception ignored) {}
            }
        }

        int px(float d) { return Math.round(d * dp); }

        int menuWidth() { return Math.min(px(st.template == Style.WIN11 ? 640 : 780), sw - px(32)); }

        GradientDrawable round(int color, float radiusDp) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(color);
            g.setCornerRadius(px(radiusDp));
            return g;
        }

        /** Realce ao passar o mouse. */
        void hover(View v) {
            v.setBackground(round(0, 8));
            v.setOnHoverListener((x, e) -> {
                int a = e.getAction();
                if (a == MotionEvent.ACTION_HOVER_ENTER) ((GradientDrawable) x.getBackground()).setColor(0x26FFFFFF);
                else if (a == MotionEvent.ACTION_HOVER_EXIT) ((GradientDrawable) x.getBackground()).setColor(0);
                return false;
            });
        }

        /** Botão da barra: ícone branco de {@code sizeDp}, área de clique de 40dp. */
        ImageView button(int res, float sizeDp, View.OnClickListener click) {
            ImageView i = new ImageView(ui);
            i.setImageResource(res);
            int p = px((40 - sizeDp) / 2);
            i.setPadding(p, p, p, p);
            i.setLayoutParams(new LinearLayout.LayoutParams(px(40), px(40)));
            i.setOnClickListener(click);
            hover(i);
            return i;
        }

        LinearLayout row(int gravity) {
            LinearLayout l = new LinearLayout(ui);
            l.setGravity(gravity | Gravity.CENTER_VERTICAL);
            return l;
        }

        View taskbar() {
            LinearLayout b = row(0);
            b.setPadding(px(12), 0, px(12), 0);
            if (st.template == Style.DEX) b.setBackgroundColor(st.bar());
            else { // Windows: linha fina em cima, como a borda da barra do Windows 11
                android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(new Drawable[]{
                        new android.graphics.drawable.ColorDrawable(0x22FFFFFF), new android.graphics.drawable.ColorDrawable(st.bar())});
                ld.setLayerInset(1, 0, 1, 0, 0);
                b.setBackground(ld);
            }

            LinearLayout left = row(Gravity.START); // navegação (Windows 10: Iniciar no canto, antes dela)
            boolean win = st.template != Style.DEX;
            if (st.template == Style.WIN10) left.addView(button(R.drawable.ic_start, 22, v -> toggleMenu()));
            if (!win) { // Samsung DeX: navegação do Android; no Windows as janelas têm o seu próprio voltar
                if (!monitor) left.addView(button(R.drawable.ic_nav_recents, 20, v -> navKey("KEYCODE_APP_SWITCH")));
                if (!monitor) left.addView(button(R.drawable.ic_nav_home, 20, v -> goHome()));
                left.addView(button(R.drawable.ic_nav_back, 24, v -> navKey("KEYCODE_BACK")));
            }
            boolean l = st.iconsLeft(); // Windows 10: ícones logo depois da navegação
            b.addView(left, new LinearLayout.LayoutParams(l ? ViewGroup.LayoutParams.WRAP_CONTENT : 0, ViewGroup.LayoutParams.MATCH_PARENT, l ? 0 : 1));

            LinearLayout mid = row(l ? Gravity.START : Gravity.CENTER); // gaveta, apps fixados e abertos, configurações
            if (st.template != Style.WIN10) mid.addView(button(win ? R.drawable.ic_start : R.drawable.ic_apps, win ? 24 : 20, v -> toggleMenu()));
            if (win) mid.addView(button(R.drawable.ic_search, 20, v -> toggleMenu()));
            tasks = row(Gravity.CENTER);
            mid.addView(tasks);
            View sep = new View(ui);
            sep.setBackgroundColor(0x40FFFFFF);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(px(1), px(22));
            slp.setMargins(px(8), 0, px(8), 0);
            mid.addView(sep, slp);
            mid.addView(button(R.drawable.ic_settings, 22, v -> features()));
            b.addView(mid, new LinearLayout.LayoutParams(l ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, l ? 1 : 0));

            LinearLayout right = row(Gravity.END); // bandeja do sistema
            // bandeja como a do Windows 11: cada ícone abre o seu painel (do launcher, não do Android)
            // bandeja do modelo aprovado: Wi-Fi + volume + bateria num botão (configurações rápidas);
            // relógio + sino noutro (central de notificações)
            LinearLayout group = row(0);
            group.setPadding(px(10), 0, px(10), 0);
            hover(group);
            for (int ic : new int[]{R.drawable.ic_wifi, R.drawable.ic_volume}) {
                ImageView i = new ImageView(ui);
                i.setImageResource(ic);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(px(18), px(18));
                ilp.rightMargin = px(10);
                group.addView(i, ilp);
            }
            battery = new Panels.BatteryIcon(ui);
            group.addView(battery, new LinearLayout.LayoutParams(px(22), px(12)));
            group.setOnClickListener(v -> toggleFly("qs", () -> Panels.quick(this)));
            right.addView(group, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(40)));
            LinearLayout when = row(0);
            when.setPadding(px(10), 0, px(10), 0);
            hover(when);
            TextClock clock = new TextClock(ui);
            clock.setFormat24Hour("HH:mm\ndd/MM/yyyy");
            clock.setFormat12Hour("HH:mm\ndd/MM/yyyy");
            clock.setGravity(Gravity.END);
            clock.setTextColor(0xFFF2F4F8);
            clock.setTextSize(11);
            clock.setLineSpacing(px(1), 1f);
            when.addView(clock);
            android.widget.FrameLayout bell = new android.widget.FrameLayout(ui);
            ImageView bi = new ImageView(ui);
            bi.setImageResource(R.drawable.ic_notif);
            android.widget.FrameLayout.LayoutParams bilp = new android.widget.FrameLayout.LayoutParams(px(18), px(18), Gravity.CENTER);
            bell.addView(bi, bilp);
            badge = new TextView(ui);
            badge.setTextSize(9);
            badge.setTextColor(Panels.ON_FG);
            badge.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(round(Panels.ACCENT, 8));
            badge.setVisibility(View.GONE);
            bell.addView(badge, new android.widget.FrameLayout.LayoutParams(px(15), px(15), Gravity.TOP | Gravity.END));
            LinearLayout.LayoutParams bellLp = new LinearLayout.LayoutParams(px(26), px(28));
            bellLp.leftMargin = px(10);
            when.addView(bell, bellLp);
            when.setOnClickListener(v -> toggleFly("nc", () -> Panels.center(this)));
            right.addView(when, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(40)));
            b.addView(right, new LinearLayout.LayoutParams(l ? ViewGroup.LayoutParams.WRAP_CONTENT : 0, ViewGroup.LayoutParams.MATCH_PARENT, l ? 0 : 1));
            return b;
        }

        /** Apps abertos nesta tela e bateria; chamado a cada poucos segundos. */
        void refresh() {
            Intent bat = app.registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bat != null) {
                int lvl = bat.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, 0) * 100
                        / Math.max(1, bat.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100));
                boolean chg = bat.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0;
                battery.set(lvl, chg);
                int nn = Notifs.list().size();
                badge.setText(String.valueOf(Math.min(nn, 99)));
                badge.setVisibility(nn > 0 ? View.VISIBLE : View.GONE);
            }
            List<String> open = running(stacks, id);
            List<ComponentName> show = pinned();
            PackageManager pm = app.getPackageManager();
            for (String p : open) {
                boolean have = false;
                for (ComponentName c : show) have |= key(c).equals(p);
                if (have) continue;
                if (p.equals(BROWSER)) { show.add(new ComponentName(app.getPackageName(), BROWSER)); continue; }
                Intent li = pm.getLaunchIntentForPackage(p);
                if (li != null && li.getComponent() != null && !homes().contains(p)) show.add(li.getComponent());
            }
            StringBuilder k = new StringBuilder();
            for (ComponentName c : show) k.append(c.flattenToShortString()).append(open.contains(key(c)) ? "*;" : ";");
            String key = k.toString();
            if (key.equals(tasksKey) || popup) return; // nada mudou (ou há um menu ancorado num ícone): não refaz
            tasksKey = key;
            tasks.removeAllViews();
            for (ComponentName cn : show) {
                Drawable d;
                try { d = pm.getActivityIcon(cn); } catch (PackageManager.NameNotFoundException e) { continue; } // desinstalado
                LinearLayout cell = new LinearLayout(ui);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding(px(5), px(4), px(5), 0);
                hover(cell);
                ImageView i = new ImageView(ui);
                i.setImageDrawable(d);
                cell.addView(i, new LinearLayout.LayoutParams(px(st.barIcon()), px(st.barIcon())));
                View dot = new View(ui); // marcador de app aberto
                dot.setBackground(round(open.contains(key(cn)) ? 0xFFB8C4FF : 0, 2));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(px(10), px(3));
                dlp.topMargin = px(3);
                cell.addView(dot, dlp);
                cell.setOnClickListener(v -> launch(cn, this));
                cell.setOnLongClickListener(v -> { appMenu(v, cn); return true; });   // segurar (dedo)
                cell.setOnContextClickListener(v -> { appMenu(v, cn); return true; }); // botão direito do mouse
                tasks.addView(cell, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(st.barIcon() + 12)));
            }
        }

        /** Menu do app (botão direito ou segurar), como num desktop. */
        void appMenu(View anchor, ComponentName cn) {
            String pkg = key(cn);
            Map<String, Runnable> m = new java.util.LinkedHashMap<>();
            m.put("Abrir", () -> launch(cn, this, false));
            if (Shell.ok()) m.put("Abrir em tela cheia", () -> launch(cn, this, true));
            boolean open = Shell.ok() && running(stacks, id).contains(pkg);
            for (Screen o : screens) if (o != this) // aberto: launch() leva a janela que já existe para a outra tela
                m.put((open ? "Mover para o " : "Abrir no ") + (o.monitor ? "monitor" : "tablet"), () -> launch(cn, o, false));
            m.put(pinned().contains(cn) ? "Desafixar da barra" : "Fixar na barra", () -> togglePin(cn));
            m.put(desktop().contains(cn) ? "Remover da área de trabalho" : "Adicionar à área de trabalho", () -> toggleDesktop(cn));
            if (open) {
                m.put("Minimizar", () -> new Thread(() -> Windows.minimize(pkg, id)).start());
                m.put(maxed.containsKey(pkg + "@" + id) ? "Restaurar" : "Maximizar", () -> maximize(pkg, this));
                m.put("Fechar", () -> close(pkg, id));
            }
            m.put("Gerenciar aplicativos", () -> settings(7));
            popup(anchor, m);
        }

        /** Menu flutuante numa janela sobreposta (o PopupMenu do Android fecha sozinho nas janelas da barra). */
        void popup(View anchor, Map<String, Runnable> items) {
            closePopup();
            LinearLayout l = new LinearLayout(ui);
            l.setOrientation(LinearLayout.VERTICAL);
            l.setPadding(px(4), px(4), px(4), px(4));
            l.setBackground(round(0xF22A2D34, 12));
            for (Map.Entry<String, Runnable> e : items.entrySet()) {
                TextView t = new TextView(ui);
                t.setText(e.getKey());
                t.setTextColor(0xFFF2F4F8);
                t.setTextSize(14);
                t.setPadding(px(14), px(9), px(24), px(9));
                hover(t);
                t.setOnClickListener(v -> { closePopup(); hideMenu(); e.getValue().run(); });
                l.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            l.setOnTouchListener((v, e) -> { // clicar fora fecha
                if (e.getAction() == MotionEvent.ACTION_OUTSIDE) closePopup();
                return false;
            });
            l.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            int pw = l.getMeasuredWidth(), ph = l.getMeasuredHeight();
            int[] at = new int[2];
            anchor.getLocationOnScreen(at);
            WindowManager.LayoutParams lp = overlay(pw, ph, Gravity.TOP | Gravity.START, false, type);
            lp.flags |= WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
            lp.x = Math.max(0, Math.min(sw - pw, at[0]));
            lp.y = at[1] - ph - px(6) >= 0 ? at[1] - ph - px(6) : at[1] + anchor.getHeight(); // acima do ícone, se couber
            pop = l;
            popup = true;
            wm.addView(l, lp);
        }

        View fly, fly2; // painel da bandeja aberto (a central de notificações tem dois: calendário e, acima, notificações)
        String flyKey;
        long flyClosed, flyTouched;

        /** Clicar de novo no mesmo ícone fecha o painel (o clique fora já fechou: por isso o intervalo). */
        void toggleFly(String key, Runnable show) {
            boolean same = key.equals(flyKey) && (fly != null || android.os.SystemClock.uptimeMillis() - flyClosed < 300);
            closeFly();
            if (same) { flyKey = null; return; }
            flyKey = key;
            show.run();
        }

        void flyout(View content, float widthDp, boolean focusable) { flyout(content, widthDp, focusable, true); }

        /** Painel no canto de baixo, acima da barra, como os do Windows 11; fecha ao clicar fora ou com Esc. */
        void flyout(View content, float widthDp, boolean focusable, boolean padded) {
            closeFly();
            closePopup();
            hideMenu();
            fly = panelWindow(content, widthDp, focusable, padded, barH + px(8));
        }

        /** Dois painéis empilhados (central de notificações): {@code lower} encostado na barra, {@code upper} acima. */
        void flyout2(View upper, View lower, float widthDp) {
            flyout(lower, widthDp, false, false);
            View low = fly;
            low.post(() -> { if (fly == low) fly2 = panelWindow(upper, widthDp, false, false, barH + px(8) + low.getHeight() + px(12)); });
        }

        private View panelWindow(View content, float widthDp, boolean focusable, boolean padded, int y) {
            android.widget.FrameLayout box = new android.widget.FrameLayout(ui) {
                @Override public boolean dispatchKeyEvent(KeyEvent e) {
                    if (e.getKeyCode() == KeyEvent.KEYCODE_ESCAPE || e.getKeyCode() == KeyEvent.KEYCODE_BACK) { closeFly(); return true; }
                    return super.dispatchKeyEvent(e);
                }
                @Override public boolean dispatchTouchEvent(MotionEvent e) {
                    if (e.getActionMasked() == MotionEvent.ACTION_DOWN) flyTouched = SystemClock.uptimeMillis();
                    return super.dispatchTouchEvent(e);
                }
            };
            if (padded) box.setPadding(px(16), px(16), px(16), px(14));
            GradientDrawable bg = round(st.panel() | 0xF0000000, 10);
            bg.setStroke(Math.max(1, px(1)), 0x22FFFFFF);
            box.setBackground(bg);
            box.setClipToOutline(true);
            box.addView(content);
            box.setOnTouchListener((v, e) -> {
                // fora deste painel; se foi no outro painel aberto, não fecha (o toque nele chega quase junto)
                if (e.getAction() == MotionEvent.ACTION_OUTSIDE)
                    v.postDelayed(() -> { // só se este painel ainda for o aberto (o clique pode ter aberto outro)
                        if ((fly == v || fly2 == v) && SystemClock.uptimeMillis() - flyTouched > 200) closeFly();
                    }, 80);
                return false;
            });
            WindowManager.LayoutParams lp = overlay(Math.min(px(widthDp), sw - px(16)), ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.END, focusable, type);
            lp.flags |= WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
            lp.x = px(12);
            lp.y = y;
            wm.addView(box, lp);
            acrylic(box, st.panel(), 10);
            return box;
        }

        void closeFly() {
            if (fly == null && fly2 == null) return;
            for (View v : new View[]{fly, fly2}) try { if (v != null) wm.removeView(v); } catch (Exception ignored) {}
            fly = fly2 = null;
            flyClosed = android.os.SystemClock.uptimeMillis();
            Notifs.changed = null;
        }

        /** Configurações do launcher numa página, nesta tela. */
        void settings(int page) {
            closeFly();
            SettingsActivity open = SettingsActivity.instance;
            Intent i = new Intent(app, SettingsActivity.class).putExtra("page", page);
            if (open != null && open.getDisplay().getDisplayId() != id) {
                open.finish();
                main().postDelayed(() -> open(i), 400);
            } else open(i);
        }

        void toast(String s) {
            main().post(() -> android.widget.Toast.makeText(app, s, android.widget.Toast.LENGTH_SHORT).show());
        }

        void closePopup() {
            if (pop == null) return;
            try { wm.removeView(pop); } catch (Exception ignored) {}
            pop = null;
            popup = false;
        }

        void navKey(String key) {
            hideMenu();
            if (access != null) access.performGlobalAction(key.equals("KEYCODE_BACK")
                    ? android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
                    : android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS);
            else if (Shell.ok()) shell("input -d " + id + " keyevent " + key);
            else if (key.equals("KEYCODE_BACK")) android.widget.Toast.makeText(app, "Voltar precisa do Shizuku", android.widget.Toast.LENGTH_SHORT).show();
        }

        void goHome() {
            hideMenu();
            open(new Intent(app, HomeActivity.class));
        }

        void features() { // configurações do launcher
            hideMenu();
            settings(0);
        }

        void open(Intent i) {
            try {
                app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        android.app.ActivityOptions.makeBasic().setLaunchDisplayId(id).toBundle());
            } catch (Exception e) {
                Log.w(TAG, "abrir " + i, e);
            }
        }

        View startMenu() {
            LinearLayout m = new LinearLayout(ui);
            m.setOrientation(LinearLayout.VERTICAL);
            boolean w10 = st.template == Style.WIN10;
            m.setPadding(px(w10 ? 12 : 24), px(w10 ? 12 : 22), px(w10 ? 12 : 24), px(18));
            m.setBackground(round(st.panel(), w10 ? 0 : st.template == Style.WIN11 ? 12 : 24));

            PackageManager pm = app.getPackageManager();
            List<ResolveInfo> all = pm.queryIntentActivities(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
            Map<ResolveInfo, String> labels = new HashMap<>();
            for (ResolveInfo r : all) labels.put(r, r.loadLabel(pm).toString());
            Collections.sort(all, (a, b) -> labels.get(a).compareToIgnoreCase(labels.get(b)));
            boolean w11 = st.template == Style.WIN11;
            List<ResolveInfo> pins = new ArrayList<>(); // Windows 11: abre em "Fixados" (barra + área de trabalho)
            if (w11) {
                List<ComponentName> fav = pinned();
                fav.addAll(desktop());
                for (ComponentName c : fav) for (ResolveInfo r : all)
                    if (component(r).equals(c) && !pins.contains(r)) pins.add(r);
                for (ResolveInfo r : all) { // Navegador do launcher primeiro, depois completa até 3 linhas
                    if (pins.size() >= 18) break;
                    if (r.activityInfo.name.equals(BROWSER) && !pins.contains(r)) pins.add(0, r);
                }
                for (ResolveInfo r : all) if (pins.size() < 18 && !pins.contains(r)) pins.add(r);
            }
            boolean[] allApps = {!w11};
            List<ResolveInfo> shown = new ArrayList<>(w11 ? pins : all);
            Map<ResolveInfo, Drawable> icons = new HashMap<>();

            GridView grid = new GridView(ui);
            grid.setNumColumns(w10 ? 1 : Math.max(4, (menuWidth() - px(48)) / px(st.drawerIcon() + 44)));
            grid.setVerticalSpacing(px(4));
            grid.setVerticalScrollBarEnabled(false);
            grid.setSelector(new android.graphics.drawable.ColorDrawable(0));
            BaseAdapter ad = new BaseAdapter() {
                @Override public int getCount() { return shown.size(); }
                @Override public Object getItem(int i) { return shown.get(i); }
                @Override public long getItemId(int i) { return i; }
                @Override public View getView(int i, View v, ViewGroup parent) {
                    ResolveInfo r = shown.get(i);
                    LinearLayout cell = (LinearLayout) v;
                    if (cell == null) {
                        cell = new LinearLayout(ui);
                        cell.setOrientation(w10 ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL); // Windows 10: lista
                        cell.setGravity(w10 ? Gravity.CENTER_VERTICAL : Gravity.CENTER_HORIZONTAL);
                        cell.setPadding(px(w10 ? 10 : 4), px(w10 ? 6 : 10), px(4), px(w10 ? 6 : 10));
                        hover(cell);
                        // no próprio ícone: com o botão direito ligado, a grade não recebe mais clique nem toque longo
                        cell.setOnContextClickListener(x -> { appMenu(x, (ComponentName) x.getTag()); return true; }); // botão direito
                        cell.setOnLongClickListener(x -> { appMenu(x, (ComponentName) x.getTag()); return true; });   // segurar
                        cell.setOnClickListener(x -> { launch((ComponentName) x.getTag(), Screen.this); hideMenu(); });
                        float is = w10 ? st.drawerIcon() * 0.7f : st.drawerIcon();
                        cell.addView(new ImageView(ui), new LinearLayout.LayoutParams(px(is), px(is)));
                        TextView t = new TextView(ui);
                        t.setTextColor(0xFFF2F4F8);
                        t.setTextSize(12);
                        t.setSingleLine();
                        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
                        t.setGravity(w10 ? Gravity.START : Gravity.CENTER);
                        if (w10) t.setTextSize(14);
                        t.setVisibility(st.names || w10 ? View.VISIBLE : View.GONE);
                        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        if (w10) tlp.leftMargin = px(14); else tlp.topMargin = px(6);
                        cell.addView(t, tlp);
                    }
                    Drawable d = icons.get(r);
                    if (d == null) icons.put(r, d = r.loadIcon(pm));
                    ((ImageView) cell.getChildAt(0)).setImageDrawable(d);
                    ((TextView) cell.getChildAt(1)).setText(labels.get(r));
                    cell.setTag(component(r));
                    return cell;
                }
            };
            grid.setAdapter(ad);
            TextView[] head = new TextView[2];
            if (w11) {
                if (st.template == Style.WIN11) grid.setNumColumns(6);
                LinearLayout h = row(0); // "Fixados"            [Todos os apps ›]
                h.setPadding(px(8), 0, 0, px(8));
                head[0] = new TextView(ui);
                head[0].setText("Fixados");
                head[0].setTextColor(0xFFF2F4F8);
                head[0].setTextSize(15);
                head[0].setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                h.addView(head[0], new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                head[1] = new TextView(ui);
                head[1].setText("Todos os apps  ›");
                head[1].setTextColor(0xFFF2F4F8);
                head[1].setTextSize(12);
                head[1].setPadding(px(12), px(5), px(12), px(5));
                head[1].setBackground(round(0x1FFFFFFF, 6));
                head[1].setOnClickListener(v -> {
                    allApps[0] = !allApps[0];
                    head[0].setText(allApps[0] ? "Todos os apps" : "Fixados");
                    head[1].setText(allApps[0] ? "‹  Voltar" : "Todos os apps  ›");
                    grid.setNumColumns(allApps[0] ? 1 : 6);
                    shown.clear();
                    shown.addAll(allApps[0] ? all : pins);
                    ad.notifyDataSetChanged();
                });
                h.addView(head[1]);
                m.addView(h);
            }
            m.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
            if (w11) { // rodapé: usuário e energia
                View line = new View(ui);
                line.setBackgroundColor(0x1FFFFFFF);
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
                llp.setMargins(-px(24), px(10), -px(24), px(8));
                m.addView(line, llp);
                LinearLayout f = row(0);
                TextView av = new TextView(ui);
                String who = android.os.Build.MODEL;
                av.setText(who.substring(0, 1).toUpperCase(Locale.ROOT));
                av.setGravity(Gravity.CENTER);
                av.setTextColor(0xFFFFFFFF);
                av.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                av.setBackground(round(0xFF4F7CFF, 16));
                f.addView(av, new LinearLayout.LayoutParams(px(32), px(32)));
                TextView name = new TextView(ui);
                name.setText(who);
                name.setTextColor(0xFFF2F4F8);
                name.setTextSize(13);
                name.setPadding(px(12), 0, 0, 0);
                f.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                f.addView(button(R.drawable.ic_settings, 20, v -> { hideMenu(); settings(0); }));
                f.addView(button(R.drawable.ic_power, 20, this::power));
                m.addView(f);
            }

            LinearLayout foot = row(0); // pesquisa embaixo, como no DroidX; engrenagem = recursos do TelaPonte
            foot.setBackground(round(st.template == Style.WIN11 ? 0x40000000 : 0x26FFFFFF, st.template == Style.WIN11 ? 22 : 22));
            foot.setPadding(px(18), 0, px(4), 0);
            EditText search = new EditText(ui);
            search.setHint("Pesquisar");
            search.setSingleLine();
            search.setTextColor(0xFFF2F4F8);
            search.setHintTextColor(0xFFAAB0BC);
            search.setTextSize(15);
            search.setBackground(null);
            search.setImeOptions(EditorInfo.IME_ACTION_GO);
            foot.addView(search, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (st.template == Style.WIN11) { // lupa à esquerda; configurações ficam no rodapé
                ImageView lupa = new ImageView(ui);
                lupa.setImageResource(R.drawable.ic_search);
                lupa.setAlpha(0.7f);
                foot.addView(lupa, 0, new LinearLayout.LayoutParams(px(18), px(18)));
                search.setPadding(px(12), 0, 0, 0);
                search.setHint("Pesquisar aplicativos");
            } else foot.addView(button(R.drawable.ic_settings, 20, v -> features()));
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(44));
            if (st.template == Style.WIN11) { // Windows 11: pesquisa em cima
                flp.bottomMargin = px(14);
                m.addView(foot, 0, flp);
            } else {
                flp.topMargin = px(10);
                m.addView(foot, flp);
            }

            search.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void afterTextChanged(Editable s) {
                    String q = s.toString().toLowerCase(Locale.ROOT).trim();
                    shown.clear();
                    if (q.isEmpty() && !allApps[0]) shown.addAll(pins);
                    else for (ResolveInfo r : all) if (labels.get(r).toLowerCase(Locale.ROOT).contains(q)) shown.add(r);
                    if (head[0] != null) head[0].setText(q.isEmpty() ? (allApps[0] ? "Todos os apps" : "Fixados") : "Resultados");
                    ad.notifyDataSetChanged();
                }
            });
            search.setOnKeyListener((v, k, e) -> { // Esc / voltar fecham
                if ((k == KeyEvent.KEYCODE_ESCAPE || k == KeyEvent.KEYCODE_BACK) && e.getAction() == KeyEvent.ACTION_UP) { hideMenu(); return true; }
                return false;
            });
            search.setOnEditorActionListener((v, a, e) -> {
                if (!shown.isEmpty()) { launch(component(shown.get(0)), this); hideMenu(); } // Enter abre o primeiro
                return true;
            });
            m.setOnTouchListener((v, e) -> { // clicar fora do menu fecha
                if (e.getAction() == MotionEvent.ACTION_OUTSIDE) hideMenu();
                return false;
            });
            m.setTag(search);
            return m;
        }

        /** Botão de energia do menu iniciar (pelo Shizuku). */
        void power(View anchor) {
            Map<String, Runnable> m = new java.util.LinkedHashMap<>();
            m.put("Bloquear", () -> sh("input keyevent 223"));
            m.put("Reiniciar", () -> sh("svc power reboot"));
            m.put("Desligar", () -> sh("svc power shutdown"));
            popup(anchor, m);
        }

        /** Acrílico do Windows: desfoca o que está atrás, só na área da janela (se o aparelho suportar). */
        void acrylic(View v, int color, float radiusDp) {
            if (android.os.Build.VERSION.SDK_INT < 31 || !wm.isCrossWindowBlurEnabled()) return;
            v.post(() -> {
                try { // ViewRootImpl.createBackgroundBlurDrawable: o mesmo que Window.setBackgroundBlurRadius usa
                    Object root = View.class.getMethod("getViewRootImpl").invoke(v);
                    Drawable d = (Drawable) root.getClass().getMethod("createBackgroundBlurDrawable").invoke(root);
                    d.getClass().getMethod("setBlurRadius", int.class).invoke(d, px(36));
                    d.getClass().getMethod("setCornerRadius", float.class).invoke(d, (float) px(radiusDp));
                    d.getClass().getMethod("setColor", int.class).invoke(d, (color & 0xFFFFFF) | 0xB8000000);
                    v.setBackground(d);
                } catch (Exception e) {
                    Log.w(TAG, "sem desfoque", e);
                }
            });
        }

        void toggleMenu() {
            if (menu.getVisibility() == View.VISIBLE) { hideMenu(); return; }
            if (SystemClock.uptimeMillis() - hiddenAt < 400) return; // o clique no botão já fechou (toque fora)
            menu.setVisibility(View.VISIBLE);
            menuLp.flags &= ~(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            // NOT_TOUCH_MODAL: toques fora vão para a barra e os apps (e o menu recebe ACTION_OUTSIDE e fecha)
            menuLp.flags |= WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
            wm.updateViewLayout(menu, menuLp);
            EditText search = (EditText) menu.getTag();
            search.setText("");
            search.requestFocus();
        }

        void hideMenu() {
            if (menu == null || menu.getVisibility() != View.VISIBLE) return;
            menu.setVisibility(View.GONE);
            hiddenAt = SystemClock.uptimeMillis();
            menuLp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            menuLp.flags &= ~WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
            wm.updateViewLayout(menu, menuLp);
        }
    }

    // ---------- apps abertos (barra) ----------

    private static volatile String stacks = "";
    private static java.util.Set<String> homes;

    private static void shell(String cmd) { new Thread(() -> Shell.sh(cmd)).start(); }

    /** Comando pelo Shizuku fora da thread da tela (painéis da bandeja). */
    static void sh(String cmd) {
        if (Shell.ok()) shell(cmd);
        else android.widget.Toast.makeText(app, "Precisa do Shizuku ativo", android.widget.Toast.LENGTH_SHORT).show();
    }

    /** Launchers instalados: não aparecem como "abertos" na barra. */
    private static java.util.Set<String> homes() {
        if (homes == null) {
            homes = new java.util.HashSet<>();
            homes.add(app.getPackageName());
            for (ResolveInfo r : app.getPackageManager().queryIntentActivities(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)) homes.add(r.activityInfo.packageName);
        }
        return homes;
    }

    /** Lê "am stack list" a cada 3 s (pelo Shizuku) e atualiza as barras. */
    private static void poll() {
        new Thread(() -> {
            String s = Shell.ok() ? Shell.sh("am stack list") : "";
            main().post(() -> {
                stacks = s;
                for (Screen x : screens) x.refresh();
            });
        }).start();
        main().postDelayed(Desk::poll, 3000);
    }

    private static final Pattern TASK = Pattern.compile("taskId=\\d+: ([\\w.]+)/([\\w.]+)");

    /** Chave da janela: o pacote; para as telas do próprio TelaPonte (Navegador), o nome da classe. */
    static String key(ComponentName cn) {
        return cn.getPackageName().equals(app.getPackageName()) ? cn.getClassName() : cn.getPackageName();
    }

    static final String BROWSER = "com.telaponte.BrowserActivity";

    /** Pacotes com tarefa na tela {@code disp}, na ordem do "am stack list" (mais recente primeiro). Puro, para o teste. */
    static List<String> running(String stackList, int disp) {
        List<String> out = new ArrayList<>();
        int d = -1;
        for (String line : stackList.split("\n")) {
            Matcher m = ROOT.matcher(line);
            if (m.find()) d = Integer.parseInt(m.group(2));
            else if (d == disp && (m = TASK.matcher(line)).find()) {
                String k = m.group(2).equals(BROWSER) ? BROWSER : m.group(1);
                if (!out.contains(k)) out.add(k);
            }
        }
        return out;
    }

    /** Atalhos na área de trabalho do tablet, na ordem salva. */
    static List<ComponentName> desktop() {
        List<ComponentName> l = new ArrayList<>();
        for (String c : prefs().getString("desktop", "").split(";"))
            if (!c.isEmpty()) { ComponentName cn = ComponentName.unflattenFromString(c.split("@")[0]); if (cn != null) l.add(cn); }
        return l;
    }

    static void toggleDesktop(ComponentName cn) {
        StringBuilder b = new StringBuilder();
        boolean had = false;
        for (String c : prefs().getString("desktop", "").split(";")) {
            if (c.isEmpty()) continue;
            if (c.split("@")[0].equals(cn.flattenToString())) { had = true; continue; }
            b.append(c).append(';');
        }
        if (!had) b.append(cn.flattenToString()).append(';');
        prefs().edit().putString("desktop", b.toString()).apply();
        for (HomeActivity h : new HomeActivity[]{HomeActivity.instance, HomeActivity.monitor}) if (h != null) h.icons();
    }

    /** Abre um painel da bandeja na tela {@code display} (as Configurações usam para Wi-Fi e Bluetooth). */
    static void panel(String which, int display) {
        for (Screen s : screens) if (s.id == display) {
            if (which.equals("wifi")) s.toggleFly("wifi", () -> Panels.wifi(s));
            else s.toggleFly("bt", () -> Panels.bluetooth(s));
        }
    }

    static Screen tablet() { return tab; }

    static Screen screenOf(int display) {
        for (Screen s : screens) if (s.id == display) return s;
        return null;
    }

    static SharedPreferences prefs() { return app.getSharedPreferences("desk", Context.MODE_PRIVATE); }

    private static List<ComponentName> pinned() {
        List<ComponentName> out = new ArrayList<>();
        String s = prefs().getString("pins", null);
        if (s == null) {
            PackageManager pm = app.getPackageManager();
            for (String p : DEFAULT_PINS) {
                Intent i = pm.getLaunchIntentForPackage(p);
                if (i != null && i.getComponent() != null) out.add(i.getComponent());
            }
        } else {
            for (String c : s.split(";")) {
                ComponentName cn = ComponentName.unflattenFromString(c);
                if (cn != null) out.add(cn);
            }
        }
        return out;
    }

    private static void togglePin(ComponentName cn) {
        List<ComponentName> p = pinned();
        if (!p.remove(cn)) p.add(cn);
        StringBuilder sb = new StringBuilder();
        for (ComponentName c : p) sb.append(c.flattenToString()).append(';');
        prefs().edit().putString("pins", sb.toString()).apply();
        for (Screen s : screens) s.refresh();
    }

    private static ComponentName component(ResolveInfo r) {
        return new ComponentName(r.activityInfo.packageName, r.activityInfo.name);
    }

    // ---------- abrir apps ----------

    /**
     * Abre o app na tela {@code s} (monitor ou tablet), em janela. Se ele já estiver aberto na outra tela
     * (ex.: Termux no tablet), traz a tarefa. Tudo pelo shell: só o "am start --windowingMode" põe em janela
     * uma tarefa que já existe.
     */
    static void launch(ComponentName cn, Screen s) { launch(cn, s, false); }

    /** Fecha as janelas do pacote nesta tela (como o X da janela). */
    static void close(String pkg, int display) {
        new Thread(() -> {
            for (int i = 0; i < 5; i++) { // uma tarefa por vez
                String t = taskOf(Shell.sh("am stack list"), pkg, display, true);
                if (t == null) break;
                Shell.sh("am stack remove " + t);
            }
            main().post(() -> { for (Screen x : screens) x.tasksKey = ""; });
        }).start();
    }

    /** Janelas maximizadas pelo menu da barra: tamanho para restaurar. */
    static final Map<String, android.graphics.Rect> maxed = new java.util.concurrent.ConcurrentHashMap<>();

    static void maximize(String pkg, Screen s) {
        new Thread(() -> {
            String k = pkg + "@" + s.id;
            android.graphics.Rect now = Windows.bounds(pkg, s.id);
            if (maxed.containsKey(k)) { Windows.resize(pkg, s.id, maxed.remove(k)); return; }
            if (now != null) maxed.put(k, now);
            android.graphics.Rect full = new android.graphics.Rect(0, 0, s.sw, s.sh - s.barH);
            if (!Windows.isWindow(pkg, s.id)) Windows.toWindow(pkg, s.id, full); else Windows.resize(pkg, s.id, full);
        }).start();
    }

    static void launch(ComponentName cn, Screen s, boolean full) {
        int id = s.id;
        int off = (cascade++ % 6) * s.px(32), x = s.sw / 8 + off, y = s.sh / 12 + off;
        // janela com menos de 600dp: Chrome e outros mudam para o layout de celular. Nesse caso, ocupa a área acima da barra
        String bounds = s.sw * 3 / 5 / s.dp < 640 || s.sh * 2 / 3 / s.dp < 600 ? "0 0 " + s.sw + " " + (s.sh - s.barH)
                : x + " " + y + " " + (x + s.sw * 3 / 5) + " " + (y + s.sh * 2 / 3);
        String pkg = key(cn);
        if (!Shell.ok()) { // sem Shizuku: abre normal (tela cheia) na tela pedida
            app.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(cn)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
                    android.app.ActivityOptions.makeBasic().setLaunchDisplayId(id).toBundle());
            return;
        }
        new Thread(() -> {
            String away = taskOf(Shell.sh("am stack list"), pkg, id, false);
            if (away != null) Shell.sh("am display move-stack " + away + " " + id);
            Log.i(TAG, "abrir " + cn.flattenToShortString() + " na tela " + id + (away != null ? " (trazido da outra)" : "") + ": "
                    + Shell.sh("am start --display " + id + " --windowingMode " + (full ? 1 : 5) + " -f 0x10200000 -n " + cn.flattenToShortString()).trim());
            if (full) return; // tela cheia: sem posição de janela
            // ponytail: posição em cascata a cada abertura; lembrar posição por app quando incomodar
            String[] b = bounds.split(" ");
            android.graphics.Rect r = new android.graphics.Rect(Integer.parseInt(b[0]), Integer.parseInt(b[1]), Integer.parseInt(b[2]), Integer.parseInt(b[3]));
            if (!Windows.isWindow(pkg, id)) Windows.toWindow(pkg, id, r); // já estava em tela cheia: vira janela com _ □ X
            else if (!maxed.containsKey(pkg + "@" + id)) Windows.resize(pkg, id, r);
        }).start();
    }

    private static final Pattern ROOT = Pattern.compile("RootTask id=(\\d+).*?displayId=(\\d+)");

    /** Lê "am stack list": id da tarefa do pacote que está (onDesk) ou não está na tela {@code desk}; null se não houver. */
    static String taskOf(String stackList, String pkg, int desk, boolean onDesk) {
        String root = null;
        int disp = -1;
        for (String line : stackList.split("\n")) {
            Matcher m = ROOT.matcher(line);
            if (m.find()) {
                root = m.group(1);
                disp = Integer.parseInt(m.group(2));
            } else if (root != null && (disp == desk) == onDesk && line.contains("taskId=")
                    && (line.contains(": " + pkg + "/") || line.contains("/" + pkg + " "))) {
                return root;
            }
        }
        return null;
    }

    /** Fundo do desk no monitor: o mesmo papel de parede do tablet (recortado no centro); sem ele, um degradê. */
    static int[] wallpaper(Context ctx, int w, int h) {
        if (app == null) app = ctx.getApplicationContext();
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(b);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
        android.graphics.Bitmap sys = systemWallpaper();
        if (sys != null) {
            float k = Math.max(w / (float) sys.getWidth(), h / (float) sys.getHeight()); // cobre a tela toda
            float sw = sys.getWidth() * k, sh = sys.getHeight() * k;
            c.drawBitmap(sys, null, new android.graphics.RectF((w - sw) / 2, (h - sh) / 2, (w + sw) / 2, (h + sh) / 2), p);
            sys.recycle();
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
            b.recycle();
            return px;
        }
        p.setShader(new android.graphics.LinearGradient(0, 0, w, h, 0xFF0B1230, 0xFF2A1250, android.graphics.Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(new android.graphics.RadialGradient(w * 0.72f, h * 0.35f, h * 0.8f, 0x664F7CFF, 0x004F7CFF, android.graphics.Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(new android.graphics.RadialGradient(w * 0.2f, h * 0.85f, h * 0.6f, 0x44C040FF, 0x00C040FF, android.graphics.Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        b.recycle();
        return px;
    }

    /**
     * Papel de parede do Android, lido com o shell (que tem READ_WALLPAPER_INTERNAL; o app não pode ler).
     * IWallpaperManager.getWallpaperWithFeature(pacote, feature, callback, FLAG_SYSTEM, params, usuário, recortado).
     */
    static android.graphics.Bitmap systemWallpaper() {
        try {
            Object wp = Shell.service("android.app.IWallpaperManager", "wallpaper");
            Object fd = Shell.method(wp, "getWallpaperWithFeature", 7)
                    .invoke(wp, "com.android.shell", null, null, 1, new android.os.Bundle(), 0, true);
            if (fd == null) return builtInWallpaper(); // sem arquivo: o tablet está com o papel de parede de fábrica
            try (android.os.ParcelFileDescriptor pfd = (android.os.ParcelFileDescriptor) fd) {
                return android.graphics.BitmapFactory.decodeFileDescriptor(pfd.getFileDescriptor());
            }
        } catch (Exception e) {
            Log.w(TAG, "papel de parede do sistema", e);
            return null;
        }
    }

    /** Papel de parede de fábrica (o app pode ler sem permissão). */
    private static android.graphics.Bitmap builtInWallpaper() {
        android.graphics.drawable.Drawable d = android.app.WallpaperManager.getInstance(app).getBuiltInDrawable();
        if (d instanceof android.graphics.drawable.BitmapDrawable) return ((android.graphics.drawable.BitmapDrawable) d).getBitmap();
        return null;
    }

    // ---------- ponteiro do Android no monitor (como o DroidX) ----------

    static final String FORCE = "force_desktop_mode_on_external_displays";

    /**
     * No Android 14 o ponteiro do mouse fica numa tela só; com o "modo desktop forçado em telas externas" ligado,
     * o sistema o põe na tela externa em janelas (o monitor). Ligar/desligar e mexer 1 px no tamanho da tela
     * (para o sistema recalcular) leva o ponteiro nativo de uma tela para a outra em ~0,3 s. Bloqueia.
     */
    private static void pointerOn(boolean monitor) {
        int d = display;
        if (d < 0) return;
        Shell.sh("settings put global " + FORCE + " " + (monitor ? 1 : 0));
        SystemClock.sleep(60); // o sistema lê a opção num observador próprio
        int want = monitor ? d : Display.DEFAULT_DISPLAY;
        if (!nudge() || pointerDisplay() != want) { // a tela invisível não bastou: jeito antigo (pisca)
            Shell.sh("wm size " + w + "x" + (h - 1) + " -d " + d + "; wm size reset -d " + d);
            Log.i(TAG, "ponteiro pelo jeito antigo");
        }
        Log.i(TAG, "mouse no " + (monitor ? "monitor" : "tablet"));
    }

    /**
     * Faz o sistema recalcular em que tela fica o ponteiro sem mexer em nenhuma tela de verdade: cria e apaga uma
     * tela invisível de 1x1 (o sistema recalcula a cada tela que entra ou sai). Antes, mudar 1 px na resolução do
     * monitor fazia ele piscar.
     */
    /** Tela onde o sistema pôs o ponteiro agora (-1 se não deu para ler). */
    private static int pointerDisplay() {
        java.util.regex.Matcher m = Pattern.compile("Pointer Display ID: (-?\\d+)").matcher(Shell.sh("dumpsys input"));
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    private static boolean nudge() {
        try {
            android.media.ImageReader r = android.media.ImageReader.newInstance(1, 1, PixelFormat.RGBA_8888, 1);
            android.hardware.display.VirtualDisplay v = app.getSystemService(DisplayManager.class)
                    .createVirtualDisplay("TelaPonte ponteiro", 1, 1, 160, r.getSurface(), 0);
            SystemClock.sleep(80);
            v.release();
            r.close();
            return true;
        } catch (Exception e) {
            Log.w(TAG, "nudge", e);
            return false;
        }
    }

    /**
     * Guarda para a tela do desk o modo "janelas". Sem isso, o modo de janelas do monitor vem do "modo desktop
     * forçado", que é ligado e desligado a cada passagem do mouse: as janelas viravam tela cheia e voltavam (piscava).
     */
    static void alwaysWindows(int id) {
        try {
            Object wms = Shell.service("android.view.IWindowManager", "window");
            Shell.method(wms, "setWindowingMode", 2).invoke(wms, id, Windows.FREEFORM);
            Log.i(TAG, "tela " + id + " em janelas: modo " + Shell.method(wms, "getWindowingMode", 1).invoke(wms, id));
        } catch (Exception e) {
            Log.w(TAG, "modo janelas no monitor", e);
        }
    }

    /** Guarda o valor original da opção (devolvido no fim do desk). Bloqueia. */
    static void saveForce(Context ctx) {
        if (app == null) app = ctx.getApplicationContext();
        if (!prefs().contains("force")) prefs().edit().putString("force", Shell.sh("settings get global " + FORCE).trim()).commit();
        Shell.sh("settings put global " + FORCE + " 0"); // o desk começa com o mouse no tablet
    }

    /** Devolve a opção ao valor de antes do desk (também se um desk anterior caiu). Bloqueia. */
    static void cleanup() {
        if (display >= 0 || !prefs().contains("force") || !Shell.ok()) return;
        String v = prefs().getString("force", "null");
        Shell.sh(v.equals("null") ? "settings delete global " + FORCE : "settings put global " + FORCE + " " + v);
        prefs().edit().remove("force").commit();
    }
}
