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
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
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
 * Modo desk: a área de trabalho no monitor. A tela é criada pelo Shell (identidade do shell, via Shizuku);
 * aqui ficam a barra de tarefas, o menu iniciar e o cursor (janelas sobrepostas naquela tela)
 * e a tradução do touchpad/mouse do tablet em eventos de mouse no monitor.
 * Tudo estático e na thread principal: só existe um desk por vez.
 */
final class Desk {
    static final String TAG = "TelaPonteDesk";
    static final String[] DEFAULT_PINS = {"com.termux", "com.termux.x11", "com.google.android.apps.nbu.files",
            "com.android.chrome", "com.android.settings"};

    static int display = -1, w, h;
    static float cx, cy;
    private static int buttons, cascade;
    private static float dp;
    private static Context app, ui;
    private static WindowManager wm;
    private static View bar, menu, cursor, edge;
    private static WindowManager wm0; // tela do tablet
    private static LinearLayout pins;
    private static WindowManager.LayoutParams menuLp, cursorLp;
    private static Handler main() { return new Handler(Looper.getMainLooper()); }

    /** Desliga a tela do desk e as janelas dela. Qualquer thread. */
    static void stop() {
        Shell.release();
        main().post(() -> {
            for (View v : new View[]{cursor, menu, bar}) {
                try { if (v != null) wm.removeView(v); } catch (Exception ignored) {} // a tela já pode ter sumido
            }
            try { if (edge != null) wm0.removeView(edge); } catch (Exception ignored) {}
            bar = menu = cursor = edge = null;
            display = -1;
        });
    }

    // ---------- área de trabalho ----------

    /** Monta barra, menu e cursor na tela {@code id}. Thread principal. */
    static void show(Context ctx, int id, int width, int height, int dpi) {
        app = ctx.getApplicationContext();
        display = id;
        w = width;
        h = height;
        cx = w / 2f;
        cy = h / 2f;
        dp = dpi / 160f;
        Context dc = app.createDisplayContext(app.getSystemService(DisplayManager.class).getDisplay(id))
                .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
        ui = new android.view.ContextThemeWrapper(dc, R.style.App);
        wm = dc.getSystemService(WindowManager.class);

        bar = taskbar();
        wm.addView(bar, overlay(ViewGroup.LayoutParams.MATCH_PARENT, px(52), Gravity.BOTTOM, false));

        menu = startMenu();
        menu.setVisibility(View.GONE);
        menuLp = overlay(Math.min(px(720), w - px(32)), Math.min(px(520), h - px(90)), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, false);
        menuLp.y = px(60);
        menuLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        wm.addView(menu, menuLp);

        ImageView arrow = new ImageView(ui); // adicionado por último: fica acima da barra e do menu
        arrow.setImageResource(R.drawable.cursor);
        cursor = arrow;
        cursorLp = overlay(px(22), px(22), Gravity.TOP | Gravity.START, false);
        cursorLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        cursor.setVisibility(View.GONE); // só aparece com o mouse no monitor
        wm.addView(cursor, cursorLp);
        placeCursor();

        // borda direita do tablet: o ponteiro do mouse Bluetooth encostou → passa para o monitor (à direita)
        // ponytail: monitor sempre à direita do tablet; virar opção (esquerda/acima) quando precisar
        Context tc = app.createWindowContext(app.getSystemService(DisplayManager.class).getDisplay(0),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
        wm0 = tc.getSystemService(WindowManager.class);
        edge = new View(tc);
        edge.setOnHoverListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_HOVER_ENTER || e.getAction() == MotionEvent.ACTION_HOVER_MOVE) {
                cy = e.getY() / Math.max(1, v.getHeight()) * h; // mesma altura relativa
                cx = 0;
                placeCursor();
                app.startActivity(new Intent(app, BridgeActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            }
            return true;
        });
        WindowManager.LayoutParams elp = overlay(2, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END | Gravity.TOP, false);
        elp.flags |= WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        wm0.addView(edge, elp);
    }

    /** Mostra o cursor do monitor só enquanto o mouse está lá. */
    static void cursor(boolean on) {
        if (cursor != null) cursor.setVisibility(on ? View.VISIBLE : View.GONE);
        if (!on) hideMenu();
    }

    /** Nenhum botão do mouse segurado (não volta ao tablet no meio de um arrasto). */
    static boolean idle() { return buttons == 0; }

    private static WindowManager.LayoutParams overlay(int width, int height, int gravity, boolean focusable) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(width, height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                (focusable ? 0 : WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = gravity;
        lp.setFitInsetsTypes(0); // ignora a área da barra de navegação do sistema: a barra encosta na borda
        return lp;
    }

    private static int px(float d) { return Math.round(d * dp); }

    private static GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(px(radiusDp));
        return g;
    }

    /** Realce ao passar o mouse (o desk não tem toque, só cursor). */
    private static void hover(View v) {
        v.setBackground(round(0, 8));
        v.setOnHoverListener((x, e) -> {
            int a = e.getAction();
            if (a == MotionEvent.ACTION_HOVER_ENTER) ((GradientDrawable) x.getBackground()).setColor(0x33FFFFFF);
            else if (a == MotionEvent.ACTION_HOVER_EXIT) ((GradientDrawable) x.getBackground()).setColor(0);
            return false;
        });
    }

    private static View taskbar() {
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

    private static ImageView icon(Drawable d) {
        ImageView i = new ImageView(ui);
        i.setImageDrawable(d);
        i.setPadding(px(7), px(7), px(7), px(7));
        i.setLayoutParams(new LinearLayout.LayoutParams(px(44), px(44)));
        hover(i);
        return i;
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
        refreshPins();
    }

    private static void refreshPins() {
        pins.removeAllViews();
        PackageManager pm = app.getPackageManager();
        for (ComponentName cn : pinned()) {
            try {
                ImageView i = icon(pm.getActivityIcon(cn));
                i.setOnClickListener(v -> launch(cn));
                i.setOnLongClickListener(v -> { togglePin(cn); return true; });
                pins.addView(i);
            } catch (PackageManager.NameNotFoundException ignored) {
                // app desinstalado
            }
        }
    }

    private static View startMenu() {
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
            launch(component(shown.get(i)));
            hideMenu();
        });
        grid.setOnItemLongClickListener((p, v, i, id) -> {
            togglePin(component(shown.get(i))); // segurar = fixar/desafixar na barra
            return true;
        });
        m.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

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
            if (!shown.isEmpty()) { launch(component(shown.get(0))); hideMenu(); } // Enter abre o primeiro
            return true;
        });
        // clicar fora do menu fecha
        m.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_OUTSIDE) hideMenu();
            return false;
        });
        m.setTag(search);
        return m;
    }

    private static ComponentName component(ResolveInfo r) {
        return new ComponentName(r.activityInfo.packageName, r.activityInfo.name);
    }

    static void toggleMenu() {
        if (menu == null) return;
        if (menu.getVisibility() == View.VISIBLE) { hideMenu(); return; }
        menu.setVisibility(View.VISIBLE);
        menuLp.flags &= ~(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        menuLp.flags |= WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        wm.updateViewLayout(menu, menuLp);
        EditText search = (EditText) menu.getTag();
        search.setText("");
        search.requestFocus();
    }

    static void hideMenu() {
        if (menu == null || menu.getVisibility() != View.VISIBLE) return;
        menu.setVisibility(View.GONE);
        menuLp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        menuLp.flags &= ~WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        wm.updateViewLayout(menu, menuLp);
    }

    // ---------- abrir apps ----------

    /**
     * Abre o app no monitor, em janela. Se ele já estiver aberto no tablet (ex.: Termux), traz a tarefa para cá.
     * Tudo pelo shell: só o "am start --windowingMode" põe em janela uma tarefa que já existe.
     */
    static void launch(ComponentName cn) {
        int id = display;
        int off = (cascade++ % 6) * px(32), x = w / 8 + off, y = h / 12 + off;
        String bounds = x + " " + y + " " + (x + w * 3 / 5) + " " + (y + h * 2 / 3);
        String pkg = cn.getPackageName();
        new Thread(() -> {
            String away = taskOf(Shell.sh("am stack list"), pkg, id, false);
            if (away != null) Shell.sh("am display move-stack " + away + " " + id);
            Log.i(TAG, "abrir " + cn.flattenToShortString() + (away != null ? " (trazido do tablet)" : "") + ": "
                    + Shell.sh("am start --display " + id + " --windowingMode 5 -f 0x10200000 -n " + cn.flattenToShortString()).trim());
            // ponytail: posição em cascata a cada abertura; lembrar posição por app quando incomodar
            String here = taskOf(Shell.sh("am stack list"), pkg, id, true);
            if (here != null) Shell.sh("am task resize " + here + " " + bounds);
        }).start();
    }

    private static final Pattern ROOT = Pattern.compile("RootTask id=(\\d+).*?displayId=(\\d+)");

    /** Lê "am stack list": id da tarefa do pacote que está (onDesk) ou não está no desk; null se não houver. */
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

    /** Fundo do desk: degradê escuro com brilho, no estilo dos launchers desktop. */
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

    // ---------- mouse e teclado ----------

    private static void placeCursor() {
        if (cursor == null) return;
        cursorLp.x = Math.round(cx);
        cursorLp.y = Math.round(cy);
        wm.updateViewLayout(cursor, cursorLp);
    }

    static void move(float dx, float dy) {
        if (display < 0) return;
        cx = Math.max(0, Math.min(w - 1, cx + dx));
        cy = Math.max(0, Math.min(h - 1, cy + dy));
        placeCursor();
        mouse(buttons != 0 ? MotionEvent.ACTION_MOVE : MotionEvent.ACTION_HOVER_MOVE, 0, 0, 0);
    }

    static void press(int button, boolean down) {
        if (down) {
            boolean first = buttons == 0;
            buttons |= button;
            if (first) mouse(MotionEvent.ACTION_DOWN, 0, 0, 0);
            mouse(MotionEvent.ACTION_BUTTON_PRESS, button, 0, 0);
        } else if ((buttons & button) != 0) {
            buttons &= ~button;
            mouse(MotionEvent.ACTION_BUTTON_RELEASE, button, 0, 0);
            if (buttons == 0) mouse(MotionEvent.ACTION_UP, 0, 0, 0);
        }
    }

    static void click(int button) {
        Log.i(TAG, "clique " + button + " em " + Math.round(cx) + "," + Math.round(cy));
        press(button, true);
        press(button, false);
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

    static void tapKey(int code) {
        long t = SystemClock.uptimeMillis();
        key(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0));
        key(new KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0));
    }
}
