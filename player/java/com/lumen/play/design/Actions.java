package com.lumen.play.design;

import android.content.Context;
import android.view.Gravity;
import android.widget.LinearLayout;

import com.lumen.play.data.Db;
import com.lumen.play.util.Bg;
import com.lumen.play.util.CastClient;
import com.lumen.play.util.CastNow;

/**
 * Fileira de ações de um filme ou série: Assistir, Minha Lista, Gostei e Não gostei (joinhas).
 * Compacta: Minha Lista e os joinhas viram botões redondos só com ícone.
 */
public final class Actions extends LinearLayout implements CastNow.Listener {
    public interface Hint { void hint(String s); }
    /** O título desta página é o que a TV controlada por este celular está passando. */
    public interface OnTv { boolean is(); }

    public final GlassButton play, list, like, dislike;
    /** null enquanto o título tem uma versão só. */
    public GlassButton version;
    private final boolean compact;
    private String skey, kind;
    private Hint hint;
    private boolean fav;
    private int rate;
    private OnTv onTv;
    private String playLabel = "Assistir";
    private boolean remote;

    public Actions(Context c, boolean compact) {
        super(c);
        this.compact = compact;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setClipChildren(false);
        setClipToPadding(false);
        play = add(new GlassButton(c, "Assistir").icon(Icons.PLAY, 22));
        list = add(new GlassButton(c, compact ? "" : "Minha Lista").icon(Icons.ADD, 22));
        // Avaliação só com os joinhas (sem texto), como no Apple TV.
        like = add(new GlassButton(c, "").icon(Icons.LIKE, 22));
        dislike = add(new GlassButton(c, "").icon(Icons.DISLIKE, 22));
        like.setContentDescription("Gostei");
        dislike.setContentDescription("Não gostei");
        list.setOnClickListener(v -> toggleList());
        like.setOnClickListener(v -> rate(rate == 1 ? 0 : 1));
        dislike.setOnClickListener(v -> rate(rate == -1 ? 0 : -1));
    }

    /** Botão redondo extra (celular: Baixar e Transmitir), depois dos joinhas. */
    public GlassButton extra(String icon, String label) {
        GlassButton b = add(new GlassButton(getContext(), "").icon(icon, 22));
        b.setContentDescription(label);
        return b;
    }

    /** Pílula com a versão do título (OK abre o menu), depois dos joinhas. */
    public GlassButton version(String label, OnClickListener open) {
        if (version == null) {
            version = add(new GlassButton(getContext(), label).iconEnd(Icons.DOWN, 20));
            version.setId(generateViewId());
            version.setOnClickListener(open);
        }
        version.setText(label);
        version.setContentDescription("Versão: " + label);
        return version;
    }

    private GlassButton add(GlassButton b) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-2, -2);
        if (getChildCount() > 0) l.leftMargin = Theme.dp(compact ? 10 : 14);
        addView(b, l);
        return b;
    }

    /** Liga a fileira a um item (skey + tipo do banco: Db.VOD ou Db.SERIES) e lê o estado da pessoa ativa. */
    public void bind(String skey, String kind, Hint hint) {
        this.skey = skey;
        this.kind = kind;
        this.hint = hint;
        Context c = getContext();
        Bg.run(() -> {
            Db db = Db.get(c);
            boolean f = db.isFav(skey);
            int r = db.rating(skey);
            Bg.ui(() -> {
                fav = f;
                rate = r;
                show();
            });
        });
    }

    /** Muda o texto do Assistir (ex.: "Continuar · 12 min"). */
    public void setPlayLabel(String s) {
        playLabel = s;
        changed();
    }

    /** Celular: enquanto a TV passa este título, o Assistir vira "Reproduzindo em TV Sala" e abre o controle. */
    public void onTv(OnTv o) {
        onTv = o;
        play.setMaxWidth(Theme.dp(380));
        play.setEllipsize(android.text.TextUtils.TruncateAt.END);
        changed();
    }

    /** O botão principal está no modo "Reproduzindo em…". */
    public boolean remote() { return remote; }

    @Override
    public void changed() {
        remote = onTv != null && CastClient.current != null && onTv.is();
        play.setText(remote ? (CastNow.paused() ? "Pausado em " : "Reproduzindo em ") + CastClient.current.name : playLabel);
        play.icon(remote ? Icons.REMOTE : Icons.PLAY, 22);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (onTv == null) return;
        CastNow.listen(this);
        changed();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        CastNow.unlisten(this);
    }

    private void show() {
        list.setCompoundDrawablesRelative(null, null, null, null);
        if (!compact) list.setText(fav ? "Na Minha Lista" : "Minha Lista");
        list.icon(fav ? Icons.CHECK : Icons.ADD, 22);
        list.setOn(fav);
        like.setOn(rate == 1);
        dislike.setOn(rate == -1);
    }

    private void toggleList() {
        if (skey == null) return;
        Context c = getContext();
        Bg.run(() -> {
            boolean on = Db.get(c).toggleFav(skey, kind);
            Bg.ui(() -> {
                fav = on;
                show();
                if (hint != null) hint.hint(on ? "Adicionado à Minha Lista" : "Removido da Minha Lista");
            });
        });
    }

    private void rate(int v) {
        if (skey == null) return;
        rate = v;
        show();
        Context c = getContext();
        final String k = skey;
        Bg.run(() -> Db.get(c).setRating(k, v));
        if (hint != null) hint.hint(v == 1 ? "Você gostou 👍" : v == -1 ? "Você não gostou 👎" : "Avaliação removida");
    }
}
