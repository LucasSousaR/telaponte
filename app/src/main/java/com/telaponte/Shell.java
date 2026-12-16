package com.telaponte;

import android.hardware.display.VirtualDisplayConfig;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuBinderWrapper;
import rikka.shizuku.SystemServiceHelper;

/**
 * Chamadas ao sistema com a identidade do shell, feitas pelo Shizuku a partir deste processo.
 * Só o shell cria uma tela "confiável", onde o Android aceita abrir qualquer app, e injeta toques e teclas nela.
 * (O serviço separado do Shizuku não funciona na ROM do tablet: ela dá NullPointerException em LoadedApk.makeApplicationInner.)
 */
final class Shell {
    // PUBLIC | OWN_CONTENT_ONLY | SUPPORTS_TOUCH | DESTROY_CONTENT_ON_REMOVAL | SHOULD_SHOW_SYSTEM_DECORATIONS
    // | TRUSTED | OWN_DISPLAY_GROUP | ALWAYS_UNLOCKED | OWN_FOCUS (foco próprio: o tablet não perde o teclado)
    static final int FLAGS = 1 | 8 | 64 | 256 | 1024 | 2048 | 4096 | 16384;

    private static Object dms, ims, callback;
    private static volatile int display = -1;

    static Object service(String iface, String name) throws Exception {
        if (Build.VERSION.SDK_INT >= 28) HiddenApiBypass.addHiddenApiExemptions("");
        IBinder b = new ShizukuBinderWrapper(SystemServiceHelper.getSystemService(name));
        return Class.forName(iface + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
    }

    static Method method(Object o, String name, int params) {
        for (Method m : o.getClass().getMethods()) if (m.getName().equals(name) && m.getParameterCount() == params) return m;
        throw new IllegalStateException("sem " + name + "/" + params + " neste Android");
    }

    /** Cria a tela do desk desenhando em {@code s}. Precisa do Android 13+ (VirtualDisplayConfig). */
    static synchronized int create(Surface s, int w, int h, int dpi) throws Exception {
        if (Build.VERSION.SDK_INT >= 28) HiddenApiBypass.addHiddenApiExemptions("");
        release();
        dms = service("android.hardware.display.IDisplayManager", "display");

        // o sistema só guarda o binder do callback (para saber quando este app morre); um Binder vazio basta
        Class<?> cbType = Class.forName("android.hardware.display.IVirtualDisplayCallback");
        Binder token = new Binder();
        callback = Proxy.newProxyInstance(cbType.getClassLoader(), new Class<?>[]{cbType}, (p, m, a) -> {
            if (m.getName().equals("asBinder")) return token;
            if (m.getDeclaringClass() == Object.class) return m.invoke(token, a);
            return null;
        });
        VirtualDisplayConfig cfg = new VirtualDisplayConfig.Builder("TelaPonte Desk", w, h, dpi)
                .setSurface(s).setFlags(FLAGS).build();
        // Android 13/14: createVirtualDisplay(config, callback, projection, packageName)
        int id = (int) method(dms, "createVirtualDisplay", 4).invoke(dms, cfg, callback, null, "com.android.shell");
        if (id < 0) throw new IllegalStateException("o sistema recusou a tela do desk");
        return display = id;
    }

    static synchronized void release() {
        if (callback == null) return;
        try {
            method(dms, "releaseVirtualDisplay", 1).invoke(dms, callback);
        } catch (Exception ignored) {
            // já liberada
        }
        callback = null;
        display = -1;
    }

    private static final Binder STATUS_TOKEN = new Binder(); // o sistema desfaz a trava se este binder morrer

    /**
     * Esconde (ou mostra) relógio, ícones de notificação e do sistema na barra de status, como o DroidX
     * (IStatusBarService.disable/disable2 pelo Shizuku). A barra continua abrindo para as notificações.
     */
    static void statusBarLock(boolean on) {
        if (!ok()) return;
        try {
            if (Build.VERSION.SDK_INT >= 28) HiddenApiBypass.addHiddenApiExemptions("");
            Object sb = service("com.android.internal.statusbar.IStatusBarService", "statusbar");
            // StatusBarManager: DISABLE_NOTIFICATION_ICONS | DISABLE_SYSTEM_INFO | DISABLE_CLOCK; DISABLE2_SYSTEM_ICONS
            method(sb, "disable", 3).invoke(sb, on ? 0x20000 | 0x100000 | 0x800000 : 0, STATUS_TOKEN, "com.android.shell");
            method(sb, "disable2", 3).invoke(sb, on ? 0x2 : 0, STATUS_TOKEN, "com.android.shell");
        } catch (Exception e) {
            android.util.Log.w(Desk.TAG, "trava da barra de status", e);
        }
    }

    /** Processo como shell; a saída chega pelo getInputStream(). */
    static Process process(String cmd) throws Exception {
        // ponytail: newProcess é privado na API 13 do Shizuku; se sumir, trocar por chamadas diretas aos serviços
        Method np = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
        np.setAccessible(true);
        return (Process) np.invoke(null, new String[]{"sh", "-c", cmd + " 2>&1"}, null, null);
    }

    /** Shizuku rodando e com permissão para este app. */
    static boolean ok() {
        try {
            return Shizuku.pingBinder() && Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Exception e) {
            return false;
        }
    }

    /** Roda um comando como shell (am, appops, settings...). Bloqueia: fora da thread principal. */
    static String sh(String cmd) {
        try {
            Process p = process(cmd);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = p.getInputStream()) {
                byte[] b = new byte[8192];
                for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            }
            p.waitFor();
            return out.toString("UTF-8");
        } catch (Exception e) {
            return "erro: " + e;
        }
    }
}
