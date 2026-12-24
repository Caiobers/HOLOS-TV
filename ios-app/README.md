# Holos TV para iPhone e iPad

Versão iOS/iPadOS do Holos TV (o player IPTV do Android fica em `../player`, em Java puro, e não roda no iOS).

No Android ela vira o Holos TV Pro (`android/`, `build-android-pro.sh`), que escolhe o formato pelo aparelho (`Device.java` e `src/lib/device.js`): TV com controle remoto, celular com o visual do iPhone ou tablet com o do iPad. No navegador, dá para ver cada um com `?device=phone|tablet&os=android` ou `?tv=1`.
Aqui é React + Vite + Capacitor 9, com a mesma cara "Apple TV + Liquid Glass" e a mesma lógica da Xtream Codes API.

## O que já tem
- Login Xtream (servidor, usuário, senha), salvo só no aparelho.
- "Quem está assistindo?" com Caio e Luana (cada pessoa com Minha Lista, Continuar Assistindo, Já Assistidos, joinhas e canais favoritos).
- Abas: Início, Minha Lista, Filmes, Séries, TV ao Vivo; Ajustes na engrenagem (cada aba tem a própria busca).
- Início com destaque (Top Shelf) e fileiras; TV ao Vivo com categorias, guia agora/depois e favoritos; páginas de filme e de série (temporadas/episódios).
- Continuar Assistindo: ao terminar um episódio, o próximo não visto entra no lugar, calculado na hora pela ficha da série e sem gravar nada no histórico (`src/lib/continue.js`).
- Novos Episódios: a cada atualização da lista, consulta as séries da Minha Lista e do Continuar Assistindo e avisa (selo na capa e fileira no Início, por pessoa) quando surge episódio (`src/lib/newEps.js`).
- Player nativo AVPlayer (Swift, `ios/App/App/CapacitorView.swift`) com Picture-in-Picture, AirPlay e retomada de onde parou.
- Player web de reserva com hls.js e mpegts.js (Ajustes > Reprodução > Player > Web).
- Igual ao Android: próximo episódio automático (10 s), "Já assistido" a partir de 85/91/95% ou só no fim (segurar no episódio marca/desmarca), "Tem alguém assistindo?" com o vídeo pausado, TV ao Vivo abrindo em Favoritos com Canal anterior, ocultar canais e categorias (segurar o dedo; Ajustes > Ocultos para mostrar de novo), aviso de vencimento da assinatura (até 7 dias, uma vez por dia) e Atualizar capas da Minha Lista.

## O que toca no iPhone, sem rodeios
| Conteúdo | Player nativo | Player web |
|---|---|---|
| TV ao vivo em HLS (`.m3u8`) | sim | sim (HLS nativo do WebKit) |
| TV ao vivo em MPEG-TS (`.ts`) | não (o iOS não toca TS solto) | só se o aparelho tiver MediaSource/ManagedMediaSource (iPad; iPhone com iOS 17.1+ às vezes) |
| Filmes/séries MP4, M4V, MOV | sim | sim |
| Filmes/séries MKV/AVI | não (sem decodificador no iOS) | não |

Por isso o padrão é TV ao vivo em `.m3u8`. Se um canal não abrir, o player web tenta o mesmo canal no outro formato antes de desistir.

## Rede (http e CORS)
- `Info.plist` tem `NSAllowsArbitraryLoads` para aceitar servidores em `http://`.
- As chamadas à API passam pelo CapacitorHttp (lado nativo), então não há bloqueio de CORS.

## Como gerar o .ipa (sem Mac)
O workflow `.github/workflows/build-ios-ipa.yml` roda num Mac do GitHub a cada push que mexe em `ios-app/`
(ou manualmente em Actions > Build iOS IPA > Run workflow) e publica `IPTV-AppleTV.ipa` sem assinatura nos Artifacts.

## Desenvolvimento no PC
```
npm install
npm run dev        # abre no navegador (o servidor IPTV precisa aceitar CORS; no app iOS não precisa)
```
O Capacitor CLI pede Node 24 ou mais novo.
