# Holos TV — player IPTV estilo Apple TV

Holos TV (pacote `com.lumen.play`, antes "Lumen Play"): cliente IPTV para a Android TV (Xtream Codes e M3U/M3U8), com o visual do app Apple TV ("Liquid Glass" escuro)
e a estrutura do IPTV Plus. Mesmo repositório e mesmas ferramentas do launcher Lumen.

**Estado atual (3ª entrega):** lista real (Xtream Codes ou M3U) no cache SQLite, capas e logos baixadas sozinhas,
abas Início, TV ao Vivo, Filmes, Séries, Busca e Ajustes, player Media3, guia XMLTV, várias listas (perfis) e miniplayer (PiP).
Sem lista cadastrada, o Início mostra dados de exemplo (fictícios).

## Stack escolhida e por quê

| Opção do pedido | Decisão |
|---|---|
| React + HLS.js (web) | Não: na TV seria um WebView, pesado em RAM e sem decodificação por hardware confiável. |
| SwiftUI (tvOS) | Não: a TV é Android. |
| Kotlin + Jetpack Compose | Não por enquanto: Compose for TV + Kotlin somam vários MB, exigem Gradle e pesam numa TV com pouca RAM (`low_ram=true`). |
| **Java + Views nativas do Android** | **Sim.** Mesmo pipeline do Lumen (aapt2 + javac + d8, sem Gradle), APK de poucas centenas de KB, abre na hora. |
| Player | **Media3/ExoPlayer 1.5.1** (escolhido por você): HLS e MPEG-TS, decodificação por hardware (H.264/H.265, AAC/AC3). O build baixa o Media3 uma vez e o R8 corta o que não é usado. |

Limite conhecido: a TV é Android 11, que não tem desfoque em tempo real (`RenderEffect` é do Android 12).
O "vidro" é feito com preenchimento translúcido + borda especular de 1px + iluminação ambiente por gradientes,
que é o que dá o efeito sem custo de GPU.

## Design system (`design/Theme.java`)

| Token | Valor | Uso |
|---|---|---|
| `BG` / `BG_RAISED` | `#0A0A0C` / `#121216` | Fundo base preto-carvão |
| `TEXT` / `TEXT2` / `TEXT3` | branco 100% / 72% / 48% | Hierarquia de texto |
| `GLASS` | `rgba(30,30,36,.18)` | Barras, pílulas e painéis de vidro |
| `RIM` / `RIM_FOCUS` | `rgba(255,255,255,.12)` / `.65` | Borda especular de 1px (repouso / foco) |
| `CARD` / `CARD_FOCUS` | `#1C1C21` / `#2A2A31` | Cards de logotipo (canais) |
| `LIVE` | `#FF453A` | Ponto "ao vivo" |
| Tipografia | Hero 48 · Large 30 · Title 21 · Headline 17 · Body 15 · Caption 12.5 · Micro 11 (sp) | Inter (`player/assets/fonts`, licença OFL, só o alfabeto latino: 5 pesos, 270 KB); títulos com tracking negativo |
| Raios | Card 16 · Pôster 14 · Painel 24 · Pílula total (dp) | |
| Margem / espaço | Borda 64 · entre cards 22 (dp) | |
| Mola (foco) | `PathInterpolator(.25,.9,.3,1.06)`, 240 ms | Ganhar foco: leve overshoot |
| Ease-out | `PathInterpolator(.16,1,.3,1)`, 140 / 240 / 420 ms | Perder foco, rolagem, troca de tela |
| Escala de foco | Pôster 1.06 · Card 1.05 · pressionado 0.97 | |

Componentes (`design/`):

- `FocusCard`: card com foco tvOS (escala com mola, sombra difusa, borda acende, arte interna com leve parallax).
- `GlassButton`: botão pílula de vidro; em foco vira branco sólido com texto escuro.
- `NavBar`: barra de abas flutuante (Início, TV ao Vivo, Filmes, Séries, Busca, Ajustes) + relógio; some ao rolar.
- `Shelf`: fileira horizontal com rolagem animada e memória de foco (volta ao último card visitado).
- `Cards`: pôster 2:3, card 16:9 com progresso e "faltam X min", card de canal com logotipo e programa atual.
- `Ambient`: fundo com iluminação ambiente em dois tons, tirados da arte em destaque. É uma imagem de 192x108 ampliada, não um degradê por quadro.
- `Theme.panel`: vidro dos painéis e da barra, com brilho no alto e borda que apaga para baixo.
- Fluidez: nada de desfoque ao vivo; o destaque vira camada pronta ao rolar e some nas fileiras; filme e série em tela cheia param de desenhar a tela de baixo.
- Regras visuais: estrelas sempre brancas, seleção em amarelo suave (`Theme.CURRENT`), liga/desliga numa pílula só (`GlassButton.toggle`), voltar como "‹ Título", duração "1h 20 min" (`Cards.duration`), remover/ocultar em vermelho.
- `Art`: arte gerada por código para os dados de exemplo (0 KB de imagens).

## Arquitetura de pastas

```
player/
├── AndroidManifest.xml
├── README.md                      ← este arquivo
├── res/                           ← tema, ícone e banner (vetores)
└── java/com/lumen/play/
    ├── MainActivity.java          ← casca: fundo ambiente + barra de abas + tela atual
    ├── design/                    ← design system e componentes reutilizáveis
    ├── screens/                   ← uma tela por aba (Views simples, sem Fragments)
    │   ├── Screen.java            ← contrato tela ↔ casca
    │   ├── HomeScreen.java        ← Top Shelf + fileiras (dados reais ou exemplo)
    │   ├── LiveScreen.java        ← categorias | canais | prévia com agora/a seguir
    │   ├── CatalogScreen.java     ← Filmes e Séries: grade de pôsteres + sidebar de categorias
    │   ├── SeriesScreen.java      ← temporadas e episódios
    │   ├── SeasonMenu.java        ← menu de temporadas em pílula
    │   ├── SearchScreen.java      ← teclado em grade + resultados enquanto digita
    │   └── SettingsScreen.java    ← listas (perfis), cadastro, atualizar, formato
    ├── data/                      ← dados e cache local
    │   ├── Media.java             ← modelo único (filme, série, episódio, canal)
    │   ├── Mock.java              ← catálogo fictício para validar o visual
    │   ├── Store.java             ← perfil/lista configurada (fica só na TV)
    │   ├── Db.java                ← cache SQLite (categorias, itens, guia, favoritos, histórico)
    │   ├── Epg.java               ← guia XMLTV lido em fluxo (só canais da lista, −3 h a +36 h)
    │   ├── Profiles.java          ← várias listas; cada uma com ajustes e banco próprios
    │   └── Sync.java              ← Xtream (player_api.php) e M3U lidos em fluxo
    ├── util/Bg.java               ← threads de segundo plano
    ├── util/Images.java           ← capas/logos: cache em memória (10 MB) e em disco (60 MB)
    ├── PlayerActivity.java        ← player Media3 em tela cheia
    └── ConfigActivity.java        ← recebe a lista enviada pelo notebook (só via ADB)
```

## Navegação (controle remoto)

- Abre com o foco em **Assistir**. **←** no Assistir volta o destaque, **→** no Minha Lista avança; troca sozinho a cada 8 s.
- **↓** desce pelas fileiras (a arte escurece com parallax e a barra de abas some); **↑** volta.
- **↑** a partir do destaque leva à barra de abas; parar o foco numa aba troca a tela.
- **Voltar**: dentro da Home volta ao topo; em outra aba volta ao Início; na barra de abas fecha o app.
- **TV ao Vivo**: OK assiste; **→** vai ao botão **Favoritar canal** (ou segure OK / **Menu**). No player ao vivo, OK duas vezes também tem Favoritar.
- **Filmes/Séries**: ← na 1ª coluna (ou a pílula com o nome da categoria) abre a sidebar de categorias, com a quantidade de
  títulos; OK escolhe, → ou Voltar fecha. A pílula à direita muda a ordem (novidades, A–Z, Z–A, avaliação), guardada por pessoa.
- **Filmes/Séries**: OK abre; segurar OK ou **Menu** põe na Minha Lista. Em Continuar Assistindo, segurar OK remove.
- **Busca**: letras e números em grade; não precisa de acento ("acao" acha "Ação"). Segure ⌫ para limpar.
  Um teclado USB/Bluetooth também digita direto.
- **Ajustes → Listas**: troque de lista, adicione outra ou remova a atual (pede confirmação).
- Abas: Busca, Início, Minha Lista, Filmes, Séries, TV ao Vivo e Ajustes.
- **Próximo episódio**: ao terminar um episódio, o seguinte já entra no Continuar Assistindo (app e tela inicial da TV),
  mesmo sem ter sido iniciado. Remover esse card não desmarca o que foi visto; a série volta ao terminar outro episódio.
- **Início**: destaques passando (Minha Lista + recém-chegados em "Lançamentos"), depois Continuar Assistindo,
  Novos Episódios, Minhas Séries, Meus Filmes, Recomendados, Filmes e Séries adicionados recentemente, as **categorias fixadas**,
  o card **+ Adicionar categoria**, Canais Assistidos Recentemente e Outros Canais.
- **Novos Episódios**: séries da Minha Lista ou já começadas que ganharam episódio desde que a pessoa
  passou a acompanhar. Capa com o selo **Novo episódio** e etiqueta **Novo** na lista de episódios; some
  quando ela assiste ou marca. A primeira consulta só registra o que já existe.
- **Recomendados para <pessoa>**: títulos da sua lista parecidos com o que ela viu, curtiu ou guardou
  (TMDB). Precisa da chave do TMDB em **Ajustes › Servidor › Capas**.
- **Fixar categoria no Início**: pelo card **+ Adicionar categoria** do Início, ou segurando OK (ou Menu)
  numa categoria em Filmes, Séries ou TV ao Vivo (★).
- **Ao abrir**: "Quem está assistindo?" (Caio, Luana…). Cada pessoa tem Minha Lista, favoritos,
  histórico e Gostei/Não gostei próprios. Gerencie em **Ajustes → Pessoas**.
- **Minha Lista** (aba): Continuar Assistindo, Séries e Filmes guardados (segurar OK tira da lista) e,
  no fim, **Já assistidos**: filmes vistos até o fim e o que você avaliou, com o joinha 👍/👎 na capa.
- **Capas mais nítidas**: capas do TMDB são pedidas no tamanho da tela; os itens da Minha Lista
  ganham a capa grande da ficha do servidor (get_vod_info / get_series_info).
- **Fotos das pessoas**: coloque `caio.png` e `luana.png` em `player/assets/avatars/` (fora do git) e
  rode `.\atualizar-player.ps1`. Sem foto, fica o círculo com a inicial.
- **Filmes/TV ao Vivo**: o campo **Buscar categoria** no topo da coluna filtra enquanto você digita
  (sem acento, por palavras). **↓** entra na lista; **Voltar** limpa a busca.
- **Página do filme/série**: sinopse do servidor (quando houver), **Assistir/Continuar**, **Minha Lista**,
  e os joinhas 👍 / 👎.
- **TV ao Vivo**: parar num canal começa a prévia no quadro da direita (usa uma conexão do plano).
- **Ajustes**: Atualizar dados, idioma preferido de áudio/legenda, estilo das legendas,
  controle parental com PIN (esconde categorias adultas) e limpar histórico.

### Continuar Assistindo na tela inicial da TV
Filmes e episódios começados vão para o **Watch Next** do Android TV (a fileira "Continuar assistindo"
da TV e o Continue Assistindo do launcher Lumen). O clique abre direto no player, de onde parou,
já com a pessoa certa. Ao terminar o vídeo ou tirar do Continuar Assistindo, o item sai de lá também.

### No player
- Ao vivo: **↑/↓** ou **CH+/CH−** trocam de canal, **←** abre a lista de canais, **OK** mostra as informações.
- Filmes e episódios: **←/→** voltam/avançam (acelera se segurar), **OK** pausa, retoma de onde parou.
  Pausado, os controles ficam na tela: **↑** esconde e mostra, **Voltar** esconde (no celular, um toque).
- Áudio e legendas: **↓** (filmes) ou **OK** duas vezes (ao vivo), e também **Menu**. As barras somem sozinhas em 3 s.
- **Home** com vídeo tocando vai para o miniplayer (PiP), se a TV permitir. TVs marcadas como pouca RAM
  (`low_ram`, caso da Philips) normalmente não têm PiP: aí a opção nem aparece e o Home só sai do player.

### Guia de programação
Baixado sozinho depois da lista e a cada 8 h: `xmltv.php` do Xtream, ou o `url-tvg` da M3U.
Se o seu provedor mandar outro link, use `.\configurar-player.ps1 -Epg <link>`.
Sem guia local, a TV ao Vivo usa o "agora/a seguir" do Xtream.

## Compilar e instalar

No notebook, na pasta do projeto (mesmas ferramentas do launcher):

```powershell
.\atualizar-player.ps1          # git pull + compila + instala e abre na TV
.\build-player.ps1              # só compila: build\lumen-play.apk
```

Na primeira compilação o script baixa o Media3 do Maven do Google para `build\deps` (precisa de internet).

Para cadastrar a sua lista, digite em **Ajustes** na TV ou envie do notebook (mais fácil):

```powershell
.\configurar-player.ps1             # pergunta Xtream (servidor/usuário/senha) ou link M3U
.\configurar-player.ps1 -NovaLista  # guarda como outra lista em vez de trocar a atual
```

Nenhuma lista, usuário ou senha vem no app ou no repositório: os dados vão só para o app na TV.
