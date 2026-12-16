package com.telaponte;

import android.app.ActivityManager;
import android.graphics.Rect;
import android.os.IBinder;
import android.util.Log;

import java.lang.reflect.Field;

import rikka.shizuku.ShizukuBinderWrapper;

/**
 * Minimizar, maximizar, restaurar e transformar em janela os apps, pelo WindowOrganizer do sistema (com o Shizuku,
 * que tem MANAGE_ACTIVITY_TASKS). O "am" não tem esses comandos, e um app que já abriu em tela cheia não vira janela
 * só com "am start --windowingMode 5".
 */
final class Windows {
    static final int FULLSCREEN = 1, FREEFORM = 5;

    private static Object atm, woc;

    private static synchronized void init() throws Exception {
        if (woc != null) return;
        atm = Shell.service("android.app.IActivityTaskManager", "activity_task");
        Object raw = Shell.method(atm, "getWindowOrganizerController", 0).invoke(atm);
        IBinder b = new ShizukuBinderWrapper((IBinder) raw.getClass().getMethod("asBinder").invoke(raw));
        woc = Class.forName("android.window.IWindowOrganizerController$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
    }

    /** Tarefa do pacote na tela; null se não houver. */
    private static ActivityManager.RunningTaskInfo task(String pkg, int display) throws Exception {
        init();
        java.util.List<?> l = (java.util.List<?>) Shell.method(atm, "getTasks", 4).invoke(atm, 50, false, false, display);
        for (Object o : l) {
            ActivityManager.RunningTaskInfo t = (ActivityManager.RunningTaskInfo) o;
            if (t.baseActivity != null && (t.baseActivity.getPackageName().equals(pkg) || t.baseActivity.getClassName().equals(pkg))
                    && field(t, "displayId").getInt(t) == display) return t;
        }
        return null;
    }

    private static Field field(Object o, String name) throws Exception {
        Field f = android.app.TaskInfo.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    static int mode(ActivityManager.RunningTaskInfo t) throws Exception {
        Object cfg = field(t, "configuration").get(t);
        Object wc = cfg.getClass().getField("windowConfiguration").get(cfg);
        return (int) wc.getClass().getMethod("getWindowingMode").invoke(wc);
    }

    /** Aplica uma transação: modo (0 = manter), posição (null = manter) e ordem (null = manter). */
    private static boolean apply(String pkg, int display, int mode, Rect bounds, Boolean onTop) {
        try {
            ActivityManager.RunningTaskInfo t = task(pkg, display);
            if (t == null) return false;
            Object token = field(t, "token").get(t);
            Object w = Class.forName("android.window.WindowContainerTransaction").getConstructor().newInstance();
            Class<?> tk = Class.forName("android.window.WindowContainerToken");
            if (mode != 0) w.getClass().getMethod("setWindowingMode", tk, int.class).invoke(w, token, mode);
            if (bounds != null) w.getClass().getMethod("setBounds", tk, Rect.class).invoke(w, token, bounds);
            if (onTop != null) w.getClass().getMethod("reorder", tk, boolean.class).invoke(w, token, onTop);
            Shell.method(woc, "applyTransaction", 1).invoke(woc, w);
            return true;
        } catch (Exception e) {
            Log.w(Desk.TAG, "janela " + pkg, e);
            return false;
        }
    }

    static boolean isWindow(String pkg, int display) {
        try {
            ActivityManager.RunningTaskInfo t = task(pkg, display);
            return t != null && mode(t) == FREEFORM;
        } catch (Exception e) {
            return true; // na dúvida, não mexe
        }
    }

    /** Tamanho que a janela tem agora (null se não for janela). */
    static Rect bounds(String pkg, int display) {
        try {
            ActivityManager.RunningTaskInfo t = task(pkg, display);
            if (t == null) return null;
            Object cfg = field(t, "configuration").get(t);
            Object wc = cfg.getClass().getField("windowConfiguration").get(cfg);
            return (Rect) wc.getClass().getMethod("getBounds").invoke(wc);
        } catch (Exception e) {
            return null;
        }
    }

    // setBounds do WindowOrganizer muda a tarefa mas a imagem na tela fica cortada nesta ROM: posição vai pelo "am task resize"
    static boolean toWindow(String pkg, int display, Rect r) { return apply(pkg, display, FREEFORM, null, true) && resize(pkg, display, r); }

    static boolean resize(String pkg, int display, Rect r) {
        try {
            ActivityManager.RunningTaskInfo t = task(pkg, display);
            if (t == null) return false;
            Shell.sh("am task resize " + t.taskId + " " + r.left + " " + r.top + " " + r.right + " " + r.bottom);
            return true;
        } catch (Exception e) {
            Log.w(Desk.TAG, "janela " + pkg, e);
            return false;
        }
    }
    static boolean toBottom(String pkg, int display) { return apply(pkg, display, FULLSCREEN, null, false); }

    /** Manda para trás do papel de parede: some da tela, mas continua na barra de tarefas. */
    static boolean minimize(String pkg, int display) { return apply(pkg, display, 0, null, false); }
}
