package com.telaponte;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityEvent;

/**
 * Serviço de acessibilidade (como o do DroidX): janelas dele ficam acima da barra de gestos do sistema,
 * então a barra de tarefas do tablet é desenhada por ele. Também faz voltar/recentes/notificações sem Shizuku.
 * O usuário liga em Acessibilidade (botão nos Recursos); sem ele, a barra usa uma sobreposição comum.
 */
public class DeskAccess extends AccessibilityService {
    static DeskAccess instance;

    @Override protected void onServiceConnected() {
        instance = this;
        Desk.rebuildTablet(this);
    }

    @Override public boolean onUnbind(android.content.Intent i) {
        instance = null;
        return super.onUnbind(i);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}

    @Override public void onInterrupt() {}
}
