/**
 * Em que aparelho o app abriu. A mesma interface tem três formatos:
 *  - 'phone'  (iPhone e celular Android): abas embaixo, só com ícones; textos e imagens para tela estreita;
 *  - 'tablet' (iPad e tablet Android): barra em cima com os nomes;
 *  - 'tv'     (Android TV): barra em cima, engrenagem e coluna de categorias, guiadas pelo controle remoto.
 * Não usa a largura da janela, para um tablet em tela dividida continuar com a barra em cima.
 * No Android quem responde é o próprio aparelho (Device.java, pela ponte HolosDevice, pronta antes da página).
 * No navegador do PC dá para ver cada formato com ?tv=1 ou ?device=phone|tablet|tv (e &os=android).
 */
export function deviceKind({ ua = '', search = '', native = '' } = {}) {
  if (['phone', 'tablet', 'tv'].includes(native)) return native;
  if (/[?&]tv=1/.test(search)) return 'tv';
  const asked = /[?&]device=(phone|tablet|tv)\b/.exec(search);
  if (asked) return asked[1];
  // O WebView do iPhone sempre se identifica como "iPhone"; o do iPad diz "iPad" ou "Macintosh".
  if (/iPhone|iPod/.test(ua)) return 'phone';
  if (/Android/.test(ua)) return /Mobile/.test(ua) ? 'phone' : 'tv';
  return 'tablet';
}

const ua = navigator.userAgent;
const search = typeof location === 'undefined' ? '' : location.search;
const bridge = typeof window === 'undefined' ? null : window.HolosDevice;

export const device = deviceKind({ ua, search, native: bridge ? bridge.kind() : '' });
const android = /Android/.test(ua) || /[?&]os=android/.test(search);

export const isPhone = device === 'phone';
export const isTV = device === 'tv';
/** Celular e tablet: categorias em menu lateral e Ajustes no menu do avatar. Na TV, coluna fixa e engrenagem. */
export const isTouch = !isTV;
/** Celular ou tablet Android: mesmo visual do iPhone/iPad, sem as funções que só existem no app do iOS. */
export const isAndroidTouch = android && isTouch;

if (isPhone) document.documentElement.classList.add('phone');
if (isAndroidTouch) document.documentElement.classList.add('android');

/** Nome do aparelho nos textos ("some do iPhone", "some do celular"). */
export const deviceName = isAndroidTouch ? (isPhone ? 'celular' : 'tablet') : isPhone ? 'iPhone' : 'iPad';
