package com.lumen.play.design;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.view.View;

/** Círculo com a inicial da pessoa (estilo tvOS). Em foco: amplia com mola e ganha anel branco. */
public final class Avatar extends View {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint letter = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String initial, name;
    private final Paint photoPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private android.graphics.Bitmap photo;
    private final int color;
    private final boolean focusableAvatar;
    private float focusAmt;

    public Avatar(Context c, String name, int color, boolean focusable) {
        super(c);
        this.name = name;
        this.initial = name == null || name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase();
        this.color = color;
        this.focusableAvatar = focusable;
        letter.setColor(0xFFFFFFFF);
        letter.setTypeface(Theme.BOLD);
        letter.setTextAlign(Paint.Align.CENTER);
        ring.setStyle(Paint.Style.STROKE);
        setFocusable(focusable);
        setClickable(focusable);
        setDefaultFocusHighlightEnabled(false);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        int light = Theme.lerp(color, 0xFFFFFFFF, 0.28f), dark = Theme.lerp(color, 0xFF000000, 0.35f);
        fill.setShader(new LinearGradient(0, 0, w, h, light, dark, Shader.TileMode.CLAMP));
        letter.setTextSize(h * 0.44f);
        ring.setStrokeWidth(Math.max(2f, w * 0.035f));
        photo = loadPhoto(getContext(), name, Math.min(w, h));
        if (photo != null) {
            android.graphics.BitmapShader sh = new android.graphics.BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            // Preenche o círculo (center-crop).
            float s = Math.max(w / (float) photo.getWidth(), h / (float) photo.getHeight());
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setScale(s, s);
            m.postTranslate((w - photo.getWidth() * s) / 2f, (h - photo.getHeight() * s) / 2f);
            sh.setLocalMatrix(m);
            photoPaint.setShader(sh);
        }
    }

    /**
     * Foto da pessoa embutida no app: assets/avatars/&lt;nome&gt;.png ou .jpg (minúsculas, sem acento),
     * colocada pelo usuário em player/assets/avatars antes de compilar. Decodificada no tamanho do círculo.
     */
    public static android.graphics.Bitmap loadPhoto(Context c, String name, int size) {
        if (name == null || size <= 0) return null;
        // A foto que veio do iPhone/iPad vale mais que a embutida (e a removida lá some aqui também).
        for (String id : com.lumen.play.data.Users.all(c)) {
            if (com.lumen.play.data.Users.photoAt(c, id) <= 0 || !name.equals(com.lumen.play.data.Users.name(c, id))) continue;
            java.io.File f = com.lumen.play.data.Users.photoFile(c, id);
            try {
                return f.exists() ? android.graphics.BitmapFactory.decodeFile(f.getPath()) : null;
            } catch (OutOfMemoryError e) {
                return null;
            }
        }
        String base = com.lumen.play.data.Db.norm(name).trim().replaceAll("[^a-z0-9]+", "-");
        for (String ext : new String[] {".png", ".jpg", ".jpeg", ".webp"}) {
            String path = "avatars/" + base + ext;
            try (java.io.InputStream in = c.getAssets().open(path)) {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeStream(in, null, o);
                int sample = 1;
                while (Math.min(o.outWidth, o.outHeight) / (sample * 2) >= size) sample *= 2;
                try (java.io.InputStream in2 = c.getAssets().open(path)) {
                    android.graphics.BitmapFactory.Options o2 = new android.graphics.BitmapFactory.Options();
                    o2.inSampleSize = sample;
                    return android.graphics.BitmapFactory.decodeStream(in2, null, o2);
                }
            } catch (Exception | OutOfMemoryError ignored) {
                // sem foto com essa extensão
            }
        }
        return null;
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), r = Math.min(w, h) / 2f;
        if (photo != null) {
            c.drawCircle(w / 2, h / 2, r, photoPaint);
        } else {
            c.drawCircle(w / 2, h / 2, r, fill);
            Paint.FontMetrics fm = letter.getFontMetrics();
            c.drawText(initial, w / 2, h / 2 - (fm.ascent + fm.descent) / 2, letter);
        }
        if (focusAmt > 0) {
            ring.setColor(Theme.lerp(0x00FFFFFF, 0xFFFFFFFF, focusAmt));
            c.drawCircle(w / 2, h / 2, r - ring.getStrokeWidth() / 2, ring);
        }
    }

    @Override
    protected void onFocusChanged(boolean f, int dir, Rect prev) {
        super.onFocusChanged(f, dir, prev);
        if (!focusableAvatar) return;
        focusAmt = f ? 1f : 0f;
        invalidate();
        float s = f ? 1.12f : 1f;
        animate().scaleX(s).scaleY(s).translationZ(f ? Theme.dp(16) : 0).setDuration(Theme.DUR)
                .setInterpolator(f ? Theme.SPRING : Theme.OUT).start();
    }
}
