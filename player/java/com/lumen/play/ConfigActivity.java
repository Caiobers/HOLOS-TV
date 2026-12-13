package com.lumen.play;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import com.lumen.play.data.Db;
import com.lumen.play.data.Profiles;
import com.lumen.play.data.Store;

/**
 * Recebe a lista enviada pelo notebook (configurar-player.ps1 → "adb shell am start").
 * Protegida por android.permission.DUMP no manifesto: só o ADB/sistema conseguem abrir; outros apps não.
 * Extras: tipo (xtream|m3u), servidor, usuario, senha, m3u, formato (ts|m3u8), ua, epg (link XMLTV opcional), nova (boolean: adicionar como outra lista).
 */
public final class ConfigActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent i = getIntent();
        String tipo = s(i.getStringExtra("tipo"));
        // nova=true: guarda como lista adicional (perfil novo) em vez de trocar a lista ativa.
        if (i.getBooleanExtra("nova", false) && Store.configured(this)) Profiles.create(this);
        boolean ok = false;
        if ("m3u".equals(tipo) && !s(i.getStringExtra("m3u")).isEmpty()) {
            String url = s(i.getStringExtra("m3u"));
            String[] x = Store.xtreamFromM3u(url);
            if (x != null) Store.saveXtream(this, x[0], x[1], x[2]);
            else Store.saveM3u(this, url);
            ok = true;
        } else if (!s(i.getStringExtra("servidor")).isEmpty() && !s(i.getStringExtra("usuario")).isEmpty()) {
            Store.saveXtream(this, s(i.getStringExtra("servidor")), s(i.getStringExtra("usuario")), s(i.getStringExtra("senha")));
            ok = true;
        }
        String fmt = s(i.getStringExtra("formato"));
        if ("ts".equals(fmt) || "m3u8".equals(fmt)) Store.setLiveExt(this, fmt);
        if (i.hasExtra("ua")) Store.setUa(this, i.getStringExtra("ua"));
        if (i.hasExtra("epg")) Store.setEpg(this, i.getStringExtra("epg"));
        // Chave do TMDB (opcional) colada no notebook: adb shell am start ... --es tmdb <chave>
        if (i.hasExtra("tmdb")) com.lumen.play.data.Prefs.setTmdbKey(this, i.getStringExtra("tmdb"));
        if (ok) {
            Db.get(this).clearCatalog();
            startActivity(new Intent(this, MainActivity.class).putExtra("configured", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        }
        finish();
    }

    private static String s(String v) { return v == null ? "" : v.trim(); }
}
