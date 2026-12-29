package com.lumen.play.data;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Destaques do Início (como no iPad, ios-app/src/lib/hero.js): sorteio entre Novidades, Minha Lista e Recomendados,
 * novo a cada abertura do app. Dentro da mesma abertura a ordem não muda.
 */
public final class Hero {
    private Hero() {}

    public static final int MAX = 12;
    /** Voltar ao app depois disso conta como nova abertura. */
    private static final long AWAY = 30 * 60_000L;

    public static final String NEW_EP = "Novo episódio", LIST = "De Minha Lista", RELEASE = "Lançamento",
            RECENT = "Adicionado recentemente", RECENT_SERIES = "Adicionada recentemente";

    private static volatile String seed = String.valueOf(Math.random());
    private static long left;

    public static String seed() { return seed; }

    /** O app saiu da frente. */
    public static void leave(long now) { left = now; }

    /** O app voltou; depois de meia hora fora, sorteia de novo. */
    public static void back(long now) {
        if (left > 0 && now - left >= AWAY) {
            seed = String.valueOf(Math.random());
            noWide.clear();
        }
        left = 0;
    }

    /** Número que só depende do texto. */
    private static long chance(String s) {
        int h = 0x811C9DC5;
        for (int i = 0; i < s.length(); i++) h = (h ^ s.charAt(i)) * 16777619;
        h = (h ^ (h >>> 16)) * 0x85EBCA6B;
        h = (h ^ (h >>> 13)) * 0xC2B2AE35;
        return (h ^ (h >>> 16)) & 0xFFFFFFFFL;
    }

    /** Escreve o motivo que aparece acima do título. */
    public static List<Media> why(String why, List<Media> l) {
        for (Media m : l) m.why = why;
        return l;
    }

    /**
     * news: séries acompanhadas com episódio novo (contam como novidade mesmo estando na Minha Lista); fresh: lançamentos
     * e recém-adicionados. Partes iguais dos três grupos, completadas pelos outros quando falta, tudo embaralhado.
     * keep: o título que está na tela, que continua entre os escolhidos se ainda estiver em algum grupo.
     */
    public static List<Media> pick(List<Media> news, List<Media> mine, List<Media> recs, List<Media> fresh, String seed, String keep) {
        Set<String> seen = new HashSet<>();
        List<Media> a = uniq(news, seen), b = uniq(mine, seen), d = uniq(recs, seen);
        a.addAll(uniq(fresh, seen));
        List<List<Media>> pools = Arrays.asList(a, b, d);
        int longest = 0;
        for (List<Media> p : pools) {
            Collections.sort(p, (x, y) -> {
                boolean kx = x.skey.equals(keep), ky = y.skey.equals(keep);
                return kx != ky ? (kx ? -1 : 1) : Long.compare(chance(seed + "|" + x.skey), chance(seed + "|" + y.skey));
            });
            longest = Math.max(longest, p.size());
        }
        List<Media> out = new ArrayList<>();
        for (int n = 0; n < longest; n++) for (List<Media> p : pools) if (n < p.size() && out.size() < MAX) out.add(p.get(n));
        Collections.sort(out, (x, y) -> Long.compare(chance(seed + "|ordem|" + x.skey), chance(seed + "|ordem|" + y.skey)));
        return out;
    }

    /** Títulos em que não se achou imagem larga nesta abertura: saem do sorteio, e outros entram no lugar. */
    private static final Set<String> noWide = Collections.synchronizedSet(new HashSet<>());

    /** true na primeira vez. */
    public static boolean noWide(String skey) { return noWide.add(skey); }

    /** Os que podem ter imagem larga. */
    public static List<Media> large(List<Media> l) {
        List<Media> out = new ArrayList<>();
        for (Media m : l) if (!noWide.contains(m.skey)) out.add(m);
        return out;
    }

    private static List<Media> uniq(List<Media> l, Set<String> seen) {
        List<Media> out = new ArrayList<>();
        for (Media m : l) if (m.skey != null && seen.add(m.skey) && seen.add(m.kind + "|" + m.title)) out.add(m); // outra versão do mesmo título também não repete
        return out;
    }

    public static int indexOf(List<Media> l, String skey) {
        for (int i = 0; i < l.size(); i++) if (l.get(i).skey != null && l.get(i).skey.equals(skey)) return i;
        return -1;
    }
}
