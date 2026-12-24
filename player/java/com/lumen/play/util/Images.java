package com.lumen.play.util;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.HashSet;
import java.util.Set;

/**
 * Capas e logotipos sem bibliotecas: baixa uma vez, guarda em disco (cache do app, até ~60 MB)
 * e mantém só o que está na tela num cache de memória pequeno, decodificado no tamanho do card (RGB_565).
 */
public final class Images {
    private Images() {}

    public interface Callback { void done(Bitmap b); }

    // Cores completas (ARGB_8888) para não aparecer degradê "em faixas" nas capas; a TV dá 192 MB por app.
    private static final LruCache<String, Bitmap> MEM = new LruCache<String, Bitmap>(28 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };
    /** Endereços que falharam nesta sessão (não tenta de novo a cada rolagem). */
    private static final Set<String> FAILED = new HashSet<>();
    private static final long DISK_MAX = 60L * 1024 * 1024;
    private static volatile boolean trimmed;

    public static void clearMemory() { MEM.evictAll(); }

    /** Carrega na ImageView (some se a URL for nula/ruim, deixando a arte de fundo do card). */
    public static void load(ImageView iv, String url, int w, int h) { load(iv, url, w, h, false); }

    /**
     * hq = baixa o maior tamanho do TMDB (original) e decodifica no tamanho do card: para poucos itens (Minha Lista),
     * a capa fica mais nítida sem gastar mais memória que um card comum.
     */
    public static void load(ImageView iv, String url, int w, int h, boolean hq) {
        iv.setTag(url);
        if (url == null || url.isEmpty()) {
            iv.setImageDrawable(null);
            return;
        }
        Bitmap hit = MEM.get(key(source(url, w, h, hq), w, h));
        if (hit != null) {
            iv.setImageBitmap(hit);
            iv.setAlpha(1f);
            return;
        }
        iv.setImageDrawable(null);
        get(iv.getContext(), url, w, h, hq, b -> {
            if (b != null && url.equals(iv.getTag())) {
                iv.setImageBitmap(b);
                iv.setAlpha(0f);
                iv.animate().alpha(1f).setDuration(220).start();
            }
        });
    }

    private static final int[] TMDB_POSTER = {92, 154, 185, 342, 500, 780};
    private static final int[] TMDB_WIDE = {300, 780, 1280};
    /** Fundo em tela cheia: pede a imagem original do TMDB (decodificada no tamanho da tela). */
    public static final int FULL = 1 << 14;

    /**
     * Imagens do TMDB (image.tmdb.org/t/p/w185/…) vêm no tamanho que o provedor escolheu, quase sempre
     * pequeno. Pede o menor tamanho do TMDB que cubra o espaço na tela (w px): mais nítido, sem exagero.
     */
    static String sharper(String url, int w, int h) {
        int i = url.indexOf("image.tmdb.org/t/p/");
        if (i < 0) return url;
        int st = i + "image.tmdb.org/t/p/".length(), en = url.indexOf('/', st);
        if (en < 0) return url;
        boolean wide = w > h;
        int[] sizes = wide ? TMDB_WIDE : TMDB_POSTER;
        String pick = "original";
        // Um passo acima do tamanho do card (ele cresce 7% no foco): capa de 264 px pede w500, card largo w780.
        int need = w * 3 / 2;
        for (int s : sizes) {
            if (w < FULL && s >= need) {
                pick = "w" + s;
                break;
            }
        }
        String cur = url.substring(st, en);
        if (cur.equals(pick)) return url;
        // "w600_and_h900_bestv2" e afins: tamanho fixo do TMDB; troca só se o pedido for maior.
        if (cur.contains("_and_")) {
            try {
                int cw = Integer.parseInt(cur.substring(1, cur.indexOf('_')));
                if (!"original".equals(pick) && cw >= Integer.parseInt(pick.substring(1))) return url;
                if (!"original".equals(pick)) return url.substring(0, st) + pick + url.substring(en);
                return cw >= 1280 ? url : url.substring(0, st) + "original" + url.substring(en);
            } catch (RuntimeException e) {
                return url;
            }
        }
        // Nunca troca por uma imagem menor que a atual.
        try {
            if (cur.startsWith("w") && pick.startsWith("w") && Integer.parseInt(cur.substring(1)) >= Integer.parseInt(pick.substring(1))) return url;
        } catch (NumberFormatException ignored) {
            return url;
        }
        if ("original".equals(cur)) return url;
        return url.substring(0, st) + pick + url.substring(en);
    }

    /**
     * Link de capa em pé (ex.: TMDB w600_and_h900_bestv2). Muitos servidores mandam a capa no lugar da imagem larga
     * (backdrop_path); usada como fundo 16:9 ela fica cortada e borrada, então é melhor tratar como "sem fundo".
     */
    public static boolean portrait(String url) {
        if (url == null) return false;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("/w(\\d+)_and_h(\\d+)").matcher(url);
        return m.find() && Integer.parseInt(m.group(2)) > Integer.parseInt(m.group(1));
    }

    /** Busca em segundo plano e entrega na thread principal (null se falhar). */
    /** Link que será baixado para este pedido (o mesmo usado como chave do cache). */
    static String source(String src, int w, int h, boolean hq) {
        if (!hq) return sharper(src, w, h);
        return w > h ? sharper(src, FULL, FULL * h / Math.max(1, w)) : sharper(src, FULL, FULL * 3 / 2);
    }

    public static void get(Context ctx, String src, int w, int h, Callback cb) { get(ctx, src, w, h, false, cb); }

    public static void get(Context ctx, String src, int w, int h, boolean hq, Callback cb) {
        final String url = source(src, w, h, hq);
        if (w >= FULL) { // tamanho real: largura da tela
            int sw = ctx.getResources().getDisplayMetrics().widthPixels;
            h = h * sw / w;
            w = sw;
        }
        final int fw = w, fh = h;
        Context app = ctx.getApplicationContext();
        String k = key(url, fw, fh);
        Bitmap hit = MEM.get(k);
        if (hit != null) {
            cb.done(hit);
            return;
        }
        synchronized (FAILED) {
            if (FAILED.contains(url)) {
                cb.done(null);
                return;
            }
        }
        Bg.net(() -> {
            Bitmap b = null;
            try {
                byte[] data = bytes(app, url);
                if (data != null) b = decode(data, fw, fh);
            } catch (Exception | OutOfMemoryError ignored) {
                // sem imagem: o card fica com a arte gerada
            }
            if (b != null) MEM.put(k, b);
            else synchronized (FAILED) { FAILED.add(url); }
            final Bitmap fb = b;
            Bg.ui(() -> cb.done(fb));
        });
    }

    /** Baixa para o disco sem decodificar (Minha Lista: já fica pronta antes de aparecer). */
    public static void prefetch(Context ctx, String src, int w, int h) { prefetch(ctx, src, w, h, false); }

    public static void prefetch(Context ctx, String src, int w, int h, boolean hq) {
        if (src == null || src.isEmpty()) return;
        final String url = source(src, w, h, hq);
        final Context app = ctx.getApplicationContext();
        Bg.net(() -> {
            try {
                bytes(app, url);
            } catch (Exception ignored) {
                // tenta de novo quando o card aparecer
            }
        });
    }

    private static String key(String url, int w, int h) { return w + "x" + h + "|" + url; }

    private static File dir(Context c) {
        File d = new File(c.getCacheDir(), "img");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    private static byte[] bytes(Context c, String url) throws IOException {
        File f = new File(dir(c), Integer.toHexString(url.hashCode()) + "_" + url.length());
        if (f.isFile() && f.length() > 0) {
            byte[] b = readAll(new FileInputStream(f), 8 * 1024 * 1024);
            f.setLastModified(System.currentTimeMillis());
            return b;
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null;
        HttpURLConnection conn = (HttpURLConnection) new java.net.URL(url).openConnection();
        conn.setConnectTimeout(6000);
        conn.setReadTimeout(10000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 11) HolosTV");
        try {
            if (conn.getResponseCode() >= 400) return null;
            byte[] b = readAll(conn.getInputStream(), 6 * 1024 * 1024);
            if (b != null && b.length > 0) {
                try (FileOutputStream o = new FileOutputStream(f)) {
                    o.write(b);
                }
                trim(c);
            }
            return b;
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] readAll(InputStream in, int max) throws IOException {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > max) return null;
            }
            return bo.toByteArray();
        } finally {
            in.close();
        }
    }

    /** Uma vez por sessão: apaga as imagens mais antigas se o cache em disco passar do limite. */
    private static void trim(Context c) {
        if (trimmed) return;
        trimmed = true;
        File[] fs = dir(c).listFiles();
        if (fs == null) return;
        long total = 0;
        for (File f : fs) total += f.length();
        if (total <= DISK_MAX) return;
        java.util.Arrays.sort(fs, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File f : fs) {
            if (total <= DISK_MAX * 3 / 4) break;
            total -= f.length();
            f.delete();
        }
    }

    private static Bitmap decode(byte[] data, int w, int h) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        if (o.outWidth <= 0) return null;
        int s = 1;
        while (o.outWidth / (s * 2) >= w && o.outHeight / (s * 2) >= h) s *= 2;
        BitmapFactory.Options o2 = new BitmapFactory.Options();
        o2.inSampleSize = s;
        o2.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeByteArray(data, 0, data.length, o2);
    }

    /**
     * Destaque de um título que só tem a capa em pé: fundo desfocado com as cores dela e a capa à direita, dissolvida na
     * borda. Tudo numa imagem só, pronta: a TV desenha uma camada, sem desfoque nem máscara ao vivo.
     */
    public static Bitmap wideFromCover(Bitmap cover, int w, int h) {
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG | android.graphics.Paint.ANTI_ALIAS_FLAG
                | android.graphics.Paint.DITHER_FLAG);
        // Reduzir a 32x18 e ampliar em duas etapas já dá o desfoque.
        int cw = cover.getWidth(), ch = Math.min(cover.getHeight(), cw * h / w), top = (cover.getHeight() - ch) / 3;
        Bitmap mid = Bitmap.createBitmap(cover, 0, top, cw, Math.max(1, ch));
        for (int s = 256; s >= 32; s /= 2) mid = Bitmap.createScaledBitmap(mid, s, s * 9 / 16, true);
        mid = Bitmap.createScaledBitmap(mid, 128, 72, true);
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(out);
        android.graphics.Rect all = new android.graphics.Rect(0, 0, w, h);
        c.drawBitmap(mid, null, all, p);
        c.drawColor(0x730A0A0C);
        int pw = Math.round(cover.getWidth() * (h / (float) cover.getHeight()));
        android.graphics.Rect at = new android.graphics.Rect(w - pw, 0, w, h);
        c.saveLayer(at.left, 0, w, h, null);
        c.drawBitmap(cover, null, at, p);
        android.graphics.Paint fade = new android.graphics.Paint();
        fade.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN));
        fade.setShader(new android.graphics.LinearGradient(at.left, 0, at.left + pw * 0.55f, 0,
                new int[] {0x00000000, 0x4D000000, 0xFF000000}, null, android.graphics.Shader.TileMode.CLAMP));
        c.drawRect(at, fade);
        c.restore();
        return out;
    }

    /** Põe a arte larga do título (ou a montada com a capa, sem arte larga) numa página, com fade. */
    public static void wide(ImageView iv, String backdrop, String poster) {
        Context c = iv.getContext();
        int w = Math.min(1280, c.getResources().getDisplayMetrics().widthPixels), h = w * 9 / 16;
        if (backdrop != null && !portrait(backdrop)) {
            load(iv, backdrop, w, h);
            return;
        }
        if (poster == null || poster.isEmpty()) return;
        get(c, poster, 780, 1170, b -> {
            if (b == null) return;
            Bg.run(() -> {
                Bitmap m;
                try {
                    m = b.getHeight() > b.getWidth() ? wideFromCover(b, w, h) : b;
                } catch (OutOfMemoryError e) {
                    return;
                }
                Bg.ui(() -> {
                    float a = iv.getAlpha();
                    iv.setImageBitmap(m);
                    iv.setAlpha(0f);
                    iv.animate().alpha(a).setDuration(300).start();
                });
            });
        });
    }

    /** Cor média da imagem, levemente saturada (iluminação ambiente). */
    public static int ambient(Bitmap b) {
        Bitmap one = Bitmap.createScaledBitmap(b, 1, 1, true);
        int c = one.getPixel(0, 0);
        if (one != b) one.recycle();
        float[] hsv = new float[3];
        android.graphics.Color.colorToHSV(c, hsv);
        hsv[1] = Math.min(1f, hsv[1] * 1.4f + 0.1f);
        hsv[2] = Math.max(0.55f, hsv[2]);
        return android.graphics.Color.HSVToColor(hsv);
    }
}
