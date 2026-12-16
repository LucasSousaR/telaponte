package com.telaponte;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Navegador do launcher, como o do HyperDroid (UIBrowser/UIBrowserTab/UIWebMount): abas em cima, barra de endereço e
 * os sites sempre na versão de computador (o Chrome do Android mostra a de celular em janelas pequenas).
 * Atalhos: Ctrl+T nova aba, Ctrl+W fecha, Ctrl+Tab próxima, Ctrl+L endereço, F5 recarrega, Alt+← volta.
 */
public class BrowserActivity extends Activity {
    static final String HOME = "https://www.google.com/";
    private static final int BG = 0xFF1F2128, BAR = 0xFF2B2D35, TAB_ON = 0xFF3A3D47, TEXT = 0xFFE8EAF0, DIM = 0xFF9AA0AC;

    private final List<WebView> tabs = new ArrayList<>();
    private WebView cur;
    private LinearLayout strip;
    private FrameLayout pages;
    private EditText url;
    private ProgressBar bar;
    private ValueCallback<Uri[]> upload;
    private View fullView;
    private float d;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        d = getResources().getDisplayMetrics().density;
        getWindow().setStatusBarColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        // abas
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.BOTTOM);
        top.setPadding(px(6), px(6), px(6), 0);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        strip = new LinearLayout(this);
        strip.setGravity(Gravity.BOTTOM);
        hs.addView(strip);
        top.addView(hs, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        top.addView(icon("+", v -> newTab(HOME)));
        root.addView(top);

        // barra de navegação
        LinearLayout nav = new LinearLayout(this);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        nav.setBackgroundColor(TAB_ON);
        nav.setPadding(px(6), px(5), px(6), px(5));
        nav.addView(icon("←", v -> { if (cur.canGoBack()) cur.goBack(); }));
        nav.addView(icon("→", v -> { if (cur.canGoForward()) cur.goForward(); }));
        nav.addView(icon("⟳", v -> cur.reload()));
        nav.addView(icon("⌂", v -> cur.loadUrl(HOME)));
        url = new EditText(this);
        url.setSingleLine();
        url.setTextColor(TEXT);
        url.setHintTextColor(DIM);
        url.setHint("Pesquise no Google ou digite um endereço");
        url.setTextSize(14);
        url.setSelectAllOnFocus(true);
        url.setImeOptions(EditorInfo.IME_ACTION_GO);
        url.setPadding(px(16), px(7), px(16), px(7));
        url.setBackground(round(BG, 18));
        url.setOnEditorActionListener((v, a, e) -> { go(url.getText().toString()); return true; });
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        ulp.leftMargin = px(6);
        ulp.rightMargin = px(6);
        nav.addView(url, ulp);
        nav.addView(icon("⋮", this::menu));
        root.addView(nav);

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(3)));
        pages = new FrameLayout(this);
        root.addView(pages, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);

        CookieManager.getInstance().setAcceptCookie(true);
        newTab(link(getIntent()));
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (i.getData() != null) newTab(link(i));
    }

    private static String link(Intent i) { return i.getData() != null ? i.getDataString() : HOME; }

    // ---------- abas ----------

    private void newTab(String address) {
        WebView w = new WebView(this);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setUseWideViewPort(true);      // modo computador: página larga, não a de celular
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportMultipleWindows(true); // links "abrir em nova aba"
        s.setMediaPlaybackRequiresUserGesture(false);
        // ponytail: user agent de Chrome no Linux fixo; trocar por um configurável se algum site reclamar
        s.setUserAgentString(s.getUserAgentString().replaceAll("\\(Linux; Android [^)]*\\)", "(X11; Linux x86_64)")
                .replace(" Mobile", "").replaceAll(" wv", "").replaceAll("Version/[0-9.]+ ", ""));
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);
        w.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                if (u.startsWith("http") || u.startsWith("about:") || u.startsWith("data:")) return false;
                try { // intent:, mailto:, market: etc. vão para o app certo
                    startActivity(u.startsWith("intent:") ? Intent.parseUri(u, Intent.URI_INTENT_SCHEME) : new Intent(Intent.ACTION_VIEW, r.getUrl()));
                } catch (Exception ignored) {}
                return true;
            }
            @Override public void onPageStarted(WebView v, String u, Bitmap f) { if (v == cur) url.setText(u); refresh(); }
            @Override public void onPageFinished(WebView v, String u) { if (v == cur && !url.hasFocus()) url.setText(u); refresh(); }
        });
        w.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView v, int p) {
                if (v != cur) return;
                bar.setProgress(p);
                bar.setVisibility(p < 100 ? View.VISIBLE : View.INVISIBLE);
            }
            @Override public void onReceivedTitle(WebView v, String t) { refresh(); }
            @Override public void onReceivedIcon(WebView v, Bitmap i) { refresh(); }
            @Override public boolean onCreateWindow(WebView v, boolean dialog, boolean user, android.os.Message m) {
                newTab(null);
                ((WebView.WebViewTransport) m.obj).setWebView(cur);
                m.sendToTarget();
                return true;
            }
            @Override public void onCloseWindow(WebView v) { close(tabs.indexOf(v)); }
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                upload = cb;
                try {
                    startActivityForResult(p.createIntent(), 7);
                } catch (Exception e) {
                    upload = null;
                    return false;
                }
                return true;
            }
            @Override public void onShowCustomView(View view, CustomViewCallback cb) { // vídeo em tela cheia
                fullView = view;
                ((ViewGroup) getWindow().getDecorView()).addView(view, new FrameLayout.LayoutParams(-1, -1));
            }
            @Override public void onHideCustomView() {
                if (fullView != null) ((ViewGroup) getWindow().getDecorView()).removeView(fullView);
                fullView = null;
            }
        });
        w.setDownloadListener((u, agent, disp, mime, len) -> {
            String name = URLUtil.guessFileName(u, disp, mime);
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(u))
                    .setMimeType(mime).addRequestHeader("User-Agent", agent)
                    .addRequestHeader("Cookie", CookieManager.getInstance().getCookie(u))
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
            getSystemService(DownloadManager.class).enqueue(r);
            Toast.makeText(this, "Baixando " + name, Toast.LENGTH_SHORT).show();
        });
        tabs.add(w);
        pages.addView(w, new FrameLayout.LayoutParams(-1, -1));
        select(tabs.size() - 1);
        if (address != null) w.loadUrl(address);
    }

    private void select(int i) {
        cur = tabs.get(i);
        for (WebView w : tabs) w.setVisibility(w == cur ? View.VISIBLE : View.GONE);
        url.setText(cur.getUrl());
        bar.setVisibility(cur.getProgress() < 100 ? View.VISIBLE : View.INVISIBLE);
        refresh();
    }

    private void close(int i) {
        if (i < 0) return;
        WebView w = tabs.remove(i);
        pages.removeView(w);
        w.destroy();
        if (tabs.isEmpty()) { finishAndRemoveTask(); return; }
        select(Math.min(i, tabs.size() - 1));
    }

    /** Redesenha as abas (título, ícone, aba atual destacada). */
    private void refresh() {
        strip.removeAllViews();
        for (int i = 0; i < tabs.size(); i++) {
            WebView w = tabs.get(i);
            int idx = i;
            LinearLayout c = new LinearLayout(this);
            c.setGravity(Gravity.CENTER_VERTICAL);
            c.setPadding(px(12), px(8), px(6), px(8));
            GradientDrawable g = new GradientDrawable();
            float r = px(10);
            g.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
            g.setColor(w == cur ? TAB_ON : 0);
            c.setBackground(g);
            ImageView fav = new ImageView(this);
            if (w.getFavicon() != null) fav.setImageBitmap(w.getFavicon());
            else fav.setImageResource(R.drawable.ic_globe);
            c.addView(fav, new LinearLayout.LayoutParams(px(16), px(16)));
            TextView t = new TextView(this);
            t.setText(TextUtils.isEmpty(w.getTitle()) ? "Nova aba" : w.getTitle());
            t.setTextColor(w == cur ? TEXT : DIM);
            t.setTextSize(13);
            t.setSingleLine();
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setPadding(px(8), 0, px(4), 0);
            c.addView(t, new LinearLayout.LayoutParams(px(150), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView x = new TextView(this);
            x.setText("✕");
            x.setTextColor(DIM);
            x.setTextSize(12);
            x.setPadding(px(6), px(2), px(6), px(2));
            x.setOnClickListener(v -> close(idx));
            c.addView(x);
            c.setOnClickListener(v -> select(idx));
            c.setOnGenericMotionListener((v, e) -> { // botão do meio fecha, como no Chrome
                if (e.getActionMasked() == android.view.MotionEvent.ACTION_BUTTON_PRESS
                        && e.getActionButton() == android.view.MotionEvent.BUTTON_TERTIARY) { close(idx); return true; }
                return false;
            });
            strip.addView(c);
        }
        setTitle(cur == null || TextUtils.isEmpty(cur.getTitle()) ? "Navegador" : cur.getTitle());
    }

    // ---------- endereço, menu e teclado ----------

    private void go(String s) {
        s = s.trim();
        if (s.isEmpty()) return;
        boolean isUrl = s.matches("^[a-z]+://.*") || (s.contains(".") && !s.contains(" "));
        cur.loadUrl(isUrl ? (s.matches("^[a-z]+://.*") ? s : "https://" + s) : "https://www.google.com/search?q=" + Uri.encode(s));
        url.clearFocus();
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(url.getWindowToken(), 0);
        cur.requestFocus();
    }

    private void menu(View anchor) {
        android.widget.PopupMenu m = new android.widget.PopupMenu(this, anchor);
        m.getMenu().add("Nova aba").setOnMenuItemClickListener(i -> { newTab(HOME); return true; });
        m.getMenu().add("Downloads").setOnMenuItemClickListener(i -> {
            startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS));
            return true;
        });
        m.getMenu().add("Abrir no Chrome").setOnMenuItemClickListener(i -> {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(cur.getUrl())).setPackage("com.android.chrome"));
            return true;
        });
        m.getMenu().add("Fechar aba").setOnMenuItemClickListener(i -> { close(tabs.indexOf(cur)); return true; });
        m.show();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            int k = e.getKeyCode();
            if (e.isCtrlPressed()) {
                if (k == KeyEvent.KEYCODE_T) { newTab(HOME); return true; }
                if (k == KeyEvent.KEYCODE_W) { close(tabs.indexOf(cur)); return true; }
                if (k == KeyEvent.KEYCODE_L) { url.requestFocus(); url.selectAll(); return true; }
                if (k == KeyEvent.KEYCODE_R) { cur.reload(); return true; }
                if (k == KeyEvent.KEYCODE_TAB) { select((tabs.indexOf(cur) + (e.isShiftPressed() ? tabs.size() - 1 : 1)) % tabs.size()); return true; }
            }
            if (k == KeyEvent.KEYCODE_F5) { cur.reload(); return true; }
            if (e.isAltPressed() && k == KeyEvent.KEYCODE_DPAD_LEFT && cur.canGoBack()) { cur.goBack(); return true; }
            if (e.isAltPressed() && k == KeyEvent.KEYCODE_DPAD_RIGHT && cur.canGoForward()) { cur.goForward(); return true; }
        }
        return super.dispatchKeyEvent(e);
    }

    @Override public void onBackPressed() {
        if (fullView != null) cur.getWebChromeClient().onHideCustomView();
        else if (cur.canGoBack()) cur.goBack();
        else super.onBackPressed();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == 7 && upload != null) {
            upload.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            upload = null;
        }
    }

    @Override protected void onDestroy() {
        for (WebView w : tabs) w.destroy();
        super.onDestroy();
    }

    // ---------- visual ----------

    private int px(float dp) { return Math.round(dp * d); }

    private GradientDrawable round(int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(px(r));
        return g;
    }

    private TextView icon(String glyph, View.OnClickListener click) {
        TextView t = new TextView(this);
        t.setText(glyph);
        t.setTextColor(TEXT);
        t.setTextSize(18);
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(click);
        GradientDrawable h = round(0, 16);
        t.setBackground(h);
        t.setOnHoverListener((v, e) -> {
            if (e.getAction() == android.view.MotionEvent.ACTION_HOVER_ENTER) h.setColor(0x22FFFFFF);
            else if (e.getAction() == android.view.MotionEvent.ACTION_HOVER_EXIT) h.setColor(0);
            return false;
        });
        t.setLayoutParams(new LinearLayout.LayoutParams(px(36), px(36)));
        return t;
    }
}
