package com.lumen.holostv;

import android.os.Bundle;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;

import androidx.activity.OnBackPressedCallback;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    private String kind;

    /** window.HolosDevice.kind(): o JS precisa da resposta antes de desenhar a primeira tela. */
    static final class DeviceBridge {
        private final String kind;
        DeviceBridge(String kind) { this.kind = kind; }
        @JavascriptInterface
        public String kind() { return kind; }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        kind = Device.kind(this);
        boolean tv = Device.TV.equals(kind);
        Device.applyOrientation(this, tv);
        // No toque, o teclado encolhe a página em vez de empurrá-la para fora da tela.
        if (!tv) getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        registerPlugin(VlcPlayerPlugin.class);
        registerPlugin(NativePlayerPlugin.class);
        registerPlugin(HolosTvPlugin.class);
        super.onCreate(savedInstanceState);
        WebView w = getBridge().getWebView();
        WebSettings s = w.getSettings();
        // Na TV o JS fixa a largura em 1280 (desenho do iPad) e a TV amplia para caber; no toque vale a do aparelho.
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setTextZoom(100);
        if (android.os.Build.VERSION.SDK_INT >= 26) w.setDefaultFocusHighlightEnabled(false);
        w.setBackgroundColor(0xFF0A0A0C);
        // Voltar: o JS fecha a camada de cima (alerta, folha, página); na tela inicial sai do app.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                w.evaluateJavascript("(window.__holosBack && window.__holosBack()) ? 'y' : 'n'", v -> {
                    if ("\"y\"".equals(v)) return;
                    if (tv) finish(); else moveTaskToBack(true);
                });
            }
        });
    }

    /** O WebView já existe aqui, mas a página ainda não começou a carregar: a ponte fica pronta para ela. */
    @Override
    protected void load() {
        WebView w = findViewById(com.getcapacitor.android.R.id.webview);
        w.addJavascriptInterface(new DeviceBridge(kind), "HolosDevice");
        super.load();
    }
}
