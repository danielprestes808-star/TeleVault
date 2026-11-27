# Referências do TCloud para o TeleVault

Análise de `E:\TCloud` (Desktop 13.0.62, Mobile 1.1.49, Core 0.9.0) para aproveitar ideias sem
perder nada do que o TeleVault já faz. Cada item diz o que o TCloud faz, como o TeleVault está hoje
e o que valeria implementar.

## O que o TeleVault já tem (não precisa copiar)

| Recurso | Onde |
|---|---|
| Busca com debounce de 250 ms e filtros por tipo, backup e tamanho | `SearchViewModel`, `SearchFilters` |
| Galeria com álbuns, seleção em lote e abas | `presentation/gallery` |
| Favoritos | `FileDao`, `FileQueryBuilder` |
| Lixeira com restauração e expurgo | `TrashRepository` |
| Cofre com criptografia de conteúdo e chaves em keystore | `core/crypto` |
| Player de mídia com streaming e tela acordada | `presentation/player` |
| Histórico de transferências | `TransferRepository` |
| Seletor de idioma com 7 locales | `Ajustes → Aparência` |
| Backup automático, incremental e por álbum | `BackupRepositoryImpl` |
| Cores do Drive | `DriveLightColorScheme` / `DriveDarkColorScheme` |
| Atualização in-app via GitHub Releases | `UpdateChecker`, `UpdateDialog` |

## Referências de maior impacto

### 1. Unidade no Explorer (CFAPI) — desktop

O TCloud monta `T:` com a Cloud Files API do Windows: o arquivo aparece no Explorer, o conteúdo é
baixado sob demanda e o Windows desenha o estado (online, disponível, fixado).

TeleVault hoje: nada disso; só o app.

Proposta: um shell extension ou um provider CFAPI em processo separado que exponha o drive como
pasta. É o item que mais muda a percepção do produto no PC, e o mais caro (C++/Rust + registro). Se
o objetivo for só “abrir no Explorer”, um caminho mais barato é gerar `.lnk`/atalho por pasta com
download em lote.

### 2. Central de sincronização com polling adaptativo — desktop e app

O TCloud usa polling rápido quando há transferência, lento quando parado e ainda mais lento com a
janela oculta, e não re-renderiza quando o snapshot é idêntico.

TeleVault hoje: o `BackupSessionTracker` atualiza por sessão e a UI observa `StateFlow`; não há
degradação por visibilidade.

Proposta: `stateIn(WhileSubscribed)` já ajuda; falta cortar o refresh quando o app está em segundo
plano e comparar snapshots antes de emitir.

### 3. Fila orientada a eventos — desktop

O TCloud troca polling de SQLite por espera com timeout de segurança: qualquer ação (upload,
download, preview, rename) acorda a fila na hora.

TeleVault hoje: `TransferScheduler.kick()/rekick()` já faz isso em parte.

Proposta: revisar os pontos que ainda dependem de varredura periódica (resume de backup, publish
outbox) e acordá-los por evento.

### 4. Previews separados em explícito e especulativo

O TCloud tem duas filas: o que o usuário pediu e o prefetch. Ação do usuário promove o especulativo
na hora; prefetch só roda ocioso; ao minimizar, prefetch para; após 60 s oculto, o cache de RAM
encolhe.

TeleVault hoje: `ThumbnailMemoryCache` + `ThumbnailStore` sem prioridade nem reação a foco.

Proposta: duas filas no `ThumbnailStore`, `LocalAppVisibility`/`WindowState` no desktop e
`Lifecycle` no Android, e redução do cache em segundo plano.

### 5. Reconhecimento facial local e busca por pessoa — mobile

O TCloud Mobile detecta rostos no aparelho, agrupa por pessoa e permite buscar “fotos da Ana”.

TeleVault hoje: nada.

Proposta: ML Kit Face Detection no Android, agrupamento por embedding local, tabela `people` +
`face_embeddings` no Room. Não sai do aparelho, então não conflita com o cofre.

### 6. Digitalização de documentos — mobile

O TCloud Mobile tem scanner com recorte e melhoria.

TeleVault hoje: só upload de arquivos existentes.

Proposta: `CameraX` + ML Kit Document Scanner, gerando PDF e enviando pelo mesmo pipeline de
upload.

### 7. Diagnóstico empacotado (ZIP) com testes por área

O TCloud exporta um ZIP com versão, canal do updater, host do endpoint e resultados de “testes
profundos” por área (armazenamento, sincronização, atualizador), sem dados pessoais.

TeleVault hoje: `DebugLogRecorder` grava log e compartilha texto.

Proposta: `DiagnosticsReport` que junta versão, drive ativo, contagens, estado do banco e resultado
de checagens rápidas (conexão, permissões, espaço, tópicos) em um ZIP com `report.json` + log.

### 8. Manifesto/versão verificados no CI

O TCloud tem `scripts/check-mobile-manifest.mjs`, que falha quando o manifesto do updater fica atrás
do `pubspec.yaml`.

TeleVault hoje: nada impede publicar 1.6.3 sem release, nem o contrário.

Proposta: `scripts/check-version-sync.ps1`, comparando `libs.versions.toml` com
`releases/latest` e com a tag do commit. Já incluído neste repositório.

### 9. Cobertura mínima no CI

O TCloud roda `flutter test --coverage` com piso verificado por script.

TeleVault hoje: `:shared:desktopTest` roda, sem piso nem cobertura.

Proposta: Kover no `:shared` com piso inicial conservador e relatório no workflow.

### 10. Logger com captura global de erros

O TCloud instala `FlutterError.onError`, `PlatformDispatcher.onError` e `ErrorWidget`, além de um
buffer circular, e troca 24 `catch` silenciosos por log com escopo.

TeleVault hoje: `SafeLog` + `DebugLogRecorder`, mas sem handler global de exceção não tratada.

Proposta: `Thread.setDefaultUncaughtExceptionHandler` no desktop e
`Thread.setDefaultUncaughtExceptionHandler` no Android gravando no mesmo buffer, para o diagnóstico
ZIP pegar crash.

### 11. Metadados de release assinados

O TCloud gera `latest.json`, `.sig` e SHA-256, e exige Authenticode + assinatura do updater para
publicar.

TeleVault hoje: APK/EXE sem checksum publicado.

Proposta: `SHA256SUMS.txt` por release no workflow e verificação no `UpdateDialog`.

## Ordem sugerida para o TeleVault

1. `check-version-sync.ps1` (feito aqui).
2. Diagnóstico ZIP com checagens por área.
3. Previews com prioridade e pausa em segundo plano.
4. SHA-256 por artefato na release.
5. Cobertura mínima do `:shared` no CI.
6. Reconhecimento facial local (mobile).
7. Digitalização de documentos (mobile).
8. Unidade no Explorer via CFAPI (desktop, projeto à parte).
