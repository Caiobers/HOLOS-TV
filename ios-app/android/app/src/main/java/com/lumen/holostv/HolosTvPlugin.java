package com.lumen.holostv;

import android.content.Context;
import android.view.inputmethod.InputMethodManager;

import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/** Ponte da TV: abrir o teclado na caixa de texto escolhida com o controle, e sair do app. */
@CapacitorPlugin(name = "HolosTv")
public class HolosTvPlugin extends Plugin {
    @PluginMethod
    public void keyboard(PluginCall call) {
        getActivity().runOnUiThread(() -> {
            android.webkit.WebView w = getBridge().getWebView();
            w.requestFocus();
            InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(w, InputMethodManager.SHOW_IMPLICIT);
            call.resolve();
        });
    }

    @PluginMethod
    public void exit(PluginCall call) {
        call.resolve();
        getActivity().runOnUiThread(() -> getActivity().finish());
    }
}
