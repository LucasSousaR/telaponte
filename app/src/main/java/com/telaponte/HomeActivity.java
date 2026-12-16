package com.telaponte;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Toast;

/**
 * Tela inicial do launcher TelaPonte: o papel de parede do sistema, com a barra de tarefas e o menu iniciar
 * do desk sempre por cima (janelas sobrepostas, para continuarem visíveis sobre os apps em janela).
 * Segurar no fundo abre os recursos (espelhar, transmitir, modo desk).
 */
public class HomeActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        View v = new View(this);
        v.setOnLongClickListener(x -> { startActivity(new Intent(this, MainActivity.class)); return true; });
        setContentView(v);
        if (android.os.Build.VERSION.SDK_INT >= 30) { // como no DroidX: sem barras do sistema (a bandeja fica na barra de tarefas)
            getWindow().getInsetsController().hide(android.view.WindowInsets.Type.systemBars()); // nem a linha dos gestos
            getWindow().getInsetsController().setSystemBarsBehavior(
                    android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (!Settings.canDrawOverlays(this)) {
            if (Shell.ok()) { // com Shizuku dá para liberar sozinho
                new Thread(() -> {
                    Shell.sh("appops set " + getPackageName() + " SYSTEM_ALERT_WINDOW allow");
                    runOnUiThread(this::recreate);
                }).start();
            } else {
                Toast.makeText(this, "Permita \"sobrepor a outros apps\" para mostrar a barra de tarefas", Toast.LENGTH_LONG).show();
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
            }
            return;
        }
        Desk.showTablet(this);
    }

    @Override public void onBackPressed() {
        // launcher: voltar não fecha a tela inicial
    }
}
