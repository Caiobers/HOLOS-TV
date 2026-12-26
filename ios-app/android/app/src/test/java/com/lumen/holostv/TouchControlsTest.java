package com.lumen.holostv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.media.AudioManager;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.media3.ui.PlayerView;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.SQLiteMode;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowPackageManager;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.TimeUnit;

/** Player no celular e no tablet: escolha do formato, toques, brilho, Voltar e segundo plano. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-port-xxhdpi")
public class TouchControlsTest {
    private ActivityController<PlayerActivity> ctl;
    private PlayerActivity a;
    private PlayerView view;
    private TouchControls touch;

    private static ShadowPackageManager pm() { return Shadow.extract(RuntimeEnvironment.getApplication().getPackageManager()); }

    private static void touchscreen(boolean on) {
        pm().setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, on);
    }

    private void open(boolean live) {
        touchscreen(true);
        Intent in = new Intent().putExtra("url", "http://127.0.0.1:9/filme.mp4").putExtra("title", "Duna: Parte Dois").putExtra("live", live);
        ctl = Robolectric.buildActivity(PlayerActivity.class, in).setup();
        a = ctl.get();
        ViewGroup root = (ViewGroup) ((ViewGroup) a.findViewById(android.R.id.content)).getChildAt(0);
        view = (PlayerView) root.getChildAt(0);
        touch = (TouchControls) root.getChildAt(root.getChildCount() - 1);
        wait(400);
    }

    @After public void close() { if (ctl != null) ctl.pause().stop().destroy(); }

    private void wait(int ms) { ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS); }
    private boolean playing() { return view.getPlayer().getPlayWhenReady(); }

    private void send(View v, int action, float x, float y, long down) {
        MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        v.dispatchTouchEvent(e);
        e.recycle();
    }

    private void tap(float x, float y) {
        long t = SystemClock.uptimeMillis();
        send(touch, MotionEvent.ACTION_DOWN, x, y, t);
        wait(40);
        send(touch, MotionEvent.ACTION_UP, x, y, t);
    }

    private void shot(String name) throws Exception {
        String dir = System.getenv("HOLOS_SHOTS");
        if (dir == null) return;
        View root = a.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        root.draw(c);
        try (FileOutputStream o = new FileOutputStream(new File(dir, name + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
    }

    @Test public void celular() {
        touchscreen(true);
        assertEquals(Device.PHONE, Device.kind(RuntimeEnvironment.getApplication()));
    }

    @Test @Config(qualifiers = "w900dp-h411dp-land-xxhdpi") public void celularDeitadoContinuaCelular() {
        touchscreen(true);
        assertEquals(Device.PHONE, Device.kind(RuntimeEnvironment.getApplication()));
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-xhdpi") public void tablet() {
        touchscreen(true);
        assertEquals(Device.TABLET, Device.kind(RuntimeEnvironment.getApplication()));
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-xhdpi") public void semToqueETv() {
        touchscreen(false);
        assertEquals(Device.TV, Device.kind(RuntimeEnvironment.getApplication()));
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-xhdpi") public void leanbackETvMesmoDizendoQueTemToque() {
        touchscreen(true);
        pm().setSystemFeature(PackageManager.FEATURE_LEANBACK, true);
        assertEquals(Device.TV, Device.kind(RuntimeEnvironment.getApplication()));
    }

    @Test public void toqueMostraEEsconde() throws Exception {
        open(false);
        assertFalse(view.getUseController());
        assertTrue(touch.controlsShown());
        shot("celular-em-pe");
        tap(touch.getWidth() * 0.5f, touch.getHeight() * 0.3f);
        wait(800);
        assertFalse(touch.controlsShown());
        tap(touch.getWidth() * 0.5f, touch.getHeight() * 0.3f);
        wait(800);
        assertTrue(touch.controlsShown());
    }

    @Test public void botaoPausaEOsControlesFicam() {
        open(false);
        touch.playBtn.performClick();
        wait(TouchControls.HIDE_MS * 2);
        assertFalse(playing());
        assertTrue(touch.controlsShown());
        touch.playBtn.performClick();
        assertTrue(playing());
    }

    private void swipe(float x, float from, float to) {
        long t = SystemClock.uptimeMillis();
        send(touch, MotionEvent.ACTION_DOWN, x, from, t);
        for (int i = 1; i <= 6; i++) { wait(16); send(touch, MotionEvent.ACTION_MOVE, x, from + (to - from) * i / 6, t); }
    }

    @Test @Config(qualifiers = "w900dp-h411dp-land-xxhdpi") public void deslizarNaEsquerdaMudaSoOBrilho() throws Exception {
        open(false);
        shot("celular-deitado");
        SideGesture b = touch.brightness;
        b.apply(0.4f);
        float x = touch.getWidth() * 0.25f, h = touch.getHeight();
        swipe(x, h * 0.7f, h * 0.4f);
        wait(400);
        float up = a.getWindow().getAttributes().screenBrightness;
        assertTrue(b.value() > 0.6f);
        assertEquals(0.55f, b.line.getAlpha(), 0.01f);
        assertFalse(touch.controlsShown());
        shot("celular-brilho");
        send(touch, MotionEvent.ACTION_UP, x, h * 0.4f, SystemClock.uptimeMillis());
        wait(1200);
        assertEquals(0f, b.line.getAlpha(), 0.01f);
        assertFalse(touch.controlsShown());

        swipe(x, h * 0.2f, h * 0.9f);
        send(touch, MotionEvent.ACTION_UP, x, h * 0.9f, SystemClock.uptimeMillis());
        assertFalse("na esquerda, para baixo não fecha", a.isFinishing());
        assertTrue(a.getWindow().getAttributes().screenBrightness < up);
        assertTrue(a.getWindow().getAttributes().screenBrightness > 0);
    }

    @Test @Config(qualifiers = "w900dp-h411dp-land-xxhdpi") public void deslizarNaDireitaMudaSoOVolume() throws Exception {
        open(false);
        AudioManager am = a.getSystemService(AudioManager.class);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(max * 0.4f), 0);
        touch.brightness.apply(0.4f);
        float x = touch.getWidth() * 0.75f, h = touch.getHeight();
        swipe(x, h * 0.7f, h * 0.4f);
        wait(400);
        int up = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        assertTrue(up > max * 0.6f);
        assertEquals(0.4f, touch.brightness.value(), 0.001f);
        assertEquals(0.55f, touch.volume.line.getAlpha(), 0.01f);
        assertEquals(0f, touch.brightness.line.getAlpha(), 0.01f);
        assertFalse(touch.controlsShown());
        shot("celular-volume");
        send(touch, MotionEvent.ACTION_UP, x, h * 0.4f, SystemClock.uptimeMillis());
        wait(1200);
        assertEquals(0f, touch.volume.line.getAlpha(), 0.01f);

        swipe(x, h * 0.1f, h * 0.9f);
        wait(400);
        shot("celular-mudo");
        send(touch, MotionEvent.ACTION_UP, x, h * 0.9f, SystemClock.uptimeMillis());
        assertEquals(0, am.getStreamVolume(AudioManager.STREAM_MUSIC));
        assertFalse("na direita, para baixo não fecha", a.isFinishing());
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-xhdpi") public void tabletAoVivo() throws Exception {
        open(true);
        assertTrue(touch.controlsShown());
        shot("tablet-ao-vivo");
    }

    @Test public void deslizarParaBaixoNoCentroFecha() {
        open(false);
        float x = touch.getWidth() * 0.5f;
        swipe(x, 500, 1220);
        send(touch, MotionEvent.ACTION_UP, x, 1220, SystemClock.uptimeMillis());
        assertTrue(a.isFinishing());
    }

    @Test public void voltarFecha() {
        open(false);
        a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK));
        a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK));
        assertTrue(a.isFinishing());
    }

    @Test public void segundoPlanoPausaSemFechar() {
        open(false);
        ctl.pause().stop();
        assertFalse(playing());
        assertFalse(a.isFinishing());
        ctl.start().resume();
        assertFalse(playing());
    }

    @Test public void cardDoProximoEpisodio() throws Exception {
        open(false);
        touch.setUpNext(9);
        assertEquals(View.VISIBLE, touch.upCard.getVisibility());
        touch.upCard.animate().cancel();
        touch.upCard.setAlpha(1);
        touch.upCard.setTranslationY(0);
        wait(20);
        shot("celular-proximo");
        touch.setUpNext(-1);
        assertEquals(View.GONE, touch.upCard.getVisibility());
    }

    @Test public void semFaixasOMenuTemPadraoEDesativadas() {
        open(false);
        assertEquals(4, touch.trackItems().size());
    }
}
