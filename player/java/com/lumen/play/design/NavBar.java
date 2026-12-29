package com.lumen.play.design;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;


/**
 * Barra de abas flutuante (tvOS): pílula de vidro centralizada com as abas (sem relógio: a TV já mostra).
 * A aba ativa tem vidro claro; a aba em foco vira branca com texto escuro.
 * Trocar o foco de aba troca a tela (como no Apple TV), com um pequeno atraso para não piscar.
 */
public final class NavBar extends FrameLayout {
    public interface Listener { void onTab(int index); }

    public static final String[] TABS = {"Busca", "Início", "Minha Lista", "Filmes", "Séries", "TV ao Vivo", "Ajustes"};
    public static final int SEARCH = 0, HOME = 1, MYLIST = 2, MOVIES = 3, SERIES = 4, LIVE = 5, SETTINGS = 6;

    private final Tab[] tabs = new Tab[TABS.length];
    private int selected = HOME;
    private Listener listener;
    private final Runnable commit = () -> { if (listener != null) listener.onTab(selected); };
    private boolean hidden;
    /** Avatar da pessoa ativa no canto esquerdo: OK abre "Quem está assistindo?" (como no iPad). */
    private final FrameLayout avatarBox;
    private Avatar avatar;
    private Runnable onAvatar;
    private String avatarKey;

    public NavBar(Context c) {
        super(c);
        setClipChildren(false);
        setClipToPadding(false);
        // Direita = borda do conteúdo das telas, para a engrenagem ficar no esquadro com os painéis.
        setPadding(Theme.dp(Theme.EDGE - 16), Theme.dp(26), Theme.dp(Theme.EDGE - 16), Theme.dp(34));
        // Faixa escura atrás da barra: o conteúdo que sobe some por baixo dela em vez de aparecer pelo vidro.
        setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {0xE60A0A0C, 0xB30A0A0C, 0x000A0A0C}));

        LinearLayout pill = new LinearLayout(c);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(Theme.dp(6), Theme.dp(6), Theme.dp(6), Theme.dp(6));
        pill.setBackground(Theme.panel(0xE616161B, Theme.R_PILL));
        pill.setClipChildren(false);
        pill.setClipToPadding(false);
        pill.setElevation(Theme.dp(8));
        for (int i = 0; i < TABS.length; i++) {
            Tab t = new Tab(c, i);
            tabs[i] = t;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 1) lp.leftMargin = Theme.dp(2);
            if (i == SETTINGS || i == SEARCH) continue; // lupa e engrenagem ficam fora da pílula, no canto direito
            pill.addView(t, lp);
        }
        addView(pill, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP));
        // Busca universal (lupa) e Ajustes (engrenagem): dois botões redondos de vidro no canto direito,
        // na mesma altura da pílula.
        LinearLayout side = new LinearLayout(c);
        side.setOrientation(LinearLayout.HORIZONTAL);
        side.setClipChildren(false);
        side.setClipToPadding(false);
        side.addView(roundBox(c, tabs[SEARCH]), new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-2, -2);
        gl.leftMargin = Theme.dp(12);
        side.addView(roundBox(c, tabs[SETTINGS]), gl);
        addView(side, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.TOP));
        // Avatar: botão redondo de vidro no canto esquerdo, na altura da pílula.
        avatarBox = new FrameLayout(c);
        avatarBox.setPadding(Theme.dp(6), Theme.dp(6), Theme.dp(6), Theme.dp(6));
        avatarBox.setBackground(Theme.panel(0xE616161B, Theme.R_PILL));
        avatarBox.setClipChildren(false);
        avatarBox.setClipToPadding(false);
        avatarBox.setElevation(Theme.dp(8));
        addView(avatarBox, new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.TOP));
        if (com.lumen.play.util.Device.isMobile(c)) {
            // Celular: ao lado do avatar, o botão redondo "Transmitir para a TV" (como no iPad).
            cast = new GlassButton(c, "").icon(Icons.CAST, 20);
            cast.setContentDescription("Transmitir para a TV");
            cast.setOnClickListener(v -> { if (onCast != null) onCast.run(); });
            FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.TOP);
            cl.leftMargin = Theme.dp(62);
            cl.topMargin = Theme.dp(2);
            addView(cast, cl);
        }

        tabs[HOME].setSelectedTab(true);
        tabs[SETTINGS].setFocusable(false); // só a partir da barra (ver focusWatch)
        tabs[SEARCH].setFocusable(false);
    }

    /** Muda quando a foto chega pela sincronização. */
    private long photoStamp(String name) {
        for (String id : com.lumen.play.data.Users.all(getContext()))
            if (com.lumen.play.data.Users.name(getContext(), id).equals(name)) return com.lumen.play.data.Users.photoAt(getContext(), id);
        return 0;
    }

    /** Mostra a pessoa ativa (nome decide a foto/inicial). Chamado ao abrir e ao trocar de pessoa. */
    public void setUser(String name, int color) {
        String key = name + "|" + color + "|" + photoStamp(name);
        if (key.equals(avatarKey)) return;
        avatarKey = key;
        boolean hadFocus = avatar != null && avatar.isFocused();
        avatarBox.removeAllViews();
        avatar = new Avatar(getContext(), name, color, true);
        avatar.setContentDescription("Trocar de pessoa (" + name + ")");
        avatar.setFocusable(hadFocus);
        // OK/toque abre "Quem está assistindo?"; segurar por 3 s também (como no iPad).
        final boolean[] held = {false};
        Runnable hold = () -> {
            held[0] = true;
            if (onAvatar != null) onAvatar.run();
        };
        avatar.setOnClickListener(v -> {
            if (held[0]) { held[0] = false; return; }
            if (onAvatar != null) onAvatar.run();
        });
        avatar.setOnKeyListener((v, k, e) -> {
            if (k != android.view.KeyEvent.KEYCODE_DPAD_CENTER && k != android.view.KeyEvent.KEYCODE_ENTER) return false;
            if (e.getAction() == android.view.KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                held[0] = false;
                v.postDelayed(hold, 3000);
            } else if (e.getAction() == android.view.KeyEvent.ACTION_UP) {
                v.removeCallbacks(hold);
            }
            return false;
        });
        avatar.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == android.view.MotionEvent.ACTION_DOWN) {
                held[0] = false;
                v.postDelayed(hold, 3000);
            } else if (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL) {
                v.removeCallbacks(hold);
            }
            return false;
        });
        avatarBox.addView(avatar, new FrameLayout.LayoutParams(Theme.dp(38), Theme.dp(38)));
        if (hadFocus) avatar.requestFocus();
    }

    public void setOnAvatar(Runnable r) { onAvatar = r; }

    private GlassButton cast;
    private Runnable onCast;

    public void setOnCast(Runnable r) { onCast = r; }

    /** Aceso enquanto o celular está ligado a uma TV. */
    public void setCasting(boolean on) { if (cast != null) cast.setOn(on); }

    public View avatar() { return avatar; }

    private void setAvatarFocusable(boolean f) {
        if (avatar != null) avatar.setFocusable(f);
    }

    private static LinearLayout roundBox(Context c, View tab) {
        LinearLayout box = new LinearLayout(c);
        box.setGravity(Gravity.CENTER);
        box.setPadding(Theme.dp(6), Theme.dp(6), Theme.dp(6), Theme.dp(6));
        box.setBackground(Theme.panel(0xE616161B, Theme.R_PILL));
        box.setClipChildren(false);
        box.setClipToPadding(false);
        box.setElevation(Theme.dp(8));
        box.addView(tab, new LinearLayout.LayoutParams(-2, -2));
        return box;
    }

    /**
     * Ajustes só se alcança andando pela barra (→ a partir da última aba): fora dela a engrenagem não pega foco,
     * então sair dos títulos ou da busca nunca cai direto nela.
     */
    private final android.view.ViewTreeObserver.OnGlobalFocusChangeListener focusWatch = (o, n) -> {
        boolean inBar = n != null && n != this && isAncestorOf(n);
        tabs[SETTINGS].setFocusable(inBar && !hidden);
        tabs[SEARCH].setFocusable(inBar && !hidden);
        setAvatarFocusable(inBar && !hidden);
    };

    private boolean isAncestorOf(View v) {
        for (android.view.ViewParent p = v.getParent(); p != null; p = p.getParent()) if (p == this) return true;
        return false;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnGlobalFocusChangeListener(focusWatch);
    }

    @Override
    protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnGlobalFocusChangeListener(focusWatch);
        super.onDetachedFromWindow();
    }

    public void setListener(Listener l) { listener = l; }

    public View tab(int i) { return tabs[i]; }

    public int selected() { return selected; }

    /** Seleciona a aba sem passar pelo foco (ex.: Voltar leva ao Início). */
    public void select(int i, boolean notify) {
        if (i == selected) return;
        tabs[selected].setSelectedTab(false);
        selected = i;
        tabs[i].setSelectedTab(true);
        removeCallbacks(commit);
        if (notify) commit.run();
    }

    /** Esconde a barra ao rolar para o conteúdo (tvOS) e mostra de volta no topo. */
    public void setHidden(boolean h) {
        if (h == hidden) return;
        hidden = h;
        animate().translationY(h ? -Theme.dp(90) : 0).alpha(h ? 0f : 1f)
                .setDuration(Theme.DUR + 80).setInterpolator(Theme.OUT).start();
        boolean inBar = isAncestorOf(findFocus() == null ? this : findFocus());
        for (Tab t : tabs) t.setFocusable(!h && ((t.index != SETTINGS && t.index != SEARCH) || inBar));
        setAvatarFocusable(!h && inBar);
    }

    /** Lupa desenhada à mão (sem ícones/fontes extras no APK). */
    static final class Lens extends android.graphics.drawable.Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        private final boolean gear;

        Lens() { this(false); }

        /** gear = engrenagem em vez de lupa. */
        Lens(boolean gear) {
            this.gear = gear;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Theme.dp(1.9f));
            p.setStrokeCap(Paint.Cap.ROUND);
        }

        void setColor(int c) {
            p.setColor(c);
            invalidateSelf();
        }

        @Override
        public void draw(Canvas cv) {
            Rect b = getBounds();
            if (gear) {
                float s = b.width(), cx = b.exactCenterX(), cy = b.exactCenterY();
                float w = p.getStrokeWidth();
                cv.drawCircle(cx, cy, s * 0.29f, p);
                cv.drawCircle(cx, cy, s * 0.11f, p);
                p.setStrokeWidth(s * 0.16f);
                p.setStrokeCap(Paint.Cap.BUTT);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI * i / 4;
                    float dx = (float) Math.cos(a), dy = (float) Math.sin(a);
                    cv.drawLine(cx + dx * s * 0.33f, cy + dy * s * 0.33f, cx + dx * s * 0.48f, cy + dy * s * 0.48f, p);
                }
                p.setStrokeWidth(w);
                p.setStrokeCap(Paint.Cap.ROUND);
                return;
            }
            float s = b.width(), r = s * 0.33f, cx = b.left + s * 0.42f, cy = b.top + s * 0.42f;
            cv.drawCircle(cx, cy, r, p);
            cv.drawLine(cx + r * 0.75f, cy + r * 0.75f, b.left + s * 0.92f, b.top + s * 0.92f, p);
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private final class Tab extends TextView {
        private final int index;
        private final GradientDrawable bg = Theme.round(0x00FFFFFF, Theme.R_PILL);
        private float amt;
        private boolean sel;
        private ValueAnimator va;
        private final Lens lens;

        Tab(Context c, int index) {
            super(c);
            this.index = index;
            setText(TABS[index]);
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Theme.T_BODY);
            setTypeface(Theme.SEMI);
            setIncludeFontPadding(false);
            setSingleLine(true);
            setGravity(Gravity.CENTER);
            setPadding(Theme.dp(18), Theme.dp(10), Theme.dp(18), Theme.dp(10));
            setFocusable(true);
            setClickable(true);
            setDefaultFocusHighlightEnabled(false);
            setBackground(bg);
            if (index == SETTINGS || index == SEARCH) {
                // Ajustes e Busca: só o ícone (engrenagem ou lupa), num botão redondo.
                setText("");
                setContentDescription(index == SEARCH ? "Buscar em tudo" : TABS[index]);
                lens = new Lens(index == SETTINGS);
                int s = Theme.dp(20);
                lens.setBounds(0, 0, s, s);
                setCompoundDrawables(lens, null, null, null);
                setCompoundDrawablePadding(0);
                setPadding(Theme.dp(9), Theme.dp(9), Theme.dp(9), Theme.dp(9));
            } else {
                lens = null;
            }
            apply();
            setOnClickListener(v -> {
                NavBar.this.removeCallbacks(commit);
                select(index, false);
                commit.run();
            });
        }

        void setSelectedTab(boolean s) {
            sel = s;
            apply();
        }

        private void apply() {
            int base = sel ? 0x2EFFFFFF : 0x00FFFFFF;
            bg.setColor(Theme.lerp(base, 0xFFFFFFFF, amt));
            setTextColor(Theme.lerp(sel ? Theme.TEXT : Theme.TEXT2, Theme.ON_LIGHT, amt));
            if (lens != null) lens.setColor(getCurrentTextColor());
            invalidate();
        }

        @Override
        protected void onFocusChanged(boolean focused, int direction, Rect previous) {
            super.onFocusChanged(focused, direction, previous);
            animate().scaleX(focused ? 1.06f : 1f).scaleY(focused ? 1.06f : 1f)
                    .setDuration(Theme.DUR).setInterpolator(focused ? Theme.SPRING : Theme.OUT).start();
            if (va != null) va.cancel();
            va = ValueAnimator.ofFloat(amt, focused ? 1f : 0f);
            va.setDuration(Theme.DUR_FAST + 40);
            va.setInterpolator(Theme.OUT);
            va.addUpdateListener(an -> {
                amt = (Float) an.getAnimatedValue();
                apply();
            });
            va.start();
            if (focused && index != selected) {
                select(index, false);
                NavBar.this.removeCallbacks(commit);
                NavBar.this.postDelayed(commit, 260);
            }
        }
    }
}
