# Lumen — launcher minimalista estilo tvOS para Android TV

> **Novo: Holos TV**, player IPTV estilo Apple TV na pasta [`player/`](player/README.md).
> Compile e instale com `.\atualizar-player.ps1` e envie sua lista com `.\configurar-player.ps1`.

Launcher em Java puro sobre o framework Android (sem AndroidX, Compose, Leanback ou qualquer biblioteca), compilado sem Gradle.
Resultado esperado: APK bem abaixo de 2 MB, poucos MB de RAM, nenhum serviço em segundo plano.

## O que tem

| Área | Implementação |
|---|---|
| Foco D-pad | Card amplia 1.07x com curva de mola (240 ms), sombra difusa e realce de borda de 1px. OK longo ou **Menu** abre ações. |
| Barra superior | Pílula de vidro com Wi-Fi/Ethernet + data + relógio; posição direita (padrão), esquerda ou centro. |
| Continue Assistindo | Watch Next (`content://android.media.tv/watch_next_program`) com miniatura 16:9 e barra de progresso → se vazio, apps recentes (UsageStats) → sempre um card **Retomar IPTV** quando o IPTV não publica no Watch Next. |
| Dock | Favoritos + card **PlayStation** (troca direta de HDMI pelo `TvInputManager`) + atalhos para a Gaveta e os Ajustes. Segure OK para mover/remover. |
| Gaveta | Grade alfabética (pt-BR), abre com **↓** no Dock ou pelo botão; **↑** na 1ª linha ou **Voltar** fecha. Ocultar apps sem desinstalar. |
| Papel de parede | **Aurora animada** (padrão: manchas radiais em GPU, ciclo de 30 s, pausa fora da tela inicial) + 5 fundos abstratos gerados por código (0 KB no APK) + imagem da TV (seletor nativo) ou enviada por ADB. Vinheta e escurecimento automáticos. |
| Proteção de tela | **Aerial**: após 3 min sem usar o controle na tela inicial, vídeos aéreos da Apple em tela cheia, sem som (MediaPlayer nativo, 4K SDR por padrão, 1080p H.264 opcional; nunca HDR/Dolby Vision). Lista do feed aberto AerialViews em cache, com 10 vídeos embutidos de reserva. Local no canto inferior esquerdo, hora/data no superior direito; qualquer botão volta. |
| Ajustes | Painel lateral translúcido: personalização do launcher + atalhos nativos (Rede e Wi-Fi, Bluetooth e Controles, Imagem e Som, Aplicativos, Configurações completas). |

## Passo a passo (fluxo obrigatório de segurança)

Na TV: **Configurações › Sobre** → clique 7x em *Build* para virar desenvolvedor → **Opções do desenvolvedor** → ative **Depuração USB** e **Depuração por rede/ADB**. Anote o IP da TV.

```powershell
# 0. Ferramentas (uma vez; ~450 MB em %USERPROFILE%\.lumen-toolchain; pede para aceitar a licença do SDK)
.\scripts\setup-toolchain.ps1

# 1. Compilar
.\build.ps1

# 2. PASSO 1 — backup completo da lista de pacotes (gera backups\<data>\ e habilita o restore.ps1)
.\scripts\01-backup.ps1 -Tv 192.168.0.50

# 3. PASSO 2 — instalar, conceder READ_EPG_DATA e confirmar manualmente o botão Home
.\scripts\02-install.ps1

# 4. PASSO 3 (opcional, só depois da confirmação) — congelar launcher de fábrica / anúncios / telemetria
.\scripts\03-freeze.ps1
```

**Desfazer tudo a qualquer momento:** `.\restore.ps1` (ou `.\restore.ps1 -RemoveLauncher` para também desinstalar o Lumen).
O restore reativa todo pacote que estava ativo em qualquer backup ou que aparece em `frozen.txt`, e devolve o Home ao launcher original.

## Atualizar com um comando

Baixe o projeto com `git clone` (uma vez) em vez do ZIP:

```powershell
winget install --id Git.Git -e            # se ainda nao tiver o git; feche e reabra o terminal
git clone https://github.com/Caiobers/SMART-TV-HACK.git C:\Lumen
```

Depois, para cada atualizacao, dentro de `C:\Lumen`:

```powershell
Set-ExecutionPolicy -Scope Process Bypass
.\atualizar.ps1
```

Ele faz `git pull`, compila e reinstala na TV. `backups\`, `keystore\`, `tv.txt` e `launcher\assets\logos\playstation.png`
ficam nessa pasta e nao vao para o GitHub (estao no `.gitignore`).

### Sobre o congelamento
- Usa exclusivamente `pm disable-user --user 0` — reversível, nada é desinstalado.
- Pergunta pacote a pacote. Launcher de fábrica e recomendações vêm com padrão **Sim**; sugestões de telemetria detectadas pelo nome vêm com padrão **Não** (revise).
- Lista de proteção fixa: Chromecast/Google Cast (`mediashell`), Bluetooth, áudio/Dolby, voz/Assistente (`katniss`, `googlequicksearchbox`, TTS), Google Play Services/Store, provedores do sistema, entradas de TV/HDMI-CEC e Wi-Fi nunca são oferecidos.

## Limitações conhecidas (honestas)
- **Watch Next de outros apps:** o Android só entrega as entradas de outros apps a quem tem `ACCESS_WATCH_NEXT_PROGRAMS`, permissão *privilegiada* (normalmente só o launcher de fábrica). `READ_EPG_DATA` é concedida pelo script, mas na maioria das TVs a fileira vai usar o fallback (apps recentes + card do IPTV). O status aparece em **Ajustes › Continue Assistindo**.
- **Troca de HDMI:** usa o canal *passthrough* oficial (`TvContract.buildChannelUriForPassthroughInput`), atendido pelo app de TV ao vivo do fabricante. Se a sua TV ignorar esse intent, o card avisa na tela.
- **Botão Home:** algumas TVs só respeitam o launcher padrão depois que o de fábrica é desativado. O `02-install.ps1` explica a saída (`03-freeze.ps1 -HomeLockedByVendor`), sempre com o `restore.ps1` disponível.
- **Fonte:** por padrão usa a sans-serif do sistema. Para a tipografia Inter, coloque `Inter-Regular.ttf`, `Inter-Medium.ttf`, `Inter-SemiBold.ttf` e `Inter-Bold.ttf` em `launcher\assets\fonts\` (licença OFL) e recompile (+~1 MB).

## Estrutura

```
build.ps1                  compila e assina -> build\lumen-launcher.apk
restore.ps1                desfaz tudo
scripts\setup-toolchain.ps1  JDK 17 + Android SDK mínimos
scripts\01-backup.ps1      PASSO 1
scripts\02-install.ps1     PASSO 2
scripts\03-freeze.ps1      PASSO 3 (opcional)
scripts\04-turbo.ps1       PASSO 4 (opcional): congela fundo/telemetria e acelera animações (-SoVer só mostra)
scripts\05-fluidez.ps1     PASSO 5 (opcional): RAM por app, mais congelamentos, cache e fstrim (-Aplicar aplica)
scripts\06-espaco.ps1      só leitura: o que ocupa armazenamento e RAM, app por app
scripts\07-limpar-espaco.ps1  limpa caches/dados de congelados e remove apps escolhidos (APK copiado; restore traz de volta)
scripts\set-wallpaper.ps1  envia uma imagem do PC como papel de parede
launcher\                  código-fonte (manifesto, recursos, Java)
keystore\lumen.jks         criada no 1º build — guarde: atualizações precisam da mesma chave
```
