package com.telaponte;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class UsbMonitorTest {
    @Test public void escolheModo() {
        // nítido = nativo; rápido = mesma proporção com largura <= 1280
        assertArrayEquals(new int[]{1920, 1080, 0x81}, UsbMonitor.pickMode(1920, 1080, true));
        assertArrayEquals(new int[]{1280, 720, 0x4f}, UsbMonitor.pickMode(1920, 1080, false));
        assertArrayEquals(new int[]{1280, 800, 0x57}, UsbMonitor.pickMode(1280, 800, false));
        assertArrayEquals(new int[]{1280, 800, 0x57}, UsbMonitor.pickMode(1680, 1050, false));
        // nativo fora da tabela: cai no padrão
        assertArrayEquals(new int[]{1920, 1080, 0x81}, UsbMonitor.pickMode(2560, 1600, true));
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
}
