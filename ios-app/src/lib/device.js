/**
 * iPhone ou iPad? O mesmo .ipa roda nos dois. O WebView do iPhone sempre se identifica como "iPhone";
 * o do iPad diz "iPad" ou "Macintosh", e o Android TV (Holos TV Pro) diz "Android". Não usa a largura da
 * tela, para um iPad em janela estreita (Split View) continuar com a barra em cima.
 */
export const isPhone = /iPhone|iPod/.test(navigator.userAgent);
/** Categorias em menu lateral retrátil (iPhone e iPad). No Android TV continua a coluna fixa, feita para o controle. */
export const drawerCats = !/Android/.test(navigator.userAgent);
if (isPhone) document.documentElement.classList.add('phone');
