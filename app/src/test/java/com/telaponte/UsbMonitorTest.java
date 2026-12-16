package com.telaponte;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.List;

public class UsbMonitorTest {
    /** EDID mínimo: nativo 1920x1080 + timings padrão 1680x1050 e 1280x800 (16:10). */
    private static byte[] edid() {
        byte[] e = new byte[128];
        byte[] hdr = {0, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, 0};
        System.arraycopy(hdr, 0, e, 0, 8);
        for (int i = 38; i < 54; i++) e[i] = 1;          // timings padrão vazios
        e[38] = (byte) (1680 / 8 - 31); e[39] = 0;        // 1680, 16:10
        e[40] = (byte) (1280 / 8 - 31); e[41] = 0;        // 1280, 16:10
        e[54] = 0x02; e[55] = 0x3a;                        // clock != 0 = descritor de timing
        e[56] = (byte) (1920 & 0xff); e[58] = (byte) ((1920 >> 8) << 4);
        e[59] = (byte) (1080 & 0xff); e[61] = (byte) ((1080 >> 8) << 4);
        return e;
    }

    private static String str(int[] m) { return m[0] + "x" + m[1]; }

    @Test public void modosDoEdid() {
        List<int[]> sup = UsbMonitor.supportedModes(edid());
        assertEquals("1920x1080", str(sup.get(0))); // nativo primeiro
        assertEquals(3, sup.size());
        assertEquals(2, UsbMonitor.supportedModes(null).size()); // sem EDID: 1080p e 720p
    }

    @Test public void escolheModoNoFormatoDaOrigem() {
        List<int[]> sup = UsbMonitor.supportedModes(edid());
        // tablet 1200x1920 (16:10): modo 16:10, sem faixas pretas
        assertEquals("1680x1050", str(UsbMonitor.pickMode(sup, 1200, 1920, 1920, 1080, true)));
        assertEquals("1280x800", str(UsbMonitor.pickMode(sup, 1200, 1920, 1920, 1080, false)));
        // celular 20:9 não tem modo igual: usa o formato do monitor
        assertEquals("1920x1080", str(UsbMonitor.pickMode(sup, 1080, 2340, 1920, 1080, true)));
        // origem desconhecida (receptor) = formato do monitor
        assertEquals("1920x1080", str(UsbMonitor.pickMode(sup, 1920, 1080, 1920, 1080, true)));
    }

    @Test public void converteCores() {
        byte[] out = new byte[8];
        UsbMonitor.rgbToUyvy(new int[]{0xFFFFFFFF, 0xFFFFFFFF, 0xFF000000, 0xFF000000}, out, 4);
        // branco: Y=234 (fórmula do driver, truncada) U=V=128; preto: Y=16 U=V=128 (BT.601 faixa limitada)
        assertArrayEquals(new byte[]{(byte) 128, (byte) 234, (byte) 128, (byte) 234,
                (byte) 128, 16, (byte) 128, 16}, out);
    }

    @Test public void retanguloAlterado() {
        int w = 8, h = 4;
        byte[] a = new byte[w * h * 2], b = new byte[w * h * 2];
        assertNull(UsbMonitor.dirtyRect(a, b, w, h));
        b[1 * w * 2 + 5 * 2 + 1] = 9;   // pixel (5,1)
        b[2 * w * 2 + 2 * 2 + 1] = 9;   // pixel (2,2)
        // x alinhado a pares: 2..6 (exclusivo); linhas 1..3 (exclusivo)
        assertArrayEquals(new int[]{2, 1, 6, 3}, UsbMonitor.dirtyRect(b, a, w, h));
        assertEquals(4, UsbMonitor.dirtyRect(b, a, w, h)[2] - UsbMonitor.dirtyRect(b, a, w, h)[0]);
    }

    @Test public void retanguloEsticado() {
        // captura 1728x1080 esticada para 1920x1080: pixel 0..1 vira 0..2; borda direita vai até 1920
        assertArrayEquals(new int[]{0, 0, 4, 1}, UsbMonitor.scaleRect(0, 0, 2, 1, 1728, 1080, 1920, 1080));
        assertArrayEquals(new int[]{1918, 1079, 1920, 1080}, UsbMonitor.scaleRect(1727, 1079, 1728, 1080, 1728, 1080, 1920, 1080));
        // mesmo tamanho: identidade (x alinhado a pares)
        assertArrayEquals(new int[]{4, 2, 10, 3}, UsbMonitor.scaleRect(5, 2, 9, 3, 100, 50, 100, 50));
    }
}
