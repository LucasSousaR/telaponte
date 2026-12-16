package com.telaponte;

/** Área de trabalho do monitor: a mesma tela inicial do tablet (papel de parede e atalhos), aberta na tela do desk. */
public class MonitorHome extends HomeActivity {
    /** Desenha a imagem cobrindo a tela toda, cortando as sobras no centro (como o papel de parede do tablet). */
    static final class CenterCrop extends android.graphics.drawable.Drawable {
        final android.graphics.drawable.BitmapDrawable b;
        CenterCrop(android.graphics.drawable.BitmapDrawable b) { this.b = b; }
        @Override public void draw(android.graphics.Canvas c) {
            android.graphics.Rect r = getBounds();
            float k = Math.max(r.width() / (float) b.getIntrinsicWidth(), r.height() / (float) b.getIntrinsicHeight());
            int w = Math.round(b.getIntrinsicWidth() * k), h = Math.round(b.getIntrinsicHeight() * k);
            b.setBounds(r.centerX() - w / 2, r.centerY() - h / 2, r.centerX() + w / 2, r.centerY() + h / 2);
            b.draw(c);
        }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(android.graphics.ColorFilter f) {}
        @Override public int getOpacity() { return android.graphics.PixelFormat.OPAQUE; }
    }

    @Override protected void onCreate(android.os.Bundle b) {
        super.onCreate(b);
        // o Android abre "tela inicial secundária" no tablet quando a tela pedida não aceita; aqui ela não serve
        if (getDisplay().getDisplayId() == android.view.Display.DEFAULT_DISPLAY) { finishAndRemoveTask(); return; }
        // sem foco: clicar na área de trabalho não a traz para a frente das janelas (o Android só reordena
        // janelas que podem receber teclado)
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        // sem a barra de título das janelas: o Android a esconde de uma janela em tela cheia com SYSTEM_UI_FLAG_FULLSCREEN
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                | android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        new Thread(() -> { // o mesmo papel de parede do tablet (o Android não põe papel de parede nesta tela)
            android.graphics.Bitmap w = Desk.systemWallpaper();
            android.util.Log.i("TelaPonteDesk", "papel de parede do monitor: " + (w == null ? "nenhum" : w.getWidth() + "x" + w.getHeight()));
            if (w != null) runOnUiThread(() -> {
                android.graphics.drawable.BitmapDrawable bd = new android.graphics.drawable.BitmapDrawable(getResources(), w);
                getWindow().setBackgroundDrawable(new CenterCrop(bd));
            });
        }).start();
    }
}
