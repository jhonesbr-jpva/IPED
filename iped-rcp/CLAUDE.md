# Módulo `iped-rcp`

> **Nova GUI do IPED em Eclipse RCP (e4 puro)**. Reactor **Tycho** dedicado que substitui — por *cut-over total* — todas as superfícies gráficas Swing/JavaFX do IPED (UI de análise, janela de progresso, splash, diálogos do inicializador) por uma aplicação **Eclipse 4 sobre SWT/JFace/OSGi**, com widgets nativos do SO. Feature base **004-rcp-gui-migration** — ver [specs/004-rcp-gui-migration/plan.md](../specs/004-rcp-gui-migration/plan.md), `research.md` (decisões R1–R14), `data-model.md`, `contracts/` e `parity-inventory.md`.
>
> A feature **005-case-creation-wizard** estende esta GUI com **criação/abertura de casos** (menu File com New/Open Case e Recent Cases, wizard que lança o `Bootstrap` out-of-process) e **editor de perfis completo** — bundle de UI `iped.rcp.casecreation` (§11.1) + serviços `processing/` e `profiles/` no `iped.rcp.core` (§6). Ver [specs/005-case-creation-wizard/plan.md](../specs/005-case-creation-wizard/plan.md).

## 1. Propósito e estratégia

- Reescrever **apenas a camada de apresentação**. O engine (`iped-engine`, Lucene 9.2, Tika 2.4, Sleuthkit) roda **inalterado** dentro de um bundle wrapper.
- **Paridade funcional completa** contra inventário congelado (SC-001), em **Windows x64** (JRE embarcada) e **Linux x64/GTK** (Java do sistema). macOS: só **alvo de produto** (aarch64), sem meta de paridade (§13).
- Shell, árvores, tabela de resultados, galeria, filtros, busca e bookmarks reescritos em **SWT/JFace nativo**.
- Os **viewers de conteúdo existentes** (`iped-viewers`: PDF, imagem, e-mail, hex, Office…) e as **views especializadas** (mapa, grafo, timeline) são **preservados** e hospedados via bridge `SWT_AWT` — divergência contida fora da camada de apresentação (FR-028, ou seja: nenhum viewer é reescrito).
- **API de extensão provisória** (`iped.rcp.api`) permite contribuir parts de terceiros sem fork.
- Evidência **somente leitura** (FR-004); escritas permitidas: bookmarks (formato atual, FR-005), filtros salvos e preferências de UI.

> ⚠️ **Não é** um módulo Maven comum: é um reactor **Tycho** com perfil próprio. As outras UIs (`iped-app/ui`, `graph/`, `timelinegraph/`, `BootstrapUI`/`AppMain`, DockingFrames) permanecem no repositório **até o release de cut-over**, servindo como fonte das lógicas a portar e referência do inventário de paridade.

**Estado (revisado em 2026-11-29, HEAD `f6a70836f`)**: feature 004 com 83/90 tarefas concluídas — abertas **T055–T061** (mídia read-only/instâncias concorrentes, desempenho SC-002/003/004, soak de 8 h, **gate de paridade SC-001** T058, **cut-over** T059, documentação/ReleaseNotes T060, validação final T061). Feature 005 com 36/36: Recent Cases (T018–T023), teste de equivalência headless (T012), abertura near-live após o New Case (T015) e SWTBot (T017/T031) foram fechados em 2026-11-29, depois de duas rodadas de revisão/correção, com a suíte completa verde em `f6a70836f` (§12.1); a T032 foi re-escopada e concluída como guarda só na UI (plano-B descartado, zero mudança no engine; §11.1). O que sobrou das revisões está em §4.3. Fonte: `specs/00{4,5}-*/tasks.md`. Até o cut-over o build **default** continua entregando a UI Swing; a RCP só entra com `-P rcp`.

## 2. Estrutura do reactor

```text
iped-rcp/                                  # reactor Tycho (perfil -P rcp no pom raiz)
├── pom.xml                                # parent Tycho; versão 4.4.0-SNAPSHOT em lockstep com o raiz
├── target-platform/
│   └── iped-rcp.target                    # Eclipse Platform 4.32 + Nebula Gallery/NatTable + SWTBot (p2 pinado)
├── bundles/
│   ├── iped.rcp.libs/                     # WRAPPER: iped-engine + iped-app(classes) + deps num único class space
│   ├── iped.rcp.sleuthkit/                # HOST bundle do org.sleuthkit.datamodel (jar wrapped; sem fragment nativo)
│   ├── iped.rcp.api/                      # API de extensão PROVISÓRIA (serviços, tópicos de evento, âncoras)
│   ├── iped.rcp.core/                     # sessão de caso, serviços headless (DS), i18n, eventos, modelos de árvore
│   ├── iped.rcp.views/                    # parts SWT: resultados, galeria, árvores, metadados, filtros, busca, bookmarks
│   ├── iped.rcp.casecreation/             # menu File: New/Open Case (wizard out-of-process) + editor de perfis (feature 005)
│   ├── iped.rcp.viewers/                  # hosts SWT_AWT dos viewers de conteúdo existentes
│   ├── iped.rcp.specialized/              # parts bridgeadas: mapa, grafo, timeline
│   ├── iped.rcp.progress/                 # janela de progresso SWT standalone (PLAIN JAR, roda na JVM de processamento)
│   └── iped.rcp.app/                      # Application.e4xmi, LifeCycle, splash, temas, scale, drop-ins, produto
├── features/
│   └── iped.rcp.feature/                  # agrupa os 9 bundles de produção
├── products/
│   └── iped.rcp.product/                  # iped-ui.product (.product) + p2-director (win64 + linux64 + macOS aarch64)
├── samples/
│   └── iped.rcp.sample.view/              # extensão drop-in de exemplo (US6/SC-007) — NÃO entra na feature
└── tests/
    ├── iped.rcp.tests.swtbot/             # fluxos de UI (SWTBot, CI Linux/GTK via Xvfb)
    └── iped.rcp.tests.parity/             # harness headless de paridade sobre a API do engine
```

## 3. Pilha de tecnologia (específica do módulo)

| Camada | Stack |
|---|---|
| Plataforma UI | **Eclipse Platform 4.32** (release train 2024-06 — primeiro a exigir Java 21), e4/SWT/JFace/Equinox, EPL-2.0 |
| Aplicação | e4 **puro** (`org.eclipse.e4.ui.workbench.swt.E4Application`) — **sem** camada de compatibilidade `org.eclipse.ui` |
| Build | **Eclipse Tycho 4.0.10** (`tycho-maven-plugin`, `tycho-ds-plugin`, `target-platform-configuration`) |
| Galeria / tabelas | **Nebula Gallery 3.1.1** (widget virtual). Tabela de resultados = `Table` SWT `SWT.VIRTUAL`. **NatTable 2.4.0** está na target platform como fallback previsto, mas **nenhum bundle o consome** hoje |
| Serviços headless | **OSGi Declarative Services** (anotações DS; XML gerado pelo `tycho-ds-plugin`) |
| Bridge UI legada | **`SWT_AWT`** (Swing/JavaFX dentro de `Composite` SWT) |
| Testes UI | **SWTBot 4.2.0** (test-time only) + JUnit 5 + tycho-surefire |
| JRE de build | **Liberica Full 21** (JDK com JavaFX, apontado por `JAVA_HOME`) — JavaFX ainda necessário para os viewers bridgeados |
| Engine | `iped-engine` **inalterado**, embutido em `iped.rcp.libs` |

## 4. O bundle wrapper `iped.rcp.libs` (chave da arquitetura)

Empacota `iped-engine` + `iped-app` (classifier `classes`, p/ as views bridgeadas) + **toda a árvore de dependências não-OSGi** num **único class space OSGi** (research R3). Construído com o **Felix `maven-bundle-plugin`** (não Tycho) e consumido pelos bundles Tycho via `pomDependencies=consider`.

Instruções bnd relevantes (em [bundles/iped.rcp.libs/pom.xml](bundles/iped.rcp.libs/pom.xml)):
- `Embed-Dependency: *;scope=compile|runtime` + `Embed-Transitive` → engine roda no classpath plano de sempre (FR-028).
- `Import-Package: !*` → bundle autocontido; pacotes JDK vêm de *boot delegation*.
- `DynamicImport-Package: *` → engine usa reflection/SPI pesado (Tika, JNA, scripting).
- `Export-Package` cresce **sob demanda**, conforme as UI bundles consomem pacotes: hoje `iped.*`, `org.slf4j`, `org.apache.lucene.*`, `org.apache.tika.*`, `bibliothek.*` — todos `x-internal:=true`. **Não exporta mais `org.sleuthkit.datamodel`** (movido para `iped.rcp.sleuthkit`, §4.1); em troca exporta os pacotes que o datamodel toca em-processo: `org.sqlite`, `com.google.common.*`, `com.google.gson.*`, `com.mchange.v2.c3p0`, `com.zaxxer.sparsebits`, `org.apache.commons.lang3`, `org.joda.time`, `org.postgresql.util`.
- `Embed-Dependency: *;scope=compile|runtime;artifactId=!sleuthkit` → o jar do Sleuthkit **não** é mais embutido aqui.
- `_nouses:=true` e `_fixupmessages` silenciam warnings benignos de split-package (Lucene) e default-package (jars legados).

> ⚠️ **Cuidados**: jars assinados (ex.: BouncyCastle JCE) podem não funcionar embutidos — se aparecer, extrair como bundle wrapped separado. Ao precisar de um pacote do engine numa UI bundle, **adicione-o ao `Export-Package`** do wrapper (sempre `x-internal`), não crie novas dependências diretas.

### 4.1 Bundle host do Sleuthkit — `iped.rcp.sleuthkit`

Separado do wrapper para que `org.sleuthkit.datamodel` viva no seu próprio class space OSGi. Também construído com o **Felix `maven-bundle-plugin`** (consumido via `pomDependencies=consider`).

- Embute **só** `org.sleuthkit:sleuthkit` (o pom `install-file` não tem deps transitivas) e exporta `org.sleuthkit.*;x-internal:=true`. `Import-Package: !*` + `DynamicImport-Package: *`.
- **Sem fragment / `Bundle-NativeCode`**: o JNI do Sleuthkit roda **out-of-process** (`SleuthkitServer` = `java -cp <caso>/iped/lib/*`), e o `libtsk_jni` é auto-extraído do próprio jar pelo `org.sleuthkit.datamodel.LibraryUtils`. Um fragment nativo nunca seria acionado pelo framework OSGi aqui.
- **Uso in-process**: a UI de análise abre o `SleuthkitCase` (SQLite via `sqlite-jdbc`, **sem** JNI) para navegar a árvore TSK (`IPEDSource.openSleuthkitCase`). Esse caminho referencia sqlite/guava/gson/c3p0/joda/commons-lang3/sparsebits/postgresql — que ficam embutidos no `iped.rcp.libs` e são resolvidos aqui via dynamic import (cópia única; um único load nativo do sqlite).

### 4.2 Superfície de acoplamento com a engine (mapa atual)

Leia antes de mexer em qualquer coisa que cruze UI ↔ engine. Números do código de produção (`bundles/`): **98 classes `iped.*` distintas** importadas de 8 módulos — 48 de `iped-engine`, 14 de `iped-api`, 20 de `iped-viewers`, 6 de `iped-utils`, 5 de `iped-parsers`, 4 de `iped-app` e 1 de `iped-geo` — além de 18 classes Lucene, 2 Tika, 3 DeltaHex e DockingFrames.

**Fronteiras de processo (acoplamento por contrato, fraco):**
- **Criação de caso** → subprocesso `java -Djava.security.manager=allow -jar iped.jar <args>` (`ProcessingLaunchService`). O contrato é a **CLI do `Bootstrap`** (`BootstrapCommandBuilder`). Mudou flag na CLI → atualize o builder e o `BootstrapCommandBuilderTest`.
- **Progresso** → `iped.rcp.progress` roda **dentro da JVM de processamento** e é carregado por reflexão (`iped.app.processing.ui.SwtProgressBridge` → `ProgressWindow.open(UIPropertyListenerProvider)`). Ele consome os eventos `PropertyChange` do engine (`workers`, `update`, `mensagem`, `decodingDir`, `discoverEnded`) **e** estáticos internos: `Statistics.get()`, `Worker.runningTask`/`state`, `BaseCarveTask.getItensCarved()`, `ExportFileTask.getItensExtracted()`, `StandardParser.parsingErrors` e `ParsingTask.copyTimesPerParser`. É o mesmo acoplamento do `ProgressFrame` Swing, e **quebra em runtime, não em compilação do engine**. O botão "abrir análise" lança o produto `iped-ui` out-of-process (`AnalysisUiLauncher`).
- **Grafo** → o Neo4j roda out-of-process via Bolt (`iped-graph-server`). A UI só precisa apontar `Neo4jChildLauncher.NEO4J_LIB_DIR_PROPERTY` para `<caso>/iped/lib/neo4j`, o que o hook `LoadGraphDatabaseWorker.ensureNeo4jLibDir` faz (sob OSGi o jar do engine não está em `lib/`). **Sleuthkit JNI** também é out-of-process (`SleuthkitServer`).

**In-process (acoplamento forte, por tipo e por estado global):**
- **Class space único**: o `iped.rcp.libs` embute engine + `iped-app` (classes, **inclusive a UI Swing legada inteira**) + ~475 jars e exporta `iped.*` inteiro. O `x-internal` é só documental, então **não existe fronteira OSGi real** entre UI e engine. Qualquer bundle consegue importar qualquer classe.
- **`iped.rcp.api` é a única camada desacoplada**: expõe só JDK + records próprios (`ItemId`, `SelectionContext`). As implementações (`SearchService`, `ItemAccessService`, `BookmarkService`, `CaseSessionService`) traduzem para a engine.
- **A API interna do `iped.rcp.core` vaza tipos da engine**: `CaseSession.getSource()` → `IPEDMultiSource`, `ResultSet.result()` → `MultiSearchResult`, e `IItemId`/`IItem`/Lucene `Query` circulam entre bundles. As views constroem `IPEDSearcher`/`QueryBuilder`/`TermQuery` e leem `Document` + constantes `IndexItem.*` diretamente (`AuxTablesPart`, `CheckActions`, `FiltersPanelPart`, `MetadataPanelPart`, `RelatedItemsQueries`, `ExportActions`, `ReportWizard`, `ResultsTablePart`).
- **Classes do pipeline reaproveitadas na UI** (padrão herdado da UI Swing): `GalleryThumbProvider` instancia `ImageThumbTask` + `init(ConfigurationManager.get())`; `TextExtraction` instancia `ParsingTask` + `StandardParser` + `ParsingReader`; `RelatedItemsQueries` usa `HashTask.HASH`, `JumpListTask` e MIME types de parsers P2P. Mudanças internas dessas tasks afetam a GUI.
- **Estado global de processo**: abrir o caso chama `Configuration.getInstance().loadConfigurables(<caso>/iped, true)` **dentro do construtor do `IPEDSource`** (singleton `ConfigurationManager`). Também são globais o `PreviewRepositoryManager` (`configureReadOnly`), a pasta de localização do engine (`Messages.exportEngineLocalizationDir` → system property), `LocaleResolver.setLocale`, as system props do `ExternalImageConverter` (ImageMagick), o `java.class.path` (mutado para o JEP enxergar `<caso>/iped/lib`) e o `SleuthkitReader.sleuthCase` estático. **Consequência**: uma sessão por processo; trocar de caso = fechar e reabrir o mesmo singleton.
- **App Swing legado** (só `iped.rcp.specialized`): `LegacyApp.bind` popula `App.get().appCase`/`casesPathFile`. O `CachePersistance` da timeline lê `App.appCase` num **inicializador estático**, então a ordem de bind importa. Também:
  - um `IBookmarksController` mínimo é registrado;
  - `RcpLegacyProviders` implementa `IMultiSearchResultProvider`/`GUIProvider` (`FileDialog` com parent `App.get()`);
  - `MirrorResultsModel` + uma `JTable` oculta espelham a tabela de resultados;
  - `DefaultSingleCDockable` (DockingFrames) segue necessário pelo contrato `ResultSetViewer`.

  Seams adicionadas ao legado para isso: `IpedChartsPanel.GUIHost`, `IpedChartsPanel.ensureEventNamesPopulated()` e `LoadGraphDatabaseWorker.ensureNeo4jLibDir`.

> **Direção recomendada**: concentrar novos acessos à engine em serviços do `iped.rcp.core` (não em views), não ampliar o uso de `App`/DockingFrames e tratar o `Export-Package: iped.*` como dívida para depois do cut-over (T059), quando `iped-app/ui` sair do wrapper.

### 4.3 Lacunas conhecidas (verificadas no código em 2026-11-28; parte da 005 revista em 2026-11-29)

Estas lacunas não estão todas no `parity-inventory.md`. Avalie no gate SC-001 (T058).
- **Viewers de pré-visualização faltando**: `CADViewer`, `MsgViewer`, `HtmlLinkViewer` (chats com anexos), `AudioViewer`, `ReferencedFileViewer` e `LibreOfficeViewer` não estão registrados no `PreviewViewerPart` (§8), então Office, MSG, áudio, CAD e arquivos referenciados não têm pré-visualização na RCP.
- **Arquivo de view/preview ignorado**: o legado troca o conteúdo exibido pelo `viewItem` (`IndexItem.getItem(doc, case, true)` quando `getViewFile() != null || hasPreview()`, ex.: previews HTML de chats/relatórios gerados no processamento). Os parts da RCP sempre carregam o item bruto. O legado também realça locais de **faces similares** (`ImageViewer.HIGHLIGHT_LOCATION`), o que a RCP não faz.
- **`loadFile` na EDT** (§8): I/O síncrono dos viewers bloqueia a EDT. O legado chamava fora dela.
- **`Platform.setImplicitExit(false)`** só é chamado no construtor do `HtmlViewer`. Se outro consumidor JavaFX (ex.: WebView do mapa) subir antes e fechar, o toolkit FX pode encerrar. Considere chamar no boot da RCP.
- **Realce por faceta**: na UI Swing os termos de realce = query **∪** valores selecionados no painel de metadados para `Regex:*`, NER e `yara:match:*` (`UICaseSearchFilterListener` + `MetadataPanel.getHighlightTerms`). Na RCP vêm **só da query** (`SearchService.getHighlightTerms`), então o realce de matches YARA/regex pela faceta não existe.
- **Grupos de colunas**: o `ColumnsManager` legado agrupa campos (incl. grupo **YARA** `yara:*`, UFED, comunicação, EVTX…). O `ResultColumns` da RCP é uma lista plana (simplificação declarada no código). Nenhum código RCP referencia os campos `yara:*`.
- **Janela de progresso SWT não empacotada** em `release/ui/progress/` (§10).
- **Grafo**: "mostrar evidência" a partir de um nó usa o `FileProcessor` legado, que exige o `App` completo, e degrada para erro logado (`GraphPart`).
- **Timeline**: `RcpLegacyProviders.getSelectedBookmarks/Categories` retornam vazio, então não há séries por bookmark/categoria.

O que sobrou das duas rodadas de revisão da 005 (2026-11-29; mesma lista nas Notes de [specs/005-case-creation-wizard/tasks.md](../specs/005-case-creation-wizard/tasks.md)):
- **Near-live, filtros**: `BookmarkFilters.selection` e `ValueCountFilter`/`MetadataAggregator` guardam o source (e os ords) em que foram montados. Depois de um recarregamento leem um source substituído, que fecha um recarregamento depois. Como o `SearchJobs` só engole `SessionClosedException`, isso pode aparecer como ERROR "Filtered search failed".
- **Near-live, views bridgeadas**: `LegacyApp.bind` não refaz o `App.appCase` no `case/RELOADED`, então grafo e timeline podem seguir lendo o source substituído.
- **E/S de disco na UI thread** que sobrou: `ProfileManagerDialog`/`ProfileEditorDialog` (sonda `isWritable`, listagem e carga de `profiles/`) e `NearLiveOpenOffer.processingEndedMessage` (`processingLog`, só no caminho de falha).
- **Sem localização**: o erro de boot de um caso passado na linha de comando (o `LifeCycle` mostra a mensagem inglesa da `CaseOpenException`; `CaseOpenMessages.describe` resolveria) e o desfecho ERROR do `NearLiveOpenOffer` (`String.valueOf(waitError)`).
- **Falhas que só o `open()` detecta** (evidência ausente, erro de índice ou de engine, caminho que some entre a sonda e a abertura) ainda acontecem depois de o caso aberto ter sido fechado: é uma sessão por processo. A varredura da sonda numa árvore de pastas que não é caso não é cancelável.
- **Força dos testes**: o U9 (diálogos com o shell da janela como pai) não tem teste automático; a detecção de mutação multiprocesso do `RecentCasesStoreTest` é probabilística (~90 % por execução); o `NewCaseWizardTest.b_` falha numa máquina que perca a janela near-live (~8–11 s medidos).
- **O produto grava no caso aberto** (comportamento herdado da UI Swing): a timeline cria `iped/data/timecache/<md5 dos UUIDs das evidências>/` pelo `CachePersistance` legado, cuja thread de limpeza apaga as outras pastas de cache dali, e a aba de grafo sobe o Neo4j out-of-process sobre `iped/neo4j` (store, lock e logs) quando o grafo do caso está habilitado. Os testes não conseguem desfazer isso: rode a suíte SWTBot sobre uma cópia descartável do caso (§12.1).
- **Harness não isolado**: o SWTBot lê o `~/.iped` do desenvolvedor (filtros salvos, tema, escala).
- **Resíduo do V9**: a mensagem do `TitleAreaDialog` é cortada sem reticências; o texto completo aparece no hover (ToolTip do JFace).
- **Listagem inicial**: ao abrir ou trocar de caso nada é listado até rodar uma busca. O cenário 1 da US1 e o BU-04 do inventário ficam para o gate T058.

## 5. API de extensão provisória — `iped.rcp.api`

Único pacote que terceiros podem compilar contra (`Export-Package: iped.rcp.api;version="0.1.0"`). **Provisória**: pode mudar **sem ciclo de deprecação** até ser declarada estável (1–2 releases após o cut-over) — só então entra no regime do **Princípio I** da constituição. Contrato em [contracts/ui-extension-api.contract.md](../specs/004-rcp-gui-migration/contracts/ui-extension-api.contract.md).

| Tipo | Papel |
|---|---|
| `ICaseSessionService` | sessão de caso aberta (read-only sobre evidência). |
| `ISearchService` | `count(query)` / `search(query, offset, limit)` — mesma sintaxe da UI atual (FR-006). |
| `IItemAccessService` | acesso a `IItem`/metadados a partir de `ItemId`. |
| `IBookmarkService` | leitura/gravação de bookmarks (formato atual, FR-005). |
| `ItemId` | identificador estável `(sourceId, itemId)`. |
| `SelectionContext` | payload da seleção publicada no `ESelectionService` (chave `UiEventTopics.SELECTION_KEY`). |
| `ModelAnchors` | ids **estáveis** de `MPartStack` onde fragments de terceiros podem ancorar (`PART_STACK_CENTER/LEFT/RIGHT/BOTTOM`). |
| `UiEventTopics` | tópicos públicos do `IEventBroker`: `CASE_OPENED/CLOSED/RELOADED`, `RESULTS_CHANGED`, `BOOKMARKS_CHANGED`. |

Tudo fora de `iped.rcp.api` é interno (`x-internal`) e **sem garantia de compatibilidade**.

## 6. Core de serviços — `iped.rcp.core`

UI-toolkit free de propósito (o harness de paridade headless o dirige direto). Serviços registrados como **OSGi DS** (`@Component`).

- **`CaseSessionService` / `CaseSession` / `ICaseSessionManager`** ([session/](bundles/iped.rcp.core/src/main/java/iped/rcp/core/session/)): ciclo `OPENING → READY → CLOSING → CLOSED` sobre um `IPEDMultiSource` (caso único embrulhado num multisource de 1 → consumidores tratam ambos uniformemente). Single + multicase (FR-001/002), detecção de mídia read-only, `askImagePathIfNotFound=false` (serviço nunca abre diálogo Swing do engine — falhas viram `CaseOpenException`). Listeners de sessão rodam **dentro** do `close()`, antes de `case/CLOSED` ser publicado.
  - **`resolveCaseFolders(paths)`** (feature 005): resolve os caminhos em pastas de caso como o `open()`, com as mesmas falhas, **sem abrir nem fechar nada**. E/S bloqueante (varre pasta que não é caso): nunca na UI thread. A UI a chama antes de fechar o caso aberto (§11.1).
  - **`CaseOpenException.getReason()`/`getPath()`**: `LOAD_FAILED` (default), `PATH_NOT_FOUND`, `NOT_A_CASE` (`NotACaseException`), `INVALID_CASE_FOLDER`, `UNREADABLE_CASE_LIST` e `EVIDENCE_NOT_FOUND`. Este último vale também quando o construtor do `IPEDSource` lança o `RuntimeException` em inglês `"Image not found: <caminho>"` (drive da evidência desconectado): `openFailure`/`missingImage` o mapeiam, no caso único e em cada caso de um multicaso, com o caminho da imagem em `getPath()`; e vale quando a checagem `checkImagePaths` falha após o load. **`CaseOpenMessages`** (toolkit-free) dá o texto localizado de cada motivo (`OpenCase.error.*`, `OpenCase.recent.unavailable`; evidência ausente usa o rótulo `IPEDSource.ImageNotFound` do engine + o caminho). Qualquer outra falha vira `OpenCase.error.failed` + a causa técnica, e a mensagem técnica vai para o log.
  - **`SourceSnapshot`** (record `session` + `source`): um load em Job captura `SourceSnapshot.current(manager)` antes de ler e só instala o modelo enquanto `isCurrent` vale. Fechar, trocar de caso ou um swap near-live invalidam o snapshot.
  - **`CaseReadiness`**: sonda em disco, sem locks, que diz quando um caso em processamento já abre em near-live (esqueleto copiado, primeiro commit do índice, status listando a evidência não terminada; índice em pasta temp = não abre). Usada pela oferta near-live do New Case (§11.1).
- **Modo near-live** (FR-029, task T063, gated pelo spike de contenção SQLite T062): quando o caso ainda está sendo processado, `CommitMonitor` observa as gerações do índice e **troca atomicamente** o `source` da sessão a cada consolidação (`CaseSession.swapSource` sob `reloadLock`), publicando `case/RELOADED` + `results/CHANGED`. Consumidores **não devem cachear** o source entre eventos: o source substituído fecha no recarregamento seguinte. Parts que guardam estado do source se reconstroem no `case/RELOADED` (§7); loads em Job usam `SourceSnapshot`.
- **i18n** (`i18n/Messages`, research R7/FR-020): adaptador para os catálogos existentes (`iped-app/resources/localization/*.properties`, distribuídos como `localization/`). **Fonte única** de traduções — sem catálogos por-bundle. Precedência de locale: `iped-locale` (system prop) > `-nl`/`osgi.nl` (Equinox) > default da JVM; empurra o resultado de volta no `LocaleResolver` para o engine/viewers legados renderizarem no mesmo idioma.
- **Eventos** (`events/`): `UiEventPublisher` desacopla a publicação no `IEventBroker` do e4 (wired em T012) do serviço de sessão.
- **Busca** (`search/`): `SearchService` (DS; implementa `ISearchService`; mantém o `ResultSet` ativo — record imutável com `MultiSearchResult` + geração — e compõe os filtros do `FilterStateService` na query), `ResultSorter` (ordenação engine-side por DocValues). O `ResultSet` ativo **pertence à sessão** em que foi calculado, porque os ids de item recomeçam em 0 a cada caso. Um listener de sessão chama `clear()` dentro do `close()`, e com o resultado somem a última query (termos de realce, refresh) e o modo timeline. `getCurrent()` devolve null quando o resultado é de outra sessão. Uma busca ou ordenação que termina depois de a sessão fechar ou ser trocada não instala nada e lança **`SessionClosedException`** (`session/`, subclasse de `IllegalStateException`). Ela significa **cancelamento**: `SearchBarPart`, `SearchJobs.refresh` e os jobs de sort/timeline da tabela logam em debug e devolvem `CANCEL_STATUS`, sem diálogo nem entrada no histórico. O `SearchJobs` só engole essa exceção, então outras falhas de refresh são logadas. Recarregamentos near-live mantêm o resultado (ids estáveis) e reexecutam a última query. **Bookmarks** (`bookmarks/BookmarkService`, DS sobre o `IMultiBookmarks` do engine; implementa `IBookmarkService`). **Itens** (`items/ItemAccessService`, implementa `IItemAccessService`).
- **Filtros, metadados, árvores** (`filters/`, `metadata/`, `trees/`): estado de filtros (`FilterStateService` com slots de query/result-set, `SavedFiltersStore`, `BookmarkFilters`, `SimilarityFilters`), agregação de facetas (`MetadataAggregator`, `ValueCount*` — port de `iped-app/metadata`), modelos de árvore `EvidenceTreeModel` e `AiFiltersModel`. As árvores de categorias/bookmarks montam o content provider no próprio part (`iped.rcp.views/trees`).
- **Lançamento de processamento** (`processing/`, feature 005): `BootstrapCommandBuilder` mapeia um `NewCaseRequest` (+ `DataSourceEntry`/`CommonOptions`/`AdvancedOptions`/`ProcessingMode`) para os args do `Bootstrap` (`-d/-o/-profile/…`) e valida (FR-008, **nunca** `--nogui`); `ProcessingLaunchService` (DS) resolve java/`iped.jar` e dispara o processamento **out-of-process** com guarda de conflito de saída (FR-024).
  - **`lookUpInstall()` → `InstallLookup`** (`root`; `engineVersion`, lido de `lib/iped-engine-<versão>.jar`; ou o registro `rejected` com o motivo `ENGINE_VERSION`/`JAVA_VERSION`). Ordem: `-Diped.install.dir` (autoritativo, sem fallback nem checagem; relativo vira absoluto) → `osgi.install.area` (`<raiz>/ui/`) → `~/.iped/ipedRoot.txt`, que o engine regrava a cada processamento de **qualquer** instalação. O registro só é aceito se for absoluto, tiver `iped.jar` + `profiles/` (nunca um caso — T032), tiver a **mesma versão de engine** desta janela (comparada com `Version` sem caixa; versão desconhecida é rejeitada) e, se trouxer `jre/`, a **mesma feature release do Java** desta JVM (`JAVA_VERSION` de `jre/release`; sem `release` legível é rejeitada). Motivo: o comando de lançamento usa `-Djava.security.manager=allow`, que aborta no Java 11 dos releases upstream (inclusive builds `4.4.0-snapshot` de lá). A busca lê o disco, talvez um share: **nunca na UI thread**. `profilesDir()`/`installRoot()` são atalhos dela.
  - **`launch(request, installRoot)`** → `prepareProcess(request, root)`: lança a instalação que o wizard mostrou, sem nova busca. Hook de teste/dev: `-Diped.rcp.ipedroot.file` (de onde ler o registro).
  - **`processingLog(handle)`**: `<raiz do job>/log`; para instalação somente leitura, a pasta temp da JVM de processamento (`java.io.basetmpdir` quando esta UI já abriu um caso, porque o `LocalConfig` move o `java.io.tmpdir` para uma subpasta `iped-temp<n>`; senão `java.io.tmpdir`). **`ProcessingJobHandle`**: estado derivado do processo vivo, `exitCode()`, `startedAt()`, `installRoot()` e `processTree()` (snapshot dos processos do job ainda vivos). `runningJobs()` lista os jobs desta UI.
  - **`SourcePathCheck`**: checa exists/readable de uma fonte digitada (as regras do `BootstrapCommandBuilder.validate`) num pool daemon. O future nunca completa com exceção e termina em `NO_ANSWER` no timeout; uma sonda presa num share só prende a própria thread.
  - Coberto por `BootstrapCommandBuilderTest`, `ProcessingLaunchServiceTest`, `ProcessingJobHandleTest`, `SourcePathCheckTest` e `InstallLookupCatalogTest`.
- **Casos recentes** (`processing/RecentCasesStore` + `RecentCase`, feature 005): arquivo `~/.iped/recent-cases.json` (override `-Diped.rcp.recentcases.file` = `RecentCasesStore.FILE_PROP`; o harness SWTBot aponta para `target/`). JSON UTF-8 versionado (`format`, `version` 1, `entries[path, lastOpened, multicase]`), mais novo primeiro, máx. 10, dedup por caminho absoluto normalizado (sem caixa no Windows). Caminho ausente fica oculto na exibição mas **guardado** (drive offline). Arquivo corrompido ou de versão mais antiga = lista vazia, reparado na próxima gravação (cópia em `.bak`). Arquivo de **versão mais nova** = lista vazia **somente leitura**: nenhum record/remove/clear grava nele, e isso é logado uma vez por JVM — cada caso carrega a UI com que foi processado, então builds antigos e novos dividem o `~/.iped`. Arquivo bloqueado nunca é sobrescrito. Gravação atômica (temp único + fsync + `ATOMIC_MOVE`, com retentativas no Windows); toda atualização relê o arquivo e é serializada na JVM; entre processos vence o último, sem arquivo rasgado. `recordOpened()` guarda o que o usuário escolheu (pasta de caso, pasta de multicaso ou lista), não os sub-casos. Coberto por `RecentCasesStoreTest` (inclui três JVMs gravando juntas).
- **Perfis** (`profiles/`, feature 005): `ProfileService` descobre (`listProfiles`) e edita perfis dirigido pelos arquivos de config — `loadModel` faz merge base (config canônico = `profilesDir.getParent()`) ← override do perfil em `ProfileConfigModel`/`ConfigFileGroup`/`ConfigOption` (+ `AdvancedFile` p/ xml/json; comentário `#` vira descrição); `saveModel` grava **só** as chaves redefinidas (perfis enxutos, UTF-8) e poda arquivos sem override; `createProfile`/`deleteProfile` com embarcados read-only (FR-018); `isWritable(profilesDir)` é a sonda da guarda read-only (T032, mesmo `IOUtil.canCreateFile` da detecção de mídia read-only). **`saveModelAs(profilesDir, nome, origem, model)`** (Save As de um embarcado): cria a pasta nova de forma atômica, copia **todo** arquivo da origem — inclusive listas sem linhas `chave=valor` (`conf/CategoriesToExpand.txt` de forensic/pedo, `conf/CategoriesToExport.txt` de blind) e overrides sem par na base — e grava o modelo por cima como o `saveModel`, ou seja, o mesmo resultado de Clone + edição do clone. Rejeita nome inválido, embarcado ou já existente (arquivo comum incluído) sem tocar nada, e remove a pasta nova se a cópia ou a gravação falhar. As cópias de Clone (`createProfile`) e de Save As saem **graváveis pelo dono** (`Files.copy` preserva o read-only do DOS e os bits POSIX; sem isso a cópia de um embarcado protegido não poderia ser editada nem podada). Toolkit-free, coberto por `ProfileServiceTest`.

## 7. Parts SWT — `iped.rcp.views`

Reescrita nativa das superfícies principais (substituem as classes Swing de `iped-app/ui`):
- `ResultsTablePart` — tabela de resultados (SWT virtual; NatTable como fallback).
- `gallery/GalleryPart` (+ `GalleryThumbProvider`, `SwtImages`) — galeria sobre **Nebula Gallery**.
- `trees/` — `EvidenceTreePart`, `CategoryTreePart` (+ `CategoryIcons`: PNGs legados de `iped/app/ui/cat/` lidos do wrapper), `BookmarkTreePart`, `AiFiltersTreePart`.
- `metadata/MetadataPanelPart`, `filters/FiltersPanelPart`, `SearchBarPart` (+ `SearchJobs`).
- `bookmarks/BookmarkManagerDialog`, `handlers/ManageBookmarksHandler`, `CheckActions`.
- `export/ExportActions`, `report/ReportWizard`, `similarity/SimilarityActions`, `ColumnsConfigDialog`, `ResultColumns`.
- `AuxTablesPart` (aba **Itens relacionados**: subitens, pai, duplicatas, referências) + `RelatedItemsQueries`: queries Lucene portadas **literalmente** dos table models legados (`SubitemTableModel`, `ParentTableModel`, `DuplicatesTableModel`, `Referencing/ReferencedByTableModel`), reusadas pelos atalhos de "check com relacionados".

**Ciclo do caso nas parts** (desde a 005 o caso troca em runtime; revisado em 2026-11-29):
- **`case/CLOSED`**: a `ResultsTablePart` zera as linhas, o indicador de sort e o toggle de timeline e solta a própria seleção e4; linhas que sobram enquanto a sessão fecha ignoram clique e checkbox. A `GalleryPart` reseta e ignora result sets superados. As árvores limpam na hora, invalidam loads em curso e soltam a seleção. Os parts dirigidos por seleção (viewers, metadados, itens relacionados, ocorrências) limpam quando o `UiEventsAddon` zera a `SELECTION_KEY`. **Ao abrir o próximo caso nada é listado até rodar uma busca** (§4.3).
- **Loads em Job** (`EvidenceTreePart`, `AiFiltersTreePart`) capturam um `SourceSnapshot` (§6) e uma geração da UI thread e só instalam o modelo se ambos ainda valem. Nós de um reader fechado leem vazio (`EvidenceTreeModel.Node.getDoc`), em vez de lançar `AlreadyClosedException` no widget.
- **`case/RELOADED`** (near-live): as árvores de evidências, categorias e filtros de IA se reconstroem sobre o source novo mantendo expansão e seleção via **`TreeViewState`** (chaves estáveis: UUID da evidência + id, nome da categoria, caminho do nó de filtro). Os listeners de seleção ficam mudos durante a restauração: os filtros que eles setaram seguem válidos. **Regra do topo**: todo elemento de topo abre expandido, como numa árvore nova (`expandToLevel(2)`), **salvo os que o usuário recolheu** (tinham filhos e não estavam expandidos); abaixo do topo, só os expandidos gravados. Motivo: a sessão near-live abre no primeiro commit, vazio, onde as raízes não têm filhos e o SWT não as expande; copiar esse estado escondia evidências e categorias em todo recarregamento seguinte. A seleção de nó mapeia o docId pelo source do próprio nó. A galeria refaz o provider de miniaturas sobre o source atual (o executor antigo é encerrado sem interromper), e o painel de metadados recarrega a lista de campos mantendo o campo escolhido. A tabela não precisa: lê pela sessão a cada `SetData`.

Operações longas usam a **Jobs API do e4** (`org.eclipse.core.jobs`) fora da UI thread — substituem `CancelableWorker`/SwingWorker.

## 8. Bridge de viewers — `iped.rcp.viewers`

Hospeda o stack `iped-viewers` **sem reescrevê-lo**.
- **`bridge/SwtAwtBridgeHost`** (research R4): **um** `Composite` `SWT_AWT` por part, criado uma vez e **nunca reparentado** (reparenting é a maior fonte de glitches de z-order no GTK). Sandwich pesado `Frame > Panel > JRootPane`; forwarding de foco SWT→AWT; `sun.awt.xembedserver=true` no GTK. Construtor na **UI thread SWT**; conteúdo Swing sempre tocado na **EDT** internamente.
- **Quatro parts de topo, um viewer cada** (FR-011) — restauram a estrutura do `ViewerController` legado, onde Hex/Texto/Metadados/Pré-visualização eram **dockables independentes** (não sub-abas de um viewer único). Cada part tem seu **próprio `SwtAwtBridgeHost`** (decisão provisória: isola cada viewer para a futura migração bridge→SWT nativo, part a part):
  - `part/PreviewViewerPart` — `MultiViewer` com **apenas** `ImageViewer`, `TiffViewer`, `HtmlViewer`, `EmailViewer` (`RcpAttachmentSearcher`) e `IcePDFViewer`. O `ViewerController` legado registra também `CADViewer`, `MsgViewer`, `HtmlLinkViewer` (chats com anexos), `AudioViewer`, `ReferencedFileViewer` e `LibreOfficeViewer` (Office), que **ainda faltam** aqui (§4.3). **Sem** o `MetadataViewer` como fallback (era o bug "Visualização = metadados"); para tipos sem viewer de formato a pré-visualização fica vazia, como no dock legado. Toolbar prev/next-hit.
  - `part/TextViewerPart` — `RcpTextViewer` (texto extraído, App-free) com **realce** dos termos da busca (amarelo/laranja) + navegação prev/next (`< >`).
  - `part/MetadataViewerPart` — `MetadataViewer` standalone (abas Propriedades Básicas / Propriedades Avançadas / Metadados — chaves `MetadataViewer.BasicProps`/`AdvancedProps`/`Metadata`). Distinto do painel de **facetas** `MetadataPanelPart` (lado direito, agregação por valor).
  - `part/HexViewerPart` — `HexViewerPlus` + `part/RcpHexSearcher` (busca hex App-free, KMP portado do `HexSearcherImpl` sem o `ProgressDialog`/`App`).
- **`part/AbstractBridgedViewerPart`** — base comum: o bridge, a assinatura de seleção (`SELECTION_KEY`), e o **render lazy gated por visibilidade** (só carrega o viewer da aba visível — disciplina do `ViewerController` legado; visibilidade via `IPartListener`, flag volátil lida fora da UI thread). Replica a seleção pendente quando o part é criado tardiamente (parts e4 são lazy). Injeta o `SearchService` e plumba os **termos de realce** (`getHighlightTerms()` ← `QueryBuilder.getQueryStrings`) para todos os viewers via `loadIntoViewer(item, source, type, terms)`. Sempre carrega o **próprio item** com o seu MIME. ⚠️ O `loadIntoViewer` → `viewer.loadFile(...)` roda **na EDT** (`renderNow` → `SwingUtilities.invokeLater`); o legado chamava fora da EDT (`FileProcessor.doInBackground`). Viewers que fazem I/O síncrono no `loadFile` (ex.: `ImageViewer` decodificando via `ImageUtil.getSubSampledImage` ou chamando o ImageMagick pelo `ExternalImageConverter`) **bloqueiam a EDT**, e todo conteúdo bridgeado congela (mapa/grafo/timeline/hex), embora o SWT siga responsivo (§4.3).
- **`part/HitsViewerPart`** (aba **Ocorrências**, `App.Hits` legado — no `_stackBottom`, ao lado de Itens relacionados): Table SWT nativa de hits do texto (nº + trecho), clicável. Extrai/acha matches **independente** da visibilidade do viewer de Texto, mas compartilha `part/TextExtraction` (extração App-free) + `part/TextHitFinder` (match+snippet) com o `RcpTextViewer` → **offsets idênticos**. Navegação cross-part: `EPartService.activate(textPart)` + publica `part/TextHitGoto{offset,nonce}` no app-context → `TextViewerPart` consome e chama `RcpTextViewer.scrollToOffset` (adia se a extração está em curso, correlação por `loadStamp`).
- `part/RcpAttachmentSearcher`, `bridge/UiThreads`.
- ⚠️ Cada part está em [Application.e4xmi](bundles/iped.rcp.app/Application.e4xmi) com label em `LifeCycle.MODEL_LABEL_KEYS`; o `LAYOUT_VERSION` é bumpado a cada part novo (→5 viewers, →6 Ocorrências; →7 veio do submenu Recent Cases da 005) para o `workbench.xmi` persistido resetar (ver §11 — o reset da área **default**, boot sem caso, exige resolver a área pela system property `osgi.instance.area.default`, não pela API `Location`). O wrapper `iped.rcp.libs` exporta `org.exbin.deltahex.*` (assinatura de `HexViewerPlus.HexSearcher`).

## 9. Views especializadas — `iped.rcp.specialized`

Parts bridgeadas das views que dependem de tecnologia AWT/Swing/JavaFX pesada:
- `parts/MapPart` (mapa — `iped-geo`, JavaFX WebView), `parts/GraphPart` (grafo — Kharon/Neo4j), `parts/TimelinePart` (JFreeChart), sobre `parts/AbstractBridgedPart`.
- `bridge/` — `LegacyApp`, `LegacyUiBridge`, `MirrorResultsModel`, `RcpLegacyProviders`: adaptam o contrato `ResultSetViewer`/DockingFrames (subclasse de `DefaultSingleCDockable`) à visibilidade de part do e4.

## 10. Janela de progresso — `iped.rcp.progress`

**Plain JAR (não é bundle OSGi)** — roda no **classpath plano da JVM de processamento** (`iped.app.processing.Main`), ao lado do engine, substituindo o Swing `ProgressFrame` (FR-026; `--nogui`/`ProgressConsole` intactos). Research R10, contrato [progress-ui-events.contract.md](../specs/004-rcp-gui-migration/contracts/progress-ui-events.contract.md).
- `ProgressWindow` (SWT puro), `ThroughputCanvas`, `AnalysisUiLauncher`.
- Dependências `provided`: o engine vem do classpath de processamento; SWT é deployado lado a lado (release `ui/progress/`; em dev aponte `iped.progress.ui.dir` / `IPED_PROGRESS_UI_DIR` para uma pasta com este jar + o jar SWT da plataforma).
- ⚠️ **Lacuna de empacotamento (verificada em 2026-11-28)**: **nenhum** pom popula `release/ui/progress/`. A T052 (`copy-product-to-release-ui`) copia só o produto p2 materializado, e este jar plano não está na feature. Resultado: num release `-P rcp` o `SwtProgressBridge` não acha a janela e o processamento cai no `ProgressFrame` Swing. Os smokes da US4 usaram `IPED_PROGRESS_UI_DIR`. Precisa de uma cópia (jar + SWT da plataforma) no reactor RCP, junto da T052/T061.

## 11. Aplicação e produto — `iped.rcp.app`

- **`LifeCycle`** (e4 lifecycle): em `@PostContextCreate` primeiro prepara o estado global que o engine/viewers legados leem — `Messages.exportEngineLocalizationDir()` (pasta `localization/` do release p/ `iped.localization.Messages`, T065) e `configureExternalImageConverter()` (ImageMagick embarcado via system props do `ExternalImageConverter`, **antes** do primeiro viewer congelar a linha de comando) — e então resolve o caso a partir dos **args de programa**; carrega drop-ins (antes do model), resolve workspace por-caso, aplica tema e scale, e, se houver caso, **abre a sessão antes do workbench renderizar** (splash nativo dá o feedback — substitui `SplashScreenManager`/`StartUpControl`, FR-027). **Sem caso, sobe um workbench vazio** dirigido pelo menu File (feature 005, T005 — substituiu o `DirectoryDialog` de boot). O caso aberto pelos args também é **gravado no Recent Cases** (uma falha só é logada). `@ProcessAdditions` remove os itens do Recent Cases restaurados do `workbench.xmi` (só a `MDynamicMenuContribution` fica, porque o e4 só apaga os itens que gerou na sessão corrente), localiza labels do model (R7, incl. os itens do menu File via `MODEL_LABEL_KEYS`) e ajusta o **título da janela**, que segue a sessão: o `LifeCycle` assina `case/OPENED|CLOSED|RELOADED` no `IEventBroker` (entregue na UI thread) e recalcula o título pelo estado da sessão, não pelo payload (`WindowTitle`: nome do produto + nomes das pastas dos casos; sem caso, só `Version.APP_NAME`; raiz de drive mostra o caminho todo). `@PreSave` desassina o título e fecha a sessão.
  - Args aceitos (paridade com `AppMain`): um ou mais caminhos de caso e/ou `-multicases <dir-ou-txt>`; opções `-xxx` desconhecidas são ignoradas.
- **`startup/EarlyStartup`** (Bundle-Activator, start level 4 eager): seta `swt.autoScale` **antes** de qualquer classe SWT (T045/FR-019).
- **Temas** (`theme/ThemeManager`, `SetThemeHandler`, `ThemePreferences`; research R8/FR-018): **widgets nativos por padrão** — o engine CSS só é inicializado quando o tema efetivo é *dark*. Par de temas em [plugin.xml](bundles/iped.rcp.app/plugin.xml): `iped.rcp.theme.native` (vazio) e `iped.rcp.theme.dark`.
- **Scale** (`settings/UiScaleHandler`) — lê/grava `~/.iped/UiScale.txt`, alinhando AWT/Swing bridgeados.
- **Workspace** (`WorkspaceLocationResolver`, research R5/FR-017): área por-usuário/por-caso em `~/.iped/ui-workspaces/<case-id>/` (**não** dentro do caso — melhora o status quo em mídia read-only). Resolvida antes do model carregar; `-data` explícito ainda vence.
- **Drop-ins** (`DropinBundleLoader`, US6/FR-022): instala/inicia todo `.jar` em `plugins-ext/` da instalação (e de `<case>/iped/ui/`) **antes** do model carregar, para que `fragment.e4xmi` apareça no registry. Jar quebrado é logado e pulado — **o produto sempre sobe**. Sem p2/auto-update.
- **Menus app-level** (em [Application.e4xmi](bundles/iped.rcp.app/Application.e4xmi); handlers em `iped.rcp.app.handlers`/diálogos em `iped.rcp.app.about`):
  - **File ▸ Exit** — `QuitHandler` → `IWorkbench.close()` (shutdown limpo do e4: `@PreSave` fecha a sessão); atalho `Ctrl+Q` (`M1+Q`).
  - **Help ▸ About IPED** — `AboutHandler` → `AboutDialog` (estilo About do Eclipse: produto/versão de `iped.engine.Version` + botão **Installation Details** → `InstallationDetailsDialog`, abas **Features** (scan de `<install>/features/`, label/provider via regex no `feature.xml` — sem DOM), **Plugins** (`BundleContext.getBundles()`) e **Configuration** (dump de `System.getProperties()` + copiar)). SWT/JFace **puro** — o e4 puro não traz os diálogos About/Installation do `org.eclipse.ui` (FR-028, fora da camada bridgeada).
  - Labels localizados em `LifeCycle.MODEL_LABEL_KEYS` → chaves `RcpMenu.*`/`RcpAbout.*` (EN + PT-BR). O menu **View** (Theme/UI Scale) vem dos handlers de tema/escala acima.

> ⚠️ **Modelo e4 persistido vence sobre o `Application.e4xmi`** (o `LifeCycle` re-aplica só os **labels**, não a estrutura). Ao mudar menus/parts/toolbars, **bumpe `WorkspaceLocationResolver.LAYOUT_VERSION`** (hoje `"7"`, desde o submenu Recent Cases da 005). No boot, uma área com versão diferente tem o estado e4 movido para `.bak` e o modelo novo é carregado. Isso vale para a área por-caso **e** para a área default (`validateDefaultArea`, resolvida pela system property `osgi.instance.area.default`). Apagar à mão o `workbench.xmi` em `~/.iped/ui-workspaces/<id>/.metadata/.plugins/org.eclipse.e4.workbench/` só é necessário em dev, quando não se bumpa a versão.

**Modelo da aplicação**: [Application.e4xmi](bundles/iped.rcp.app/Application.e4xmi) (part stacks ancorados por `ModelAnchors`; menus File/View/Help). **Produto**: [iped-ui.product](products/iped.rcp.product/iped-ui.product) — feature-based, launcher `iped-ui`. `vmArgs`: os `--add-opens` Java 21 do engine, `-Dorg.osgi.framework.bootdelegation=javafx.*,com.sun.*,jdk.*` (bridge AWT/FX, R4), `-Djava.security.manager=allow` (engine instala SM no Java 21 — **aborta no Java 24+/JEP 486**, daí o `-vm` na jre 21 embarcada ser obrigatório) e **`-Dosgi.bundlefile.limit=2000`** — sem ele o Equinox faz thrashing de open/close nos ~475 jars aninhados do `Bundle-ClassPath` do `iped.rcp.libs`, prendendo ~1 core por dezenas de segundos no startup (ver memória `project_iped_rcp_startup_bundlefile`).

### 11.1 Criação e abertura de casos — `iped.rcp.casecreation` (feature 005)

Bundle de UI que **aposenta o `iped.exe` como entrada interativa** de criação de casos (o shim segue distribuído para uso headless/automação — remoção é passo futuro). Contribui o menu **File** e seus diálogos; toda a lógica sem toolkit fica no `iped.rcp.core` (§6, `processing/` + `profiles/`).

- **Menu File** (em [Application.e4xmi](bundles/iped.rcp.app/Application.e4xmi)): **New Case…**, **Open Case…**, **Recent Cases ▸** (submenu `iped.rcp.app.menu.recentcases` entre separadores), **Manage Profiles…** (comandos `iped.rcp.command.{newcase,opencase,manageprofiles}` + handlers no bundle; labels localizados em `LifeCycle.MODEL_LABEL_KEYS` → chaves `RcpMenu.*`).
- **New Case** (`wizard/NewCaseWizard` + páginas `Sources/Output/Profile/Options/Summary`): coleta fontes, saída/modo, perfil e opções; valida via `BootstrapCommandBuilder` e dispara o `ProcessingLaunchService` (subprocesso `Bootstrap` — a janela de progresso da §10 acompanha).
  - O wizard trabalha sobre **uma** instalação, a que o comando buscou antes de abri-lo (`InstallLookup`; ver o bullet da T032 abaixo). A `ProfilePage` lista os perfis dela (listados junto com a busca) e tem atalho **Manage Profiles…** que reescaneia o combo (FR-017) num runnable forked do container. A `SummaryPage` mostra raiz e versão da instalação sem ler o disco.
  - **Nada da instalação nem dos caminhos do pedido é lido na UI thread**: a validação do Summary (a cada exibição; o texto aparece quando ela termina) e a do Finish rodam em runnables forked pelo container do wizard (`NewCaseWizard.validate`), e o Finish valida e lança (`launch(request, installRoot)`) no mesmo runnable, mesmo que outro processamento regrave o `ipedRoot.txt` no meio.
  - **Fonte digitada** na `SourcesPage` (Add/Enter): `SourcePathCheck` fora da UI thread. A página espera no máximo 200 ms (disco local responde na hora); se demorar, mostra "verificando acesso a <caminho>...", mantém Add desabilitado e bloqueia o avanço. A resposta tardia chega via `asyncExec` com guarda de dispose; sem resposta em 60 s, mostra o erro `noAnswer`. Editar o caminho abandona a checagem (a resposta tardia é ignorada).
- **Depois do Finish** (`NearLiveOpenOffer`, FR-011): pergunta se o caso deve abrir já, no modo near-live da 004. Se sim, espera fora da UI thread atrás de um `ProgressMonitorDialog` cancelável (na cadência do `CommitMonitor`, acordando quando o processamento sai; máx. 10 min) até o `CaseReadiness` (§6) dizer que o caso abre, e então abre pelo `CaseOpener`. Processamento que termina antes (código de saída + log), índice em pasta temp (`indexTempOnSSD`), cancelamento e timeout são explicados; um processamento que já terminou com sucesso abre normal. Recusar mantém a mensagem "processamento iniciado".
- **Open Case** (`handlers/OpenCaseHandler` → `CaseOpener`): `DirectoryDialog` nativo → abre o caso via `ICaseSessionManager` **fora da UI thread**, num worker forked de um `ProgressMonitorDialog` (gauge indeterminado, modal; no e4 puro um `Job` solto não mostra progresso); near-live é auto-habilitado pelo serviço de sessão. Open Case, Open Recent e a abertura near-live após o New Case passam todos pelo `CaseOpener`:
  - primeiro ele **resolve o destino** (`resolveCaseFolders`, §6) e só então fecha a sessão aberta e abre a nova. Caminho inexistente, pasta sem caso, entrada inválida de lista de casos ou lista ilegível falham **com o caso aberto intacto**;
  - erros saem localizados por `CaseOpenException.Reason` via `CaseOpenMessages`; a mensagem técnica vai para o log;
  - os diálogos têm como pai o shell que o chamador passa: os handlers resolvem o shell da janela no clique, e o `NearLiveOpenOffer` passa o seu (depois de uma espera longa o shell ativo pode ser de outro aplicativo, ou nenhum);
  - toda abertura bem-sucedida é gravada no Recent Cases no próprio worker, logo depois do READY, com o que o usuário escolheu. Recarregamentos near-live não passam por aqui e não regravam a lista.
- **Recent Cases** (`RecentCasesMenu` + `RecentCases` + `handlers/OpenRecentHandler`/`ClearRecentCasesHandler`; store no §6):
  - o submenu só contém uma `MDynamicMenuContribution`. A cada abertura o `@AboutToShow` relê o store (entradas gravadas por outra instância aparecem sem reiniciar) e gera itens `&1 <caminho>` (sufixo de multicaso localizado; caminho completo no tooltip e no transient data);
  - a checagem de existência roda em threads de fundo com orçamento de 200 ms (`RecentCases.PROBE_BUDGET_MILLIS`). Entrada com checagem pendente continua visível e é rechecada no clique;
  - caminho ausente fica oculto, mas guardado. Se ele some entre abrir o menu e clicar: mensagem "indisponível", entrada mantida, caso aberto intacto;
  - caminho que existe mas não tem caso: a mensagem explica e pergunta **Remover/Manter** (padrão Manter: o ponto de montagem de um disco desmontado é uma pasta vazia). A entrada só sai com Remover (`NOT_A_CASE_REMOVE`); outras falhas mantêm a entrada;
  - **Clear Recent Cases** aparece sempre que o store tem entradas, mesmo todas ocultas. Sem entrada visível, o placeholder desabilitado distingue lista vazia (`RcpMenu.RecentCases.Empty`) de lista sem caso disponível (`RcpMenu.RecentCases.NoneAvailable`). Remoções e clear rodam numa thread serial (`RecentCases.awaitPendingWrites` serve aos testes);
  - os itens gerados são persistidos no `workbench.xmi` com o resto do modelo e purgados no boot (§11): **não remova essa purga**.
- **Editor de perfis** (`profiles/`): `ProfileManagerDialog` (criar/clonar/editar/excluir; embarcados read-only) e `ProfileEditorDialog` no **idioma Preferences do Eclipse** — `PreferenceDialog` com árvore de categorias (arquivos raiz / `conf/` / avançados) e página tipada por arquivo (`ConfigFilePreferencePage`: checkbox p/ BOOLEAN, campo p/ INT/TEXT, tooltip do comentário `#`, **Restore Defaults** = descartar overrides daquele arquivo; `AdvancedFilePreferencePage`: texto p/ xml/json) + campo de **busca** que filtra a árvore por nome do arquivo/chave/descrição. Embarcado → **Save As…** cria um perfil de usuário que é **cópia completa** do embarcado (inclusive `conf/CategoriesTo*.txt` e as demais listas que o editor não mostra) mais as edições (`ProfileService.saveModelAs`, §6); as cópias de Clone e Save As saem graváveis.
- **Instalação ausente ou `profiles/` somente leitura** (T032 — plano-B `~/.iped/profiles/` descartado, zero mudança no engine):
  - `profiles/` precisa ser gravável para criar/editar perfis. Se `ProfileService.isWritable` falhar (a primeira pasta existente do caminho não aceita arquivo novo), o `ProfileManagerDialog` avisa nomeando a pasta e desabilita New/Clone/Delete, e o `ProfileEditorDialog` abre só para consulta: o `PreferenceDialog.updateButtons()` reabilita o OK a cada troca de página, então o override o mantém desabilitado; o aviso vem do override de `updateMessage()`. Os perfis seguem selecionáveis no wizard, e os erros de E/S mostram a causa (`ProfileErrors.describe`).
  - A UI copiada para o caso (`<caso>/iped/ui`, aberta pelo `IPED-SearchApp`) não tem `iped.jar` nem `profiles/` (o `Manager.prepareOutputFolder` não os copia). O `ProcessingLaunchService` cai então no `~/.iped/ipedRoot.txt`, que o engine grava a cada processamento (aceito só com `iped.jar` + `profiles/`, a mesma versão de engine e, com `jre/`, a mesma feature release do Java desta janela; §6).
  - New Case e Manage Profiles buscam a instalação **uma vez por comando, fora da UI thread** (`handlers/InstallationLookup`): a busca roda numa thread daemon, e a UI thread espera no event loop de um `ProgressMonitorDialog` cancelável que só aparece depois de 0,5 s. Cancelar volta na hora e abandona o worker; roda uma busca por vez.
  - Sem instalação utilizável, `NewCaseHandler`/`ManageProfilesHandler` mostram "nenhuma instalação do IPED encontrada" (`handlers/MissingInstallation`, que também nomeia a instalação gravada que foi rejeitada e a versão dela; os itens do menu seguem habilitados, sem mudança no `Application.e4xmi`) e a `ProfilePage` mostra erro em vez de um combo vazio. O resumo do wizard mostra a instalação usada. O aviso de versão de engine diferente (`lib/iped-engine-<versão>.jar`) agora só pode aparecer com `-Diped.install.dir`, porque um registro de outra versão é rejeitado.
  - **Nunca** resolver a instalação ou `profiles/` para um caso, nem gravar em `<caso>/iped` (004 FR-004).

> ⚠️ **i18n**: os ids de nó do `PreferenceManager` **não podem conter `.`** (é separador de path em `addTo()`); e `Messages.getString(key, arg)` com **um único arg `String`** casa no overload `getString(bundleName, key)`, não no formatador varargs → renderiza `!arg!` (faça cast do arg para `(Object)`).

## 12. Como buildar

Pré-requisitos: **Liberica Full 21** (JDK com JavaFX) em `JAVA_HOME`; o reactor consome os demais módulos como **binários do `.m2`**.

```bash
# 1) Reactor FULL do IPED primeiro (publica iped-engine/iped-app no repositório local):
mvn clean install

# 2) RCP — standalone:
mvn -f iped-rcp/pom.xml clean verify
# ...ou pelo pom raiz:
mvn -P rcp ...
```

- **Testes SWTBot ficam pulados por padrão** (`skipUiTests=true` no pom de `iped.rcp.tests.swtbot`): rode com `mvn -f iped-rcp/pom.xml verify -DskipUiTests=false -Dcase.dir=<cópia descartável do caso de referência>` (+ `-Diped.install.dir=<release>` para os fluxos da 005; §12.1). Os testes headless de `iped.rcp.tests.parity` que não precisam de caso rodam sempre.
- **CI**: [`.github/workflows/rcp.yml`](../.github/workflows/rcp.yml) (Ubuntu 22.04, Liberica 21 jdk+fx, `xvfb-run`). Dispara só com mudanças em `iped-rcp/**`, roda `mvn clean install -DskipTests` no reactor principal e depois `verify` no reactor RCP. Os SWTBot continuam pulados no CI, que não tem caso de referência.

> ⚠️ **Sempre build FULL antes** (memória `project_iped_rcp_migration`): subsets `-am` quebram a resolução p2 do Tycho; o builder do IDE (m2e) pode **remover o header `Service-Component`** dos jars do target no meio do build → rode os SWTBot via subset `-pl` a partir do `.m2`. Use `mvn clean package`, **nunca** `package` sozinho (o ECJ do Eclipse envenena `target/classes/` com "Unresolved compilation problems").

Detalhes em [specs/004-rcp-gui-migration/quickstart.md](../specs/004-rcp-gui-migration/quickstart.md).

### 12.1 Suíte completa e harness de testes (revisado em 2026-11-29)

- **Suíte completa** (o gate das rodadas de revisão da 005, verde em `f6a70836f`): `mvn -B -f iped-rcp/pom.xml clean verify -DskipUiTests=false -Dcase.dir=<cópia descartável do caso> -Diped.install.dir=<repo>/target/release/iped-4.4.0-SNAPSHOT [-Dui.log4j=<config log4j2>]`. Leva ~9–10 min: ~5 min dos testes de paridade que usam o caso (só o `CaseCreationEquivalenceTest` leva ~2,5 min) e ~2,5–3 min do harness SWTBot. Resultado em 2026-11-29: paridade 127 testes (4 skips de ambiente: sem `-Dcase.dir2`; caso sem features de similaridade de imagem/face) e SWTBot 29 (2 skips opt-in do `DropinExtensionTest`). Rodar a partir de um worktree temporário evita o builder do IDE do ⚠️ acima; a execução final de 2026-11-29 rodou assim.
- **Sempre numa cópia descartável do caso**: o produto grava no caso aberto durante o SWTBot (timeline → `iped/data/timecache`, grafo → store do Neo4j em `iped/neo4j`; §4.3), e os testes não conseguem desfazer. O que os próprios testes gravam, eles devolvem: `TriageFlowTest`, `BookmarkRoundTripTest` e `NearLiveReloadTest` repõem `iped/bookmarks.iped`, o `.tmp` e `iped/bkp/` byte a byte (conteúdo e timestamps, depois dos saves ainda na fila do `SaveStateThread`) via **`CaseBookmarkFiles`**. Essa classe tem **duas cópias idênticas**, em `iped.rcp.tests.parity` (coberta pelo `CaseBookmarkFilesTest`) e em `iped.rcp.tests.swtbot`, porque um bundle OSGi de teste e o harness de JVM plana não compartilham classes: mantenha as duas iguais (só o parágrafo de referência cruzada do Javadoc difere).
- **Opt-ins**: `-Dcase.dir` (caso de referência; também exposto como `-Diped.rcp.test.case.dir`); `-Diped.install.dir` (release de processamento: `NewCaseWizardTest.b_`, `ManageProfilesTest`, `CaseCreationEquivalenceTest` e a perna de processamento do `NearLiveProcessingTest`); `-Dcase.dir2` (pernas multicaso); `-Dsample.jar`/`-Ddropins.dir` (`DropinExtensionTest`); `-Dui.log4j=<arquivo ou URL de config log4j2>` (perfil `ui-log4j` do pom do SWTBot, que põe `-Dlog4j2.configurationFile` no argLine do harness). **Sem `-Dui.log4j` nenhum INFO/WARN do código RCP é gravado em lugar nenhum** (o binding embutido só imprime erros no console). O harness aponta o store do Recent Cases para `target/recent-cases.json`; `OpenRecentCasesTest` e `CaseSwitchTest` o redirecionam para arquivos temporários.
- **Workbench compartilhado**: todas as classes SWTBot rodam no mesmo workbench, em ordem alfabética de arquivo (`CaseSwitchTest` é a primeira). Busque com `SearchBarDriver.runSearch`, que espera o result set da própria busca; as classes que fecham ou trocam o caso reabrem o caso de referência no fim.
- **`CaseSwitchTest`** (`-Dcase.dir`): troca de caso em runtime pelo Recent Cases (tabela vazia, `SearchService` sem result set, árvore de evidências do caso reaberto, título). Para o race do load de raízes ele segura a UI thread desde o agendamento do load da `EvidenceTreePart` até a sessão fechar, e exige a árvore vazia depois da instalação tardia (determinístico). A checagem de `AlreadyClosedException` no log é só guarda geral.
- **`NewCaseWizardTest`**: `a_cancelLeavesNoArtifact` (FR-008/FR-012; qualquer desktop, com instalação descartável se nenhuma resolver); `b_fullFlowOpensTheCaseNearLive` (`-Diped.install.dir`; exige abrir em near-live **durante** o processamento e as raízes das árvores expandidas depois do recarregamento; depende da janela near-live de ~8–11 s); `c_withoutUsableInstallationTheCommandsExplainWhy` (qualquer desktop; sem instalação, e com instalação gravada de outra versão via `-Diped.rcp.ipedroot.file`); `d_finishLaunchesTheInstallationTheWizardShowed` (qualquer desktop; o registro muda com o wizard aberto e ele lança a instalação que buscou). Pastas temporárias `iped-rcp-t017-*`: as DLLs do Sleuthkit do caso temporário ficam presas pela JVM do harness e são varridas por uma execução posterior (pastas com mais de 1 h).
- **`DropinExtensionTest`**: as duas pernas opt-in instalam o mesmo bundle singleton, então rodam em **execuções separadas** (`-Dtest=DropinExtensionTest -Dsample.jar=<jar>`, depois `-Dtest=DropinExtensionTest -Ddropins.dir=<pasta>`); com as duas flags a perna de instalação é pulada.
- **`NearLiveProcessingTest`**: pastas de trabalho `%TEMP%/iped-rcp-nearlive-it-<pid>-<n>`. A varredura só apaga pastas cuja JVM terminou ou com mais de um dia, o que é seguro com worktrees em paralelo. Cada execução da perna de processamento deixa ~11 MB de DLLs do Sleuthkit presas pela JVM do surefire, varridas na execução seguinte.
- **`ManageProfilesTest`** grava perfis `swtbot-t031-*` em `<release>/profiles/` e os apaga. O `@BeforeClass` apaga todo `swtbot-t031-*` sem checar quem criou: duas execuções de UI simultâneas sobre o mesmo release se atropelam.
- **`TriageFlowTest`** ordena pela coluna Nome (achada pelo campo, não pelo índice) e confere a ordem com a chave de sort do engine (`IndexItem.normalize` + ordem de `BytesRef`): se o engine mudar essa chave, o teste tem de acompanhar. O bundle de teste SWTBot tem `Require-Bundle: iped.rcp.libs` e importa `org.osgi.service.event`.

## 13. Como rodar (release)

O produto é construído pelo `p2-director` para **win32.win32.x86_64**, **gtk.linux.x86_64** e **cocoa.macosx.aarch64** (Apple Silicon / família "M"; ver `iped-rcp/pom.xml` `<environments>`) e integrado ao release; o caso autocontido carrega a UI com que foi processado (`Manager.prepareOutputFolder` copia `ui/` para `<caso>/iped/`). No Windows, o shim `IPED-SearchApp.exe` (launch4j, raiz do caso) executa o launcher Equinox `iped-ui` com `-vm <caso>/iped/jre/bin`.

> ℹ️ **macOS aarch64 = alvo de produto, não paridade completa.** O `materialize-products` gera o `.app` (`IPED Analysis.app`) para Apple Silicon em **qualquer** build (cross-build a partir de Windows/Linux, pois materializa todas as environments configuradas); o perfil `rcp-product-macos` (em [products/iped.rcp.product/pom.xml](products/iped.rcp.product/pom.xml)) dobra esse `.app` na `ui/` **apenas** quando se builda **num Mac**. Como no Linux, a execução usa o **Java 21 do sistema** (a `jre/` do release é a do Windows) — sem `-vm` no `.ini`. **Fora do escopo deste alvo**: assinatura/notarização do `.app`, JRE macOS embarcada e as ferramentas nativas (Sleuthkit JNI, ImageMagick, Tesseract); são etapas de empacotamento de release. Isso **não** altera a meta de paridade funcional da §1 (Windows/Linux).

O launcher **standalone** `ui/iped-ui.exe` (entrada promovida de criação de casos da feature 005, rodada **sem** o shim, antes de existir um caso) também resolve a jre 21 sozinho: o profile `rcp-product-windows` injeta `-vm ../jre/bin` no `iped-ui.ini` materializado (a `jre/` é irmã da `ui/` tanto no release quanto em `<caso>/iped/`). Sem isso o Equinox cairia no Java do PATH — e o `-Djava.security.manager=allow` aborta a VM no Java 24+ (JEP 486).

> ⚠️ **Splash nativo dá deadlock _racy_ — desabilitado via `-nosplash`**: o splash do Equinox trava em ~1/3 das subidas, em **ambos** os launchers (`iped-ui.exe` GUI e `iped-uic.exe` console): a thread `main` bloqueia no método nativo `JNIBridge._update_splash` durante `EclipseStarter.setStartLevel` (antes do Display SWT existir) e o workbench **nunca renderiza**. Por isso o `.product` passa **`-nosplash`** em `<launcherArgs><programArgs>` (100% confiável; o `<splash>` fica só como âncora de recurso, sem efeito). Diagnóstico de um boot travado: `jstack` mostra `main` parada em `_update_splash`/`setStartLevel` (CPU ~0, RSS ~120 MB); subida sadia fica em `OS.WaitMessage`→`Display.sleep`→`eventLoopIdle` (RSS ~220 MB). Para debug com console, `iped-uic.exe` serve igual (o `-nosplash` do ini vale para os dois launchers).

## 14. Threading

- **SWT é single-thread**: toda manipulação de widget na **UI thread**. Use `Display.asyncExec`/`syncExec` (substitui a regra da EDT do Swing — constituição §V).
- **Jobs longos**: `org.eclipse.core.jobs` (Jobs API do e4), **fora** da UI thread.
- **Sonda de disco possivelmente lenta** (um share que não responde bloqueia pelo timeout de rede inteiro; `Files.exists` num UNC inalcançável levou 42 s): padrão de **espera limitada**. A sonda roda em thread de fundo (pool daemon), e a UI thread espera no máximo ~200 ms e segue com o que tiver. Usos: `RecentCases.listForMenu` (existência das entradas, `PROBE_BUDGET_MILLIS` = 200; entrada pendente fica visível e é rechecada no clique) e `SourcesPage` (`SourcePathCheck`, `CHECK_BUDGET_MILLIS` = 200, timeout de 60 s; a resposta tardia volta via `asyncExec` com guarda de dispose e é descartada se o caminho mudou).
- **Trabalho que lê a instalação, caminhos do usuário ou o caso** roda num worker atrás de diálogo — `InstallationLookup` (thread daemon + `ProgressMonitorDialog` cancelável, visível só depois de 0,5 s), `CaseOpener` e `NearLiveOpenOffer` (atrás de `ProgressMonitorDialog`) — ou num runnable forked pelo container do wizard (`getContainer().run(true, …)`: validação do Summary e do Finish, lançamento, reescaneamento de perfis; funciona sem `setNeedsProgressMonitor` no JFace 3.34). Ainda na UI thread: os diálogos de perfis (§4.3).
- **Load em Job que instala modelo na UI**: capture `SourceSnapshot` + uma geração antes de ler e instale só se os dois ainda valem (§6, §7).
- **Bridges**: dentro do `SWT_AWT`, o conteúdo Swing roda na **EDT** e o JavaFX em **`Platform.runLater`**. O `Platform.setImplicitExit(false)` vem do próprio `HtmlViewer` legado, não do RCP. O marshalling entre as três threads fica em `bridge/UiThreads` (`onSwtAsync/Sync`, `onEdtAsync/Sync`, `onFxAsync`/`isFxAvailable` por reflexão). Chamadas *sync* nunca podem ser aninhadas (SWT bloqueado na EDT e vice-versa = deadlock).
- **Modelo de workers do engine intocado**: o launcher Equinox é o processo isolado da UI (R9); processamento é sempre **outro processo** (R14).

## 15. Cuidados / ⚠️

| Item | Risco |
|---|---|
| Reescrever viewer/view especializada | **Não** — bridgeie via `SwtAwtBridgeHost` (FR-028). Reescrita só dispara no cut-over, conforme inventário. |
| Reparentar o `Composite` embutido do bridge | Glitches de z-order/foco no GTK. Crie uma vez, nunca reparente. |
| Manipular widget SWT fora da UI thread | `SWTException` ("Invalid thread access"). Sempre `Display.asyncExec`. |
| Construir o conteúdo bridgeado só na criação do part (`getSession()` na hora) | O part pode nascer **antes do caso ficar READY** (aba ativa no startup, ou load lento) — `getSession()` é null até READY e o e4 **não recria** o part → fica em branco pra sempre. `AbstractBridgedPart` constrói via `buildLegacyContentIfReady()` e **reconstrói no `@UIEventTopic(CASE_OPENED)`** (T079). |
| Anexar conteúdo a um frame SWT_AWT já mostrado | O frame embutido só repinta em **resize SWT** → conteúdo anexado tarde fica invisível até o usuário redimensionar. `SwtAwtBridgeHost.setContent` força repaint (`forceSwtRepaint`, bounce de 1px) após anexar (T080). |
| Adicionar dependência direta de pacote do engine | Em vez disso, exporte o pacote no wrapper `iped.rcp.libs` (`x-internal`). |
| Cachear `CaseSession.getSource()` entre eventos | Em near-live o source é trocado (e o antigo fecha um recarregamento depois); releia pela sessão a cada `case/RELOADED`/`results/CHANGED`. Load em Job: `SourceSnapshot` + geração; part que guarda estado do source se reconstrói no `case/RELOADED` (§7). |
| Tratar `SessionClosedException` como erro | É **cancelamento** (o caso fechou ou foi trocado, rotina desde a 005): log em debug, `CANCEL_STATUS`, sem diálogo. Não engula `IllegalStateException` em geral. |
| Ler instalação, caminhos ou `profiles/` na UI thread | Pode ser um share que não responde por dezenas de segundos: use espera limitada ou worker (§14). |
| Mexer no submenu Recent Cases ou remover a purga do `LifeCycle` | Os itens gerados vão para o `workbench.xmi`; sem a purga do `@ProcessAdditions` eles aparecem duplicados no boot. Mudou o e4xmi → bumpe o `LAYOUT_VERSION` (§11). |
| Rodar o SWTBot sobre o caso de referência original | O produto grava no caso (timecache, Neo4j): use uma cópia descartável (§12.1). |
| Mudar `iped.rcp.api` | API provisória, mas trate cada mudança no contrato; só ela é compilável por terceiros. |
| Strings hardcoded na UI | Use `iped.rcp.core.i18n.Messages` + chaves em `localization/` (PT-BR + EN, 6 locales). |
| Catálogo i18n por-bundle (`OSGI-INF/l10n`) | Não — fonte única são os `.properties` do release (R7). |
| `iped.rcp.progress` como bundle OSGi | É **plain jar** de propósito (roda na JVM de processamento). |
| Escrever na evidência | Read-only (FR-004). Só bookmarks/filtros/preferências. Exceção herdada do legado: timeline e grafo bridgeados gravam no caso (§4.3). |

## 16. Checklist de PR

- [ ] Código novo comentado/documentado em **inglês** (constituição §Fluxo de Desenvolvimento item 2).
- [ ] Build FULL (`mvn clean install`) + `mvn -f iped-rcp/pom.xml clean verify` passando.
- [ ] Manipulação de widget SWT na UI thread; jobs longos via Jobs API.
- [ ] Viewers/views legadas hospedadas via bridge (sem reescrita) — divergência contida.
- [ ] Strings visíveis via `Messages` + chaves em `iped-app/resources/localization/` (PT-BR + EN).
- [ ] Se consumiu pacote do engine: adicionado ao `Export-Package` de `iped.rcp.libs` (`x-internal`).
- [ ] Mudança em `iped.rcp.api` refletida em [contracts/ui-extension-api.contract.md](../specs/004-rcp-gui-migration/contracts/ui-extension-api.contract.md).
- [ ] Cobertura: paridade headless (`iped.rcp.tests.parity`) e/ou fluxo SWTBot (`iped.rcp.tests.swtbot`); testes que usam caso rodados sobre uma cópia descartável do caso de referência (§12.1).
- [ ] Serviço headless novo declarado como **OSGi DS** (`@Component`) — sem dependência de toolkit.
- [ ] `MANIFEST.MF`/`feature.xml`/`.product` atualizados se mudou dependências de bundle.

## 17. Referências

- Plano e decisões (004, base): [specs/004-rcp-gui-migration/plan.md](../specs/004-rcp-gui-migration/plan.md), `research.md` (R1–R14), `data-model.md`, `quickstart.md`, `parity-inventory.md`, `contracts/`.
- Criação/abertura de casos + perfis (005): [specs/005-case-creation-wizard/plan.md](../specs/005-case-creation-wizard/plan.md), `research.md` (R1–R8), `data-model.md`, `contracts/` (`new-case-wizard`, `processing-launch`, `profile-editor`, `case-menu-commands`), `quickstart.md`.
- Módulos consumidos: [iped-engine/CLAUDE.md](../iped-engine/CLAUDE.md), [iped-viewers/CLAUDE.md](../iped-viewers/CLAUDE.md), [iped-geo/CLAUDE.md](../iped-geo/CLAUDE.md), [iped-app/CLAUDE.md](../iped-app/CLAUDE.md).
- Eclipse RCP/e4: <https://www.eclipse.org/eclipse/platform-ui/>
- Eclipse Tycho: <https://tycho.eclipseprojects.io/>
- Nebula Gallery/NatTable: <https://eclipse.dev/nebula/> / <https://www.eclipse.org/nattable/>
- SWTBot: <https://www.eclipse.org/swtbot/>
