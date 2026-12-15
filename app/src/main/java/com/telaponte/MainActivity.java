package com.telaponte;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Presentation;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.hardware.display.DisplayManager;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Patterns;
import android.view.Display;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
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
 *  - Tablet: "Iniciar transmissão" -> captura e envia para o IP digitado.
 *  - Celular ligado ao monitor portátil: "Receber tela" -> mostra o vídeo (no monitor externo se houver)
 *    e devolve os toques para o tablet.
 */
public class MainActivity extends Activity {
    private static final int REQ_CAPTURE = 1;

    private EditText ipField;
    private Button sendBtn;
    private View touchDot;
    private TextView touchText, touchAction;

    private volatile ServerSocket server;
    private volatile Socket client;
    private Presentation presentation;
    private volatile DataOutputStream touchOut;
    private final ExecutorService touchSender = Executors.newSingleThreadExecutor(); // rede fora da UI thread

    // receptor
    private FrameLayout box;
    private SurfaceView video;
    private View waiting;
    private TextView status;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        ((TextView) findViewById(R.id.myIp)).setText("Este aparelho  ·  " + localIp());

        ipField = findViewById(R.id.ip);
        ipField.setText(getPreferences(MODE_PRIVATE).getString("ip", ""));
        ipField.setOnEditorActionListener((v, id, e) -> {
            if (id == EditorInfo.IME_ACTION_GO) { toggleSend(); return true; }
            return false;
        });

        sendBtn = findViewById(R.id.send);
        sendBtn.setOnClickListener(v -> toggleSend());

        touchDot = findViewById(R.id.touchDot);
        touchText = findViewById(R.id.touchText);
        touchAction = findViewById(R.id.touchAction);
        findViewById(R.id.touchRow).setOnClickListener(v -> {
            if (TouchService.instance == null) startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        });

        findViewById(R.id.recv).setOnClickListener(v -> startReceiver());
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    /** Atualiza botão de transmissão e o indicador do controle por toque. */
    private void refresh() {
        if (sendBtn == null) return; // está no modo receptor
        boolean on = SendService.running;
        sendBtn.setText(on ? "Parar transmissão" : "Iniciar transmissão");
        sendBtn.setBackgroundResource(on ? R.drawable.btn_danger : R.drawable.btn_primary);
        ipField.setEnabled(!on);

        boolean touch = TouchService.instance != null;
        touchDot.getBackground().mutate().setTint(getColor(touch ? R.color.ok : R.color.off));
        touchText.setText(touch ? "Controle por toque ativo" : "Controle por toque desligado");
        touchAction.setText(touch ? "" : "Ativar ›");
    }

    private void toggleSend() {
        if (SendService.running) {
            stopService(new Intent(this, SendService.class));
            refresh();
            return;
        }
        String ip = ipField.getText().toString().trim();
        if (!Patterns.IP_ADDRESS.matcher(ip).matches()) {
            ipField.setError("Digite o IP mostrado no monitor");
            ipField.requestFocus();
            return;
        }
        getPreferences(MODE_PRIVATE).edit().putString("ip", ip).apply();
        MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
        // Android 14+: já pede a tela inteira (sem cair em "compartilhar um app")
        startActivityForResult(Build.VERSION.SDK_INT >= 34
                ? mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                : mpm.createScreenCaptureIntent(), REQ_CAPTURE);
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
        sendBtn = null;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // Se o monitor portátil aparece como tela separada (DeX, Motorola Ready For, etc.), usa ele.
        Display[] ext = getSystemService(DisplayManager.class).getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
        View root;
        if (ext.length > 0) {
            presentation = new Presentation(this, ext[0]);
            root = LayoutInflater.from(presentation.getContext()).inflate(R.layout.receiver, null);
            presentation.setContentView(root);
            presentation.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            presentation.show();
            setContentView(R.layout.on_monitor);
            ((TextView) findViewById(R.id.monIp)).setText("No tablet, use o IP " + localIp());
            findViewById(R.id.end).setOnClickListener(v -> finish());
        } else {
            // Sem tela separada: o celular espelha para o monitor, então ocupa a tela toda em paisagem.
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            root = getLayoutInflater().inflate(R.layout.receiver, null);
            setContentView(root);
        }

        box = root.findViewById(R.id.box);
        video = root.findViewById(R.id.video);
        waiting = root.findViewById(R.id.waiting);
        status = root.findViewById(R.id.status);
        ((TextView) root.findViewById(R.id.bigIp)).setText(localIp());

        ObjectAnimator pulse = ObjectAnimator.ofFloat(root.findViewById(R.id.pulse), View.ALPHA, 1f, 0.15f);
        pulse.setDuration(900);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        pulse.setRepeatMode(ValueAnimator.REVERSE);
        pulse.start();

        video.setOnTouchListener((v, e) -> {
            float w = v.getWidth(), h = v.getHeight();
            int i = e.getActionIndex();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_POINTER_DOWN:
                    sendTouch(TouchService.DOWN, e.getPointerId(i), e.getX(i) / w, e.getY(i) / h);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_POINTER_UP:
                    sendTouch(TouchService.UP, e.getPointerId(i), e.getX(i) / w, e.getY(i) / h);
                    break;
                case MotionEvent.ACTION_MOVE:
                case MotionEvent.ACTION_CANCEL: // cancel = solta todos os dedos
                    int code = e.getActionMasked() == MotionEvent.ACTION_MOVE ? TouchService.MOVE : TouchService.UP;
                    for (int p = 0; p < e.getPointerCount(); p++)
                        sendTouch(code, e.getPointerId(p), e.getX(p) / w, e.getY(p) / h);
                    break;
            }
            return true;
        });

        video.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) { new Thread(() -> serve(h)).start(); }
            @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) {}
            @Override public void surfaceDestroyed(SurfaceHolder h) { closeSockets(); }
        });
    }

    private void serve(SurfaceHolder holder) {
        try (ServerSocket ss = new ServerSocket(SendService.PORT)) {
            server = ss;
            while (!ss.isClosed()) {
                try (Socket s = ss.accept()) {
                    client = s;
                    s.setTcpNoDelay(true);
                    touchOut = new DataOutputStream(s.getOutputStream());
                    play(new DataInputStream(new BufferedInputStream(s.getInputStream(), 1 << 16)), holder);
                } catch (Exception e) {
                    // tablet desconectou: volta a esperar
                }
                touchOut = null;
                runOnUiThread(() -> {
                    status.setText("Tablet desconectado · aguardando de novo…");
                    waiting.setVisibility(View.VISIBLE);
                });
            }
        } catch (Exception ignored) {
            // servidor fechado (saiu da tela)
        }
    }

    private void play(DataInputStream in, SurfaceHolder holder) throws Exception {
        int w = in.readInt(), h = in.readInt();
        runOnUiThread(() -> {
            waiting.setVisibility(View.GONE);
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

    private void sendTouch(int action, int id, float x, float y) {
        touchSender.execute(() -> {
            DataOutputStream o = touchOut;
            if (o == null) return;
            try {
                o.writeByte(action);
                o.writeByte(id);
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
