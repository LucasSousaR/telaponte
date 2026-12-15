package com.telaponte;

import android.app.Activity;
import android.app.Presentation;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.hardware.display.DisplayManager;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Display;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Um só app, dois papéis:
 *  - Tablet: "Transmitir esta tela" -> captura e envia para o IP digitado.
 *  - Celular ligado ao monitor portátil: "Receber" -> mostra o vídeo (no monitor externo se houver).
 */
public class MainActivity extends Activity {
    private static final int REQ_CAPTURE = 1;

    private EditText ipField;
    private volatile ServerSocket server;
    private volatile Socket client;
    private Presentation presentation;
    private volatile DataOutputStream touchOut;
    private final ExecutorService touchSender = Executors.newSingleThreadExecutor(); // rede fora da UI thread

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 160, 48, 48);

        TextView info = new TextView(this);
        info.setTextSize(18);
        info.setText("IP deste aparelho: " + localIp());

        ipField = new EditText(this);
        ipField.setHint("IP do receptor (ex: 192.168.0.20)");
        ipField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        ipField.setText(getPreferences(MODE_PRIVATE).getString("ip", ""));

        Button send = new Button(this);
        send.setText("Transmitir esta tela (tablet)");
        send.setOnClickListener(v -> {
            getPreferences(MODE_PRIVATE).edit().putString("ip", ipField.getText().toString().trim()).apply();
            startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(), REQ_CAPTURE);
        });

        Button stop = new Button(this);
        stop.setText("Parar transmissão");
        stop.setOnClickListener(v -> stopService(new Intent(this, SendService.class)));

        Button touch = new Button(this);
        touch.setText("Ativar controle por toque (tablet)");
        touch.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        Button recv = new Button(this);
        recv.setText("Receber (celular ligado ao monitor)");
        recv.setOnClickListener(v -> startReceiver());

        root.addView(info);
        root.addView(ipField);
        root.addView(send);
        root.addView(stop);
        root.addView(touch);
        root.addView(recv);
        setContentView(root);
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        if (req != REQ_CAPTURE || result != RESULT_OK) return;
        startForegroundService(new Intent(this, SendService.class)
                .putExtra("code", result).putExtra("data", data)
                .putExtra("host", ipField.getText().toString().trim()));
        moveTaskToBack(true); // sai da frente para transmitir o resto do tablet
    }

    // ---------------- Receptor ----------------

    private void startReceiver() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        FrameLayout box = new FrameLayout(this);
        box.setBackgroundColor(Color.BLACK);
        SurfaceView video = new SurfaceView(this);
        box.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        TextView label = new TextView(this);
        label.setTextColor(Color.WHITE);
        label.setTextSize(28);
        label.setGravity(Gravity.CENTER);
        label.setText("Aguardando tablet...\nNo tablet digite: " + localIp());
        box.addView(label, new FrameLayout.LayoutParams(-1, -1));

        // Se o monitor portátil aparece como tela separada (DeX, Motorola Ready For, etc.), usa ele.
        Display[] ext = getSystemService(DisplayManager.class).getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
        if (ext.length > 0) {
            presentation = new Presentation(this, ext[0]);
            presentation.setContentView(box);
            presentation.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            presentation.show();
            TextView phone = new TextView(this);
            phone.setTextSize(20);
            phone.setPadding(48, 160, 48, 48);
            phone.setText("Exibindo no monitor externo.\nIP: " + localIp() + "\nVoltar = sair");
            setContentView(phone);
        } else {
            // Sem tela separada: o celular espelha para o monitor, então ocupa a tela toda em paisagem.
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            setContentView(box);
        }

        video.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            int code = a == android.view.MotionEvent.ACTION_DOWN ? TouchService.DOWN
                    : a == android.view.MotionEvent.ACTION_MOVE ? TouchService.MOVE
                    : a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL ? TouchService.UP : -1;
            if (code >= 0) sendTouch(code, e.getX() / v.getWidth(), e.getY() / v.getHeight());
            return true;
        });

        video.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) {
                new Thread(() -> serve(h, box, video, label)).start();
            }
            @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) {}
            @Override public void surfaceDestroyed(SurfaceHolder h) { closeSockets(); }
        });
    }

    private void serve(SurfaceHolder holder, FrameLayout box, SurfaceView video, TextView label) {
        try (ServerSocket ss = new ServerSocket(SendService.PORT)) {
            server = ss;
            while (!ss.isClosed()) {
                try (Socket s = ss.accept()) {
                    client = s;
                    s.setTcpNoDelay(true);
                    touchOut = new DataOutputStream(s.getOutputStream());
                    play(new DataInputStream(new BufferedInputStream(s.getInputStream(), 1 << 16)), holder, box, video, label);
                } catch (Exception e) {
                    // tablet desconectou: volta a esperar
                }
                touchOut = null;
                runOnUiThread(() -> label.setVisibility(View.VISIBLE));
            }
        } catch (Exception ignored) {
            // servidor fechado (saiu da tela)
        }
    }

    private void play(DataInputStream in, SurfaceHolder holder, FrameLayout box, SurfaceView video, TextView label) throws Exception {
        int w = in.readInt(), h = in.readInt();
        runOnUiThread(() -> {
            label.setVisibility(View.GONE);
            float s = Math.min((float) box.getWidth() / w, (float) box.getHeight() / h); // letterbox
            video.setLayoutParams(new FrameLayout.LayoutParams((int) (w * s), (int) (h * s), Gravity.CENTER));
        });

        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h);
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, w * h);
        MediaCodec dec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        dec.configure(f, holder.getSurface(), null, 0);
        dec.start();
        MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        byte[] buf = new byte[w * h];
        try {
            while (true) {
                int len = in.readInt(), flags = in.readInt();
                if (len < 0 || len > buf.length) throw new IllegalStateException("frame inválido: " + len);
                in.readFully(buf, 0, len);
                int idx;
                while ((idx = dec.dequeueInputBuffer(10_000)) < 0) drain(dec, bi);
                ByteBuffer ib = dec.getInputBuffer(idx);
                ib.clear();
                ib.put(buf, 0, len);
                dec.queueInputBuffer(idx, 0, len, System.nanoTime() / 1000, flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG);
                drain(dec, bi);
            }
        } finally {
            try { dec.stop(); } catch (Exception ignored) {}
            dec.release();
        }
    }

    private static void drain(MediaCodec dec, MediaCodec.BufferInfo bi) {
        int o;
        while ((o = dec.dequeueOutputBuffer(bi, 0)) >= 0) dec.releaseOutputBuffer(o, true); // mostra já, sem buffer
    }

    private void sendTouch(int action, float x, float y) {
        touchSender.execute(() -> {
            DataOutputStream o = touchOut;
            if (o == null) return;
            try {
                o.writeByte(action);
                o.writeFloat(x);
                o.writeFloat(y);
                o.flush();
            } catch (Exception ignored) {
                // conexão caiu; o leitor de vídeo trata
            }
        });
    }

    private void closeSockets() {
        try { if (client != null) client.close(); } catch (Exception ignored) {}
        try { if (server != null) server.close(); } catch (Exception ignored) {}
    }

    @Override protected void onDestroy() {
        closeSockets();
        if (presentation != null) presentation.dismiss();
        super.onDestroy();
    }

    private static String localIp() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces()))
                for (InetAddress a : Collections.list(ni.getInetAddresses()))
                    if (a instanceof Inet4Address && !a.isLoopbackAddress() && a.isSiteLocalAddress())
                        return a.getHostAddress();
        } catch (Exception ignored) {}
        return "(sem Wi-Fi)";
    }
}
