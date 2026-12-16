package com.telaponte;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.media.Image;
import android.os.Build;
import android.util.Log;

import java.io.IOException;
import java.nio.ByteBuffer;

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
    // ajuste: tamanho de cada envio síncrono. 128 KB falhou (retorno -1) no Galaxy A54; 16 KB é o limite clássico do usbfs.
    static final int CHUNK = 16384;

    static UsbDevice find(UsbManager um) {
        for (UsbDevice d : um.getDeviceList().values()) Log.i(TAG, "dispositivo USB: " + describe(d));
        for (UsbDevice d : um.getDeviceList().values())
            for (int[] id : IDS)
                if (d.getVendorId() == id[0] && d.getProductId() == id[1]) return d;
        return null;
    }

    final int w, h;
    private final UsbDeviceConnection conn;
    private final UsbInterface ctl, vid;   // controle (interface 0, HID) e vídeo (onde está o bulk OUT)
    private final UsbEndpoint out;
    private final byte[] shown, packet;
    private byte[] fill, latest, work;     // produtor escreve em fill; troca com latest; consumidor pega em work
    private boolean hasNew;
    private volatile boolean full = true;
    private volatile boolean closed;
    private int pX0, pY0, pX1, pY1;
    private int sent;        // retângulo do envio anterior (o chip tem buffer duplo)
    volatile Runnable onLost;              // chamado se o USB cair

    /** sharp = resolução nativa do monitor; senão o modo de mesmo formato com largura <= FAST_MAX_WIDTH. */
    UsbMonitor(UsbManager um, UsbDevice d, boolean sharp) throws IOException {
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

        int[] nat = nativeSize();
        int[] mode = pickMode(nat[0], nat[1], sharp);
        w = mode[0];
        h = mode[1];
        Log.i(TAG, "monitor USB nativo " + nat[0] + "x" + nat[1] + ", usando " + w + "x" + h + " modo 0x" + Integer.toHexString(mode[2]));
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
        new Thread(this::loop, "usb-monitor").start();
    }

    /** Escolhe o modo do chip. Prioriza mesma proporção do monitor, para não cortar nem distorcer. */
    static int[] pickMode(int nw, int nh, boolean sharp) {
        int[] best = null;
        for (int[] m : MODES) {
            boolean sameAspect = (long) m[0] * nh == (long) m[1] * nw;
            if (sharp ? (m[0] == nw && m[1] == nh) : (sameAspect && m[0] <= FAST_MAX_WIDTH))
                if (best == null || m[0] > best[0]) best = m;
        }
        if (best != null) return best;
        return sharp ? new int[]{1920, 1080, 0x81} : new int[]{1280, 720, 0x4f};
    }

    /** Resolução preferida do monitor (EDID, primeiro descritor de timing). Falha = 1920x1080. */
    private int[] nativeSize() {
        try {
            byte[] edid = new byte[72];
            for (int i = 0; i < edid.length; i++) edid[i] = (byte) read(0xC000 + i);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 16; i++) sb.append(String.format("%02x ", edid[i]));
            Log.i(TAG, "EDID início: " + sb);
            if ((edid[0] & 0xff) == 0 && (edid[1] & 0xff) == 0xff) { // cabeçalho EDID 00 FF FF ...
                int hw = (edid[56] & 0xff) | ((edid[58] & 0xf0) << 4);
                int hh = (edid[59] & 0xff) | ((edid[61] & 0xf0) << 4);
                if (hw > 0 && hh > 0) return new int[]{hw, hh};
            }
        } catch (IOException ex) { Log.w(TAG, "EDID falhou", ex); }
        return new int[]{1920, 1080};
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
    void submitRgba(Image img) {
        Image.Plane pl = img.getPlanes()[0];
        byte[] b = bytes(pl.getBuffer(), 0);
        int rs = pl.getRowStride(), ps = pl.getPixelStride();
        int cw = Math.min(w, img.getWidth()) & ~1, ch = Math.min(h, img.getHeight());
        for (int y = 0; y < ch; y++)
            for (int x = 0, i = y * rs, o = y * w * 2; x < cw; x += 2, i += 2 * ps, o += 4)
                pair(fill, o, b[i] & 255, b[i + 1] & 255, b[i + 2] & 255, b[i + ps] & 255, b[i + ps + 1] & 255, b[i + ps + 2] & 255);
        publish();
    }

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

        int chunk = CHUNK;
        for (int off = 0; off < p; ) {
            int n = conn.bulkTransfer(out, k, off, Math.min(chunk, p - off), 2000);
            if (n <= 0) throw new IOException("bulk falhou (retorno " + n + ") em " + off + "/" + p);
            off += n;
        }
        if (sent++ < 3 || sent % 100 == 0)
            Log.i(TAG, "quadro " + sent + ": " + rw + "x" + rh + " em (" + sx0 + "," + sy0 + "), " + p + " bytes");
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
