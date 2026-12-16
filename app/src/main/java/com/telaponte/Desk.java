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
 * anda no tablet normalmente; ao encostar na borda do lado do monitor, a BridgeActivity o captura e o cursor
 * passa a ser desenhado no monitor. Tudo estático e na thread principal: só existe um desk por vez.
 */
final class Desk {
    static final String TAG = "TelaPonteDesk";
    static final String[] DEFAULT_PINS = {"com.termux", "com.termux.x11", "com.google.android.apps.nbu.files",
            "com.android.chrome", "com.android.settings"};
    /** Lado do monitor em relação ao tablet. */
    static final int RIGHT = 0, LEFT = 1, TOP = 2, BOTTOM = 3;
    static final String[] SIDES = {"à direita", "à esquerda", "acima", "abaixo"};
    static final float EXIT_PUSH = 40;   // ajuste: quanto empurrar contra a borda do monitor para voltar ao tablet
    static final long REENTER_MS = 700;  // depois de voltar, o ponteiro está na borda: não reentrar logo

    static int display = -1, w, h;       // monitor
    static float cx, cy;                  // cursor no monitor
    static volatile boolean bridged;      // mouse está no monitor
    private static int buttons, cascade;
    private static float push;
    private static long backAt;
    private static Context app;
    private static Screen mon, tab; // monitor (só no modo desk) e tablet (sempre, é o launcher)
    private static final List<Screen> screens = new ArrayList<>();
    private static View cursor, edge;
    private static WindowManager.LayoutParams cursorLp;
    private static WindowManager wm0;
    private static Handler main() { return new Handler(Looper.getMainLooper()); }

    /** Desliga o monitor do desk (a barra do tablet continua: é o launcher). Qualquer thread. */
    static void stop() {
        Shell.release();
        RawMouse.stop();
        main().post(() -> {
            if (BridgeActivity.current != null) BridgeActivity.current.finish();
            if (mon != null) { mon.remove(); screens.remove(mon); }
            try { if (cursor != null) mon.wm.removeView(cursor); } catch (Exception ignored) {} // a tela já pode ter sumido
            try { if (edge != null) wm0.removeView(edge); } catch (Exception ignored) {}
            cursor = edge = null;
            mon = null;
            display = -1;
            for (Screen x : screens) x.sideLabel();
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
    }

    /** Monta o desk no monitor (tela {@code id}); o tablet vira a outra tela. Thread principal. */
    static void show(Context ctx, int id, int width, int height, int dpi) {
        showTablet(ctx);
        display = id;
        w = width;
        h = height;
        cx = w / 2f;
        cy = h / 2f;
        DisplayManager dm = app.getSystemService(DisplayManager.class);
        mon = new Screen(dm.getDisplay(id), w, h, dpi / 160f, true);
        screens.add(mon);
        Display tablet = dm.getDisplay(Display.DEFAULT_DISPLAY);

        ImageView arrow = new ImageView(mon.ui); // por último: acima da barra e do menu
        arrow.setImageResource(R.drawable.cursor);
        cursor = arrow;
        cursorLp = overlay(mon.px(22), mon.px(22), Gravity.TOP | Gravity.START, false);
        cursorLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        cursor.setVisibility(View.GONE); // só aparece com o mouse no monitor
        mon.wm.addView(cursor, cursorLp);
        placeCursor();

        wm0 = app.createWindowContext(tablet, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
                .getSystemService(WindowManager.class);
        addEdge();
        RawMouse.start();
        for (Screen x : screens) x.sideLabel();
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
    }

    /** Ponteiro entra no monitor pela borda oposta à do tablet, na mesma posição relativa {@code f}. */
    private static void enter(float f) {
        int s = side(), m = 4;
        if (s == RIGHT || s == LEFT) { cx = s == RIGHT ? m : w - 1 - m; cy = f * h; }
        else { cy = s == TOP ? h - 1 - m : m; cx = f * w; }
        push = 0;
        bridged = true;
        placeCursor();
        app.startActivity(new Intent(app, BridgeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
    }

    /** Chamado quando a BridgeActivity fecha: o mouse voltou ao tablet. */
    static void left() {
        bridged = false;
        backAt = SystemClock.uptimeMillis();
        if (cursor != null) cursor.setVisibility(View.GONE);
        if (mon != null) mon.hideMenu();
    }

    static void cursorShown() {
        if (cursor != null) cursor.setVisibility(View.VISIBLE);
    }

    private static void cycleSide() {
        prefs().edit().putInt("side", (side() + 1) % 4).apply();
        addEdge();
        for (Screen s : screens) s.sideLabel();
    }

    private static WindowManager.LayoutParams overlay(int width, int height, int gravity, boolean focusable) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(width, height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                (focusable ? 0 : WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = gravity;
        lp.setFitInsetsTypes(0); // encosta na borda (o monitor não tem barras do sistema)
        return lp;
    }

    // ---------- barra e menu (um conjunto por tela) ----------

    static final class Screen {
        final int id, sw, sh;
        final float dp;
        final boolean monitor;
        final Context ui;
        final WindowManager wm;
        View bar, menu;
        LinearLayout pins;
        TextView sideBtn;
        WindowManager.LayoutParams menuLp;

        Screen(Display d, int sw, int sh, float dp, boolean monitor) {
            this.id = d.getDisplayId();
            this.sw = sw;
            this.sh = sh;
            this.dp = dp;
            this.monitor = monitor;
            Context dc = app.createWindowContext(d, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
            ui = new android.view.ContextThemeWrapper(dc, R.style.App);
            wm = dc.getSystemService(WindowManager.class);

            bar = taskbar();
            WindowManager.LayoutParams blp = overlay(ViewGroup.LayoutParams.MATCH_PARENT, px(52), Gravity.BOTTOM, false);
            if (!monitor) blp.setFitInsetsTypes(WindowInsets.Type.systemBars()); // no tablet: acima da barra de gestos
            wm.addView(bar, blp);

            menu = startMenu();
            menu.setVisibility(View.GONE);
            menuLp = overlay(Math.min(px(720), sw - px(32)), Math.min(px(520), sh - px(110)),
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, false);
            menuLp.y = px(60);
            menuLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            if (!monitor) menuLp.setFitInsetsTypes(WindowInsets.Type.systemBars());
            wm.addView(menu, menuLp);
        }

        void remove() {
            for (View v : new View[]{menu, bar}) {
                try { if (v != null) wm.removeView(v); } catch (Exception ignored) {}
            }
        }

        int px(float d) { return Math.round(d * dp); }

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
                if (a == MotionEvent.ACTION_HOVER_ENTER) ((GradientDrawable) x.getBackground()).setColor(0x33FFFFFF);
                else if (a == MotionEvent.ACTION_HOVER_EXIT) ((GradientDrawable) x.getBackground()).setColor(0);
                return false;
            });
        }

        View taskbar() {
            LinearLayout b = new LinearLayout(ui);
            b.setGravity(Gravity.CENTER_VERTICAL);
            b.setPadding(px(10), 0, px(14), 0);
            b.setBackgroundColor(0xE6121620);

            ImageView start = icon(ui.getDrawable(R.drawable.ic_start));
            start.setOnClickListener(v -> toggleMenu());
            b.addView(start);
            b.addView(new View(ui), new LinearLayout.LayoutParams(0, 1, 1));

            pins = new LinearLayout(ui);
            b.addView(pins);
            refreshPins();
            b.addView(new View(ui), new LinearLayout.LayoutParams(0, 1, 1));

            TextClock clock = new TextClock(ui);
            clock.setFormat24Hour("HH:mm\nEEE, dd/MM");
            clock.setFormat12Hour("HH:mm\nEEE, dd/MM");
            clock.setGravity(Gravity.END);
            clock.setTextColor(0xFFF2F4F8);
            clock.setTextSize(11);
            b.addView(clock);
            return b;
        }

        ImageView icon(Drawable d) {
            ImageView i = new ImageView(ui);
            i.setImageDrawable(d);
            i.setPadding(px(7), px(7), px(7), px(7));
            i.setLayoutParams(new LinearLayout.LayoutParams(px(44), px(44)));
            hover(i);
            return i;
        }

        void refreshPins() {
            pins.removeAllViews();
            PackageManager pm = app.getPackageManager();
            for (ComponentName cn : pinned()) {
                try {
                    ImageView i = icon(pm.getActivityIcon(cn));
                    i.setOnClickListener(v -> launch(cn, this));
                    i.setOnLongClickListener(v -> { togglePin(cn); return true; });
                    pins.addView(i);
                } catch (PackageManager.NameNotFoundException ignored) {
                    // app desinstalado
                }
            }
        }

        View startMenu() {
            LinearLayout m = new LinearLayout(ui);
            m.setOrientation(LinearLayout.VERTICAL);
            m.setPadding(px(18), px(18), px(18), px(12));
            m.setBackground(round(0xF0181C26, 16));

            EditText search = new EditText(ui);
            search.setHint("Pesquisar apps");
            search.setSingleLine();
            search.setTextColor(0xFFF2F4F8);
            search.setHintTextColor(0xFF8A93A6);
            search.setTextSize(14);
            search.setBackground(round(0xFF232838, 20));
            search.setPadding(px(16), px(8), px(16), px(8));
            search.setImeOptions(EditorInfo.IME_ACTION_GO);
            m.addView(search);

            PackageManager pm = app.getPackageManager();
            List<ResolveInfo> all = pm.queryIntentActivities(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
            Map<ResolveInfo, String> labels = new HashMap<>();
            for (ResolveInfo r : all) labels.put(r, r.loadLabel(pm).toString());
            Collections.sort(all, (a, b) -> labels.get(a).compareToIgnoreCase(labels.get(b)));
            List<ResolveInfo> shown = new ArrayList<>(all);
            Map<ResolveInfo, Drawable> icons = new HashMap<>();

            GridView grid = new GridView(ui);
            grid.setNumColumns(6);
            grid.setVerticalSpacing(px(6));
            grid.setPadding(0, px(14), 0, 0);
            BaseAdapter ad = new BaseAdapter() {
                @Override public int getCount() { return shown.size(); }
                @Override public Object getItem(int i) { return shown.get(i); }
                @Override public long getItemId(int i) { return i; }
                @Override public View getView(int i, View v, ViewGroup parent) {
                    ResolveInfo r = shown.get(i);
                    LinearLayout cell = (LinearLayout) v;
                    if (cell == null) {
                        cell = new LinearLayout(ui);
                        cell.setOrientation(LinearLayout.VERTICAL);
                        cell.setGravity(Gravity.CENTER_HORIZONTAL);
                        cell.setPadding(px(4), px(8), px(4), px(8));
                        hover(cell);
                        cell.addView(new ImageView(ui), new LinearLayout.LayoutParams(px(40), px(40)));
                        TextView t = new TextView(ui);
                        t.setTextColor(0xFFF2F4F8);
                        t.setTextSize(11);
                        t.setSingleLine();
                        t.setGravity(Gravity.CENTER);
                        cell.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    }
                    Drawable d = icons.get(r);
                    if (d == null) icons.put(r, d = r.loadIcon(pm));
                    ((ImageView) cell.getChildAt(0)).setImageDrawable(d);
                    ((TextView) cell.getChildAt(1)).setText(labels.get(r));
                    return cell;
                }
            };
            grid.setAdapter(ad);
            grid.setOnItemClickListener((p, v, i, id) -> {
                launch(component(shown.get(i)), this);
                hideMenu();
            });
            grid.setOnItemLongClickListener((p, v, i, id) -> {
                togglePin(component(shown.get(i))); // segurar = fixar/desafixar na barra
                return true;
            });
            m.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

            sideBtn = new TextView(ui); // posição do monitor: clicar troca (direita → esquerda → acima → abaixo)
            sideBtn.setTextColor(0xFF8A93A6);
            sideBtn.setTextSize(12);
            sideBtn.setPadding(px(10), px(8), px(10), px(4));
            hover(sideBtn);
            sideBtn.setOnClickListener(v -> cycleSide());
            sideLabel();
            LinearLayout foot = new LinearLayout(ui);
            foot.addView(sideBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView feats = new TextView(ui); // recursos: espelhar, transmitir, receber, modo desk
            feats.setText("⚙  Recursos do TelaPonte");
            feats.setTextColor(0xFFF2F4F8);
            feats.setTextSize(12);
            feats.setPadding(px(10), px(8), px(10), px(4));
            hover(feats);
            feats.setOnClickListener(v -> {
                hideMenu();
                app.startActivity(new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        android.app.ActivityOptions.makeBasic().setLaunchDisplayId(id).toBundle());
            });
            foot.addView(feats);
            m.addView(foot);

            search.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void afterTextChanged(Editable s) {
                    String q = s.toString().toLowerCase(Locale.ROOT).trim();
                    shown.clear();
                    for (ResolveInfo r : all) if (labels.get(r).toLowerCase(Locale.ROOT).contains(q)) shown.add(r);
                    ad.notifyDataSetChanged();
                }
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

        void sideLabel() {
            sideBtn.setVisibility(display >= 0 ? View.VISIBLE : View.INVISIBLE); // só faz sentido com o monitor ligado
            sideBtn.setText("🖥  Monitor " + SIDES[side()] + " do tablet  ·  clique para mudar");
        }

        void toggleMenu() {
            if (menu.getVisibility() == View.VISIBLE) { hideMenu(); return; }
            menu.setVisibility(View.VISIBLE);
            menuLp.flags &= ~(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            menuLp.flags |= WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
            wm.updateViewLayout(menu, menuLp);
            EditText search = (EditText) menu.getTag();
            search.setText("");
            search.requestFocus();
        }

        void hideMenu() {
            if (menu == null || menu.getVisibility() != View.VISIBLE) return;
            menu.setVisibility(View.GONE);
            menuLp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            menuLp.flags &= ~WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
            wm.updateViewLayout(menu, menuLp);
        }
    }

    private static SharedPreferences prefs() { return app.getSharedPreferences("desk", Context.MODE_PRIVATE); }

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
        for (Screen s : screens) s.refreshPins();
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
    static void launch(ComponentName cn, Screen s) {
        int id = s.id;
        int off = (cascade++ % 6) * s.px(32), x = s.sw / 8 + off, y = s.sh / 12 + off;
        String bounds = x + " " + y + " " + (x + s.sw * 3 / 5) + " " + (y + s.sh * 2 / 3);
        String pkg = cn.getPackageName();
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
                    + Shell.sh("am start --display " + id + " --windowingMode 5 -f 0x10200000 -n " + cn.flattenToShortString()).trim());
            // ponytail: posição em cascata a cada abertura; lembrar posição por app quando incomodar
            String here = taskOf(Shell.sh("am stack list"), pkg, id, true);
            if (here != null) Shell.sh("am task resize " + here + " " + bounds);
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
            } else if (root != null && (disp == desk) == onDesk && line.contains("taskId=") && line.contains(": " + pkg + "/")) {
                return root;
            }
        }
        return null;
    }

    /** Fundo do desk no monitor: degradê escuro com brilho, no estilo dos launchers desktop. */
    static int[] wallpaper(int w, int h) {
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(b);
        android.graphics.Paint p = new android.graphics.Paint();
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

    // ---------- mouse e teclado no monitor ----------

    private static void placeCursor() {
        if (cursor == null) return;
        cursorLp.x = Math.round(cx);
        cursorLp.y = Math.round(cy);
        mon.wm.updateViewLayout(cursor, cursorLp);
    }

    /**
     * Quanto o movimento passa da borda do monitor que dá para o tablet (positivo = empurrando para fora).
     * Puro, para o teste.
     */
    static float overEdge(int side, float cx, float cy, float dx, float dy, int w, int h) {
        float nx = cx + dx, ny = cy + dy;
        switch (side) {
            case RIGHT: return -nx;           // tablet à esquerda do monitor
            case LEFT: return nx - (w - 1);
            case TOP: return ny - (h - 1);    // tablet abaixo do monitor
            default: return -ny;
        }
    }

    /** Move o cursor; devolve true quando o mouse deve voltar ao tablet (empurrou a borda o bastante). */
    static boolean moveOrLeave(float dx, float dy) {
        if (display < 0) return true;
        float over = overEdge(side(), cx, cy, dx, dy, w, h);
        if (over > 0 && buttons == 0) {
            push += over;
            if (push > EXIT_PUSH) return true;
        } else {
            push = 0;
        }
        cx = Math.max(0, Math.min(w - 1, cx + dx));
        cy = Math.max(0, Math.min(h - 1, cy + dy));
        placeCursor();
        mouse(buttons != 0 ? MotionEvent.ACTION_MOVE : MotionEvent.ACTION_HOVER_MOVE, 0, 0, 0);
        return false;
    }

    static final float MOUSE_SPEED = 1.2f; // ajuste: velocidade do cursor no monitor

    /** Um relatório do mouse bruto (RawMouse), com o mouse no monitor. Thread principal. */
    static void raw(int dx, int dy, int wheel, int hwheel, int pressed, int released) {
        if (!bridged) return;
        if ((dx != 0 || dy != 0) && moveOrLeave(dx * MOUSE_SPEED, dy * MOUSE_SPEED)) {
            if (BridgeActivity.current != null) BridgeActivity.current.finish(); // empurrou a borda: volta ao tablet
            return;
        }
        for (int b = 1; b <= 4; b <<= 1) {
            if ((pressed & b) != 0) press(b, true);
            if ((released & b) != 0) press(b, false);
        }
        if (wheel != 0 || hwheel != 0) scroll(wheel, hwheel);
    }

    static void press(int button, boolean down) {
        if (down) {
            boolean first = buttons == 0;
            buttons |= button;
            if (first) mouse(MotionEvent.ACTION_DOWN, 0, 0, 0);
            mouse(MotionEvent.ACTION_BUTTON_PRESS, button, 0, 0);
            if (first) Log.i(TAG, "clique " + button + " em " + Math.round(cx) + "," + Math.round(cy));
        } else if ((buttons & button) != 0) {
            buttons &= ~button;
            mouse(MotionEvent.ACTION_BUTTON_RELEASE, button, 0, 0);
            if (buttons == 0) mouse(MotionEvent.ACTION_UP, 0, 0, 0);
        }
    }

    static void scroll(float v, float hz) {
        mouse(MotionEvent.ACTION_SCROLL, 0, v, hz);
    }

    private static void mouse(int action, int actionButton, float v, float hz) {
        if (display >= 0) Shell.mouse(action, buttons, actionButton, cx, cy, v, hz);
    }

    static void key(KeyEvent e) {
        if (display >= 0) Shell.key(e);
    }
}
