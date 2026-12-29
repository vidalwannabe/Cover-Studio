# Plano: remover a geração de WebP e passar o download para corrotinas

Data: 2026-12-11. A auditoria foi feita só com leitura do código, por três agentes. Todas as decisões abaixo foram tomadas pelo dono do projeto. Nenhum código foi alterado ainda.

## Histórico

A ideia inicial era trocar a conversão própria (MP4 → WebP animado) por Media3 + libwebp. Durante as perguntas, o plano mudou: **o app deixa de gerar WebP**, tanto animado quanto estático. Com isso saem do plano o Media3, o libwebp, o NDK, a prévia interna, o minSdk 28 e as configurações de fps, tamanho e qualidade.

## Decisões

### Remoção do WebP
| Tema | Decisão |
|---|---|
| Geração de WebP | Sai por completo: sem WebP animado (só MP4) e sem WebP na capa estática (só JPG/PNG) |
| Arquivos WebP que já existem nas pastas | Continuam sendo reconhecidos: aparecem, contam como capa, podem ser apagados (inclusive pelo "Delete by format") |
| Preferências salvas com WebP | Passam para MP4 (animada) e PNG (estática), sem aviso |
| Seletor de formato animado | Sai do cartão do álbum, da barra de lote e das Configurações ("Default format" animado). No cartão, "Aspect" ocupa a linha inteira. Na escolha manual do Music Hoarders, a linha de formato some |
| Variante do MP4 | A escolhida pelo usuário, sem trocar para H.264 |
| `cover.mp4` salvo | Continua o fMP4 da Apple, sem reprocessamento. O download próprio do HLS fica |
| MP4 + WebP na mesma pasta | Os dois ficam; o MP4 continua com prioridade (comportamento atual, intencional) |
| minSdk / targetSdk | Continuam 26 / 34. Subir o targetSdk fica para uma mudança separada |

### Corrotinas no download
| Tema | Decisão |
|---|---|
| Escopo | Download e lote passam de `Thread` + `AtomicBoolean` para corrotinas |
| Dono das corrotinas | O `CoverDownloadManager`, com o mesmo tempo de vida da `Thread` de hoje. Para só com Cancel/Stop, timeout do serviço ou o fim do processo |
| Cancelamento | Imediato: fecha a conexão de rede na hora, em vez de esperar o próximo bloco de 16 KB |
| Versão do kotlinx-coroutines | Declarada explicitamente, igual à que o Compose já traz |
| Erros de download | Mensagens claras em inglês (ex.: "No connection", "Server error (503)", "Couldn't write to the folder"). O texto técnico continua no `CrashLog` |

### Texto da etapa no lote
| Tema | Decisão |
|---|---|
| Barra de lote | A etapa atual do álbum aparece no lugar do título (ex.: "Downloading MP4… 42%"). A linha "3 of 10 · Álbum" continua. "Stopping…" continua com prioridade |
| Notificação | A etapa vai no texto: "3 of 10 · Álbum · Downloading MP4…". Atualiza no máximo a cada 500 ms, como hoje |
| Idioma | Inglês, como o resto do app |

### Processo
| Tema | Decisão |
|---|---|
| Ordem | 1) remover WebP → 2) corrotinas → 3) texto do lote |
| Commits | Um por passo, num branch próprio (ex.: `remove-webp-coroutines`). Nada é commitado sem pedido |
| Testes | Testes JVM com `kotlinx-coroutines-test` (cancelamento, um download por vez, limpeza de temporários). O teste do muxer sai junto com ele. Testes, build e APK só quando o dono pedir |
| Este documento | Fica fora do git até o dono pedir |

## Passo 1: remover a geração de WebP (feito no branch, sem commit)

| Arquivo | Mudança |
|---|---|
| `media/Mp4ToWebpConverter.kt`, `media/AnimatedWebpMuxer.kt`, `test/.../media/AnimatedWebpMuxerTest.kt` | Apagados |
| `cover/CoverDownloadManager.kt` | `finalizeAnimatedSave` (`:779-844`) sem o ramo WebP: o MP4 é sempre copiado direto. O progresso do download vai de 0 a 0,9. O ramo `StaticFormat.WEBP` de `encodeStaticCover` (`:981-984`) sai. O teto de 1080 (`:715`, `:746-750`) sai junto. `detectImageFormat` continua reconhecendo WebP de origem para reprocessar em JPG/PNG |
| `net/AnimatedFormat.kt` | O enum `AnimatedFormat` some; o arquivo vira `AnimatedQualityPref.kt` |
| `net/StaticCoverApi.kt` | Sai `StaticFormat.WEBP` |
| `util/AppPrefs.kt` | `ANIM_FORMAT` deixa de ser lido. `staticFormat` com valor `webp` cai em PNG |
| `ui/settings/SettingsActivity.kt` | Sai o "Default format" animado (`:452-457`). O estático fica com JPG/PNG |
| `ui/main/AlbumCoverCard.kt` | Sai o seletor de formato animado (`:878-916`). "Aspect" ocupa a linha inteira. O seletor estático fica com JPG/PNG |
| `ui/main/BatchDownloadDock.kt` | Sai o seletor de formato animado (`:164`, `:185`, `:727-729`) |
| `cover/MusicHoardersPicker.kt` | Sem formato: sempre MP4 |
| `scan/CoverMetadata.kt` | Sai `probeImageFile`, usado só para o WebP gerado |
| `CoverDownloadManager.kt` (`writeCoverToDirs`) | Sai a troca de capa estática/animada ao gravar um `.webp`: o app não grava mais `.webp`, então esse caminho não era mais alcançado |
| **Fica** | `scan/CoverFiles.kt` (nomes `.webp` e `isAnimatedWebp`), `scan/MediaStoreScanner.kt` (cache `webp_anim_cache.json`), `cover/CoverDeleter.kt` (grupo WebP e sincronização), `model/AlbumLibrary.kt` (ordem de formatos) |

## Passo 2: corrotinas no download

Contrato que precisa continuar valendo (levantado pela auditoria):
- **Um download por vez** em todo o app (`startLock` + `isBusy()`, `CoverDownloadManager.kt:169-170`, `:342-343`, `:582-583`), incluindo a exclusão mútua com a checagem de disponibilidade e com o picker do Music Hoarders.
- **Cancelamento** pelo Cancel do cartão, pelo Stop da barra de lote, pelo Stop da notificação e pelo `onTimeout` do serviço (`CoverDownloadService.kt:36-40`, `:80-95`). Um download cancelado mostra a nota "Cancelled" sem relatório de erro. No lote, o álbum cancelado não entra na contagem.
- **Progresso**: `CoverTaskState.progress/indeterminate/status` para o item único e `albumProgress` para o lote, observados por `StateFlow`.
- **Temporários** `cacheDir/anim_dl_*` sempre apagados, e a limpeza no início de cada execução animada continua.
- **Callbacks** `onCompleted()` / `onAlbumUpdated()`: hoje chegam da thread de trabalho, e `MainActivity.refreshAfterCoverChange` passa para a UI sozinho.
- **Erros**: qualquer falha vira uma mensagem clara no cartão ou na nota do lote, e o texto técnico vai para o `CrashLog`. Sem novas tentativas, como hoje.
- **Rede** (`net/Net.kt:39-195`): `HttpURLConnection` com User-Agent próprio. Com cancelamento imediato, a conexão é fechada quando a corrotina é cancelada.

## Passo 3: texto da etapa no lote

- `ui/main/BatchDownloadDock.kt:382-388`: o título do `CoverProgressPanel` passa a ser `batchState.currentStep` enquanto roda ("Stopping…" continua com prioridade).
- `cover/CoverDownloadService.kt:152-161`: o texto da notificação ganha `· <etapa>`.
- As etapas ficam "Downloading MP4… N%" e "Saving…" na animada, e download / reprocessamento / gravação na estática.

## Riscos

- **Regressão no download**: o passo 2 reescreve o modelo de threads de um arquivo de cerca de 1000 linhas. O contrato acima serve de lista de verificação, e os testes JVM cobrem cancelamento, exclusão mútua e limpeza.
- **Usuários com WebP salvo nas preferências** passam para MP4/PNG sem aviso.
- **Código que fica para ler WebP**: a detecção de WebP animado (cache e leitura de cabeçalho) continua, só para arquivos que já existem.
