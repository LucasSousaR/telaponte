package com.telaponte;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.hardware.usb.UsbRequest;
import android.media.Image;
import android.os.Build;
import android.util.Log;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Monitor/adaptador USB com chip MacroSilicon MS91xx (o mesmo do app "MS Display").
 * O chip não tem vídeo comprimido: recebe pixels UYVY pelo USB. Protocolo conforme o driver Linux
 * aberto github.com/rhgndf/ms912x (reimplementado aqui).
 *
 * Para ser rápido em USB 2.0 envia só o retângulo que mudou desde o último quadro.
 */
class UsbMonitor {
    private static final int[][] IDS = {
            {0x534d, 0x6021}, {0x534d, 0x0821}, {0x345f, 0x9132}, {0x345f, 0x9133}, {0x345f, 0x9135}};
    /** Modos @60Hz do chip: {largura, altura, código}. */
    private static final int[][] MODES = {
            {640, 480, 0x40}, {720, 480, 0x02}, {800, 600, 0x42}, {1024, 768, 0x47}, {1152, 864, 0x4c},
            {1280, 600, 0x4e}, {1280, 720, 0x4f}, {1280, 768, 0x54}, {1280, 800, 0x57}, {1280, 960, 0x5b},
            {1280, 1024, 0x60}, {1360, 768, 0x64}, {1366, 768, 0x66}, {1400, 1050, 0x67}, {1440, 900, 0x6b},
            {1600, 1200, 0x73}, {1680, 1050, 0x78}, {1920, 1080, 0x81}};
    static final int FAST_MAX_WIDTH = 1280; // ajuste: modo "rápido" usa no máximo esta largura

    static final String TAG = "TelaPonteUSB";
    // ajuste: tamanho de cada envio e quantos ficam na fila. Medido no E19: 16 x 16 KB ≈ 24 MB/s.
    // Android 9+ aceita envios > 16 KB; o driver Linux usa 8 x 128 KB.
    static final int CHUNK = Build.VERSION.SDK_INT >= 28 ? 65536 : 16384;
    static final int INFLIGHT = Build.VERSION.SDK_INT >= 28 ? 8 : 16;

    static UsbDevice find(UsbManager um) {
        for (UsbDevice d : um.getDeviceList().values()) Log.i(TAG, "dispositivo USB: " + describe(d));
        return quiet(um);
    }

    /** O mesmo que find, sem listar no log (as Configurações consultam a cada segundo). */
    static UsbDevice quiet(UsbManager um) {
        for (UsbDevice d : um.getDeviceList().values())
            for (int[] id : IDS)
                if (d.getVendorId() == id[0] && d.getProductId() == id[1]) return d;
        return null;
    }

    /**
     * Abre o monitor tentando algumas vezes: logo ao plugar, o chip às vezes aparece com uma interface
     * extra de armazenamento (o "CD de driver") e recusa os comandos; segundos depois se reapresenta.
     */
    static UsbMonitor open(UsbManager um, int srcW, int srcH, boolean sharp) throws IOException {
        IOException last = null;
        for (int i = 0; i < 4; i++) {
            UsbDevice d = find(um);
            if (d != null && um.hasPermission(d)) {
                try {
                    return new UsbMonitor(um, d, srcW, srcH, sharp);
                } catch (IOException e) {
                    last = e;
                    Log.w(TAG, "tentativa " + (i + 1) + " falhou: " + e.getMessage());
                }
            }
            try { Thread.sleep(1500); } catch (InterruptedException ie) { break; }
        }
        throw last != null ? last : new IOException("monitor USB não encontrado (ou sem permissão)");
    }

    final int w, h;
    private final UsbDeviceConnection conn;
    private final UsbInterface ctl, vid;   // controle (interface 0, HID) e vídeo (onde está o bulk OUT)
    private final UsbEndpoint out;
    private final byte[] shown, packet, cur; // cur: quadro UYVY atual montado pelo produtor RGBA
    private byte[] lastRgba;
    /** Modo desk: fundo (w x h, ARGB) desenhado onde a tela não tem janela (alfa 0). */
    volatile int[] wallpaper;
    private int[] xmap, ymap;
    private int mapW, mapH, mapRs;
    private final UsbRequest[] reqs = new UsbRequest[INFLIGHT];
    private final ByteBuffer[] bufs = new ByteBuffer[INFLIGHT];
    private byte[] fill, latest, work;     // produtor escreve em fill; troca com latest; consumidor pega em work
    private boolean hasNew;
    private volatile boolean full = true;
    private volatile boolean closed;
    private int pX0, pY0, pX1, pY1;
    private int sent, statFrames;
    private long statT0, statBytes;
    private float statUsbMs;        // retângulo do envio anterior (o chip tem buffer duplo)
    volatile Runnable onLost;              // chamado se o USB cair

    /** srcW/srcH = tela que será mostrada (0 = desconhecida, usa o formato do monitor). Ver pickMode. */
    UsbMonitor(UsbManager um, UsbDevice d, int srcW, int srcH, boolean sharp) throws IOException {
        Log.i(TAG, "abrindo " + describe(d));
        conn = um.openDevice(d);
        if (conn == null) throw new IOException("sem permissão para o USB");
        // O bulk OUT de vídeo pode estar em outra interface ou numa configuração alternativa (alt setting);
        // o Android lista cada alt setting como uma UsbInterface. Prefere o endereço 0x04 (o do driver).
        UsbInterface vf = null, cf = null;
        UsbEndpoint e = null;
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface f = d.getInterface(i);
            if (f.getId() == 0 && cf == null) cf = f;
            for (int j = 0; j < f.getEndpointCount(); j++) {
                UsbEndpoint ep = f.getEndpoint(j);
                if (ep.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK || ep.getDirection() != UsbConstants.USB_DIR_OUT) continue;
                if (e == null || (ep.getAddress() == 0x04 && e.getAddress() != 0x04)) { e = ep; vf = f; }
            }
        }
        if (e == null) throw new IOException("nenhum endpoint de vídeo (bulk OUT): " + describe(d));
        if (cf == null) cf = vf;
        ctl = cf;
        vid = vf;
        out = e;
        Log.i(TAG, "controle if" + ctl.getId() + " alt" + ctl.getAlternateSetting() + ", vídeo if" + vid.getId()
                + " alt" + vid.getAlternateSetting() + " ep0x" + Integer.toHexString(e.getAddress()));
        if (!conn.claimInterface(ctl, true)) throw new IOException("não consegui assumir o USB (feche o MS Display)");
        if (vid.getId() != ctl.getId() && !conn.claimInterface(vid, true))
            throw new IOException("não consegui assumir a interface de vídeo if" + vid.getId());
        if (vid.getAlternateSetting() != 0 && !conn.setInterface(vid))
            throw new IOException("não consegui ativar a configuração alternativa " + vid.getAlternateSetting());

        byte[] edid = readEdid();
        List<int[]> sup = supportedModes(edid);
        int[] nat = sup.isEmpty() ? new int[]{1920, 1080} : sup.get(0); // 1º = descritor nativo (se estiver na tabela)
        if (srcW <= 0) { srcW = nat[0]; srcH = nat[1]; }
        int[] mode = pickMode(sup, srcW, srcH, nat[0], nat[1], sharp);
        StringBuilder ms = new StringBuilder();
        for (int[] m : sup) ms.append(m[0]).append('x').append(m[1]).append(' ');
        Log.i(TAG, "modos aceitos pelo monitor: " + ms + "| origem " + srcW + "x" + srcH);
        w = mode[0];
        h = mode[1];
        Log.i(TAG, "usando " + w + "x" + h + " modo 0x" + Integer.toHexString(mode[2]));
        try {
            Log.i(TAG, "porta de vídeo (0x31)=" + read(0x0031) + " status (0x32)=" + read(0x0032)
                    + " reg30=" + read(0x0030) + " reg33=" + read(0x0033));
        } catch (IOException ex) { Log.w(TAG, "leitura de status falhou", ex); }

        setResolution(720, 480, 0x02);  // o driver faz isso primeiro para "evitar comportamento estranho"
        write(0x07, 1, 2, 0, 0, 0, 0);  // liga
        setResolution(w, h, mode[2]);

        int n = w * h * 2;
        shown = new byte[n];
        fill = new byte[n];
        latest = new byte[n];
        work = new byte[n];
        packet = new byte[n + 16];
        cur = new byte[n];
        for (int i = 0; i < INFLIGHT; i++) {
            reqs[i] = new UsbRequest();
            if (!reqs[i].initialize(conn, out)) throw new IOException("UsbRequest falhou");
            bufs[i] = ByteBuffer.allocateDirect(CHUNK);
        }
        new Thread(this::loop, "usb-monitor").start();
    }

    /**
     * Escolhe o modo do chip entre os que o monitor aceita (EDID).
     * Prefere o MESMO formato da tela de origem: a imagem vai sem faixas pretas e o monitor amplia o
     * sinal HDMI para a tela toda. Sem modo nesse formato, usa o formato do próprio monitor.
     * sharp = maior modo possível; senão o maior com largura <= FAST_MAX_WIDTH.
     */
    static int[] pickMode(List<int[]> supported, int srcW, int srcH, int nw, int nh, boolean sharp) {
        int[] m = bestWithAspect(supported, Math.max(srcW, srcH), Math.min(srcW, srcH), sharp);
        if (m == null) m = bestWithAspect(supported, nw, nh, sharp);
        if (m == null) m = sharp ? new int[]{1920, 1080, 0x81} : new int[]{1280, 720, 0x4f};
        return m;
    }

    private static int[] bestWithAspect(List<int[]> supported, int aw, int ah, boolean sharp) {
        int[] best = null, smallest = null;
        for (int[] m : supported) {
            if (Math.abs((float) m[0] / m[1] - (float) aw / ah) > 0.01f) continue;
            if (smallest == null || m[0] < smallest[0]) smallest = m;
            if (!sharp && m[0] > FAST_MAX_WIDTH) continue;
            if (best == null || m[0] > best[0]) best = m;
        }
        return best != null ? best : smallest;
    }

    /** Modos da tabela do chip que o monitor declara no EDID (timing nativo, estabelecidos, padrão). */
    static List<int[]> supportedModes(byte[] e) {
        List<int[]> wh = new ArrayList<>();
        if (e == null || (e[0] & 0xff) != 0 || (e[1] & 0xff) != 0xff) { // sem EDID: modos seguros
            wh.add(new int[]{1920, 1080});
            wh.add(new int[]{1280, 720});
        } else {
            // descritores de timing detalhado (54, 72, 90, 108); clock 0 = não é timing
            for (int o = 54; o <= 108; o += 18)
                if ((e[o] | e[o + 1]) != 0)
                    wh.add(new int[]{(e[o + 2] & 0xff) | ((e[o + 4] & 0xf0) << 4), (e[o + 5] & 0xff) | ((e[o + 7] & 0xf0) << 4)});
            int est = ((e[35] & 0xff) << 8) | (e[36] & 0xff);
            if ((est & 0x2000) != 0) wh.add(new int[]{640, 480});
            if ((est & 0x0100) != 0) wh.add(new int[]{800, 600});
            if ((est & 0x0008) != 0) wh.add(new int[]{1024, 768});
            if ((est & 0x0001) != 0) wh.add(new int[]{1280, 1024});
            for (int i = 38; i < 54; i += 2) { // timings padrão: largura e proporção
                int b0 = e[i] & 0xff, b1 = e[i + 1] & 0xff;
                if (b0 <= 1) continue;
                int x = (b0 + 31) * 8, ar = b1 >> 6;
                wh.add(new int[]{x, ar == 0 ? x * 10 / 16 : ar == 1 ? x * 3 / 4 : ar == 2 ? x * 4 / 5 : x * 9 / 16});
            }
        }
        List<int[]> out = new ArrayList<>();
        for (int[] s : wh)            // ordem do EDID: o 1º é o nativo
            for (int[] m : MODES)
                if (m[0] == s[0] && m[1] == s[1] && !out.contains(m)) { out.add(m); break; }
        return out;
    }

    private byte[] readEdid() {
        try {
            byte[] e = new byte[128];
            for (int i = 0; i < e.length; i++) e[i] = (byte) read(0xC000 + i);
            StringBuilder sb = new StringBuilder();
            for (byte b : e) sb.append(String.format("%02x", b));
            Log.i(TAG, "EDID: " + sb);
            return e;
        } catch (IOException ex) {
            Log.w(TAG, "EDID falhou", ex);
            return null;
        }
    }

    private void setResolution(int w, int h, int mode) throws IOException {
        write(0x04, 0, 0, 0, 0, 0, 0);
        read(0x0030);
        read(0x0033);
        read(0xC620);
        write(0x03, 3, 0, 0, 0, 0, 0);
        write(0x01, w >> 8, w, h >> 8, h, 0x22 /* UYVY */, 0);
        write(0x02, mode, 0x01, w >> 8, w, h >> 8, h);
        write(0x04, 1, 0, 0, 0, 0, 0);
        write(0x05, 1, 0, 0, 0, 0, 0);
    }

    // ---- registradores: HID SET_REPORT/GET_REPORT de 8 bytes (feature report 0) ----

    private void write(int cmd, int... d) throws IOException {
        byte[] b = {(byte) 0xA6, (byte) cmd, (byte) d[0], (byte) d[1], (byte) d[2], (byte) d[3], (byte) d[4], (byte) d[5]};
        int n = conn.controlTransfer(0x21, 0x09, 0x0300, 0, b, 8, 1000);
        if (n != 8) throw new IOException("falha USB cmd 0x" + Integer.toHexString(cmd) + " (retorno " + n + ")");
    }

    private int read(int addr) throws IOException {
        byte[] b = {(byte) 0xB5, (byte) (addr >> 8), (byte) addr, 0, 0, 0, 0, 0};
        int n1 = conn.controlTransfer(0x21, 0x09, 0x0300, 0, b, 8, 1000);
        int n2 = n1 == 8 ? conn.controlTransfer(0xA1, 0x01, 0x0300, 0, b, 8, 1000) : -99;
        if (n1 != 8 || n2 != 8)
            throw new IOException("falha USB leitura 0x" + Integer.toHexString(addr) + " (retornos " + n1 + "," + n2 + ")");
        return b[3] & 0xff;
    }

    // ---- quadros ----

    /** Quadro novo em UYVY (w*h*2 bytes), convertido do vídeo decodificado (YUV 4:2:0). */
    void submit(Image img) {
        Image.Plane[] p = img.getPlanes();
        byte[] Y = bytes(p[0].getBuffer(), 0), U = bytes(p[1].getBuffer(), 1), V = bytes(p[2].getBuffer(), 2);
        int ys = p[0].getRowStride(), yp = p[0].getPixelStride();
        int us = p[1].getRowStride(), up = p[1].getPixelStride();
        int vs = p[2].getRowStride(), vp = p[2].getPixelStride();
        int cw = Math.min(w, img.getWidth()) & ~1, ch = Math.min(h, img.getHeight());
        byte[] f = fill;
        for (int y = 0; y < ch; y++) {
            int yo = y * ys, uo = (y >> 1) * us, vo = (y >> 1) * vs, o = y * w * 2;
            for (int x = 0; x < cw; x += 2) {
                int c = x >> 1;
                f[o++] = U[uo + c * up];
                f[o++] = Y[yo + x * yp];
                f[o++] = V[vo + c * vp];
                f[o++] = Y[yo + (x + 1) * yp];
            }
        }
        publish();
    }

    /** Quadro em ARGB (ex.: tela de espera desenhada num Bitmap). */
    void submit(int[] argb) {
        rgbToUyvy(argb, fill, w * h);
        publish();
    }

    /** Captura da própria tela (ImageReader RGBA_8888), para o aparelho ligado direto no monitor. */
    /**
     * Captura da própria tela (ImageReader RGBA_8888), para o aparelho ligado direto no monitor.
     * Converte só o que mudou desde a captura anterior (converter a tela inteira custava ~40 ms/quadro no E19).
     * Se a captura tiver outro tamanho que o modo do chip, estica (vizinho mais próximo) para preencher.
     */
    void submitRgba(Image img) {
        Image.Plane pl = img.getPlanes()[0];
        byte[] b = bytes(pl.getBuffer(), 0);
        int rs = pl.getRowStride(), ps = pl.getPixelStride();
        int iw = img.getWidth() & ~1, ih = img.getHeight(), rowBytes = iw * ps;
        if (xmap == null || mapW != iw || mapH != ih || mapRs != rs) {
            xmap = new int[w];
            ymap = new int[h];
            for (int x = 0; x < w; x++) xmap[x] = (int) ((long) x * iw / w) * ps; // deslocamento em bytes
            for (int y = 0; y < h; y++) ymap[y] = (int) ((long) y * ih / h);
            mapW = iw; mapH = ih; mapRs = rs;
            lastRgba = new byte[ih * rs];
            java.util.Arrays.fill(lastRgba, (byte) 1); // nunca igual à captura (nem ao fundo transparente) → tudo muda
        }
        int top = -1, bot = -1, left = rowBytes, right = -1;
        for (int y = 0; y < ih; y++) {
            int o = y * rs, l = 0, rr = rowBytes - 1;
            while (l < rowBytes && b[o + l] == lastRgba[o + l]) l++;
            if (l == rowBytes) continue;
            while (b[o + rr] == lastRgba[o + rr]) rr--;
            if (top < 0) top = y;
            bot = y;
            if (l < left) left = l;
            if (rr > right) right = rr;
        }
        if (top < 0) return; // nada mudou
        int sx0 = left / ps, sx1 = right / ps + 1;                     // pixels da captura (fim exclusivo)
        int[] d = scaleRect(sx0, top, sx1, bot + 1, iw, ih, w, h);      // pixels do monitor
        int[] wp = wallpaper;
        for (int dy = d[1]; dy < d[3]; dy++) {
            int base = ymap[dy] * rs;
            for (int dx = d[0], o = (dy * w + dx) * 2; dx < d[2]; dx += 2, o += 4) {
                int i = base + xmap[dx], j = base + xmap[dx + 1];
                if (wp != null && (b[i + 3] == 0 || b[j + 3] == 0)) { // fundo do desk aparece onde não há janela
                    int c0 = b[i + 3] == 0 ? wp[dy * w + dx] : rgb(b, i), c1 = b[j + 3] == 0 ? wp[dy * w + dx + 1] : rgb(b, j);
                    pair(cur, o, c0 >> 16 & 255, c0 >> 8 & 255, c0 & 255, c1 >> 16 & 255, c1 >> 8 & 255, c1 & 255);
                } else {
                    pair(cur, o, b[i] & 255, b[i + 1] & 255, b[i + 2] & 255, b[j] & 255, b[j + 1] & 255, b[j + 2] & 255);
                }
            }
        }
        for (int y = top; y <= bot; y++)
            System.arraycopy(b, y * rs + sx0 * ps, lastRgba, y * rs + sx0 * ps, (sx1 - sx0) * ps);
        System.arraycopy(cur, 0, fill, 0, cur.length);
        publish();
    }

    /** Retângulo da captura (iw x ih) → retângulo do monitor (w x h) que ele afeta; x em pares. */
    static int[] scaleRect(int x0, int y0, int x1, int y1, int iw, int ih, int w, int h) {
        int dx1 = (int) (((long) x1 * w + iw - 1) / iw), dy1 = (int) (((long) y1 * h + ih - 1) / ih);
        return new int[]{(int) ((long) x0 * w / iw) & ~1, (int) ((long) y0 * h / ih),
                Math.min(w, (dx1 + 1) & ~1), Math.min(h, dy1)};
    }

    private static int rgb(byte[] b, int i) { return (b[i] & 255) << 16 | (b[i + 1] & 255) << 8 | (b[i + 2] & 255); }

    static void rgbToUyvy(int[] px, byte[] out, int count) {
        for (int i = 0, o = 0; i + 1 < count; i += 2, o += 4) {
            int a = px[i], b = px[i + 1];
            pair(out, o, (a >> 16) & 255, (a >> 8) & 255, a & 255, (b >> 16) & 255, (b >> 8) & 255, b & 255);
        }
    }

    /** Conversão do driver: BT.601 faixa limitada, ponto fixo >>16; U/V médios do par de pixels. */
    static void pair(byte[] out, int o, int r1, int g1, int b1, int r2, int g2, int b2) {
        int y1 = ((16 << 16) + 16763 * r1 + 32904 * g1 + 6391 * b1) >> 16;
        int y2 = ((16 << 16) + 16763 * r2 + 32904 * g2 + 6391 * b2) >> 16;
        int u = ((((128 << 16) - 9676 * r1 - 18996 * g1 + 28672 * b1) >> 16)
                + (((128 << 16) - 9676 * r2 - 18996 * g2 + 28672 * b2) >> 16)) / 2;
        int v = ((((128 << 16) + 28672 * r1 - 24009 * g1 - 4663 * b1) >> 16)
                + (((128 << 16) + 28672 * r2 - 24009 * g2 - 4663 * b2) >> 16)) / 2;
        out[o] = (byte) u;
        out[o + 1] = (byte) y1;
        out[o + 2] = (byte) v;
        out[o + 3] = (byte) y2;
    }

    private synchronized void publish() {
        byte[] t = latest;
        latest = fill;
        fill = t;
        hasNew = true;
        notifyAll();
    }

    /** Thread do USB: pega sempre o quadro mais recente (descarta os intermediários se o USB não der conta). */
    private void loop() {
        try {
            while (true) {
                synchronized (this) {
                    while (!hasNew && !closed) wait();
                    if (closed) break;
                    byte[] t = work;
                    work = latest;
                    latest = t;
                    hasNew = false;
                }
                send(work);
            }
        } catch (Exception e) {
            Log.e(TAG, "monitor USB parou", e);
            Runnable r = onLost;
            if (r != null && !closed) r.run();
        } finally {
            try { write(0x07, 0, 0, 0, 0, 0, 0); } catch (Exception ignored) {} // desliga
            for (UsbRequest q : reqs) if (q != null) q.close();
            conn.releaseInterface(vid);
            if (vid.getId() != ctl.getId()) conn.releaseInterface(ctl);
            conn.close();
        }
    }

    private void send(byte[] f) throws IOException {
        int[] d;
        if (full) {
            d = new int[]{0, 0, w, h};
            full = false;
        } else {
            d = dirtyRect(f, shown, w, h);
            if (d == null) return; // nada mudou
        }
        int x0 = d[0], y0 = d[1], x1 = d[2], y1 = d[3];
        // buffer duplo no chip: o envio cobre também o retângulo anterior
        int sx0 = x0, sy0 = y0, sx1 = x1, sy1 = y1;
        if (pX1 > pX0) {
            sx0 = Math.min(x0, pX0); sy0 = Math.min(y0, pY0);
            sx1 = Math.max(x1, pX1); sy1 = Math.max(y1, pY1);
        }
        pX0 = x0; pY0 = y0; pX1 = x1; pY1 = y1;

        int rb = w * 2, rw = sx1 - sx0, rh = sy1 - sy0, p = 0;
        int pos = (sx0 << 12) | sy0, dim = (rw << 12) | rh;
        byte[] k = packet;
        k[p++] = (byte) 0xFF; k[p++] = 0x00;
        k[p++] = (byte) (pos >> 16); k[p++] = (byte) (pos >> 8); k[p++] = (byte) pos;
        k[p++] = (byte) (dim >> 16); k[p++] = (byte) (dim >> 8); k[p++] = (byte) dim;
        for (int y = sy0; y < sy1; y++) {
            int o = y * rb + sx0 * 2;
            System.arraycopy(f, o, k, p, rw * 2);
            System.arraycopy(f, o, shown, o, rw * 2);
            p += rw * 2;
        }
        k[p++] = (byte) 0xFF; k[p++] = (byte) 0xC0;
        for (int i = 0; i < 6; i++) k[p++] = 0;

        long t0 = System.nanoTime();
        // fila de envios assíncronos; num mesmo endpoint terminam em ordem, então reaproveita em anel
        int inFlight = 0, next = 0;
        for (int off = 0; off < p; ) {
            if (inFlight == INFLIGHT) { waitOne(off, p); inFlight--; }
            int len = Math.min(CHUNK, p - off);
            ByteBuffer bb = bufs[next];
            bb.clear();
            bb.put(k, off, len);
            bb.flip();
            if (!reqs[next].queue(bb)) throw new IOException("fila USB falhou em " + off + "/" + p);
            next = (next + 1) % INFLIGHT;
            inFlight++;
            off += len;
        }
        while (inFlight-- > 0) waitOne(p, p);
        statUsbMs += (System.nanoTime() - t0) / 1e6f;
        statFrames++;
        statBytes += p;
        if (sent++ < 3 || sent % 100 == 0) {
            long now = System.nanoTime(), ms = (now - statT0) / 1_000_000;
            Log.i(TAG, "[" + w + "x" + h + "] quadro " + sent + ": " + rw + "x" + rh + " em (" + sx0 + "," + sy0 + "), " + p + " bytes"
                    + (statT0 > 0 ? String.format(" | últimos: %.1f MB/s, %.1f quadros/s, %.0f ms de USB por quadro",
                    statBytes / 1e3 / Math.max(1, ms), statFrames * 1000f / Math.max(1, ms), statUsbMs / Math.max(1f, statFrames)) : ""));
            statT0 = now; statBytes = 0; statFrames = 0; statUsbMs = 0;
        }
    }

    /**
     * Caixa que envolve tudo que mudou entre dois quadros UYVY: {x0, y0, x1, y1} em pixels (x1/y1 exclusivos),
     * x alinhado a pares de pixels. null = nada mudou.
     */
    static int[] dirtyRect(byte[] f, byte[] shown, int w, int h) {
        int rb = w * 2, top = -1, bot = -1, left = rb, right = -1;
        for (int y = 0; y < h; y++) {
            int o = y * rb, l = 0, r = rb - 1;
            while (l < rb && f[o + l] == shown[o + l]) l++;
            if (l == rb) continue;
            while (f[o + r] == shown[o + r]) r--;
            if (top < 0) top = y;
            bot = y;
            if (l < left) left = l;
            if (r > right) right = r;
        }
        if (top < 0) return null;
        return new int[]{left / 4 * 2, top, right / 4 * 2 + 2, bot + 1};
    }

    private void waitOne(int off, int p) throws IOException {
        try {
            if (conn.requestWait(2000) == null) throw new IOException("USB desconectado em " + off + "/" + p);
        } catch (java.util.concurrent.TimeoutException e) {
            throw new IOException("USB não respondeu em " + off + "/" + p);
        }
    }

    /** Força redesenhar a tela inteira no próximo quadro. */
    void refresh() { full = true; }

    void close() {
        synchronized (this) {
            closed = true;
            notifyAll();
        }
    }

    static String describe(UsbDevice d) {
        StringBuilder sb = new StringBuilder(String.format("%04x:%04x %s %s", d.getVendorId(), d.getProductId(),
                d.getManufacturerName(), d.getProductName()));
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface f = d.getInterface(i);
            sb.append(String.format(" | if%d classe %d/%d/%d", f.getId(), f.getInterfaceClass(), f.getInterfaceSubclass(), f.getInterfaceProtocol()));
            for (int j = 0; j < f.getEndpointCount(); j++) {
                UsbEndpoint e = f.getEndpoint(j);
                sb.append(String.format(" ep0x%02x tipo%d max%d", e.getAddress(), e.getType(), e.getMaxPacketSize()));
            }
        }
        return sb.toString();
    }

    // reaproveita arrays para copiar os planos do Image
    private final byte[][] planes = new byte[3][];
    private byte[] bytes(ByteBuffer b, int i) {
        int n = b.remaining();
        if (planes[i] == null || planes[i].length < n) planes[i] = new byte[n];
        b.get(planes[i], 0, n);
        return planes[i];
    }
}
