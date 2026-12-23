# Módulo `iped-bfac`

> **Cliente do BFAC (Banco Federal de Arquivos Conhecidos).** Diálogo Swing da UI legada que envia ao backend BFAC os hashes (e, opcionalmente, o conteúdo) dos itens de bookmarks escolhidos de um caso aberto. Módulo vindo do **upstream** (sepinf-inc/IPED, criado em 2025-12-26, trazido pelo merge de 2026-11-28). O fork só mudou o `pom.xml` no merge: versões de plugins do toolchain Java 21 e gson 2.13.1.

## 1. Propósito

- Logar no backend BFAC, escolher uma submissão (nova ou aberta) e uma categoria, selecionar bookmarks do caso e enviar os hashes dos itens (MD5, SHA-1, SHA-256), com upload opcional do conteúdo em segmentos.
- Sincronizar em segundo plano com o backend: validação da sessão, categorias e submissões abertas (`BfacBackendSync`).
- Na **UI Swing legada**, o diálogo Swing deste módulo. Na **GUI RCP**, desde o T114 da feature 004 (no código desde 2026-12-20; decisão do usuário de 2026-12-12, opção (a′)), o porte SWT/JFace do diálogo e do envio, que reaproveita **sem mudança** a camada de cliente deste módulo (ver §6).

## 2. Estrutura

```
iped-bfac/
├── pom.xml
└── src/main/java/iped/bfac/
    ├── BfacDialog.java            # JDialog singleton (getInstance(JFrame)); verifica se o servidor responde antes de abrir
    ├── BfacBackendSync.java       # SwingWorkers: sessão, categorias, submissões abertas
    ├── SubmissionWorker.java      # SwingWorker do envio: coleta itens dos bookmarks (IPEDSearcher "*:*" + filtro), envia hashes, dispara uploads
    ├── FileUploadTask.java        # Callable: upload de um item em segmentos (pool com maxConcurrentUploads)
    ├── FileUploadResult.java
    ├── api/                       # BfacApiClient (HTTP + JSON) e DTOs: Category, FileHashInfo, FileUploadStatus,
    │                              #   LoginResult, PaginationResult, SendHashResult, Submission, SubmissionResult, ValidationResult
    ├── config/BfacConfig.java     # credenciais/config do usuário em ~/.bfac/ (credentials.json, config.json)
    ├── service/BfacSubmissionService.java  # orquestra UI, dados do caso e API
    ├── ui/                        # LoginPanel, SubmissionPanel, BookmarkSelectionPanel, UploadProgressPanel, BookmarkColorIcon
    └── localization/Messages.java # bundle externo "iped-bfac-messages"
```

Não há `src/test`.

## 3. Como é aberto

- `iped.app.ui.MenuClass` (o `JPopupMenu` de contexto da tabela de resultados e da árvore) só adiciona o item `MenuClass.OpenBfacClient` se `BFACClientConfig.isEnabled()`; `MenuListener` abre `BfacDialog.getInstance(App.get())`, passa `App.get().appCase` (`setIPEDSource`) e o `BookmarkSet` (`setBookmarks`) e chama `showDialog()`.
- Lê o caso pelas interfaces de `iped-api` (`IIPEDSource`, `IItem`, `IItemId`, `IMultiBookmarks`) e por `iped.engine.data.IPEDMultiSource`/`iped.engine.search.IPEDSearcher`. Hashes vêm de `item.getExtraAttribute("md5" | "sha-1" | "sha-256")` (SHA-1 cai para `item.getHash()`); o conteúdo, de `item.getBufferedInputStream()`.
- Na GUI RCP (T114 da 004): o mesmo item `MenuClass.OpenBfacClient`, no menu de contexto da tabela de resultados e da galeria (`iped.rcp.views.ResultMenu`), antes de "Gerar relatório indexado", só com caso aberto e `enableBFACClient` ligado, abre o `iped.rcp.views.bfac.BfacDialog` (§6).

## 4. Configuração

- **`conf/BFACConfig.txt`** (fonte: `iped-app/resources/config/conf/BFACConfig.txt`), lido por `iped.engine.config.BFACClientConfig` (registrado em `Configuration.loadConfigurables`):
  - `enableBFACClient` — default **`true`** (o item de menu aparece por padrão);
  - `baseUrl` — default `https://10.61.86.109:443/` (endereço de rede interna);
  - `maxConcurrentUploads` — uploads paralelos.
- **`~/.bfac/`** (`BfacConfig`): `credentials.json` (token de acesso) e `config.json`, a mesma pasta do `bfac_cli_frontend`, para compartilhar o login entre os dois clientes. O `BfacConfig` lê o `user.home` uma vez, no construtor da instância única do processo, e cria a pasta ali. Os harnesses de teste da GUI RCP passam `-Diped.rcp.bfac.home=<target>/bfac-home`: o `iped.rcp.core.bfac.BfacHome` cria a instância com o `user.home` apontado para essa pasta só durante a chamada, e nenhum teste lê ou grava o `~/.bfac` do usuário.
- **Localização**: `iped-app/resources/localization/iped-bfac-messages{,_de_DE,_es_AR,_fr_FR,_it_IT,_pt_BR}.properties`, carregados por `iped.localization.Messages.getExternalBundle("iped-bfac-messages", LocaleResolver.getLocale())`. Chave nova vai em todos os catálogos.

## 5. Build e dependências

- Ordem no reactor: `iped-engine` → `iped-graph-server` → **`iped-bfac`** → `iped-app`. O `iped-app` depende dele direto, e o release leva `lib/iped-bfac-<versão>.jar`.
- Dependências: `iped-api`, `iped-utils`, `iped-engine` (`${project.version}`); `org.apache.httpcomponents.client5:httpclient5` 5.6.3; `com.google.code.gson:gson` 2.13.1; `junit` (test).
- A gson 2.13.1 é a mesma do `iped-parsers-impl`. Como o `iped-app` depende deste módulo direto, esta declaração vence a mediação *nearest-wins* e define a gson de todo o `lib/`. Não a rebaixe (o upstream declarava 2.10.1).
- O `httpclient5` está declarado, mas o código usa o `java.net.http.HttpClient` do JDK (o `dependency:analyze` o aponta como não usado).
- Plugins com as versões do toolchain Java 21 (compiler 3.13.0, surefire 3.5.4), como nos outros módulos.

## 6. Consumo pela GUI RCP (`iped-rcp`)

- O wrapper `iped.rcp.libs` depende explicitamente do `iped-engine`, do `iped-geo` e deste módulo desde o T144 da 004 (2026-12-20; o wrapper não embute mais o `iped-app`, por cuja árvore, a do jar `classes`, este módulo chegava antes), com o httpclient5/httpcore5 e a gson, e exporta `iped.*;x-internal:=true`: `iped.bfac.*` está **embutido e exportado** no class space da RCP.
- **Porte (T114 da feature 004; decisão do usuário de 2026-12-12, opção (a′); no código desde 2026-12-20)**: o diálogo e o envio viraram SWT/JFace nos bundles da RCP, sem o singleton `App`:
  - `iped.rcp.views.bfac.BfacDialog` (janela JFace não modal, única no processo como o `JDialog` legado) com as páginas `BfacLoginPage`, `BfacSubmissionPage` (os bookmarks do caso com o ícone da cor, o cabeçalho da coluna de seleção marcando todos) e `BfacProgressPage`; a checagem de alcance com o diálogo "Conectando" cancelável, a sessão guardada validada em segundo plano e as cargas de categorias e submissões abertas (o `BfacBackendSync` legado, como Jobs da janela);
  - `iped.rcp.core.bfac.BfacSubmissionJob` (porte sem toolkit do `SubmissionWorker`: lotes de 50 hashes, os arquivos pequenos num pedido em lote e os demais em segmentos, em paralelo pelo `maxConcurrentUploads`, token renovado antes dos uploads e a cada 12 h, volta ao login no 401, cancelamento — com as diferenças da DV-143, aprovada pelo usuário em 2026-12-22: o log termina com "Operação cancelada pelo usuário.", e não com o `ERROR: null` do `done()` legado, e o "Cancelar" se desabilita no primeiro clique. O "Fechar" se habilita quando o envio para, nas duas UIs: no Java 21 do release, o `SwingWorker` só chama o `done()` quando o trabalho de fundo termina (no Java 11 do upstream, já no cancelamento); até lá o "Cancelar" legado segue clicável, e um segundo clique volta à tela anterior com arquivos ainda sendo enviados);
  - o item "Open BFAC Client" (`MenuClass.OpenBfacClient`) no menu de contexto da tabela de resultados e da galeria, posto e tirado a cada abertura do menu pelo `iped.rcp.core.bfac.BfacClientSettings` (que lê só o `BFACClientConfig` do engine, nenhuma classe deste módulo: só a janela carrega o cliente);
  - a pergunta de saída com envio em andamento (`iped.rcp.app.ExitConfirmation`, porte do `confirmApplicationClose`): no File ▸ Exit (`QuitHandler`) e ao fechar a janela principal (`IWindowCloseHandler`).
- Reaproveita **sem mudança** a camada de cliente deste módulo, que não usa toolkit: `BfacApiClient` e DTOs (`api/`), `BfacConfig` (pelo `iped.rcp.core.bfac.BfacHome`), `FileUploadTask`, `FileUploadResult` e `Messages` (os textos da RCP vêm dos catálogos `iped-bfac-messages*`). As classes Swing (`BfacDialog`, `BfacBackendSync`, `SubmissionWorker`, `ui/**`) ficam embutidas e dormentes no `iped.rcp.libs`, e a guarda de toolkit da RCP (`RcpToolkitFreeBytecodeTest`, T121) nega referências a elas. Este módulo não muda (FR-028): não foram escolhidas a verificação do certificado e do nome do servidor no fork ((b′)), que mudaria a camada HTTP, nem a RCP sem o cliente ((c)).
- Testes do lado da RCP (este módulo segue sem `src/test`): o unitário de paridade `iped.rcp.core.bfac.BfacSubmissionJobTest` e o SWTBot `BfacClientTest`, contra um backend falso no loopback (`FakeBfacServer`, com todos os endpoints que o `BfacApiClient` chama), e o `BfacMenuClientFreeTest`, que confere que o caminho do menu não referencia classe deste módulo. Uma mudança no `SubmissionWorker`, no `BfacDialog`, no `BfacBackendSync` ou em `ui/**` pede porte manual na RCP (livro-razão do R4 da 004).

## 7. ⚠️ Cuidados

- `BfacApiClient` aceita **qualquer certificado TLS** (trust manager que não valida nada, pensado para backend com certificado autoassinado), e o inicializador estático da classe define `jdk.internal.httpclient.disableHostnameVerification=true` (`BfacApiClient.java:45-48`): carregada a classe, todo `java.net.http.HttpClient` da JVM deixa de conferir o nome do servidor — na UI Swing e, com o porte do T114, também na JVM da GUI RCP (achado U2 do T114, aceito com a (a′)). Não reaproveite esse `HttpClient` em outras integrações. O JDK lê a property uma vez, quando a pilha do `java.net.http` é inicializada (`jdk.internal.net.http.common.Utils`, campo estático): na JVM da GUI RCP o `MapTileServer` do mapa também usa o `java.net.http.HttpClient`, e, se ele buscou tiles antes da primeira abertura da janela BFAC, a property chega tarde — o nome do servidor passa a ser conferido também no cliente BFAC (o trust manager segue aceitando qualquer cadeia), e um servidor acessado por IP com certificado sem esse IP seria recusado. A UI Swing tem a mesma dependência da ordem: o `WebView` do mapa legado também busca por essa pilha (o `HTTP2Loader` do JavaFX 21). O T277 da 004 tira o mapa da RCP do `java.net.http`, sem mudar este módulo. A conferir na perna manual contra um servidor BFAC de teste (T058 da 004).
- O token fica em texto claro em `~/.bfac/credentials.json`, fora da pasta do caso.
- Não há testes automatizados neste módulo (o porte da RCP tem os seus, contra um backend falso, §6). Mudanças no fluxo de envio exigem teste manual contra um backend BFAC.

## 8. Checklist de PR

- [ ] Strings novas nos 6 catálogos `iped-bfac-messages*`.
- [ ] Trabalho de rede fora da EDT (`SwingWorker`/pool), atualizações de UI na EDT.
- [ ] Chave nova de `BFACConfig.txt` lida em `BFACClientConfig` (`iped-engine`) e documentada aqui.
- [ ] `mvn -pl iped-bfac -am package` e, se tocar a árvore de deps, conferir `lib/` (gson) no release.
- [ ] Mudou o `SubmissionWorker`, o `BfacDialog`, o `BfacBackendSync` ou `ui/**`? Porte manual na GUI RCP (`iped.rcp.core.bfac`, `iped.rcp.views.bfac`; livro-razão do R4 da 004).
