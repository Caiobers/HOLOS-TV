package com.lumen.holostv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.media3.ui.PlayerView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowPackageManager;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.SQLiteMode;

import java.util.concurrent.TimeUnit;

/** Controles do player com o vídeo pausado, pelas teclas do controle remoto. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(sdk = 33, qualifiers = "w960dp-h540dp-land-xhdpi")
public class PlayerControlsTest {
    private ActivityController<PlayerActivity> ctl;
    private PlayerActivity a;
    private PlayerView view;
    private TextView title;

    @Before public void open() {
        ShadowPackageManager pm = Shadow.extract(RuntimeEnvironment.getApplication().getPackageManager());
        pm.setSystemFeature(PackageManager.FEATURE_LEANBACK, true);
        Intent in = new Intent().putExtra("url", "http://127.0.0.1:9/filme.mp4").putExtra("title", "Filme");
        ctl = Robolectric.buildActivity(PlayerActivity.class, in).setup();
        a = ctl.get();
        ViewGroup root = (ViewGroup) ((ViewGroup) a.findViewById(android.R.id.content)).getChildAt(0);
        view = (PlayerView) root.getChildAt(0);
        title = (TextView) root.getChildAt(1);
        wait(300);
    }

    @After public void close() { ctl.pause().stop().destroy(); }

    private void wait(int ms) { ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS); }

    private void key(int code) {
        a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
        wait(600);
    }

    private boolean playing() { return view.getPlayer().getPlayWhenReady(); }
    private boolean shown() { return view.isControllerFullyVisible(); }

    private void pause() {
        assertTrue(playing());
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertFalse(playing());
        assertTrue(shown());
    }

    @Test public void pausadoMantemOsControlesNaTela() {
        pause();
        wait(9000);
        assertTrue(shown());
        assertEquals(View.VISIBLE, title.getVisibility());
    }

    @Test public void voltarEscondeTudoESemFecharOVideo() {
        pause();
        key(KeyEvent.KEYCODE_BACK);
        assertFalse(shown());
        assertEquals(View.GONE, title.getVisibility());
        assertFalse(playing());
        assertFalse(a.isFinishing());
        wait(9000);
        assertFalse("não reaparecem sozinhos", shown());
    }

    @Test public void okTrazDeVoltaSemDarPlayEOutroOkDaPlay() {
        pause();
        key(KeyEvent.KEYCODE_BACK);
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue(shown());
        assertEquals(View.VISIBLE, title.getVisibility());
        assertFalse(playing());
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue(playing());
        wait(9000);
        assertFalse("tocando, somem sozinhos", shown());
    }

    @Test public void setasTrazemDeVoltaSemDarPlay() {
        pause();
        key(KeyEvent.KEYCODE_BACK);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertTrue(shown());
        assertFalse(playing());
    }

    @Test public void playPauseDoControleRetomaComATelaLimpa() {
        pause();
        key(KeyEvent.KEYCODE_BACK);
        key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        assertTrue(playing());
    }

    @Test public void voltarComATelaLimpaFecha() {
        pause();
        key(KeyEvent.KEYCODE_BACK);
        key(KeyEvent.KEYCODE_BACK);
        assertTrue(a.isFinishing());
    }
}
