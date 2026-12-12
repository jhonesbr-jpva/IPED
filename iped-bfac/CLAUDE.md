# Módulo `iped-bfac`

> **Cliente do BFAC (Banco Federal de Arquivos Conhecidos).** Diálogo Swing da UI legada que envia ao backend BFAC os hashes (e, opcionalmente, o conteúdo) dos itens de bookmarks escolhidos de um caso aberto. Módulo vindo do **upstream** (sepinf-inc/IPED, criado em 2025-12-26, trazido pelo merge de 2026-11-28). O fork só mudou o `pom.xml` no merge: versões de plugins do toolchain Java 21 e gson 2.13.1.

## 1. Propósito

- Logar no backend BFAC, escolher uma submissão (nova ou aberta) e uma categoria, selecionar bookmarks do caso e enviar os hashes dos itens (MD5, SHA-1, SHA-256), com upload opcional do conteúdo em segmentos.
- Sincronizar em segundo plano com o backend: validação da sessão, categorias e submissões abertas (`BfacBackendSync`).
- Só existe na **UI Swing legada**. A GUI RCP ainda **não** tem cliente BFAC; o porte para SWT/JFace, reusando a camada de cliente deste módulo, está planejado no T114 da feature 004 (decisão do usuário de 2026-12-12; ver §6).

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

## 4. Configuração

- **`conf/BFACConfig.txt`** (fonte: `iped-app/resources/config/conf/BFACConfig.txt`), lido por `iped.engine.config.BFACClientConfig` (registrado em `Configuration.loadConfigurables`):
  - `enableBFACClient` — default **`true`** (o item de menu aparece por padrão);
  - `baseUrl` — default `https://10.61.86.109:443/` (endereço de rede interna);
  - `maxConcurrentUploads` — uploads paralelos.
- **`~/.bfac/`** (`BfacConfig`): `credentials.json` (token de acesso) e `config.json`, a mesma pasta do `bfac_cli_frontend`, para compartilhar o login entre os dois clientes.
- **Localização**: `iped-app/resources/localization/iped-bfac-messages{,_de_DE,_es_AR,_fr_FR,_it_IT,_pt_BR}.properties`, carregados por `iped.localization.Messages.getExternalBundle("iped-bfac-messages", LocaleResolver.getLocale())`. Chave nova vai em todos os catálogos.

## 5. Build e dependências

- Ordem no reactor: `iped-engine` → `iped-graph-server` → **`iped-bfac`** → `iped-app`. O `iped-app` depende dele direto, e o release leva `lib/iped-bfac-<versão>.jar`.
- Dependências: `iped-api`, `iped-utils`, `iped-engine` (`${project.version}`); `org.apache.httpcomponents.client5:httpclient5` 5.6.3; `com.google.code.gson:gson` 2.13.1; `junit` (test).
- A gson 2.13.1 é a mesma do `iped-parsers-impl`. Como o `iped-app` depende deste módulo direto, esta declaração vence a mediação *nearest-wins* e define a gson de todo o `lib/`. Não a rebaixe (o upstream declarava 2.10.1).
- O `httpclient5` está declarado, mas o código usa o `java.net.http.HttpClient` do JDK (o `dependency:analyze` o aponta como não usado).
- Plugins com as versões do toolchain Java 21 (compiler 3.13.0, surefire 3.5.4), como nos outros módulos.

## 6. Consumo pela GUI RCP (`iped-rcp`)

- O wrapper `iped.rcp.libs` embute a árvore transitiva do `iped-engine` e do `iped-app` (`Embed-Transitive`) e exporta `iped.*;x-internal:=true`, então `iped.bfac.*` está **embutido e exportado** no class space da RCP.
- **Nenhum bundle da RCP o usa**: não há item de menu nem part BFAC. `BfacDialog` é um `JDialog` que espera um `JFrame` pai e o `App` legado. Portar o cliente para a RCP pede um handler/part próprio, em vez de reaproveitar o singleton `App`.
- **Porte planejado (T114 da feature 004; decisão do usuário de 2026-12-12, opção (a′))**: o diálogo vira SWT/JFace nos bundles da RCP — `iped.rcp.views.bfac` (diálogo e páginas de login, submissão e progresso) e `iped.rcp.core.bfac.BfacSubmissionJob` (Job sem toolkit no lugar do `SubmissionWorker`) —, com o item "Open BFAC Client" (`MenuClass.OpenBfacClient`) no menu de contexto da tabela de resultados quando o `enableBFACClient` está ligado e a confirmação de saída com upload em andamento (`IWindowCloseHandler` e File ▸ Exit), sem o singleton `App`. Reaproveita **sem mudança** a camada de cliente deste módulo, que não usa toolkit: `BfacApiClient` e DTOs (`api/`), `BfacConfig`, `FileUploadTask`, `FileUploadResult` e `Messages`. As classes Swing (`BfacDialog`, `BfacBackendSync`, `SubmissionWorker`, `ui/**`) ficam embutidas e dormentes no `iped.rcp.libs`, e a guarda de toolkit da RCP (`RcpToolkitFreeBytecodeTest`, T121) nega referências a elas. Este módulo não muda (FR-028): não foram escolhidas a verificação do certificado e do nome do servidor no fork ((b′)), que mudaria a camada HTTP, nem a RCP sem o cliente ((c)).

## 7. ⚠️ Cuidados

- `BfacApiClient` aceita **qualquer certificado TLS** (trust manager que não valida nada, pensado para backend com certificado autoassinado), e o inicializador estático da classe define `jdk.internal.httpclient.disableHostnameVerification=true` (`BfacApiClient.java:45-48`): carregada a classe, todo `java.net.http.HttpClient` da JVM deixa de conferir o nome do servidor — na UI Swing e, com o porte do T114, também na JVM da GUI RCP (achado U2 do T114). Não reaproveite esse `HttpClient` em outras integrações.
- O token fica em texto claro em `~/.bfac/credentials.json`, fora da pasta do caso.
- Não há testes automatizados. Mudanças no fluxo de envio exigem teste manual contra um backend BFAC.

## 8. Checklist de PR

- [ ] Strings novas nos 6 catálogos `iped-bfac-messages*`.
- [ ] Trabalho de rede fora da EDT (`SwingWorker`/pool), atualizações de UI na EDT.
- [ ] Chave nova de `BFACConfig.txt` lida em `BFACClientConfig` (`iped-engine`) e documentada aqui.
- [ ] `mvn -pl iped-bfac -am package` e, se tocar a árvore de deps, conferir `lib/` (gson) no release.
