package com.lumen.play.util;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

import com.lumen.play.data.Db;

import java.util.List;

/**
 * Entrega o "Continuar Assistindo" do Holos TV para o launcher Lumen (a tela inicial da TV).
 * O Watch Next do sistema não serve aqui: para ler itens de outros apps o Android exige uma permissão de sistema.
 * Este provider é protegido por permissão "signature": só apps assinados com a mesma chave (o Lumen) leem.
 * As colunas têm os mesmos nomes do TvContract.WatchNextPrograms, então o launcher reaproveita a leitura.
 */
public final class ContinueProvider extends ContentProvider {
    public static final String AUTHORITY = "com.lumen.play.continue";
    public static final Uri ITEMS = Uri.parse("content://" + AUTHORITY + "/items");

    private static final String[] COLS = {
        "package_name", "title", "episode_title", "season_display_number", "episode_display_number",
        "poster_art_uri", "thumbnail_uri", "intent_uri", "last_playback_position_millis", "duration_millis",
        "last_engagement_time_utc_millis", "browsable", "poster_art_aspect_ratio", "thumbnail_aspect_ratio",
        "internal_provider_id", "type",
    };

    @Override public boolean onCreate() { return true; }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        String[] cols = projection != null ? projection : COLS;
        MatrixCursor out = new MatrixCursor(cols);
        android.content.Context c = getContext();
        if (c == null) return out;
        String pkg = c.getPackageName();
        String usr = com.lumen.play.data.Users.active(c);
        List<Object[]> rows;
        try {
            rows = Db.get(c).continueForHome(10);
        } catch (RuntimeException e) {
            return out;
        }
        for (Object[] r : rows) {
            String skey = (String) r[0], kind = (String) r[1], name = (String) r[2], sub = (String) r[3];
            String poster = (String) r[4], backdrop = (String) r[5];
            boolean ep = Db.EPISODE.equals(kind);
            if ((Long) r[6] == 0) {
                // Próximo episódio: sem imagem própria, os cards de dois episódios seguidos seriam iguais para o launcher
                // (título, 0% e capa) e ele não trocaria o card. O trecho depois do # não vai para o servidor.
                if (poster != null) poster += "#" + skey;
                if (backdrop != null) backdrop += "#" + skey;
            }
            Intent i = new Intent(WatchNext.ACTION_RESUME).setClassName(pkg, pkg + ".MainActivity")
                    .putExtra(WatchNext.EXTRA_KEY, skey).putExtra(WatchNext.EXTRA_USER, usr);
            Object[] row = new Object[cols.length];
            for (int k = 0; k < cols.length; k++) {
                switch (cols[k]) {
                    case "package_name": row[k] = pkg; break;
                    case "title": row[k] = name; break;
                    case "episode_title": row[k] = ep && sub != null && !sub.trim().isEmpty() ? sub.trim() : null; break;
                    case "poster_art_uri": row[k] = poster; break;
                    case "poster_art_aspect_ratio": row[k] = poster == null ? null : 5; break; // 2:3
                    case "thumbnail_uri": row[k] = backdrop; break;
                    case "thumbnail_aspect_ratio": row[k] = backdrop == null ? null : 0; break; // 16:9
                    case "intent_uri": row[k] = i.toUri(Intent.URI_INTENT_SCHEME); break;
                    case "last_playback_position_millis": row[k] = r[6]; break;
                    case "duration_millis": row[k] = r[7]; break;
                    case "last_engagement_time_utc_millis": row[k] = r[8]; break;
                    case "browsable": row[k] = 1; break;
                    case "internal_provider_id": row[k] = skey; break;
                    case "type": row[k] = ep ? 3 : 0; break; // TYPE_TV_EPISODE / TYPE_MOVIE
                    default: row[k] = null;
                }
            }
            out.addRow(row);
        }
        out.setNotificationUri(c.getContentResolver(), ITEMS);
        return out;
    }

    /** Avisa o launcher que o Continuar Assistindo mudou. */
    public static void changed(android.content.Context c) {
        try {
            c.getContentResolver().notifyChange(ITEMS, null);
        } catch (RuntimeException ignored) {
            // sem ninguém ouvindo
        }
    }

    @Override public String getType(Uri uri) { return "vnd.android.cursor.dir/vnd.com.lumen.play.continue"; }
    @Override public Uri insert(Uri uri, ContentValues v) { throw new UnsupportedOperationException(); }
    /** Segurar OK no card da tela inicial: content://com.lumen.play.continue/items/<skey> sai do Continuar Assistindo da pessoa ativa. */
    @Override
    public int delete(Uri uri, String s, String[] a) {
        android.content.Context c = getContext();
        java.util.List<String> seg = uri.getPathSegments();
        if (c == null || seg.size() != 2 || !"items".equals(seg.get(0))) return 0;
        Db.get(c).removeContinue(seg.get(1));
        return 1;
    }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
