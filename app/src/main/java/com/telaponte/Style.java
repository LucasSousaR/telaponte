package com.telaponte;

import android.content.SharedPreferences;

/** Aparência do launcher (Configurações → Personalização), lida das preferências "desk". */
final class Style {
    static final String[] TEMPLATES = {"Samsung DeX", "Windows 11", "Windows 10"};
    static final int DEX = 0, WIN11 = 1, WIN10 = 2;
    static final String[] COLORS = {"Do tema", "Azul", "Preto", "Grafite", "Roxo", "Verde", "Vermelho", "Rosa"};
    static final int[] RGB = {0x0E1117, 0x0F2350, 0x000000, 0x2A2C31, 0x2A1652, 0x0E3B27, 0x4C1515, 0x4C1638};
    static final String[] SIZES = {"Pequeno", "Médio", "Grande"};

    int template, color, size = 1, opacity = 75;
    boolean names = true, left, lockStatus = true;

    static Style load(SharedPreferences p) {
        Style s = new Style();
        s.template = p.getInt("template", DEX);
        s.color = p.getInt("color", 0);
        s.size = p.getInt("iconSize", 1);
        s.opacity = p.getInt("opacity", 75);
        s.names = p.getBoolean("names", true);
        s.left = p.getBoolean("left", false);
        s.lockStatus = p.getBoolean("lockStatus", true);
        return s;
    }

    /** Fundo da barra: a cor escolhida com a opacidade escolhida. */
    int bar() { return argb(opacity, RGB[color]); }

    /** Fundo da gaveta: a cor um pouco mais clara (efeito de vidro), quase opaca. */
    int panel() { return argb(Math.max(opacity, 88), mix(RGB[color], 0x5A5E68, color == 0 ? 0.75f : 0.4f)); }

    float barIcon() { return new float[]{24, 30, 36}[size]; }

    float drawerIcon() { return new float[]{38, 48, 58}[size]; }

    /** Ícones da barra junto do início (Windows 10) ou no centro (DeX, Windows 11). */
    boolean iconsLeft() { return template == WIN10 || left; }

    static int argb(int percent, int rgb) {
        return Math.round(Math.max(0, Math.min(100, percent)) * 2.55f) << 24 | (rgb & 0xFFFFFF);
    }

    static int mix(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = Math.round(((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = Math.round((a & 255) * (1 - t) + (b & 255) * t);
        return r << 16 | g << 8 | bl;
    }
}
