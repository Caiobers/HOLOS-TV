/**
 * iPhone ou iPad? O mesmo .ipa roda nos dois. O WebView do iPhone sempre se identifica como "iPhone";
 * o do iPad diz "iPad" ou "Macintosh", e o Android TV (Holos TV Pro) diz "Android". Não usa a largura da
 * tela, para um iPad em janela estreita (Split View) continuar com a barra em cima.
 */
export const isPhone = /iPhone|iPod/.test(navigator.userAgent);
/**
 * iPhone e iPad: categorias em menu lateral e Ajustes no menu do avatar. No Android TV continuam a coluna
 * fixa e a engrenagem, feitas para o controle.
 */
export const isApple = !/Android/.test(navigator.userAgent);
if (isPhone) document.documentElement.classList.add('phone');
/** Nome do aparelho nos textos ("some do iPhone"). */
export const deviceName = isPhone ? 'iPhone' : 'iPad';
