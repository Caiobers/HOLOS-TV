package com.lumen.launcher;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Painel lateral translúcido estilo Apple com duas áreas:
 * personalização do launcher e atalhos para as telas nativas da TV.
 */
public class SettingsActivity extends Activity {
    static final String EXTRA_PAGE = "page";
    private static final int REQ_IMAGE = 7;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final String[] BAR_NAMES = {"Canto superior direito", "Canto superior esquerdo", "Topo centralizado"};

    private interface Builder { void build(); }

    private static final class Page {
        final String title;
        final Builder builder;
        int focus;

        Page(String title, Builder builder) {
            this.title = title;
            this.builder = builder;
        }
    }

    private final ArrayDeque<Page> stack = new ArrayDeque<>();
    private Prefs prefs;
    private View dim;
    private LinearLayout panel, list;
    private TextView crumb, titleView;
    private Rows.VScroll scroll;
    private boolean closing;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.init(this);
        prefs = new Prefs(this);
        AppRepo.ensureSync(this);

        FrameLayout root = new FrameLayout(this);
        dim = new View(this);
        dim.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0x26000000, 0xB3000000}));
        root.addView(dim, new FrameLayout.LayoutParams(MATCH, MATCH));

        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(Ui.glass(0xEB141417, 0x2EFFFFFF, 28));
        panel.setElevation(Ui.dp(24));
        panel.setClipChildren(false);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(Ui.dp(32), Ui.dp(30), Ui.dp(32), Ui.dp(12));
        crumb = Ui.text(this, "", 13, Ui.TEXT3, Ui.SEMI);
        crumb.setLetterSpacing(0.06f);
        header.addView(crumb);
        titleView = Ui.text(this, "", 28, Ui.WHITE, Ui.BOLD);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(WRAP, WRAP);
        tp.topMargin = Ui.dp(4);
        header.addView(titleView, tp);
        panel.addView(header);

        scroll = new Rows.VScroll(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setClipChildren(false);
        list.setClipToPadding(false);
        list.setPadding(Ui.dp(16), Ui.dp(4), Ui.dp(16), Ui.dp(28));
        scroll.addView(list, new FrameLayout.LayoutParams(MATCH, WRAP));
        panel.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(Ui.dp(470), MATCH, Gravity.END);
        pp.setMargins(Ui.dp(24), Ui.dp(24), Ui.dp(32), Ui.dp(24));
        root.addView(panel, pp);
        setContentView(root);
        enableBlurBehind();

        push("Ajustes", this::rootPage, false);
        if ("hdmi".equals(getIntent().getStringExtra(EXTRA_PAGE))) push("PlayStation", this::hdmiPage, false);

        dim.setAlpha(0f);
        dim.animate().alpha(1f).setDuration(260).start();
        panel.setAlpha(0f);
        panel.setTranslationX(Ui.dp(80));
        panel.animate().alpha(1f).translationX(0f).setDuration(300).setInterpolator(Ui.OUT).start();
    }

    private void enableBlurBehind() {
        if (Build.VERSION.SDK_INT < 31) return;
        try {
            WindowManager wm = getSystemService(WindowManager.class);
            if (wm == null || !wm.isCrossWindowBlurEnabled()) return;
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.setBlurBehindRadius(Ui.dp(20));
            getWindow().setAttributes(lp);
        } catch (RuntimeException ignored) {
            // blur não suportado nesta TV: o painel continua translúcido
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!stack.isEmpty()) refresh(); // valores podem ter mudado em telas do sistema
    }

    @Override
    public void onBackPressed() {
        if (stack.size() > 1) {
            stack.pop();
            render(-1, stack.peek().focus);
        } else {
            close();
        }
    }

    private void close() {
        if (closing) return;
        closing = true;
        dim.animate().alpha(0f).setDuration(200).start();
        panel.animate().alpha(0f).translationX(Ui.dp(80)).setDuration(220).setInterpolator(Ui.OUT).withEndAction(() -> {
            finish();
            overridePendingTransition(0, 0);
        }).start();
    }

    // ------------------------------------------------------------------ navegação entre páginas

    private void push(String title, Builder b, boolean animate) {
        Page cur = stack.peek();
        if (cur != null) cur.focus = focusedIndex();
        stack.push(new Page(title, b));
        render(animate ? 1 : 0, 0);
    }

    private void push(String title, Builder b) { push(title, b, true); }

    private void render(int dir, int focusIndex) {
        Page p = stack.peek();
        titleView.setText(p.title);
        crumb.setText(stack.size() > 1 ? "AJUSTES" : "LUMEN");
        list.removeAllViews();
        p.builder.build();
        scroll.scrollTo(0, 0);
        focusAt(focusIndex);
        if (dir != 0) {
            list.setAlpha(0f);
            list.setTranslationX(Ui.dp(28 * dir));
            list.animate().alpha(1f).translationX(0f).setDuration(220).setInterpolator(Ui.OUT).start();
            titleView.setAlpha(0f);
            titleView.animate().alpha(1f).setDuration(220).start();
        }
    }

    private void refresh() {
        int fi = focusedIndex();
        int sy = scroll.getScrollY();
        list.removeAllViews();
        stack.peek().builder.build();
        scroll.scrollTo(0, sy);
        focusAt(fi);
    }

    private List<View> focusables() {
        List<View> out = new ArrayList<>();
        for (int i = 0; i < list.getChildCount(); i++) {
            View v = list.getChildAt(i);
            if (v.isFocusable()) out.add(v);
        }
        return out;
    }

    private int focusedIndex() {
        List<View> fs = focusables();
        for (int i = 0; i < fs.size(); i++) if (fs.get(i).hasFocus()) return i;
        return 0;
    }

    private void focusAt(int i) {
        List<View> fs = focusables();
        if (fs.isEmpty()) return;
        fs.get(Math.max(0, Math.min(fs.size() - 1, i))).requestFocus();
    }

    // ------------------------------------------------------------------ fábricas de linhas

    private void header(String t) {
        TextView h = Ui.text(this, t.toUpperCase(), 13, Ui.TEXT3, Ui.SEMI);
        h.setLetterSpacing(0.06f);
        h.setPadding(Ui.dp(20), Ui.dp(20), Ui.dp(20), Ui.dp(8));
        list.addView(h);
    }

    private void note(String t) {
        TextView n = Ui.text(this, t, 13, Ui.TEXT3, Ui.REG);
        n.setSingleLine(false);
        n.setMaxLines(8);
        n.setLineSpacing(Ui.dp(3), 1f);
        n.setPadding(Ui.dp(20), Ui.dp(12), Ui.dp(20), Ui.dp(8));
        list.addView(n);
    }

    private MenuRow add(MenuRow r) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = Ui.dp(4);
        list.addView(r, lp);
        return r;
    }

    private MenuRow nav(String t, String value, Runnable r) {
        MenuRow m = add(new MenuRow(this, t).value(value).chevron());
        m.setOnClickListener(v -> r.run());
        return m;
    }

    private MenuRow info(String t, String value) {
        return add(new MenuRow(this, t).value(value));
    }

    private MenuRow toggle(String t, boolean on, Consumer<Boolean> set) {
        MenuRow m = add(new MenuRow(this, t).value(on ? "Ativado" : "Desativado"));
        final boolean[] state = {on};
        m.setOnClickListener(v -> {
            state[0] = !state[0];
            m.value(state[0] ? "Ativado" : "Desativado");
            set.accept(state[0]);
        });
        return m;
    }

    private MenuRow checkbox(String t, boolean on, Consumer<Boolean> set) {
        MenuRow m = add(new MenuRow(this, t).check(on));
        m.setOnClickListener(v -> {
            boolean n = !m.isChecked();
            m.check(n);
            set.accept(n);
        });
        return m;
    }

    private MenuRow choice(String t, boolean selected, Runnable r) {
        MenuRow m = add(new MenuRow(this, t).check(selected));
        m.setOnClickListener(v -> {
            r.run();
            refresh();
        });
        return m;
    }

    // ------------------------------------------------------------------ páginas

    private void rootPage() {
        header("Launcher");
        String hdmi = prefs.hdmiInput();
        nav("PlayStation (HDMI)", hdmi == null ? "Não definido" : TvInputs.label(this, hdmi), () -> push("PlayStation", this::hdmiPage));
        nav("Papel de parede", wallName(), () -> push("Papel de parede", this::wallPage));
        nav("Posição da barra superior", BAR_NAMES[Math.max(0, Math.min(2, prefs.barPos()))], () -> push("Barra superior", this::barPage));
        nav("Apps do Dock", String.valueOf(prefs.favorites().size()), () -> push("Apps do Dock", this::dockPage));
        nav("Continue Assistindo", prefs.showContinue() ? "Ativado" : "Desativado", () -> push("Continue Assistindo", this::continuePage));
        toggle("Widget do Spotify", prefs.spotifyWidget(), prefs::setSpotifyWidget);
        nav("Apps ocultos", String.valueOf(prefs.hidden().size()), () -> push("Apps ocultos", this::hiddenPage));
        nav("Proteção de tela", prefs.screensaver() ? "Aerial" : "Desativada", () -> push("Proteção de tela", this::saverPage));

        header("Sistema da TV");
        nav("Rede e Wi-Fi", "", () -> system("android.settings.WIFI_SETTINGS", "android.settings.WIRELESS_SETTINGS", "android.settings.SETTINGS"));
        nav("Bluetooth e Controles", "", () -> system("android.settings.BLUETOOTH_SETTINGS", "android.settings.SETTINGS"));
        nav("Imagem e Som", "", () -> system("android.settings.DISPLAY_SETTINGS", "android.settings.SOUND_SETTINGS", "android.settings.SETTINGS"));
        nav("Aplicativos", "", () -> system("android.settings.APPLICATION_SETTINGS", "android.settings.MANAGE_APPLICATIONS_SETTINGS", "android.settings.SETTINGS"));
        nav("Configurações completas", "", () -> system("android.settings.SETTINGS"));
        note("Lumen 1.0 · segure OK (ou aperte Menu) sobre um app para mover, remover ou ocultar.");
    }

    private void hdmiPage() {
        toggle("Card no Dock", prefs.favorites().contains(Prefs.PS_TOKEN), on -> {
            List<String> f = prefs.favorites();
            f.remove(Prefs.PS_TOKEN);
            if (on) f.add(0, Prefs.PS_TOKEN);
            prefs.setFavorites(f);
        });
        header("Entrada do console");
        String cur = prefs.hdmiInput();
        List<TvInputs.In> ins = TvInputs.hdmi(this);
        if (ins.isEmpty()) note("Esta TV não informou nenhuma entrada HDMI pelo TvInputManager.");
        for (TvInputs.In in : ins) choice(in.label, in.id.equals(cur), () -> prefs.setHdmiInput(in.id));
        if (cur != null) {
            header("Teste");
            nav("Trocar para a entrada agora", "", () -> {
                if (!TvInputs.open(this, cur)) toast("A TV não aceitou a troca direta de entrada");
            });
        }
        note("O card troca de entrada pelo canal passthrough do TvInputManager, sem abrir o menu de entradas. "
                + "Se o console aparecer como dispositivo HDMI-CEC (ex.: \"HDMI 2 · PS5\"), prefira essa opção.");
    }

    private String wallName() {
        int w = prefs.wallpaper();
        if (w == Prefs.WALL_AURORA) return "Aurora animada";
        if (w < WallpaperDrawable.COUNT) return WallpaperDrawable.NAMES[w];
        return w == Prefs.WALL_ADB ? "Imagem via ADB" : "Imagem da TV";
    }

    private void wallPage() {
        int cur = prefs.wallpaper();
        choice("Aurora animada", cur == Prefs.WALL_AURORA, () -> prefs.setWallpaper(Prefs.WALL_AURORA));
        for (int i = 0; i < WallpaperDrawable.COUNT; i++) {
            final int idx = i;
            choice(WallpaperDrawable.NAMES[i], cur == i, () -> prefs.setWallpaper(idx));
        }
        header("Personalizado");
        MenuRow pick = add(new MenuRow(this, "Escolher imagem da TV…").check(cur == Prefs.WALL_FILE));
        pick.setOnClickListener(v -> pickImage());
        if (MainActivity.adbWallpaper(this) != null) {
            choice("Imagem enviada via ADB", cur == Prefs.WALL_ADB, () -> prefs.setWallpaper(Prefs.WALL_ADB));
        }
        note("Sem seletor de arquivos na TV? Envie uma imagem pelo PC com scripts\\set-wallpaper.ps1 e escolha \"Imagem enviada via ADB\".");
    }

    private void barPage() {
        int cur = prefs.barPos();
        for (int i = 0; i < BAR_NAMES.length; i++) {
            final int idx = i;
            choice(BAR_NAMES[i], cur == i, () -> prefs.setBarPos(idx));
        }
    }

    private void dockPage() {
        note("Marque os apps que aparecem no Dock. Para reordenar, segure OK sobre o app no próprio Dock.");
        List<String> favs = prefs.favorites();
        for (AppRepo.App a : AppRepo.all()) {
            checkbox(a.label, favs.contains(a.pkg), on -> {
                List<String> f = prefs.favorites();
                f.remove(a.pkg);
                if (on) f.add(a.pkg);
                prefs.setFavorites(f);
            });
        }
    }

    private void saverPage() {
        toggle("Vídeos aéreos (Aerial)", prefs.screensaver(), prefs::setScreensaver);
        toggle("Qualidade 4K (SDR)", prefs.screensaver4k(), prefs::setScreensaver4k);
        note("Começa após 3 minutos sem usar o controle na tela inicial. Vídeos aéreos da Apple, sem som, "
                + "em 4K por padrão (desligue para 1080p se a rede estiver lenta). Qualquer botão volta. "
                + "Precisa de internet; a lista de vídeos fica guardada na TV.");
    }

    private void continuePage() {
        toggle("Mostrar na tela inicial", prefs.showContinue(), prefs::setShowContinue);
        String raw = prefs.iptvRaw();
        String iptvLabel;
        if ("-".equals(raw)) {
            iptvLabel = "Nenhum";
        } else {
            AppRepo.App a = AppRepo.get(prefs.iptv());
            iptvLabel = a == null ? "Não encontrado" : (raw.isEmpty() ? "Auto · " : "") + a.label;
        }
        nav("App de IPTV", iptvLabel, () -> push("App de IPTV", this::iptvPage));

        header("Integração");
        boolean epg = checkSelfPermission(ContinueRepo.PERM_READ) == PackageManager.PERMISSION_GRANTED;
        boolean all = checkSelfPermission(ContinueRepo.PERM_ALL) == PackageManager.PERMISSION_GRANTED;
        boolean usage = ContinueRepo.usageAllowed(this);
        info("Watch Next (READ_EPG_DATA)", epg ? "Concedida" : "Pendente");
        info("Watch Next de outros apps", all ? "Concedida" : "Bloqueada pelo sistema");
        nav("Histórico de uso (fallback)", usage ? "Concedido" : "Pendente", () -> system("android.settings.USAGE_ACCESS_SETTINGS"));
        info("Tocando agora (YouTube, Spotify…)", MediaHistory.allowed(this) ? "Concedido" : "Pendente · rode .\\atualizar.ps1");
        note("O script scripts\\02-install.ps1 concede READ_EPG_DATA e o histórico de uso via ADB. "
                + "Em muitas TVs o Android só entrega a lista Watch Next de outros apps ao launcher de fábrica "
                + "(permissão privilegiada). Por isso o Lumen guarda o próprio histórico do que tocou no YouTube, "
                + "Spotify e outros apps (lido das sessões de mídia quando você volta à tela inicial).");
    }

    private void iptvPage() {
        String raw = prefs.iptvRaw();
        String det = ContinueRepo.detectIptv();
        AppRepo.App da = AppRepo.get(det);
        choice("Automático" + (da == null ? " (nenhum detectado)" : " · " + da.label), raw.isEmpty(), () -> prefs.setIptvRaw(""));
        choice("Nenhum", "-".equals(raw), () -> prefs.setIptvRaw("-"));
        header("Apps instalados");
        for (AppRepo.App a : AppRepo.all()) choice(a.label, a.pkg.equals(raw), () -> prefs.setIptvRaw(a.pkg));
    }

    private void hiddenPage() {
        note("Apps marcados não aparecem na gaveta. Nada é desinstalado.");
        Set<String> hidden = prefs.hidden();
        for (AppRepo.App a : AppRepo.all()) {
            checkbox(a.label, hidden.contains(a.pkg), on -> {
                Set<String> h = prefs.hidden();
                if (on) h.add(a.pkg);
                else h.remove(a.pkg);
                prefs.setHidden(h);
            });
        }
    }

    // ------------------------------------------------------------------ ações

    private void system(String... actions) {
        for (String a : actions) {
            try {
                startActivity(new Intent(a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            } catch (RuntimeException ignored) {
                // tenta o próximo atalho
            }
        }
        toast("Atalho indisponível nesta TV");
    }

    private void pickImage() {
        Intent open = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
        try {
            startActivityForResult(open, REQ_IMAGE);
            return;
        } catch (RuntimeException ignored) {
            // sem DocumentsUI
        }
        Intent get = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
        try {
            startActivityForResult(get, REQ_IMAGE);
        } catch (RuntimeException e) {
            toast("Esta TV não tem seletor de arquivos. Use scripts\\set-wallpaper.ps1");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_IMAGE || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        File dest = MainActivity.customWallpaper(this);
        toast("Aplicando papel de parede…");
        Bg.run(() -> {
            boolean ok = copy(u, dest);
            Bg.ui(() -> {
                if (ok) {
                    prefs.setWallpaper(Prefs.WALL_FILE);
                    if (!stack.isEmpty()) refresh();
                } else {
                    toast("Não foi possível ler a imagem");
                }
            });
        });
    }

    /** Copia a imagem para o armazenamento do app: continua valendo após reiniciar a TV. */
    private boolean copy(Uri from, File to) {
        File tmp = new File(to.getPath() + ".tmp");
        try (InputStream in = getContentResolver().openInputStream(from); OutputStream out = new FileOutputStream(tmp)) {
            if (in == null) return false;
            byte[] buf = new byte[65536];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
                if (total > 40L * 1024 * 1024) return false;
            }
        } catch (Exception e) {
            return false;
        }
        return tmp.renameTo(to) || (to.delete() && tmp.renameTo(to));
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
