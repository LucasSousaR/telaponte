package com.telaponte;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.graphics.PixelFormat;
import android.hardware.usb.UsbManager;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaCodec;
import android.os.HandlerThread;
import android.os.Build;
import android.os.SystemClock;
import android.graphics.Bitmap;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.Surface;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;

/** Captura a tela (MediaProjection), codifica em H.264 e envia por TCP ao receptor. */
public class SendService extends Service {
    static final int PORT = 5000;
    static final int MAX_SIDE = 1920;       // ajuste: 1280 se o Wi-Fi/aparelho engasgar
    static final int BITRATE = 6_000_000;   // ajuste: 3-10 Mbps conforme qualidade do Wi-Fi

    static volatile boolean running; // lido pela tela inicial
    static volatile boolean desk; // o que está rodando é o modo desk (não espelhamento/Wi-Fi)
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if ("stop".equals(intent.getAction())) { // botão "Parar" da notificação
            running = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("tx", "Transmissão", NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, "tx")
                .setContentTitle("TelaPonte transmitindo")
                .setContentText("Toque para abrir · a tela está indo para o monitor")
                .setSmallIcon(android.R.drawable.ic_menu_share)
                .setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this, 0,
                        new Intent(this, "desk".equals(intent.getAction()) ? SettingsActivity.class : MainActivity.class)
                                .putExtra("page", 2), PendingIntent.FLAG_IMMUTABLE))
                .addAction(new Notification.Action.Builder(null, "Parar",
                        PendingIntent.getService(this, 1, new Intent(this, SendService.class).setAction("stop"),
                                PendingIntent.FLAG_IMMUTABLE)).build())
                .build();
        if ("desk".equals(intent.getAction())) { // modo desk: tela própria via Shizuku, sem MediaProjection
            startForeground(1, n, Build.VERSION.SDK_INT >= 29 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE : 0);
            running = true;
            desk = true;
            boolean sharp = intent.getBooleanExtra("sharp", false);
            new Thread(() -> desk(sharp)).start();
            return START_NOT_STICKY;
        }
        // Android 14+: startForeground ANTES de getMediaProjection
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);

        MediaProjection mp = getSystemService(MediaProjectionManager.class)
                .getMediaProjection(intent.getIntExtra("code", 0), intent.getParcelableExtra("data"));
        mp.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { running = false; }
        }, main);
        String host = intent.getStringExtra("host");
        boolean sharp = intent.getBooleanExtra("sharp", false);
        running = true;
        new Thread(() -> {
            if (host == null) streamUsb(mp, sharp, intent.getBooleanExtra("fill", true)); else stream(mp, host);
        }).start();
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() { running = false; desk = false; }

    /**
     * Caminho de volta: [byte ação][byte dedo][float x][float y] com x,y de 0 a 1 sobre o vídeo (w x h).
     * O Android encaixa a tela do tablet no vídeo com faixas pretas (e reencaixa ao girar),
     * então converte para coordenadas da tela real descontando as faixas.
     */
    private void readTouches(DataInputStream in, int w, int h) {
        new Thread(() -> {
            try {
                while (true) {
                    int a = in.readByte(), id = in.readByte();
                    float vx = in.readFloat() * w, vy = in.readFloat() * h;
                    main.post(() -> {
                        TouchService t = TouchService.instance;
                        if (t == null) return;
                        DisplayMetrics m = realMetrics();
                        float sc = Math.min((float) w / m.widthPixels, (float) h / m.heightPixels);
                        float cw = m.widthPixels * sc, ch = m.heightPixels * sc;
                        t.touch(a, id, (vx - (w - cw) / 2) / cw, (vy - (h - ch) / 2) / ch);
                    });
                }
            } catch (Exception ignored) {
                // conexão fechada
            }
        }).start();
    }

    private DisplayMetrics realMetrics() {
        DisplayMetrics m = new DisplayMetrics();
        getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(m);
        return m;
    }

    /** Sem rede: este aparelho ligado direto no monitor/adaptador USB MacroSilicon. */
    private void streamUsb(MediaProjection mp, boolean sharp, boolean fill) {
        HandlerThread ht = new HandlerThread("usb-frames");
        ht.start();
        UsbMonitor usb = null;
        ImageReader ir = null;
        VirtualDisplay vd = null;
        try {
            UsbManager um = getSystemService(UsbManager.class);
            DisplayMetrics dm = realMetrics();
            UsbMonitor u = usb = UsbMonitor.open(um, dm.widthPixels, dm.heightPixels, sharp); // modo no formato desta tela
            u.onLost = () -> running = false;
            // fill: captura no formato desta tela (sem faixas) e o UsbMonitor estica até o modo do chip
            int cw = u.w, ch = u.h;
            if (fill) {
                float r = (float) Math.max(dm.widthPixels, dm.heightPixels) / Math.min(dm.widthPixels, dm.heightPixels);
                if (r > (float) u.w / u.h) ch = Math.round(u.w / r) & ~1; else cw = Math.round(u.h * r) & ~1;
            }
            Log.i(UsbMonitor.TAG, "captura " + cw + "x" + ch + " → monitor " + u.w + "x" + u.h + (fill ? " (preencher)" : ""));
            ir = ImageReader.newInstance(cw, ch, PixelFormat.RGBA_8888, 2);
            ir.setOnImageAvailableListener(r -> {
                Image img = r.acquireLatestImage(); // só gera quadro quando a tela muda
                if (img != null) { u.submitRgba(img); img.close(); }
            }, new Handler(ht.getLooper()));
            // espelho com faixas pretas automáticas: nada é cortado, e reencaixa ao girar
            vd = mp.createVirtualDisplay("telaponte-usb", cw, ch, dm.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, ir.getSurface(), null, null);
            while (running) Thread.sleep(200);
        } catch (Exception e) {
            Log.e("TelaPonte", "USB local parou", e);
            main.post(() -> Toast.makeText(this, "Monitor USB: " + e.getMessage(), Toast.LENGTH_LONG).show());
        } finally {
            if (vd != null) vd.release();
            if (ir != null) ir.close();
            if (usb != null) usb.close();
            ht.quitSafely();
            running = false;
            mp.stop();
            stopSelf();
        }
    }

    /** Modo desk: área de trabalho própria no monitor USB (tela criada pelo Shell via Shizuku). */
    private void desk(boolean sharp) {
        HandlerThread ht = new HandlerThread("desk-frames");
        ht.start();
        UsbMonitor usb = null;
        ImageReader ir = null;
        try {
            UsbManager um = getSystemService(UsbManager.class);
            int w = 1920, h = 1080;
            if (UsbMonitor.find(um) != null) {
                usb = UsbMonitor.open(um, 1920, 1080, sharp);
                usb.onLost = () -> running = false;
                w = usb.w;
                h = usb.h;
            }
            int[] wall = Desk.wallpaper(this, w, h);
            if (usb != null) usb.wallpaper = wall;
            UsbMonitor u = usb;
            File dbg = new File(getFilesDir(), "desk.png");
            Handler frames = new Handler(ht.getLooper());
            Bitmap[] latest = {null};
            Runnable save = () -> savePng(latest[0], wall, dbg);
            ir = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
            int ih = h;
            ir.setOnImageAvailableListener(r -> {
                Image img = r.acquireLatestImage();
                if (img == null) return;
                if (u != null) u.submitRgba(img);
                else { // sem monitor: o quadro mais recente vira PNG (no máximo 2 por segundo) para depurar via adb
                    Image.Plane p = img.getPlanes()[0];
                    if (latest[0] == null) latest[0] = Bitmap.createBitmap(p.getRowStride() / p.getPixelStride(), ih, Bitmap.Config.ARGB_8888);
                    latest[0].copyPixelsFromBuffer(p.getBuffer());
                    if (!frames.hasCallbacks(save)) frames.postDelayed(save, 500);
                }
                img.close();
            }, new Handler(ht.getLooper()));

            int dpi = Math.round(160f * h / 1080); // mesmo tamanho de texto em 720p e 1080p
            Desk.saveForce(this); // antes de criar a tela: o mouse começa no tablet
            int id = Shell.create(ir.getSurface(), w, h, dpi);
            // o monitor fica em janelas mesmo com o modo desktop forçado desligado: não pisca. Espera o sistema de
            // janelas registrar a tela nova (antes disso o pedido é ignorado sem erro)
            new Thread(() -> { SystemClock.sleep(600); Desk.alwaysWindows(id); }).start();
            Log.i(Desk.TAG, "desk na tela " + id + " (" + w + "x" + h + ", " + dpi + " dpi)" + (u == null ? " sem monitor USB" : ""));
            Shell.sh("appops set " + getPackageName() + " SYSTEM_ALERT_WINDOW allow"); // barra, menu e cursor
            int fw = w, fh = h;
            main.post(() -> {
                try {
                    Desk.show(this, id, fw, fh, dpi);
                } catch (Exception e) {
                    Log.e(Desk.TAG, "montar desk", e);
                    running = false;
                }
            });
            while (running) Thread.sleep(200);
        } catch (Exception e) {
            Log.e(Desk.TAG, "desk parou", e);
            main.post(() -> Toast.makeText(this, "Modo desk: " + e.getMessage(), Toast.LENGTH_LONG).show());
        } finally {
            desk = false;
            Desk.stop();
            if (ir != null) ir.close();
            if (usb != null) usb.close();
            ht.quitSafely();
            running = false;
            stopSelf();
        }
    }

    private static void savePng(Bitmap b, int[] wall, File f) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        int ww = Math.min(w, wall.length / h);
        for (int y = 0; y < h; y++)  // mesmo fundo que vai para o monitor
            for (int x = 0; x < ww; x++) if (px[y * w + x] >>> 24 == 0) px[y * w + x] = wall[y * ww + x];
        b = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            b.compress(Bitmap.CompressFormat.PNG, 90, out); // pode sobrar stride à direita: é só depuração
        } catch (IOException ignored) {}
        tmp.renameTo(f); // o adb nunca lê um PNG pela metade
    }

    private void stream(MediaProjection mp, String host) {
        MediaCodec enc = null;
        VirtualDisplay vd = null;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, PORT), 5000);
            s.setTcpNoDelay(true);
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 1 << 16));
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));

            // O receptor diz o tamanho que quer (resolução do monitor USB) ou 0x0 = "o seu".
            int w = in.readInt(), h = in.readInt();
            DisplayMetrics m = realMetrics();
            if (w <= 0 || h <= 0) {
                float scale = Math.min(1f, (float) MAX_SIDE / Math.max(m.widthPixels, m.heightPixels));
                w = (int) (m.widthPixels * scale) / 16 * 16;   // encoders gostam de múltiplos de 16
                h = (int) (m.heightPixels * scale) / 16 * 16;
            }

            MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h);
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            f.setInteger(MediaFormat.KEY_BIT_RATE, BITRATE);
            f.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
            f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 10); // TCP não perde dados; keyframe raro = menos tela inteira redesenhada no USB
            f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000); // tela parada ainda gera frames
            enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            enc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            Surface input = enc.createInputSurface();
            enc.start();
            vd = mp.createVirtualDisplay("telaponte", w, h, m.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, input, null, null);

            out.writeInt(w);
            out.writeInt(h);
            readTouches(in, w, h);
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            byte[] buf = new byte[0];
            while (running) {
                int idx = enc.dequeueOutputBuffer(bi, 100_000);
                if (idx < 0) continue;
                ByteBuffer bb = enc.getOutputBuffer(idx);
                if (buf.length < bi.size) buf = new byte[bi.size];
                bb.position(bi.offset);
                bb.get(buf, 0, bi.size);
                enc.releaseOutputBuffer(idx, false);
                // protocolo: [int tamanho][int flags][bytes H.264]
                out.writeInt(bi.size);
                out.writeInt(bi.flags);
                out.write(buf, 0, bi.size);
                out.flush();
            }
        } catch (Exception e) {
            Log.e("TelaPonte", "envio parou", e);
            main.post(() -> Toast.makeText(this, "Transmissão encerrada: " + e.getMessage(), Toast.LENGTH_LONG).show());
        } finally {
            if (vd != null) vd.release();
            if (enc != null) { try { enc.stop(); } catch (Exception ignored) {} enc.release(); }
            running = false;
            mp.stop();
            stopSelf();
        }
    }
}
