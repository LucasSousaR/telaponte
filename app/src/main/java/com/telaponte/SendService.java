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
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaCodec;
import android.os.HandlerThread;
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
                        new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .addAction(new Notification.Action.Builder(null, "Parar",
                        PendingIntent.getService(this, 1, new Intent(this, SendService.class).setAction("stop"),
                                PendingIntent.FLAG_IMMUTABLE)).build())
                .build();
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

    @Override public void onDestroy() { running = false; }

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
            UsbDevice d = UsbMonitor.find(um);
            if (d == null) throw new IOException("monitor USB não encontrado");
            DisplayMetrics dm = realMetrics();
            UsbMonitor u = usb = new UsbMonitor(um, d, dm.widthPixels, dm.heightPixels, sharp); // modo no formato desta tela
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
