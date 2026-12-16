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
import android.content.pm.PackageManager;
import rikka.shizuku.Shizuku;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.media.Image;
import android.media.MediaCodecInfo;
import android.widget.Switch;
import android.widget.Toast;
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
    private static final int REQ_CAPTURE = 1, REQ_CAPTURE_USB = 2;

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
    private volatile UsbMonitor usb;       // monitor/adaptador USB MacroSilicon, se houver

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

        Switch sharp = findViewById(R.id.sharp);
        sharp.setChecked(getPreferences(MODE_PRIVATE).getBoolean("sharp", true));
        sharp.setOnCheckedChangeListener((v, on) -> getPreferences(MODE_PRIVATE).edit().putBoolean("sharp", on).apply());
        Switch fillSw = findViewById(R.id.fill);
        fillSw.setChecked(getPreferences(MODE_PRIVATE).getBoolean("fill", true));
        fillSw.setOnCheckedChangeListener((v, on) -> getPreferences(MODE_PRIVATE).edit().putBoolean("fill", on).apply());

        findViewById(R.id.recv).setOnClickListener(v -> startReceiver());

        findViewById(R.id.local).setOnClickListener(v -> startLocal());
        findViewById(R.id.desk).setOnClickListener(v -> startDesk());
        // o próprio usuário liga "Barra do TelaPonte" (se o Android bloquear: Info do app → ⋮ → permitir configurações restritas)
        findViewById(R.id.access).setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        findViewById(R.id.home).setOnClickListener(v -> {
            // Android pergunta qual launcher usar; escolha "TelaPonte" e "Sempre"
            android.app.role.RoleManager rm = getSystemService(android.app.role.RoleManager.class);
            if (Build.VERSION.SDK_INT >= 29 && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME)
                    && !rm.isRoleHeld(android.app.role.RoleManager.ROLE_HOME))
                startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME), 9);
            else startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
        });
    }

    /** Área de trabalho própria no monitor: precisa do Shizuku (permissão de shell, sem root). */
    private void startDesk() {
        if (SendService.running) { toggleSend(); return; }
        if (Build.VERSION.SDK_INT < 33) { toast("O modo desk precisa do Android 13 ou mais novo"); return; }
        if (!Shizuku.pingBinder()) { toast("Abra o Shizuku e inicie o serviço (depuração sem fio)"); return; }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.addRequestPermissionResultListener(new Shizuku.OnRequestPermissionResultListener() {
                @Override public void onRequestPermissionResult(int code, int result) {
                    Shizuku.removeRequestPermissionResultListener(this);
                    if (result == PackageManager.PERMISSION_GRANTED) startDesk();
                }
            });
            Shizuku.requestPermission(7);
            return;
        }
        UsbManager um = getSystemService(UsbManager.class);
        UsbDevice dev = UsbMonitor.find(um);
        if (dev != null && !um.hasPermission(dev)) { askUsbPermission(um, dev, this::startDesk); return; }
        startForegroundService(new Intent(this, SendService.class).setAction("desk")
                .putExtra("sharp", getPreferences(MODE_PRIVATE).getBoolean("sharp", true)));
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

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
        startActivityForResult(captureIntent(), REQ_CAPTURE);
    }

    /** Este aparelho ligado direto no monitor/adaptador USB: espelha a própria tela, sem Wi-Fi. */
    private void startLocal() {
        if (SendService.running) { toggleSend(); return; }
        UsbManager um = getSystemService(UsbManager.class);
        UsbDevice dev = UsbMonitor.find(um);
        if (dev == null) {
            Toast.makeText(this, "Nenhum monitor/adaptador USB compatível (MacroSilicon) conectado", Toast.LENGTH_LONG).show();
            return;
        }
        if (!um.hasPermission(dev)) { askUsbPermission(um, dev, this::startLocal); return; }
        startActivityForResult(captureIntent(), REQ_CAPTURE_USB);
    }

    private Intent captureIntent() {
        MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
        // Android 14+: já pede a tela inteira (sem cair em "compartilhar um app")
        return Build.VERSION.SDK_INT >= 34
                ? mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                : mpm.createScreenCaptureIntent();
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        if ((req != REQ_CAPTURE && req != REQ_CAPTURE_USB) || result != RESULT_OK) return;
        Intent i = new Intent(this, SendService.class).putExtra("code", result).putExtra("data", data)
                .putExtra("sharp", getPreferences(MODE_PRIVATE).getBoolean("sharp", true))
                .putExtra("fill", getPreferences(MODE_PRIVATE).getBoolean("fill", true));
        if (req == REQ_CAPTURE) i.putExtra("host", ipField.getText().toString().trim()); // sem host = USB local
        startForegroundService(i);
        moveTaskToBack(true); // sai da frente para transmitir o resto do tablet
    }

    // ---------------- Receptor ----------------

    private void startReceiver() {
        UsbManager um = getSystemService(UsbManager.class);
        UsbDevice dev = UsbMonitor.find(um);
        if (dev != null && !um.hasPermission(dev)) {
            askUsbPermission(um, dev, this::startReceiver);
            return;
        }
        boolean sharp = getPreferences(MODE_PRIVATE).getBoolean("sharp", true);
        sendBtn = null;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // Se o monitor portátil aparece como tela separada (DeX, Motorola Ready For, etc.), usa ele.
        Display[] ext = getSystemService(DisplayManager.class).getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
        View root;
        if (dev == null && ext.length > 0) {
            presentation = new Presentation(this, ext[0]);
            root = LayoutInflater.from(presentation.getContext()).inflate(R.layout.receiver, null);
            presentation.setContentView(root);
            presentation.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            presentation.show();
            setContentView(R.layout.on_monitor);
            ((TextView) findViewById(R.id.monIp)).setText("No tablet, use o IP " + localIp());
            findViewById(R.id.end).setOnClickListener(v -> finish());
        } else {
            // Sem tela separada: o celular espelha para o monitor (ou o monitor é USB), ocupa a tela toda em paisagem.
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

        // Monitor USB: o vídeo vai pelo USB; a tela do celular (e o touch do monitor, que chega ao celular)
        // vira área de toque inteira, que corresponde ao monitor inteiro.
        View touchArea = dev != null ? box : video;
        touchArea.setOnTouchListener((v, e) -> {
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

        if (dev != null) {
            video.setVisibility(View.GONE);
            status.setText("Ligando o monitor USB…");
            new Thread(() -> {
                try {
                    usb = UsbMonitor.open(um, 0, 0, sharp); // ponytail: formato da origem ainda desconhecido; usa o do monitor
                    usb.onLost = () -> runOnUiThread(() -> status.setText("Monitor USB desconectado"));
                } catch (Exception e) {
                    runOnUiThread(() -> status.setText("Monitor USB: " + e.getMessage()));
                    return;
                }
                serve(null);
            }).start();
            return;
        }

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
                UsbMonitor u = usb;
                if (u != null) {
                    u.submit(waitingFrame(u.w, u.h));
                    runOnUiThread(() -> status.setText("Monitor USB pronto (" + u.w + "×" + u.h + ") · aguardando o tablet…"));
                }
                try (Socket s = ss.accept()) {
                    client = s;
                    s.setTcpNoDelay(true);
                    DataOutputStream o = new DataOutputStream(s.getOutputStream());
                    o.writeInt(u != null ? u.w : 0); // tamanho desejado; 0 = o do tablet
                    o.writeInt(u != null ? u.h : 0);
                    o.flush();
                    touchOut = o;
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
        UsbMonitor u = usb;
        runOnUiThread(() -> {
            if (u != null) { status.setText("Transmitindo no monitor USB (" + w + "×" + h + ")"); return; }
            waiting.setVisibility(View.GONE);
            float s = Math.min((float) box.getWidth() / w, (float) box.getHeight() / h); // letterbox
            video.setLayoutParams(new FrameLayout.LayoutParams((int) (w * s), (int) (h * s), Gravity.CENTER));
        });

        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h);
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, w * h);
        MediaCodec dec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        if (u != null) f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
        dec.configure(f, u != null ? null : holder.getSurface(), null, 0); // USB: quadros em YUV na memória
        dec.start();
        MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        byte[] buf = new byte[w * h];
        try {
            while (true) {
                int len = in.readInt(), flags = in.readInt();
                if (len < 0 || len > buf.length) throw new IllegalStateException("frame inválido: " + len);
                in.readFully(buf, 0, len);
                int idx;
                while ((idx = dec.dequeueInputBuffer(10_000)) < 0) drain(dec, bi, u);
                ByteBuffer ib = dec.getInputBuffer(idx);
                ib.clear();
                ib.put(buf, 0, len);
                dec.queueInputBuffer(idx, 0, len, System.nanoTime() / 1000, flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG);
                drain(dec, bi, u);
            }
        } finally {
            try { dec.stop(); } catch (Exception ignored) {}
            dec.release();
        }
    }

    private static void drain(MediaCodec dec, MediaCodec.BufferInfo bi, UsbMonitor u) {
        int o;
        while ((o = dec.dequeueOutputBuffer(bi, 0)) >= 0) {
            if (u != null) {
                Image img = dec.getOutputImage(o);
                if (img != null) { u.submit(img); img.close(); }
            }
            dec.releaseOutputBuffer(o, u == null); // Surface: mostra já, sem buffer
        }
    }

    /** Tela de espera desenhada para o monitor USB (ele não mostra as Views do Android). */
    private static int[] waitingFrame(int w, int h) {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(0xFF0B0E14);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextAlign(Paint.Align.CENTER);
        p.setColor(0xFF8A93A6);
        p.setTextSize(h * 0.045f);
        c.drawText("Aguardando o tablet…", w / 2f, h * 0.36f, p);
        p.setColor(0xFFF2F4F8);
        p.setTextSize(h * 0.14f);
        p.setFakeBoldText(true);
        c.drawText(localIp(), w / 2f, h * 0.55f, p);
        p.setColor(0xFF8A93A6);
        p.setTextSize(h * 0.04f);
        p.setFakeBoldText(false);
        c.drawText("No tablet: abra o TelaPonte → digite este IP → Iniciar transmissão", w / 2f, h * 0.68f, p);
        int[] px = new int[w * h];
        bmp.getPixels(px, 0, w, 0, 0, w, h);
        bmp.recycle();
        return px;
    }

    private void askUsbPermission(UsbManager um, UsbDevice dev, Runnable onGranted) {
        String action = getPackageName() + ".USB_PERMISSION";
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                unregisterReceiver(this);
                if (um.hasPermission(dev)) onGranted.run();
                else Toast.makeText(c, "Sem permissão, o monitor USB não pode ser usado", Toast.LENGTH_LONG).show();
            }
        };
        IntentFilter f = new IntentFilter(action);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(r, f);
        um.requestPermission(dev, PendingIntent.getBroadcast(this, 0, new Intent(action).setPackage(getPackageName()),
                Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0)); // o sistema precisa preencher extras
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
        if (usb != null) usb.close();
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
