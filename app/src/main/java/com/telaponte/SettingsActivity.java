package com.telaponte;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * Configurações do launcher, no formato das do DroidX (estilo Windows 11): menu lateral com as categorias e,
 * à direita, cartões e opções. Mudanças de aparência refazem a barra e a gaveta na hora (Desk.restyle).
 */
public class SettingsActivity extends Activity {
    private static final String[] PAGES = {"Início", "Personalização", "Modo Desktop", "Sistema"};
    private static final int BG = 0xFF1C1C1E, CARD = 0xFF2B2B2E, CHIP = 0xFF323236, CHIP_ON = 0xFF5B6CFF, TEXT = 0xFFF2F4F8, DIM = 0xFFA8ADB8;

    private SharedPreferences p;
    private LinearLayout content;
    private ScrollView scroll;
    private final List<TextView> nav = new ArrayList<>();
    private float d;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        d = getResources().getDisplayMetrics().density;
        p = getSharedPreferences("desk", MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setBackgroundColor(BG);

        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setPadding(px(16), px(24), px(16), px(16));
        TextView app = text("TelaPonte", 22, TEXT);
        app.setTypeface(null, android.graphics.Typeface.BOLD);
        side.addView(app);
        TextView dev = text(Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE, 13, DIM);
        dev.setPadding(0, px(2), 0, px(20));
        side.addView(dev);
        for (int i = 0; i < PAGES.length; i++) {
            int page = i;
            TextView t = text(PAGES[i], 16, TEXT);
            t.setPadding(px(14), px(12), px(14), px(12));
            t.setOnClickListener(v -> show(page));
            side.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            nav.add(t);
        }
        root.addView(side, new LinearLayout.LayoutParams(px(260), ViewGroup.LayoutParams.MATCH_PARENT));

        scroll = new ScrollView(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(px(28), px(24), px(32), px(32));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        setContentView(root);
        show(0);
    }

    private void show(int page) {
        for (int i = 0; i < nav.size(); i++) nav.get(i).setBackground(round(i == page ? CARD : 0, 8));
        content.removeAllViews();
        scroll.scrollTo(0, 0);
        switch (page) {
            case 0: home(); break;
            case 1: personalization(); break;
            case 2: desktop(); break;
            default: system();
        }
    }

    // ---------- páginas ----------

    private void home() {
        title("Início", "Visão geral do aparelho e do TelaPonte");
        android.app.role.RoleManager rm = Build.VERSION.SDK_INT >= 29 ? getSystemService(android.app.role.RoleManager.class) : null;
        boolean isHome = rm != null && rm.isRoleHeld(android.app.role.RoleManager.ROLE_HOME);
        card(Build.MANUFACTURER + " " + Build.MODEL,
                "Android " + Build.VERSION.RELEASE
                        + "\n" + (isHome ? "● É o launcher padrão" : "● Ainda não é o launcher padrão")
                        + "\n" + (Shell.ok() ? "● Shizuku ativo" : "● Shizuku desligado: janelas, modo desk e trava da barra precisam dele")
                        + "\n" + (DeskAccess.instance != null ? "● Barra por cima da linha de gestos" : "● Acessibilidade da barra desligada"),
                null);
        section("Acesso rápido");
        card("Personalização", "Modelo, cores, transparência, ícones e barra de status", v -> show(1));
        card("Modo Desktop", "Monitor USB, posição do monitor e mouse", v -> show(2));
        card("Recursos", "Espelhar no monitor USB, transmitir e receber por Wi-Fi, modo desk",
                v -> startActivity(new Intent(this, MainActivity.class)));
    }

    private void personalization() {
        title("Personalização", "Modelo, cores, ícones, barra de tarefas e gaveta de aplicativos");
        section("Modelo");
        chips(Style.TEMPLATES, p.getInt("template", Style.DEX), i -> set("template", i));
        note("Samsung DeX: gaveta de vidro no centro, grade larga e busca embaixo.  Windows 11: gaveta menor no centro, "
                + "busca em cima.  Windows 10: ícones à esquerda e lista de apps colada no canto.");
        section("Cor");
        chips(Style.COLORS, p.getInt("color", 0), i -> set("color", i));
        section("Opacidade da barra de tarefas");
        slider(p.getInt("opacity", 85), 30, 100, v -> set("opacity", v));
        section("Tamanho dos ícones");
        chips(Style.SIZES, p.getInt("iconSize", 1), i -> set("iconSize", i));
        section("Nomes dos aplicativos na gaveta");
        chips(new String[]{"Mostrar", "Ocultar"}, p.getBoolean("names", true) ? 0 : 1, i -> setBool("names", i == 0));
        section("Ícones da barra de tarefas");
        chips(new String[]{"No centro", "À esquerda"}, p.getBoolean("left", false) ? 1 : 0, i -> setBool("left", i == 1));
        section("Barra de status do Android");
        chips(new String[]{"Esconder ícones e relógio", "Mostrar"}, p.getBoolean("lockStatus", true) ? 0 : 1,
                i -> setBool("lockStatus", i == 0));
        note("Como no DroidX: a barra de cima fica vazia mesmo quando aparece com o mouse; as notificações continuam no sino da barra de tarefas. Precisa do Shizuku.");
        section("Papel de parede");
        card("Mudar papel de parede", "Escolher no aparelho",
                v -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SET_WALLPAPER), "Papel de parede")));
    }

    private void desktop() {
        title("Modo Desktop", "Área de trabalho no monitor USB, com o tablet como segunda tela");
        card("Ligar / desligar o modo desk", "Abre os recursos do TelaPonte (precisa do Shizuku e do monitor conectado)",
                v -> startActivity(new Intent(this, MainActivity.class)));
        section("Posição do monitor em relação ao tablet");
        String[] sides = new String[Desk.SIDES.length];
        for (int i = 0; i < sides.length; i++) sides[i] = Character.toUpperCase(Desk.SIDES[i].charAt(0)) + Desk.SIDES[i].substring(1);
        chips(sides, p.getInt("side", Desk.RIGHT), Desk::setSide);
        note("O ponteiro do mouse passa para o monitor ao encostar na borda do tablet desse lado, e volta pela borda "
                + "do monitor que dá para o tablet.");
    }

    private void system() {
        title("Sistema", "Launcher padrão, permissões e configurações do Android");
        card("Usar como launcher padrão", "O Android pergunta qual launcher usar: escolha TelaPonte", v -> {
            android.app.role.RoleManager rm = getSystemService(android.app.role.RoleManager.class);
            if (Build.VERSION.SDK_INT >= 29 && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME)
                    && !rm.isRoleHeld(android.app.role.RoleManager.ROLE_HOME))
                startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME), 9);
            else startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
        });
        card("Barra por cima da linha de gestos", (DeskAccess.instance != null ? "Ligada" : "Desligada")
                        + " · ligue \"Barra do TelaPonte\" em Acessibilidade (se o Android bloquear: Info do app → ⋮ → permitir configurações restritas)",
                v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        card("Configurações do Android", "Abre as configurações do sistema", v -> startActivity(new Intent(Settings.ACTION_SETTINGS)));
    }

    // ---------- salvar ----------

    private void set(String key, int v) {
        p.edit().putInt(key, v).apply();
        Desk.restyle();
    }

    private void setBool(String key, boolean v) {
        p.edit().putBoolean(key, v).apply();
        Desk.restyle();
    }

    // ---------- peças da tela ----------

    private int px(float dp) { return Math.round(dp * d); }

    private GradientDrawable round(int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(px(r));
        return g;
    }

    private TextView text(String s, float size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private void title(String t, String sub) {
        TextView h = text(t, 30, TEXT);
        h.setTypeface(null, android.graphics.Typeface.BOLD);
        content.addView(h);
        TextView s = text(sub, 15, DIM);
        s.setPadding(0, px(4), 0, px(12));
        content.addView(s);
    }

    private void section(String s) {
        TextView t = text(s, 15, TEXT);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setPadding(0, px(18), 0, px(8));
        content.addView(t);
    }

    private void note(String s) {
        TextView t = text(s, 13, DIM);
        t.setPadding(px(2), px(8), 0, 0);
        content.addView(t);
    }

    private void card(String t, String sub, View.OnClickListener click) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(18), px(14), px(18), px(14));
        c.setBackground(round(CARD, 8));
        c.addView(text(t, 16, TEXT));
        TextView s = text(sub, 13, DIM);
        s.setPadding(0, px(3), 0, 0);
        c.addView(s);
        if (click != null) c.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px(6);
        content.addView(c, lp);
    }

    /** Opções lado a lado (4 por linha); a escolhida fica destacada. */
    private void chips(String[] opts, int selected, IntConsumer pick) {
        List<TextView> all = new ArrayList<>();
        LinearLayout row = null;
        for (int i = 0; i < opts.length; i++) {
            if (i % 4 == 0) {
                row = new LinearLayout(this);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = px(6);
                content.addView(row, rlp);
            }
            int idx = i;
            TextView c = text(opts[i], 14, TEXT);
            c.setGravity(Gravity.CENTER);
            c.setPadding(px(8), px(11), px(8), px(11));
            c.setBackground(round(i == selected ? CHIP_ON : CHIP, 8));
            c.setOnClickListener(v -> {
                for (int j = 0; j < all.size(); j++) all.get(j).setBackground(round(j == idx ? CHIP_ON : CHIP, 8));
                pick.accept(idx);
            });
            all.add(c);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            lp.rightMargin = px(6);
            row.addView(c, lp);
        }
        for (int i = opts.length % 4; i != 0 && i < 4; i++) row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1)); // completa a linha
    }

    /** Controle deslizante em %; salva ao soltar. */
    private void slider(int value, int min, int max, IntConsumer done) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        SeekBar s = new SeekBar(this);
        s.setMax(max - min);
        s.setProgress(value - min);
        TextView label = text(value + "%", 14, TEXT);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) { label.setText((v + min) + "%"); }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) { done.accept(b.getProgress() + min); }
        });
        r.addView(s, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        r.addView(label, new LinearLayout.LayoutParams(px(56), ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(r);
    }
}
