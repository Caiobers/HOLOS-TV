package com.lumen.holostv;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;

import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.OptIn;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Controles do player no celular e no tablet, iguais aos do iPhone/iPad (VlcPlayerViewController.swift): fechar no
 * alto à esquerda, velocidade e áudio/legendas à direita, −10 s / play / +10 s no centro, título e
 * barra de progresso embaixo. Toque mostra/esconde, toque duplo nas laterais pula 10 s; deslizar na lateral
 * esquerda muda o brilho, na direita o volume e, no centro, para baixo fecha.
 * Somem 4 s depois do último toque; com o vídeo pausado, ficam. Na TV quem cuida disso é o PlayerActivity.
 */
@SuppressLint("ViewConstructor")
@OptIn(markerClass = UnstableApi.class)
final class TouchControls extends FrameLayout {
    interface Host {
        void close();
        /** "Assistir agora" no card do próximo episódio. */
        void next();
        void upNextDismissed();
    }

    static final int HIDE_MS = 4000;
    private static final float[] SPEEDS = {0.5f, 0.75f, 1, 1.25f, 1.5f, 2};

    private final Activity act;
    private final ExoPlayer player;
    private final Host host;
    private final boolean live;
    private final int idleMin;
    private final float dp;

    final FrameLayout controls;
    final SideGesture brightness, volume;
    final ImageView playBtn;
    final View upCard;
    private final ProgressBar ring;
    private final TextView title, elapsed, remain, flash, upEyebrow;
    private final SeekBar seek;
    private final View close;
    private PopupWindow menu;
    private AlertDialog idleAsk;
    private boolean scrubbing, shown;

    TouchControls(Activity act, ExoPlayer player, String name, boolean live, int idleMin, String upNext, Host host) {
        super(act);
        this.act = act;
        this.player = player;
        this.host = host;
        this.live = live;
        this.idleMin = idleMin;
        dp = getResources().getDisplayMetrics().density;

        ring = new ProgressBar(act);
        ring.setIndeterminateTintList(ColorStateList.valueOf(Color.WHITE));
        addView(ring, new LayoutParams(px(104), px(104), Gravity.CENTER));

        controls = new FrameLayout(act);
        controls.setClipChildren(false);
        controls.setVisibility(GONE);
        controls.setAlpha(0);
        View topShade = new View(act), bottomShade = new View(act);
        topShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xA6000000, 0}));
        bottomShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xBF000000, 0}));
        FrameLayout shades = new FrameLayout(act);
        shades.addView(topShade, new LayoutParams(-1, px(150), Gravity.TOP));
        shades.addView(bottomShade, new LayoutParams(-1, px(220), Gravity.BOTTOM));

        close = round(R.drawable.ic_p_close, "Fechar", 44, 17, v -> host.close());
        controls.addView(close, at(44, 44, Gravity.TOP | Gravity.START, 20, 16, 0, 0));

        LinearLayout pill = new LinearLayout(act);
        pill.setBackground(glass(px(22), dp));
        if (!live) pill.addView(plain(R.drawable.ic_p_speed, "Velocidade", this::speedMenu), new LinearLayout.LayoutParams(px(48), px(44)));
        pill.addView(plain(R.drawable.ic_p_tracks, "Áudio e legendas", this::trackMenu), new LinearLayout.LayoutParams(px(48), px(44)));
        controls.addView(pill, at(-2, 44, Gravity.TOP | Gravity.END, 0, 16, 20, 0));

        playBtn = round(R.drawable.ic_p_pause, "Reproduzir ou pausar", 84, 38, v -> toggle());
        controls.addView(playBtn, at(84, 84, Gravity.CENTER, 0, 0, 0, 0));
        if (!live) {
            // Centro a centro: 42 (metade do play) + 48 (vão) + 30 (metade do botão).
            View back = round(R.drawable.ic_p_back10, "Voltar 10 segundos", 60, 30, v -> jump(-10));
            View fwd = round(R.drawable.ic_p_fwd10, "Avançar 10 segundos", 60, 30, v -> jump(10));
            back.setTranslationX(-px(120));
            fwd.setTranslationX(px(120));
            controls.addView(back, at(60, 60, Gravity.CENTER, 0, 0, 0, 0));
            controls.addView(fwd, at(60, 60, Gravity.CENTER, 0, 0, 0, 0));
        }

        title = text(22, true);
        title.setText(name);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setShadowLayer(6 * dp, 0, 0, 0x59000000);
        controls.addView(title, at(-1, -2, Gravity.BOTTOM, 26, 0, 26, 74));

        LinearLayout bar = new LinearLayout(act);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(glass(px(24), dp));
        bar.setClickable(true);
        elapsed = text(13, true);
        remain = text(13, true);
        seek = new SeekBar(act);
        if (live) {
            TextView badge = text(13, true);
            badge.setText("AO VIVO");
            badge.setPadding(px(8), px(2), px(8), px(3));
            GradientDrawable red = new GradientDrawable();
            red.setColor(0xD9FF453A);
            red.setCornerRadius(px(11));
            badge.setBackground(red);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.leftMargin = px(14);
            bar.addView(badge, lp);
        } else {
            bar.setPadding(px(18), 0, px(18), 0);
            elapsed.setTextColor(0xD9FFFFFF);
            remain.setTextColor(0xD9FFFFFF);
            elapsed.setFontFeatureSettings("tnum");
            remain.setFontFeatureSettings("tnum");
            elapsed.setMinWidth(px(44));
            remain.setMinWidth(px(52));
            remain.setGravity(Gravity.END);
            elapsed.setText("0:00");
            remain.setText("--:--");
            seek.setMax(10000);
            seek.setContentDescription("Posição do vídeo");
            seek.setProgressTintList(ColorStateList.valueOf(Color.WHITE));
            seek.setProgressBackgroundTintList(ColorStateList.valueOf(0x80FFFFFF));
            seek.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
            seek.setOnSeekBarChangeListener(scrub);
            bar.addView(elapsed, new LinearLayout.LayoutParams(-2, -2));
            bar.addView(seek, new LinearLayout.LayoutParams(0, -1, 1));
            bar.addView(remain, new LinearLayout.LayoutParams(-2, -2));
        }
        controls.addView(bar, at(-1, 48, Gravity.BOTTOM, 20, 0, 20, 14));

        shadesLayer = shades;
        shades.setVisibility(GONE);
        shades.setAlpha(0);
        addView(shades, new LayoutParams(-1, -1));
        addView(controls, new LayoutParams(-1, -1));

        // A linha aparece sozinha: os controles saem de cena quando o gesto começa.
        brightness = new SideGesture(SideGesture.Kind.BRIGHTNESS, act, this::hideNow);
        volume = new SideGesture(SideGesture.Kind.VOLUME, act, this::hideNow);
        LayoutParams left = at(SideGesture.WIDTH, SideGesture.HEIGHT, Gravity.CENTER_VERTICAL | Gravity.LEFT, 20, 0, 0, 0);
        LayoutParams right = at(SideGesture.WIDTH, SideGesture.HEIGHT, Gravity.CENTER_VERTICAL | Gravity.RIGHT, 0, 0, 20, 0);
        addView(brightness.line, left);
        addView(volume.line, right);

        flash = text(17, true);
        flash.setAlpha(0);
        flash.setShadowLayer(6 * dp, 0, 0, 0x99000000);
        addView(flash, at(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0, 28, 0, 0));

        upEyebrow = text(12, true);
        upEyebrow.setTextColor(0xA6FFFFFF);
        upCard = upCard(upNext);
        upCard.setVisibility(GONE);
        addView(upCard, at(320, -2, Gravity.BOTTOM | Gravity.END, 16, 0, 24, 96));

        // Os botões ficam longe do recorte da câmera e das barras do sistema.
        ViewCompat.setOnApplyWindowInsetsListener(this, (v, in) -> {
            Insets s = in.getInsets(WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.systemBars());
            controls.setPadding(s.left, s.top, s.right, s.bottom);
            left.leftMargin = s.left + px(20);
            right.rightMargin = s.right + px(20);
            brightness.line.setLayoutParams(left);
            volume.line.setLayoutParams(right);
            return in;
        });

        GestureDetector g = new GestureDetector(act, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (shown) hideNow(); else show();
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (!live) jump(e.getX() < getWidth() / 2f ? -10 : 10);
                return true;
            }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (a == null || SideGesture.owner(a.getX(), TouchControls.this) != null || b.getY() - a.getY() < px(80) || vy < px(500) || Math.abs(vx) > vy) return false;
                host.close();
                return true;
            }
        });
        setOnTouchListener((v, e) -> {
            // Os dois veem todo toque (sem atalho no "ou"): cada um só reage ao seu lado.
            if (!(brightness.onTouch(this, e) | volume.onTouch(this, e))) return g.onTouchEvent(e);
            // O toque virou brilho ou volume: o detector esquece dele, senão ainda contaria como toque ou deslizar.
            MotionEvent cancel = MotionEvent.obtain(e);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            g.onTouchEvent(cancel);
            cancel.recycle();
            return true;
        });
        post(tick);
    }

    private final View shadesLayer;

    // ---------- Montagem ----------

    private int px(float v) { return Math.round(v * dp); }

    private LayoutParams at(int w, int h, int gravity, int l, int t, int r, int b) {
        LayoutParams lp = new LayoutParams(w > 0 ? px(w) : w, h > 0 ? px(h) : h, gravity);
        lp.setMargins(px(l), px(t), px(r), px(b));
        return lp;
    }

    /** Vidro escuro com borda fina, como as superfícies do app. */
    static GradientDrawable glass(float radius, float dp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(0x8C26262C);
        d.setCornerRadius(radius);
        d.setStroke(Math.max(1, Math.round(dp)), 0x24FFFFFF);
        return d;
    }

    private TextView text(int sp, boolean bold) {
        TextView t = new TextView(act);
        t.setTextColor(Color.WHITE);
        t.setTextSize(sp);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", sp > 20 ? Typeface.BOLD : Typeface.NORMAL));
        return t;
    }

    @SuppressLint("ClickableViewAccessibility")
    private ImageView plain(int icon, String label, Runnable onClick) {
        ImageView b = new ImageView(act);
        b.setImageResource(icon);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setPadding(px(13), px(11), px(13), px(11));
        b.setContentDescription(label);
        b.setFocusable(true);
        b.setOnClickListener(v -> onClick.run());
        b.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) v.animate().scaleX(0.9f).scaleY(0.9f).setDuration(120).start();
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) v.animate().scaleX(1).scaleY(1).setDuration(200).start();
            return false;
        });
        return b;
    }

    private ImageView round(int icon, String label, int size, int iconSize, OnClickListener onClick) {
        ImageView b = plain(icon, label, () -> onClick.onClick(null));
        int p = px((size - iconSize) / 2f);
        b.setPadding(p, p, p, p);
        b.setBackground(glass(px(size / 2f), dp));
        return b;
    }

    private View upCard(String upNext) {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(px(16), px(16), px(16), px(16));
        GradientDrawable bg = glass(px(22), dp);
        bg.setColor(0xE61C1C21);
        card.setBackground(bg);
        card.setClickable(true);
        card.addView(upEyebrow);
        TextView name = text(17, true);
        name.setText(upNext);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(0, px(3), 0, px(12));
        card.addView(name);
        LinearLayout row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView go = text(15, true);
        go.setText("Assistir agora");
        go.setTextColor(Color.BLACK);
        go.setPadding(px(18), px(9), px(18), px(9));
        GradientDrawable white = new GradientDrawable();
        white.setColor(Color.WHITE);
        white.setCornerRadius(px(20));
        go.setBackground(white);
        go.setOnClickListener(v -> { tap(); host.next(); });
        row.addView(go);
        row.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1));
        ImageView x = plain(R.drawable.ic_p_close, "Fechar", () -> { host.upNextDismissed(); setUpNext(-1); });
        x.setPadding(px(11), px(11), px(11), px(11));
        row.addView(x, new LinearLayout.LayoutParams(px(38), px(38)));
        card.addView(row);
        return card;
    }

    // ---------- Mostrar e esconder ----------

    private final Runnable hide = this::autoHide;

    private void autoHide() {
        if (player.isPlaying() && !scrubbing && (menu == null || !menu.isShowing())) hideNow();
    }

    boolean controlsShown() { return shown; }

    void show() {
        shown = true;
        for (View v : new View[]{shadesLayer, controls}) {
            v.setVisibility(VISIBLE);
            v.animate().cancel();
            v.animate().alpha(1).setDuration(250).start();
        }
        keep();
    }

    void hideNow() {
        shown = false;
        removeCallbacks(hide);
        for (View v : new View[]{shadesLayer, controls}) {
            v.animate().cancel();
            v.animate().alpha(0).setDuration(300).withEndAction(() -> { if (!shown) v.setVisibility(GONE); }).start();
        }
    }

    /** Recomeça a contagem para esconder; pausado, os controles ficam. */
    void keep() {
        removeCallbacks(hide);
        postDelayed(hide, HIDE_MS);
    }

    void setLoading(boolean on) { ring.setVisibility(on ? VISIBLE : GONE); }

    void onPlayingChanged(boolean wantsPlay) {
        playBtn.setImageResource(wantsPlay ? R.drawable.ic_p_pause : R.drawable.ic_p_play);
        if (wantsPlay) {
            stopIdle();
            keep();
        } else {
            show();
            if (idleMin > 0 && idleAsk == null) {
                removeCallbacks(askIdle);
                postDelayed(askIdle, idleMin * 60000L);
            }
        }
    }

    // ---------- Ações ----------

    private void tap() { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); }

    private void toggle() {
        tap();
        player.setPlayWhenReady(!player.getPlayWhenReady());
    }

    private void jump(int s) {
        long to = Math.max(0, player.getCurrentPosition() + s * 1000L), len = player.getDuration();
        player.seekTo(len > 0 ? Math.min(to, len - 500) : to);
        tap();
        flash(s < 0 ? "−10 s" : "+10 s");
        keep();
        update();
    }

    void flash(String s) {
        flash.setText(s);
        flash.animate().cancel();
        flash.setAlpha(1);
        flash.animate().alpha(0).setStartDelay(500).setDuration(400).start();
    }

    private final SeekBar.OnSeekBarChangeListener scrub = new SeekBar.OnSeekBarChangeListener() {
        @Override public void onStartTrackingTouch(SeekBar s) { scrubbing = true; removeCallbacks(hide); }
        @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
            if (!user) return;
            long len = player.getDuration();
            if (len > 0) times(len * p / 10000, len);
        }
        @Override public void onStopTrackingTouch(SeekBar s) {
            long len = player.getDuration();
            if (len > 0) player.seekTo(len * s.getProgress() / 10000);
            scrubbing = false;
            keep();
        }
    };

    private final Runnable tick = new Runnable() {
        @Override public void run() { update(); postDelayed(this, 500); }
    };

    private void update() {
        long len = player.getDuration();
        if (live || scrubbing || len <= 0) return;
        long pos = Math.min(player.getCurrentPosition(), len);
        seek.setProgress((int) (pos * 10000 / len));
        times(pos, len);
    }

    private void times(long pos, long len) {
        elapsed.setText(clock(pos));
        remain.setText("−" + clock(len - pos));
    }

    static String clock(long ms) {
        long s = Math.max(0, Math.round(ms / 1000.0)), h = s / 3600;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, s % 3600 / 60, s % 60) : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    /** Card do próximo episódio: segundos que faltam, ou -1 para esconder. */
    void setUpNext(int seconds) {
        boolean on = seconds >= 0, was = upCard.getVisibility() == VISIBLE;
        if (on) upEyebrow.setText("PRÓXIMO EPISÓDIO EM " + seconds + " S");
        if (on == was) return;
        upCard.setVisibility(on ? VISIBLE : GONE);
        if (on) {
            upCard.setAlpha(0);
            upCard.setTranslationY(px(12));
            upCard.animate().alpha(1).translationY(0).setDuration(250).start();
        }
    }

    // ---------- Menus ----------

    static final class Item {
        final String label;
        final boolean on;
        final Runnable pick;
        /** pick nulo = título da seção. */
        Item(String label, boolean on, Runnable pick) { this.label = label; this.on = on; this.pick = pick; }
    }

    private void speedMenu() {
        List<Item> l = new ArrayList<>();
        float now = player.getPlaybackParameters().speed;
        for (float s : SPEEDS) {
            String n = s == 1 ? "Normal" : (s == Math.round(s) ? String.valueOf(Math.round(s)) : String.valueOf(s).replace('.', ',')) + "x";
            l.add(new Item(n, Math.abs(s - now) < 0.01, () -> player.setPlaybackSpeed(s)));
        }
        open(l);
    }

    private void trackMenu() { open(trackItems()); }

    List<Item> trackItems() {
        List<Item> audio = new ArrayList<>(), subs = new ArrayList<>();
        boolean subOn = false;
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
            int type = g.getType();
            if (type != C.TRACK_TYPE_AUDIO && type != C.TRACK_TYPE_TEXT) continue;
            List<Item> to = type == C.TRACK_TYPE_AUDIO ? audio : subs;
            for (int i = 0; i < g.length; i++) {
                if (!g.isTrackSupported(i)) continue;
                boolean on = g.isTrackSelected(i);
                if (on && to == subs) subOn = true;
                final int n = i;
                to.add(new Item(name(g.getTrackFormat(i), to.size() + 1), on, () -> player.setTrackSelectionParameters(
                        player.getTrackSelectionParameters().buildUpon()
                                .setTrackTypeDisabled(type, false)
                                .setOverrideForType(new TrackSelectionOverride(g.getMediaTrackGroup(), n)).build())));
            }
        }
        List<Item> l = new ArrayList<>();
        l.add(new Item("Áudio", false, null));
        if (audio.isEmpty()) l.add(new Item("Padrão", true, () -> {}));
        l.addAll(audio);
        l.add(new Item("Legendas", false, null));
        l.add(new Item("Desativadas", !subOn, () -> player.setTrackSelectionParameters(
                player.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build())));
        l.addAll(subs);
        return l;
    }

    private static String name(Format f, int n) {
        String lang = "";
        if (f.language != null && !C.LANGUAGE_UNDETERMINED.equals(f.language)) {
            Locale pt = new Locale("pt", "BR");
            lang = Locale.forLanguageTag(f.language).getDisplayName(pt);
            if (!lang.isEmpty()) lang = lang.substring(0, 1).toUpperCase(pt) + lang.substring(1);
        }
        if (f.label != null && !f.label.isEmpty()) return lang.isEmpty() || f.label.equalsIgnoreCase(lang) ? f.label : lang + " · " + f.label;
        return lang.isEmpty() ? "Faixa " + n : lang;
    }

    private void open(List<Item> items) {
        tap();
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, px(8), 0, px(8));
        ScrollView sv = new ScrollView(act);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(col);
        PopupWindow w = new PopupWindow(sv, px(260), -2, true);
        for (Item it : items) {
            TextView t = text(it.pick == null ? 13 : 16, it.pick == null);
            t.setText(it.label);
            t.setPadding(px(18), px(it.pick == null ? 10 : 12), px(16), px(it.pick == null ? 4 : 12));
            if (it.pick == null) t.setTextColor(0x99FFFFFF);
            else {
                if (it.on) {
                    Drawable d = act.getDrawable(R.drawable.ic_p_check);
                    d.setBounds(0, 0, px(18), px(18));
                    t.setCompoundDrawablesRelative(null, null, d, null);
                    t.setSelected(true);
                }
                t.setOnClickListener(v -> { it.pick.run(); w.dismiss(); });
            }
            col.addView(t, new LinearLayout.LayoutParams(-1, -2));
        }
        GradientDrawable bg = glass(px(18), dp);
        bg.setColor(0xF21C1C21);
        w.setBackgroundDrawable(bg);
        w.setElevation(px(12));
        w.setOutsideTouchable(true);
        // Sem isto a janela do menu traria de volta as barras do sistema.
        w.setFocusable(false);
        w.setOnDismissListener(this::keep);
        sv.measure(MeasureSpec.makeMeasureSpec(px(260), MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED);
        int top = controls.getPaddingTop() + px(68);
        w.setHeight(Math.min(sv.getMeasuredHeight(), getHeight() - top - px(16)));
        if (menu != null) menu.dismiss();
        menu = w;
        w.showAtLocation(this, Gravity.TOP | Gravity.END, controls.getPaddingRight() + px(20), top);
        removeCallbacks(hide);
    }

    boolean closeMenu() {
        if (menu == null || !menu.isShowing()) return false;
        menu.dismiss();
        return true;
    }

    // ---------- "Tem alguém assistindo?" (pausado por muito tempo) ----------

    private final Runnable closeIdle = this::hostClose;
    private void hostClose() { host.close(); }

    private final Runnable askIdle = this::askIdle;

    private void askIdle() {
        if (act.isFinishing() || player.getPlayWhenReady()) return;
        idleAsk = new AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Tem alguém assistindo?")
                .setMessage("Sem resposta em 5 minutos, o vídeo fecha.")
                .setPositiveButton("Continuar assistindo", (d, i) -> player.setPlayWhenReady(true))
                .setNegativeButton("Fechar", (d, i) -> host.close())
                .setOnCancelListener(d -> stopIdle())
                .show();
        // O mesmo amarelo suave dos alertas do app (--accent-soft).
        for (int b : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE})
            idleAsk.getButton(b).setTextColor(0xFFF3D58A);
        postDelayed(closeIdle, 5 * 60000L);
    }

    private void stopIdle() {
        removeCallbacks(askIdle);
        removeCallbacks(closeIdle);
        if (idleAsk != null) idleAsk.dismiss();
        idleAsk = null;
    }

    /** Fechando o player: nada pode ficar agendado nem aberto por cima. */
    void release() {
        removeCallbacks(tick);
        removeCallbacks(hide);
        stopIdle();
        closeMenu();
    }
}
