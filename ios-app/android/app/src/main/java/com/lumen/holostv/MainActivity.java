package com.lumen.holostv;

import android.os.Bundle;
import android.webkit.WebSettings;
import android.webkit.WebView;

import androidx.activity.OnBackPressedCallback;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        registerPlugin(VlcPlayerPlugin.class);
        registerPlugin(NativePlayerPlugin.class);
        registerPlugin(HolosTvPlugin.class);
        super.onCreate(savedInstanceState);
        WebView w = getBridge().getWebView();
        WebSettings s = w.getSettings();
        // A interface foi desenhada para a tela do iPad: o JS fixa a largura em 1280 e a TV amplia para caber.
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setTextZoom(100);
        if (android.os.Build.VERSION.SDK_INT >= 26) w.setDefaultFocusHighlightEnabled(false);
        w.setBackgroundColor(0xFF0A0A0C);
        // Voltar do controle: o JS fecha a camada de cima (alerta, folha, página); na tela inicial sai do app.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                w.evaluateJavascript("(window.__holosBack && window.__holosBack()) ? 'y' : 'n'", v -> {
                    if (!"\"y\"".equals(v)) finish();
                });
            }
        });
    }
}
