package com.telaponte;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Tela inicial do launcher TelaPonte: papel de parede com atalhos de apps (como a área de trabalho do Windows),
 * a barra de tarefas e o menu iniciar por cima (janelas sobrepostas, visíveis também sobre os apps em janela).
 * Botão direito no fundo: menu da área de trabalho. Botão direito num ícone: menu do atalho. Arrastar move o ícone.
 */
public class HomeActivity extends Activity {
    static HomeActivity instance; // o menu "Adicionar à área de trabalho" redesenha os ícones
    static MonitorHome monitor;   // a do monitor também

    private FrameLayout root;
    private float d;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (this instanceof MonitorHome) monitor = (MonitorHome) this; else instance = this;
        d = getResources().getDisplayMetrics().density;
        root = new FrameLayout(this);
        registerForContextMenu(root); // botão direito (ou segurar) no fundo: menu da área de trabalho
        setContentView(root);
        if (android.os.Build.VERSION.SDK_INT >= 30) { // como no DroidX: sem barras do sistema (a bandeja fica na barra de tarefas)
            getWindow().getInsetsController().hide(android.view.WindowInsets.Type.systemBars()); // nem a linha dos gestos
            getWindow().getInsetsController().setSystemBarsBehavior(
                    android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (instance == this) instance = null;
        if (monitor == this) monitor = null;
    }

    /** Tela do desk onde esta área de trabalho está (o tablet ou o monitor). */
    Desk.Screen screen() {
        Desk.Screen s = Desk.screenOf(getDisplay().getDisplayId());
        return s != null ? s : Desk.tablet();
    }

    @Override protected void onResume() {
        super.onResume();
        if (this instanceof MonitorHome) { icons(); return; } // no monitor a barra é do desk
        if (!Settings.canDrawOverlays(this)) {
            if (Shell.ok()) { // com Shizuku dá para liberar sozinho
                new Thread(() -> {
                    Shell.sh("appops set " + getPackageName() + " SYSTEM_ALERT_WINDOW allow");
                    runOnUiThread(this::recreate);
                }).start();
            } else {
                Toast.makeText(this, "Permita \"sobrepor a outros apps\" para mostrar a barra de tarefas", Toast.LENGTH_LONG).show();
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
            }
            return;
        }
        Desk.showTablet(this);
        icons();
        new Thread(Desk::cleanup).start(); // mouse preso numa tela de um desk que caiu
    }

    @Override public void onBackPressed() {
        // launcher: voltar não fecha a tela inicial
    }

    // ---------- atalhos da área de trabalho ----------

    private int px(float dp) { return Math.round(dp * d); }
    private int cellW() { return px(96); }
    private int cellH() { return px(104); }
    private int rows() { return Math.max(1, (getResources().getDisplayMetrics().heightPixels - px(60)) / cellH()); }

    /** Lê "componente@coluna,linha;..." e põe cada ícone na sua célula (sem posição: próxima livre, de cima para baixo). */
    void icons() {
        root.removeAllViews();
        String[] items = Desk.prefs().getString("desktop", "").split(";");
        java.util.Set<Integer> used = new java.util.HashSet<>();
        java.util.List<String[]> placed = new java.util.ArrayList<>();
        for (String it : items) {
            if (it.isEmpty()) continue;
            String[] p = it.split("@");
            int cell = -1;
            if (p.length > 1) {
                String[] cr = p[1].split(",");
                cell = Integer.parseInt(cr[0]) * 1000 + Integer.parseInt(cr[1]);
            }
            if (cell >= 0 && used.add(cell)) placed.add(new String[]{p[0], String.valueOf(cell)});
            else placed.add(new String[]{p[0], null});
        }
        int r = rows();
        for (String[] p : placed) {
            if (p[1] == null) { // próxima livre, coluna por coluna, como no Windows
                int c = 0;
                while (used.contains((c / r) * 1000 + c % r)) c++;
                int cell = (c / r) * 1000 + c % r;
                used.add(cell);
                p[1] = String.valueOf(cell);
            }
            ComponentName cn = ComponentName.unflattenFromString(p[0]);
            if (cn != null) add(cn, Integer.parseInt(p[1]) / 1000, Integer.parseInt(p[1]) % 1000);
        }
        save();
    }

    private void add(ComponentName cn, int col, int row) {
        PackageManager pm = getPackageManager();
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        v.setPadding(px(4), px(8), px(4), px(4));
        ImageView i = new ImageView(this);
        TextView t = new TextView(this);
        try {
            i.setImageDrawable(pm.getActivityIcon(cn));
            t.setText(pm.getActivityInfo(cn, 0).loadLabel(pm));
        } catch (PackageManager.NameNotFoundException e) {
            return; // desinstalado
        }
        v.addView(i, new LinearLayout.LayoutParams(px(48), px(48)));
        t.setTextColor(0xFFFFFFFF);
        t.setTextSize(12);
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(2);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setShadowLayer(4, 0, 1, 0xCC000000);
        t.setPadding(0, px(4), 0, 0);
        v.addView(t);
        v.setTag(cn);
        v.setX(px(12) + col * cellW());
        v.setY(px(12) + row * cellH());
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(px(6));
        bg.setColor(0);
        v.setBackground(bg);
        v.setOnHoverListener((x, e) -> {
            if (e.getAction() == MotionEvent.ACTION_HOVER_ENTER) bg.setColor(0x33FFFFFF);
            else if (e.getAction() == MotionEvent.ACTION_HOVER_EXIT) bg.setColor(0);
            return false;
        });
        drag(v, cn);
        root.addView(v, new FrameLayout.LayoutParams(cellW() - px(8), cellH() - px(8)));
    }

    /** Clique abre; botão direito ou segurar: menu do atalho; arrastar: move e encaixa na grade. */
    private void drag(View v, ComponentName cn) {
        float[] st = new float[4]; // toque inicial x,y e posição inicial do ícone
        boolean[] moved = {false}, menu = {false};
        Runnable hold = () -> { menu[0] = true; menu(v, cn); };
        v.setOnTouchListener((x, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if ((e.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0) { menu(v, cn); return true; }
                    st[0] = e.getRawX(); st[1] = e.getRawY(); st[2] = x.getX(); st[3] = x.getY();
                    moved[0] = false; menu[0] = false;
                    x.postDelayed(hold, 550);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - st[0], dy = e.getRawY() - st[1];
                    if (!moved[0] && Math.hypot(dx, dy) > px(8)) { moved[0] = true; x.removeCallbacks(hold); x.setAlpha(0.7f); x.bringToFront(); }
                    if (moved[0]) { x.setX(st[2] + dx); x.setY(st[3] + dy); }
                    return true;
                case MotionEvent.ACTION_UP:
                    x.removeCallbacks(hold);
                    x.setAlpha(1f);
                    if (moved[0]) snap(x, st[2], st[3]);
                    else if (!menu[0] && (e.getButtonState() & MotionEvent.BUTTON_SECONDARY) == 0) Desk.launch(cn, screen());
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    x.removeCallbacks(hold);
                    x.setAlpha(1f);
                    if (moved[0]) { x.setX(st[2]); x.setY(st[3]); }
                    return true;
            }
            return false;
        });
    }

    /** Encaixa na célula mais próxima; se estiver ocupada, volta para onde estava. */
    private void snap(View v, float ox, float oy) {
        int maxCol = Math.max(0, (root.getWidth() - px(12)) / cellW() - 1);
        int col = Math.max(0, Math.min(maxCol, Math.round((v.getX() - px(12)) / cellW())));
        int row = Math.max(0, Math.min(rows() - 1, Math.round((v.getY() - px(12)) / cellH())));
        float nx = px(12) + col * cellW(), ny = px(12) + row * cellH();
        for (int i = 0; i < root.getChildCount(); i++) {
            View o = root.getChildAt(i);
            if (o != v && Math.abs(o.getX() - nx) < 1 && Math.abs(o.getY() - ny) < 1) { nx = ox; ny = oy; break; }
        }
        v.animate().x(nx).y(ny).setDuration(120).start();
        v.postDelayed(this::save, 150);
    }

    private void save() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < root.getChildCount(); i++) {
            View v = root.getChildAt(i);
            if (!(v.getTag() instanceof ComponentName)) continue;
            int col = Math.round((v.getX() - px(12)) / cellW()), row = Math.round((v.getY() - px(12)) / cellH());
            b.append(((ComponentName) v.getTag()).flattenToString()).append('@').append(col).append(',').append(row).append(';');
        }
        Desk.prefs().edit().putString("desktop", b.toString()).apply();
    }

    private void menu(View v, ComponentName cn) {
        PopupMenu m = new PopupMenu(this, v);
        m.getMenu().add("Abrir").setOnMenuItemClickListener(i -> { Desk.launch(cn, screen()); return true; });
        m.getMenu().add("Abrir em tela cheia").setOnMenuItemClickListener(i -> { Desk.launch(cn, screen(), true); return true; });
        m.getMenu().add("Remover da área de trabalho").setOnMenuItemClickListener(i -> { Desk.toggleDesktop(cn); return true; });
        m.show();
    }

    // ---------- menu da área de trabalho ----------

    @Override public void onCreateContextMenu(android.view.ContextMenu m, View v, android.view.ContextMenu.ContextMenuInfo info) {
        m.add("Aplicativos").setOnMenuItemClickListener(i -> { screen().toggleMenu(); return true; });
        m.add("Adicionar atalho (botão direito num app da gaveta)").setOnMenuItemClickListener(i -> { screen().toggleMenu(); return true; });
        m.add("Organizar ícones").setOnMenuItemClickListener(i -> {
            Desk.prefs().edit().putString("desktop", Desk.prefs().getString("desktop", "").replaceAll("@[0-9]+,[0-9]+", "")).apply();
            icons();
            return true;
        });
        m.add("Personalizar").setOnMenuItemClickListener(i -> go(new Intent(this, SettingsActivity.class).putExtra("page", 1)));
        m.add("Papel de parede").setOnMenuItemClickListener(i ->
                go(Intent.createChooser(new Intent(Intent.ACTION_SET_WALLPAPER), "Papel de parede")));
        m.add("Configurações").setOnMenuItemClickListener(i -> go(new Intent(this, SettingsActivity.class).putExtra("page", 0)));
        m.add("Espelhar e transmitir").setOnMenuItemClickListener(i -> go(new Intent(this, MainActivity.class)));
    }

    private boolean go(Intent i) {
        startActivity(i);
        return true;
    }
}
