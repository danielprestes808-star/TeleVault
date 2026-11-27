# TeleVault — roadmap

O que já foi feito nesta rodada e o que faz sentido em seguida, em ordem de impacto.

## Feito nesta rodada

### 1. Login só com QR code

- O app agora carrega um `api_id`/`api_hash` próprios (`TelegramApiDefaults`), então o usuário
  nunca precisa visitar o my.telegram.org. Quem quiser usar as próprias credenciais ainda pode:
  qualquer par salvo tem prioridade sobre o embutido.
- O onboarding começa direto no QR code: `Get started` → QR na tela. O número de telefone ficou a
  um toque de distância ("usar número de telefone"), junto com o cartão de proxy para redes
  bloqueadas.
- A tela de credenciais de API saiu do fluxo (`OnboardingStep.API_CREDENTIALS` está aposentada e
  mantida só para não desalinhar passos antigos).
- `startFromStoredCredentials()` cai nas credenciais embutidas quando não há nada salvo, e continua
  falhando quando existem credenciais salvas que não podem ser decifradas (keystore perdido).

### 2. Backup da galeria no celular, no nível do Drive

- `StandardBackupFolder` ganhou pastas aninhadas e novas entradas: **Capturas de tela**,
  **WhatsApp Images**, **WhatsApp Video** e **Telegram**.
- Como a tela de Backup em Ajustes já lista `StandardBackupFolder.entries`, os novos itens
  aparecem automaticamente como interruptores de um toque.
- O onboarding ganhou **"Todas as pastas de fotos e vídeos"**, que liga DCIM, Capturas de tela,
  Imagens, Filmes, WhatsApp e Telegram de uma vez.
- O watcher de MediaStore já reage a fotos e vídeos novos em qualquer pasta, então o backup
  instantâneo cobre as pastas novas sem mudança extra.

### 3. Nome

- Nome de exibição, título do canal, pasta de downloads, empacotamento do desktop, site e README
  passaram a **TeleVault** (`AppBrand.NAME`).
- Compatibilidade preservada: o app continua reconhecendo canais e pastas com o nome antigo
  (`AppBrand.LEGACY_NAMES`), e a busca de canais procura pelos dois nomes.
- Identificadores internos ficaram como estavam de propósito: `com.drdisagree.teledrive`, o arquivo
  do banco Room, o diretório de dados do desktop e o `bundleID`/`upgradeUuid` do instalador. Mudar
  isso órfã tudo que já está instalado.

### 4. QR code legível pela câmera

- O QR estava em 80% da largura, sem teto, e com só 1 módulo de margem branca. Numa tela pequena
  ficava grande demais para a câmera enquadrar e, sem a margem de 4 módulos que a especificação
  pede, muitos leitores recusavam.
- Agora: 60% da largura com teto de **220 dp**, margem branca de **4 módulos** e padding menor. O
  código continua nítido (`FilterQuality.None`, 512 px de bitmap).

### 5. Home com a busca do Drive

- A Home ganhou a barra de pesquisa no topo, como no Drive, levando direto para a busca global em
  vez de exigir Arquivos → ícone de busca.
- O resto da navegação já era próxima do Drive: abas na barra inferior, breadcrumbs, FAB com
  *enviar arquivos / enviar pasta / nova nota*, alternância grade/lista e ordenação.

## Backup da galeria por álbum (feito)

Cada álbum da galeria do celular vira uma pasta no drive — e, em drive fórum, um tópico. O álbum
inteiro sobe na primeira varredura e as seguintes só acrescentam mídia nova:

1. **`MediaAlbumSource`** (contrato no `shared`, implementação `MediaStoreAlbumSource` no Android)
   lê `MediaStore.Images` e `MediaStore.Video` agrupando por `BUCKET_DISPLAY_NAME`, que é o nome do
   álbum mostrado na galeria.
2. **Identidade = URI de conteúdo**: o `localPath` do item é
   `content://media/external/images/media/<id>`, então `backup_records` reconhece a mesma foto mesmo
   se ela for renomeada ou movida de pasta. Sem duplicata, sem reenvio.
3. **`LocalFileAccess`**: o upload precisa de bytes em disco, então `ContentUriLocalFileAccess`
   copia o stream para `cache/media-staging` e apaga a cópia no fim da transferência. O desktop usa
   `PlainLocalFileAccess`, que devolve o próprio caminho.
4. **Só quando faz sentido**: o backup por álbum entra quando alguma pasta escolhida está sob
   `DCIM`, `Pictures` ou `Movies`, para um drive que só guarda documentos não puxar a galeria toda.
5. **Sempre atualizado**: `MediaStoreWatcher` reage a mídia nova com o app aberto e o
   `ScheduledBackupWorker` cobre o fundo; os dois chamam `startBackup`, que agora também varre
   álbuns.

## Pastas como tópicos do Telegram (feito para drives novos)
Um único grupo, cada pasta de raiz virando um **tópico**. Implementado assim:

1. **Drive novo nasce fórum.** `ensureStorageChat`/`createStorageChannel` criam
   `CreateNewSupergroupChat(title, isForum = true, isChannel = false, marker, ...)`. A descoberta e a
   validação deixaram de exigir `isChannel`, então canais antigos continuam sendo encontrados pelo
   marcador `#teledrive-storage` e apenas ficam sem tópicos.
2. **API de tópicos no `TelegramClient`**: `isForum`, `listForumTopics`, `createForumTopic`,
   `editForumTopic`, `deleteForumTopic` e `topicId` opcional em `uploadDocument`. Android
   (`org.drinkless.tdlib`) e desktop (`it.tdlight.jni`) usam `MessageTopicForum` no `SendMessage`.
3. **Pasta = tópico na raiz**: `createFolder` cria o tópico quando `parentId == null` e o drive é
   fórum; `renameFolder` renomeia o tópico; `moveFolder` cria ou apaga o tópico conforme a pasta
   entra ou sai da raiz. Falha de tópico nunca derruba a operação de pasta.
4. **Índice**: coluna `topicId` em `folders` (Room 17 → 18, `MIGRATION_17_18`) e campo `tp` no
   `RemoteFolderEntry`, então um reindex restaura o vínculo pasta ↔ tópico. `RemoteDocument`
   carrega `topicId` e o sync resolve a pasta por tópico quando o manifesto perdeu o `folderId`.
5. **Upload**: `TransferExecutor` envia com o tópico da pasta, então o arquivo aparece no tópico
   certo dentro do grupo.
6. **Diagnóstico e recuperação**: Ajustes → Drives mostra "Tópicos ativos" ou "Sem tópicos: este é
   um drive de canal antigo" por drive, e todo sync faz backfill dos tópicos que faltarem nas
   pastas de raiz (adota por nome em vez de duplicar). Falha de tópico agora vai para o log
   (`SafeLog`), em vez de sumir.

Continua pendente, se quiser fechar a paridade: subpastas como tópicos aninhados (a API do Telegram
não aninha tópicos, então o limite é um nível) e apagar o tópico quando a pasta vai para a lixeira.

## Sugestões para as próximas rodadas

### Curto prazo (barato, alto impacto)

1. **Ajustes → Credenciais de API** (avançado): campo opcional para colar `api_id`/`api_hash`
   próprios, com reinício da sessão. A base já existe (`setTelegramCredentials`).
2. **Backup por álbum**: escolher álbuns específicos em vez de pastas inteiras, com contagem de
   itens pendentes por álbum.
3. **Progresso do primeiro backup na home**: "1.234 de 5.678 fotos" com botão de pausar, em vez do
   card genérico de transferências.
4. **Regras de rede por tipo**: fotos no celular, vídeos só no Wi-Fi e carregando.
5. **Relatório de backup**: ao final, quantos arquivos subiram, quantos foram ignorados por
   tamanho/exclusão e por quê.

### Médio prazo (paridade real com o Drive)

6. **Link de compartilhamento**: `GetMessageLink` para gerar o link da mensagem e um aviso claro de
   que só membros do canal abrem. Compartilhamento público de verdade exigiria um canal público ou
   um bot intermediário — decisão de produto, não de código.
7. **Histórico de versões**: o app já usa `editDocument`; guardar a versão anterior como mensagem
   extra permite "restaurar versão" igual ao Drive.
8. **Acesso offline por pasta**: hoje é por arquivo (`MakeAvailableOfflineUseCase`); estender para
   pasta com fila e limite de espaço.
9. **Pastas inteligentes**: "Recentes", "Compartilhados comigo" (mensagens de outros membros do
   canal), "Por tipo" e "Grandes arquivos".
10. **Sincronização bidirecional no desktop**: uma pasta local espelhada, como o Drive para
    desktop, com detecção de conflito por data.
11. **Cota e projeção**: o card de armazenamento já existe; acrescentar projeção "com esse ritmo de
    backup, sua cota dura X meses" usando os limites do Telegram Premium.
12. **Lixeira com retenção configurável por pasta** e restauração em lote.

### Longo prazo (diferenciais)

13. **Criptografia por pasta** com chave derivada da passphrase, em vez de uma chave global.
14. **Compartilhamento entre drives**: copiar documento entre canais (`copyDocument`) com
    deduplicação por hash.
15. **Backup de conversas**: exportar histórico de um chat para o drive, com índice pesquisável.
16. **Modo família**: vários usuários no mesmo canal com papéis (leitor, colaborador, dono).
17. **Widget e atalhos**: "Backup agora", "Enviar para o drive", "Abrir recentes".
18. **Testes de contrato do TDLib**: suíte que rode contra um TDLib fake para cobrir QR, código,
    senha e 2FA sem tocar na rede.

## Verificação

Compilações executadas após as mudanças:

- `:shared:compileKotlinDesktop`
- `:shared:desktopTest`
- `:ui:compileKotlinDesktop`
- `:android:compileDebugKotlin`
- `:desktop:compileKotlin`

## Próximas implementações sugeridas

### Funções

1. **Interruptor por álbum**: guardar os álbuns excluídos por drive e pular no scan, para quem não
   quer o álbum "Screenshots" no cofre.
2. **Backup só em Wi-Fi/carregando por álbum**: hoje é global; por álbum evita subir vídeo grande no
   4G.
3. **Progresso do primeiro backup**: barra com bytes totais e ETA na tela inicial, em vez de só a
   contagem de arquivos.
4. **Histórico de versões**: `editDocument` no Telegram guarda versões do mesmo arquivo; permite
   "restaurar versão anterior" para documentos.
5. **Link de compartilhamento**: `getMessageLink` para gerar link público por arquivo.
6. **Offline por pasta**: marcar uma pasta para manter cópia local e sincronizar como o Drive.
7. **Deduplicação por hash entre drives**: ao trocar de drive, adotar o upload existente em vez de
   subir de novo.

### Interface

8. **Tela de álbuns com capa**: grade com a primeira foto de cada álbum, contagem e estado do
   backup, no lugar da lista de texto em Ajustes.
9. **Barra de progresso por álbum** durante o backup, com pausa individual.
10. **Estado vazio do drive** com o mesmo desenho do Drive ("arraste arquivos para cá", botão
    "Enviar").
11. **Seletor de conta/drive no topo** (avatar + nome) em vez de esconder em Ajustes → Canais.
12. **Busca com filtros por tipo** (fotos, vídeos, documentos) reaproveitando a barra que já existe.
13. **Tema com cores do Drive** (azul/branco) como opção de aparência, além do dinâmico.

