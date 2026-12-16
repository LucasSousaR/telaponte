package com.telaponte;

import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/** Lê as notificações para a central de notificações do launcher (o usuário libera uma vez em Acesso a notificações). */
public class Notifs extends NotificationListenerService {
    static volatile Notifs instance;
    static Runnable changed; // a central aberta se redesenha

    @Override public void onListenerConnected() { instance = this; }
    @Override public void onListenerDisconnected() { instance = null; }
    @Override public void onNotificationPosted(StatusBarNotification sbn) { ping(); }
    @Override public void onNotificationRemoved(StatusBarNotification sbn) { ping(); }

    private static void ping() {
        Runnable r = changed;
        if (r != null) new android.os.Handler(android.os.Looper.getMainLooper()).post(r);
    }

    /** Notificações que dá para mostrar (sem as fixas do sistema, como "TelaPonte transmitindo"). */
    static java.util.List<StatusBarNotification> list() {
        java.util.List<StatusBarNotification> l = new java.util.ArrayList<>();
        Notifs n = instance;
        if (n == null) return l;
        try {
            for (StatusBarNotification s : n.getActiveNotifications())
                if (s.isClearable() || s.getNotification().extras.getCharSequence(android.app.Notification.EXTRA_TITLE) != null) l.add(s);
        } catch (Exception ignored) {}
        l.sort((a, b) -> Long.compare(b.getPostTime(), a.getPostTime()));
        return l;
    }
}
