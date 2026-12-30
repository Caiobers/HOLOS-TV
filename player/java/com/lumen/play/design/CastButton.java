package com.lumen.play.design;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.view.View;

/** Botões do controle da TV, sem moldura (estilo Apple TV): play/pausa e as setas em círculo com o "10" dentro. */
public final class CastButton extends View {
    public static final int BACK = 0, PLAY = 1, PAUSE = 2, FWD = 3;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float iconDp;
    private int kind;

    public CastButton(Context c, int kind, float iconDp) {
        super(c);
        this.iconDp = iconDp;
        fill.setColor(0xFFFFFFFF);
        fill.setTypeface(Theme.BOLD);
        fill.setTextAlign(Paint.Align.CENTER);
        line.setColor(0xFFFFFFFF);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeWidth(1.7f);
        setFocusable(true);
        setClickable(true);
        setDefaultFocusHighlightEnabled(false);
        set(kind);
    }

    public void set(int k) {
        kind = k;
        setContentDescription(k == BACK ? "Voltar 10 segundos" : k == FWD ? "Avançar 10 segundos" : k == PLAY ? "Continuar" : "Pausar");
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float s = Theme.dp(iconDp) / 24f, w = getWidth(), h = getHeight();
        if (isFocused()) {
            fill.setColor(0x2EFFFFFF);
            c.drawCircle(w / 2f, h / 2f, Math.min(w, h) / 2f, fill);
            fill.setColor(0xFFFFFFFF);
        }
        c.save();
        c.translate(w / 2f - 12 * s, h / 2f - 12 * s);
        c.scale(s, s);
        path.rewind();
        if (kind == PLAY) {
            path.addPath(Icons.parse(Icons.PLAY));
            c.drawPath(path, fill);
        } else if (kind == PAUSE) {
            c.drawRoundRect(6.2f, 5, 10.2f, 19, 1.1f, 1.1f, fill);
            c.drawRoundRect(13.8f, 5, 17.8f, 19, 1.1f, 1.1f, fill);
        } else {
            boolean back = kind == BACK;
            c.drawArc(3.4f, 4.9f, 20.6f, 22.1f, -90, back ? 300 : -300, false, line);
            float x = back ? 12.3f : 11.7f, d = back ? -4.4f : 4.4f;
            path.moveTo(x, 1.7f);
            path.lineTo(x, 8.1f);
            path.lineTo(x + d, 4.9f);
            path.close();
            c.drawPath(path, fill);
            fill.setTextSize(7.4f);
            c.drawText("10", 12, 16.1f, fill);
        }
        c.restore();
    }

    @Override
    protected void onFocusChanged(boolean f, int dir, Rect prev) {
        super.onFocusChanged(f, dir, prev);
        invalidate();
    }

    @Override
    public void setPressed(boolean p) {
        boolean was = isPressed();
        super.setPressed(p);
        if (p != was) animate().scaleX(p ? 0.88f : 1f).scaleY(p ? 0.88f : 1f).alpha(p ? 0.6f : 1f)
                .setDuration(Theme.DUR_FAST).setInterpolator(Theme.OUT).start();
    }
}
