import { Capacitor, registerPlugin } from '@capacitor/core';

// Player nativo (AVPlayerViewController) escrito em Swift em ios/App/App/CapacitorView.swift.
// É o caminho mais confiável no iPhone: toca HLS (.m3u8) e MP4/MOV sem CORS, com
// Picture-in-Picture, AirPlay e tela cheia em paisagem.
export const NativePlayer = registerPlugin('NativePlayer');

// Player com o motor do VLC (plugins/holos-vlc): abre MKV, AVI e qualquer formato, com faixas de áudio
// e legendas, em uma tela no visual do player da Apple. Usado para filmes e episódios.
export const VlcPlayer = registerPlugin('VlcPlayer');

export const isNativeIOS = () => Capacitor.getPlatform() === 'ios';

/** Holos TV Pro (Android TV): VlcPlayer/NativePlayer tocam no Media3 (android/app/.../PlayerActivity.java). */
export const isNativeAndroid = () => Capacitor.getPlatform() === 'android';

/** O que este aparelho consegue tocar por cada caminho. Mostrado em Ajustes. */
export async function capabilities() {
  const v = document.createElement('video');
  const nativeHls = !!v.canPlayType('application/vnd.apple.mpegurl');
  const mse = typeof window.MediaSource !== 'undefined';
  const mms = typeof window.ManagedMediaSource !== 'undefined';
  return { nativeHls, mse, mms, nativePlugin: isNativeIOS() || isNativeAndroid() };
}

/**
 * Monta a lista de URLs a tentar, da melhor para a pior. Ao vivo: HLS primeiro (único formato que o
 * iOS toca nativamente), depois MPEG-TS (só toca via mpegts.js quando há MediaSource).
 */
export function liveSources(api, id, preferred = 'm3u8') {
  const order = preferred === 'ts' ? ['ts', 'm3u8'] : ['m3u8', 'ts'];
  return order.map((f) => api.liveUrl(id, f));
}

export const kindOf = (url) => {
  const path = url.split('?')[0].toLowerCase();
  if (path.endsWith('.m3u8')) return 'hls';
  if (path.endsWith('.ts')) return 'ts';
  return 'file';
};

/** Formatos de arquivo que o AVPlayer não abre (o iOS não tem decodificador de MKV/AVI). */
export const unsupportedOnIOS = (url) => /\.(mkv|avi|wmv|flv)(\?|$)/i.test(url);
