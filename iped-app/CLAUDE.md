# Módulo `iped-app`

> **Empacotador final + UI Swing principal do IPED.** É aqui que tudo se junta: orquestração de bootstrap (JVM filha + classpath dinâmico), entry points (CLI de processamento e UI de análise), o `JFrame` principal (`App`), visualizações especializadas (graph Neo4j, timeline JFreeChart) e o pipeline Maven que monta o release com JRE, ferramentas externas, modelos AI e configs.
>
> **Neste branch (004)** a UI Swing convive com a nova GUI **Eclipse RCP** ([`iped-rcp/`](../iped-rcp/CLAUDE.md)), que embutia as classes deste módulo (o jar `classes`) até o T144 (2026-12-20; desde então o jar `classes` serve só ao harness de paridade da RCP) e, desde a onda 5 (2026-12-16), não hospeda mais nenhuma UI dele: a timeline da RCP é SWT desde o T141 (2026-12-15), sem o `timelinegraph/`. Até o cut-over (T059) o build default continua entregando a UI Swing, e a RCP entra com `-P rcp` (ver §5.1).

> Mudanças aqui afetam o produto **final** que o usuário roda. UI e ergonomia importam tanto quanto a corretude. Trate como camada de apresentação acoplada ao engine.

## 1. Propósito

- **Empacotar o release** (`target/release/iped-${version}/`) com tudo que o usuário precisa: JAR principal, JARs de dependência, JRE embarcado, ferramentas externas (Sleuthkit, Tesseract, ImageMagick, LibreOffice, MPlayer, RegRipper, libpff/libesedb/evtxexport/sccainfo, GraphViz...), modelos AI (DIE, Yahoo NSFW, Vosk pt/en), Python+JEP, plugins.
- **Definir os 4 entry points** principais:
  - `iped.app.bootstrap.Bootstrap` — disparador da CLI de processamento.
  - `iped.app.bootstrap.BootstrapUI` — disparador da UI de análise de caso pronto.
  - `iped.app.processing.Main` — processo filho do `Bootstrap`; orquestra ingestão + Manager (engine).
  - `iped.app.ui.AppMain` — processo filho do `BootstrapUI`; sobe a UI Swing.
  - *(perfil `-P rcp`)* `iped.app.bootstrap.SearchAppLauncher` — shim JDK-only empacotado em `lib/iped-searchapp-launcher.jar` e embrulhado pelo `IPED-SearchApp.exe` da raiz do caso: executa `<caso>/iped/ui/iped-ui.exe -vm <caso>/iped/jre/bin <caso>`, seguido dos argumentos do usuário — sem o `<caso>` quando eles têm `-multicases`, como o `AppMain` abre o multicaso no lugar do caso da pasta (T198, 2026-12-08; o `IPED-SearchApp.sh` faz o mesmo) —, e sai (feature 004, T054). Uma classe só, sem classe aninhada, e só do JDK: o jar do shim leva só o `SearchAppLauncher.class` (`SearchAppLauncherTest`, que também roda o `.sh` com o `sh` da máquina, quando há um no PATH). Desde o T228 da 004 (2026-12-19) repassa à UI as system properties dadas à JVM dele, como o `BootstrapUI` repassa as do lançador à UI Swing: os `-D` do `RuntimeMXBean.getInputArguments` (as opções do launch4j e as linhas do `IPED-SearchApp.l4j.ini` ao lado do exe) vão no fim da linha, depois de `--launcher.appendVmargs -vmargs` (ou depois do `-vmargs` do próprio usuário, sem um segundo), sem as chaves que uma linha `-D` do `<caso>/iped/ui/iped-ui.ini` define (lido na hora: o shim nunca sobrepõe uma property do produto), nem as que os vmargs do usuário definem, nem `java.class.path`/`java.library.path`; as opções de memória nunca vão, e sem `iped-ui.ini` legível nenhum desses `-D` vai (o `.sh` faz o mesmo com os `-D…` antes dos outros argumentos). Desde o T229 da 004 (2026-12-19) cria também a pasta da execução da JVM da UI, `iped-temp<n>` sob o `indexTemp` do `<caso>/iped/LocalConfig.txt` (lido como o `UTF8Properties` e o `LocalConfig.readIndexTemp` o leem, com a regra do `default`) ou sob a pasta temporária de base (o `java.io.basetmpdir`, senão o `java.io.tmpdir`, da JVM do shim), e a passa no fim da linha como `-Djava.io.tmpdir`, `-Djava.io.basetmpdir` e `-Diped.runTempDir`, depois das properties repassadas (que perdem essas chaves), como o `Bootstrap` do T213 faz com a JVM de processamento; sem `LocalConfig.txt`, ou com uma dessas chaves nos vmargs do usuário ou no `iped-ui.ini`, não cria pasta; o `main` apaga a pasta quando o lançador não sobe (o `.sh` faz o mesmo em sh POSIX; o `SearchAppLauncherTest` compara a leitura e a pasta com as do `LocalConfig`). Desde o T095 da 004 (passo 4/4, 2026-12-20) o `IPED-SearchApp.sh` exporta `GDK_BACKEND=x11` numa sessão Wayland com XWayland (`WAYLAND_DISPLAY` e `DISPLAY` definidos e `GDK_BACKEND` não definido; um vazio conta como não definido), para a pré-visualização Office da RCP embutir a janela do LibreOffice (opção (a) da linha "DS-02 (Wayland)", decisão do usuário de 2026-12-08); um `GDK_BACKEND` do usuário fica, e sem XWayland nada muda (DV-83; `SearchAppLauncherTest`). Ver §5.1.
- **Implementar a UI Swing principal** (`App.java`, ~2200 linhas) com tabela de resultados, gallery, árvores (filesystem/categorias/bookmarks/IA), painéis (metadata, filtros, evidência), aba de viewers, busca por imagem/face similar, exportação, relatórios.
- **Hospedar visualizações dockáveis** (DockingFrames): mapa (de `iped-geo`), grafo Neo4j (`graph/`), timeline (`timelinegraph/`), filtros AI, viewers do `iped-viewers`.

Versão `4.4.0-SNAPSHOT`. Java 21 + JavaFX. Empacotamento: `jar`. Main-class no `META-INF/MANIFEST.MF`: `iped.app.bootstrap.Bootstrap`.

## 2. Estrutura

```
iped-app/
├── pom.xml                              # empacotamento + 25+ executions do dependency-plugin
├── resources/                            # tudo é copiado para target/release/
│   ├── config/
│   │   ├── IPEDConfig.txt               # flags de feature do processamento
│   │   ├── LocalConfig.txt              # paths/threads/hashDB locais
│   │   ├── conf/                        # ~40 arquivos de config modular
│   │   └── profiles/{forensic,pedo,triage,fastmode,blind}/
│   ├── scripts/
│   │   ├── tasks/                       # *.js, *.py (PythonScriptTask, CSAMDetectorTask, ...)
│   │   ├── parsers/                     # PythonParserExample.py, RegistryParser plugin
│   │   └── regex_validators/
│   ├── localization/                    # 10 bundles iped-{desktop,engine,parsers,viewer,geo,utils}-messages, iped-{categories,filters,properties,ai-filters} + locales (pt_BR, es_AR, de_DE, fr_FR, it_IT)
│   ├── plugins/                         # vazio por padrão (drop-in)
│   ├── rcp/bin/                         # IPED-SearchApp.sh — shim Linux da GUI RCP (copiado p/ release/bin só com -P rcp)
│   ├── root/                            # help/, htmlreport/, iped.bat (fallback), iped.ico — os .exe (iped.exe, bin/IPED-SearchApp.exe) são GERADOS no build via launch4j (perfil windows-launchers)
│   └── checkstyle/                      # apenas para o build, não distribuído
└── src/main/java/iped/app/
    ├── bootstrap/                       # Bootstrap, BootstrapUI, SearchAppLauncher (shim RCP)
    ├── config/                          # LogConfiguration, XMLResultSetViewerConfiguration
    ├── processing/                      # Main (entry), CmdLineArgsImpl, ui/ProgressFrame, ui/ProgressConsole, ui/ProgressUiChooser, ui/SwtProgressBridge, ui/ProgressWindowClassLoader
    ├── metadata/                        # MetadataSearch, ValueCount, RangeCount, MoneyCount, LookupOrd
    ├── graph/                           # AppGraphAnalytics (Neo4j+Kharon) + renderers/
    ├── timelinegraph/                   # IpedChartsPanel, IpedXYPlot, eixos, swingworkers, cache
    └── ui/                              # App + ~135 classes Swing (incl. subpacotes)
        ├── ai/                          # filtros de IA (nudity/CSAM)
        ├── bookmarks/                   # ícones/cell renderers
        ├── columns/                     # ColumnsManager + UI
        ├── controls/                    # CSelButton, CustomButton, CheckBoxTree + table/
        ├── filters/                     # FiltersPanel, FiltererMenu
        ├── filterdecisiontree/          # operadores AND/OR/NOT
        ├── parallelsorter/              # ParallelTableRowSorter
        ├── popups/                      # FieldValuePopupMenu
        ├── splash/                      # SplashScreenManager + StartUpControl(Client)
        ├── themes/                      # ThemeManager + Theme
        ├── utils/                       # UiScale (DPI), PanelsLayout (persist do layout)
        └── viewers/                     # TextViewer, HexSearcherImpl, AttachmentSearcherImpl
```

Total: ~250 arquivos Java.

## 3. Entry points e Bootstrap

> **Transição (feature 005, FR-020/FR-021)**: `Bootstrap`/`iped.exe` é a entrada **headless** (CLI, automação, scripts, servidores) e **permanece distribuída e inalterada**. A **criação/abertura interativa de casos** passou a ser a GUI RCP (`ui/iped-ui` ▸ File ▸ New/Open Case; o wizard chama `java -jar iped.jar` out-of-process, não `iped.exe`). Ou seja: `iped.exe` deixou de ser a porta **promovida** para criação interativa, mas segue válido headless. Ver [iped-rcp/CLAUDE.md](../iped-rcp/CLAUDE.md) §11.1.

### 3.1 `Bootstrap` ([`iped/app/bootstrap/Bootstrap.java`](src/main/java/iped/app/bootstrap/Bootstrap.java))

Lança uma **JVM filha** com classpath e flags montados dinamicamente. Responsabilidades:

1. **Parsing de `-Xms`/`-Xmx`** — valida contra RAM física, clamp a 32500 MB; default = `(factor) × RAM` (factor = 0.25 para `Bootstrap`, 0.5 para `BootstrapUI`).
2. **Detecção de JRE** — embarcado em `${root}/jre/` (Windows) ou `java.home` do sistema. Mostra warning de versão via `Util.getJavaVersionWarn()`.
3. **Carregamento de configs e pasta temporária da execução** — `Configuration.getInstance().loadConfigurables(configPath, false)` (sem o `LocalConfig`). Num processamento (`isProcessingRun()`: a classe principal é o `Main`; o `BootstrapUI` segue como antes, e a UI Swing no Java 21 grava os temporários dela no temp do sistema — a proposta T219 da 004, que os levaria à pasta da execução, foi recusada pelo usuário em 2026-12-22: essa UI sai no cut-over), o `Bootstrap` cria a pasta temporária da execução antes de lançar a JVM filha (T213, research R18 da 004): lê só a chave `indexTemp` do primeiro `LocalConfig.txt` do `ConfigurationDirectory` (o da raiz, o mesmo em que o `LocalConfig` da JVM filha decide a pasta; `LocalConfig.readIndexTemp`), sem validar as outras chaves — um valor inválido nelas segue falhando na JVM filha —, e cria `iped-temp<n>` com `LocalConfig.createRunTempFolder`, sob o `indexTemp` ou, com `indexTemp = default` ou sem como criá-lo, sob a pasta temporária de base. A JVM filha recebe `-Djava.io.tmpdir=<pasta da execução>`, `-Djava.io.basetmpdir=<pasta temporária de base>` (o `java.io.tmpdir` do `Bootstrap`) e `-Diped.runTempDir=indexTemp|base` (`LocalConfig.SYS_PROP_RUN_TEMP_DIR`), no lugar dos `java.io.tmpdir`, `java.io.basetmpdir` e `iped.runTempDir` que os argumentos e as propriedades de sistema da JVM pai trariam (`buildCommand`, `tempFolderOptions`); o `LocalConfig` dela, avisado pelo `iped.runTempDir`, adota a pasta sem criar outra. Motivo: desde o JDK 17 o `File.createTempFile` e o `Files.createTempFile` usam o `java.io.tmpdir` da subida da JVM, e a troca em tempo de execução que o `LocalConfig` faz deixava no `%TEMP%` os temporários do processamento (`apache-tika-*.tmp`, Java 2D, ImageIO, POI). Sem como criar a pasta, a JVM filha recebe o `java.io.tmpdir` do `Bootstrap` e cria a dela como antes. O que precisa durar além da execução ou ser visto pelo `Bootstrap` fica na pasta de base (`LocalConfig.getBaseTempDir()`): o log quando `<raiz>/log` não aceita escrita (`LogConfiguration`; é lá que o `ProcessingLaunchService.processingTempDir()` da RCP o procura) e os arquivos de controle do splash (`StartUpControl.getTempFolder()`, `iped-start`). Coberto pelo `BootstrapRunTempFolderTest` (linha de comando, limpeza e uma JVM filha de verdade, a `RunTempFolderProbe`: `File.createTempFile`, `Files.createTempFile` e o `TemporaryResources` do Tika gravam na pasta da execução, adotada pelo `LocalConfig`) e pelo `ProcessingBaseTempFolderTest`.
4. **Classpath dinâmico**:
   - `iped.jar` (ou `lib/iped-search-app.jar` quando `iped.ui.report` está setado).
   - `pluginConfig.getTskJarFile()` — JAR do Sleuthkit.
   - `pluginConfig.getPluginFolder() + "/*"` — todos os JARs em `plugins/`.
   - JARs do UNO (LibreOffice) via `LibreOfficeFinder` + `UNOLibFinder.addUNOJars(...)`.
5. **Flags JVM fixas** (sempre passadas; `Bootstrap.getCustomJVMArgs()`):
   ```
   -XX:+IgnoreUnrecognizedVMOptions
   -XX:+HeapDumpOnOutOfMemoryError
   -Djava.security.manager=allow          # o engine instala SecurityManager (Java 21; aborta no Java 24+/JEP 486)
   --add-exports=java.desktop/com.sun.imageio.plugins.common=ALL-UNNAMED   # png-reader patchado
   --add-exports=java.desktop/sun.awt.image=ALL-UNNAMED
   --add-opens=java.base/java.util=ALL-UNNAMED
   --add-opens=java.base/java.util.concurrent=ALL-UNNAMED
   --add-opens=java.base/java.lang=ALL-UNNAMED
   --add-opens=java.base/java.math=ALL-UNNAMED
   --add-opens=java.base/java.net=ALL-UNNAMED
   --add-opens=java.base/java.io=ALL-UNNAMED
   --add-opens=java.base/java.nio=ALL-UNNAMED
   --add-opens=java.base/java.text=ALL-UNNAMED
   --add-opens=java.base/sun.nio.ch=ALL-UNNAMED
   ```
   No Windows, `-Djavax.net.ssl.trustStoreType=WINDOWS-ROOT` (issue #1719). Em todos os SOs, `-Djava.net.useSystemProxies=true` (#1446) e `-Dsun.net.http.allowRestrictedHeaders=true` (upstream #3041, cabeçalhos CORS do Google Maps no WebView). Esta última **não tem efeito no Java 21 do fork**: desde o Java 12 o WebView do JavaFX manda as requisições http(s) pelo `HTTP2Loader` (`java.net.http`), não pelo `HttpURLConnection`, e o `GoogleTileURLConnection` (protocolo `ipedgoogletile:`) só repassa cabeçalhos não restritos. Ela fica no `Bootstrap` para seguir o upstream (um TODO de lá a remove na migração para o Java 25, #1522); não a copie para os `vmArgs` do `iped-ui.product`.
6. **Workaround JDWP** (debug) — se a JVM pai está com `agentlib:jdwp ... server=y`, incrementa a porta para evitar conflito (PR #1119).
7. **Redirect de streams e limpeza da pasta temporária** — `redirectStream()` daemon threads copiam stdin/stdout/stderr entre pai e filho. Linhas iniciadas com `IpedSubProcessTempFolder: ` são capturadas para limpeza de temp em shutdown: na saída, `cleanTempFolders` limpa a pasta da execução criada pelo `Bootstrap` (item 3; também quando a JVM filha falha antes de informá-la) e a informada, quando é outra (a do `BootstrapUI`, ou a que a JVM filha criou sem a do `Bootstrap`), apagando tudo menos uma subpasta `index` (o índice em SSD de uma execução interrompida, para o `--continue`) e a própria pasta quando não há `index` (T213).
8. **Splash** — `configLoaded()` (overridável) chama `new SplashScreenManager().start()`.

**Hooks de subclasse**:
- `isToDecodeArgs()` — `true` em `Bootstrap`, `false` em `BootstrapUI`.
- `getDefaultClassPath(Main iped)` — root da cadeia de classpath.
- `getMainClassName()` — qual classe rodar na JVM filha.
- `getRAMToHeapFactor()` — proporção de heap default.
- `isProcessingRun()` — `true` quando a classe principal é o `Main` (processamento): só então o `Bootstrap` cria a pasta temporária da execução (item 3).
- `configLoaded()` — hook pós-load de configs (splash, etc.).

### 3.2 `BootstrapUI` ([`iped/app/bootstrap/BootstrapUI.java`](src/main/java/iped/app/bootstrap/BootstrapUI.java))

Subclasse pequena. Diferenças:
- `isToDecodeArgs()` → `false` (sem CLI parsing — apenas abre caso).
- Classpath default = `lib/iped-search-app.jar`.
- `getMainClassName()` → `iped.app.ui.AppMain`.
- Heap factor = `0.5f`.

### 3.3 `Main` ([`iped/app/processing/Main.java`](src/main/java/iped/app/processing/Main.java))

Roda na JVM filha. Orquestra o **processamento de caso**:
1. Parsing CLI via `CmdLineArgsImpl` (JCommander).
2. `Configuration.getInstance().loadConfigurables(...)` — todos `Configurable<?>` do engine + parsers.
3. `LogConfiguration` redireciona logs para `IPED-Processing.log` no caso.
4. `Manager` (engine) é instanciado e executado.
5. UI de progresso — seleção em `ProgressUiChooser` (feature 004, US4/T039):
   - Janela **SWT standalone** (`iped.rcp.progress.ProgressWindow`, módulo do reactor RCP) quando os jars estão implantados (descoberta via `SwtProgressBridge`: classpath → `-Diped.progress.ui.dir`/env `IPED_PROGRESS_UI_DIR` → `<root>/ui/progress`). O build padrão NÃO depende de SWT (carga reflexiva). Desde 2026-12-01 o build `-P rcp` popula `<root>/ui/progress/` (o jar da janela + o SWT 3.126 da plataforma). **Loader** (T098, item 6, 2026-12-05): os jars da pasta carregam num `ProgressWindowClassLoader` (subclasse de `URLClassLoader` só do bridge; `SwtProgressBridge.newWindowLoader`), filho do class loader do `iped.jar`. Classes `org.eclipse.swt.*` e `iped.rcp.progress.*`, recursos `org/eclipse/swt/**` e `iped/rcp/progress/**` e bibliotecas nativas na raiz de um jar (`swt-*.dll`, `libswt-*.so`, `WebView2Loader.dll`) vêm **primeiro da pasta** e do pai só se ela não as tiver; o resto vem do pai, então `UIPropertyListenerProvider`, os tipos do engine e o SLF4J são os mesmos objetos `Class` do processamento. Motivo: o `Class-Path` do `iped.jar` traz o `lib/swt-4.527.jar` (SWT win32 de 2015 do `iped-viewers-impl`, para o NOA), que com o `URLClassLoader` pai-primeiro anterior respondia por `org.eclipse.swt.*` — no smoke Windows de 2026-12-05 cada atualização com tempo de tarefa falhava com `NoSuchMethodError` (`Color(int,int,int)`), e no Linux as nativas win32 nem carregariam. O log traz `SWT progress window loaded from <pasta>` e, logo depois, `SWT progress window uses the SWT of <jar>`. Uma raiz de instalação cuja janela não carregou (sem pasta, sem jar ou carga com falha) não é tentada de novo na JVM: o diálogo de erro de inicialização depois de uma abertura que falhou não monta um segundo loader sobre os mesmos jars nem repete o aviso (auditoria da onda 2, 2026-12-06). Coberto pelo `SwtProgressBridgeLoaderTest` (`src/test/java/iped/app/processing/ui/`: o SWT da plataforma, na `swt.version` do `iped-rcp/pom.xml`, do `~/.m2` ou do cache p2 contra o SWT 4.527 do classpath de teste, pulado sem o jar, e um `-Diped.progress.test.swt.jar` inexistente falha; pastas sintéticas; fallback, com o escolhedor recebendo o que o bridge devolveu; janela cujo inicializador falha, carregada uma vez só). O smoke Windows num release da raiz passou em 2026-12-06 (`rel-2`, integração da onda 2: o log traz o SWT 3.126 do `ui/progress/` e nenhuma falha de atualização da janela; T098); falta a perna Linux (T154). Sem a janela (pasta ausente, vazia ou quebrada), cai no `ProgressFrame`.
   - `ProgressFrame` (Swing) — fallback quando a janela SWT não está implantada (até o cut-over T059).
   - `ProgressConsole` (texto) quando `--nogui` (inalterado) ou sem display (fallback automático, contrato progress-ui-events).
6. Eventos atualizam UI via `UIPropertyListenerProvider` (event bus, publicador inalterado — consumidor SWT registra-se como listener não-UI e marshala com `Display.asyncExec`).
7. Falha na inicialização (pasta de configuração ou perfil, log, `loadConfigurables`, UI de progresso — as falhas do processamento em si o `startManager` trata): o `catch` do `main` imprime o stack trace (no log, se já configurado) e, sem `--nogui`, abre o diálogo SWT de erro de inicialização (`SwtProgressBridge.showStartupError`, T041). Desde o T147 (2026-12-06) o texto vem dos catálogos do engine — `Main.StartupError` + `Main.StartupError.Log` e o caminho do log, ou `Main.StartupError.NoLog` quando não há arquivo de log (`--nologfile`, ou falha antes do log) — e não mais do `e.toString()`, que só volta se os catálogos não forem lidos (`Main.startupErrorMessage`, coberto pelo `MainStartupErrorMessageTest`; toque no `Main` permitido pela linha do T147, FR-028).

Construtores adicionais para integração com **ASAP** (sistema de gerenciamento de casos da PF): recebem `List<File> reports`, `output`, `configPath`, `logFile`, `keywordList` direto.

Argumentos CLI principais (em `CmdLineArgsImpl`, JCommander):
- `-d`/`-data /path/to/source` — fonte de dados (repetível; `-dname` dá nome de exibição).
- `-o`/`-output /path/to/case` — pasta de saída.
- `-l`/`-keywordlist keywords.txt` — lista inicial de palavras-chave.
- `-profile {forensic|pedo|triage|fastmode|blind|<perfil de usuário>}` — perfil.
- `--nogui` — sem janela de progresso (console). **Nunca** é passado pelo wizard RCP (FR-008).
- `--nologfile` — log na saída padrão.
- `-ocr {category|bookmark}` — OCR seletivo; `-nocontent` — não exporta conteúdo de uma categoria/bookmark no relatório.
- `-asap file.asap` — modo ASAP.
- `-tz`/`-timezone GMT-3` — timezone das datas FAT; `-b` (block size), `-p` (senha de imagem/volume).
- `-remove evidenceName` / `--append` / `--continue` / `--restart`; também `--portable`, `--addowner`, `--nopstattachs`, `--downloadInternetData`, `-splash`, `-X` (opções extras de módulo).
- `--yara-only` — reaplica só o YARA-X sobre caso pronto (requer `-d`+`-o`, implica `--continue`; ver `iped-engine/CLAUDE.md` §22).

### 3.4 `AppMain` ([`iped/app/ui/AppMain.java`](src/main/java/iped/app/ui/AppMain.java))

Roda na JVM filha de `BootstrapUI`. Sobe a UI:
1. Detecta `casePath`: se o JAR está em `{case}/iped/lib/iped-search-app.jar`, usa o caso parent automaticamente.
2. Suporta `-multicases multicases.txt` (lista de casos).
3. Inicializa logger em `IPED-SearchApp.log`.
4. `UiScale.loadUserSetting()` — escala DPI conforme `~/.iped/UiScale.txt` (chave `uiScale` → `sun.java2d.uiScale`).
5. `Configuration.getInstance().loadConfigurables(...)`.
6. `App.get().init(logConfig, isMultiCase, casesPathFile, processingManager, libDir)`.
7. `UICaseDataLoader.execute()` — carrega caso em `SwingWorker`.
8. Opcionalmente recebe `Manager processingManager` para permitir UI durante processamento (modo "interactive").
9. Se Windows e `AnalysisConfig.getCopyJREToUserHome()`, copia JRE para `~/.iped/jre-${version}/` em thread daemon (evita lock em runs paralelos).

## 4. `App` — JFrame principal

[`iped/app/ui/App.java`](src/main/java/iped/app/ui/App.java) — singleton (`App.get()`), `JFrame`, implementa `WindowListener`, `IMultiSearchResultProvider`, `GUIProvider`.

### Componentes principais

**Tabelas**:
- `resultsTable` (`HitsTable`) — tabela central com `ResultTableModel`.
- `subItemTable`, `parentItemTable`, `duplicatesTable`, `referencesTable`, `referencedByTable` — tabelas auxiliares (subitens, pai, duplicatas por hash, referências cruzadas).
- `gallery` (`GalleryTable`) — visualização em galeria com `GalleryModel`.

**Árvores**:
- `tree` — filesystem (com `TreeListener`, `TreeViewModel`).
- `categoriesTree` (`CategoryTreeModel`, `CategoryTreeListener`).
- `bookmarksTree` (`BookmarksTreeModel`, `BookmarksTreeListener`).
- `aiFiltersTree` (`AIFiltersTreeListener`).

**Painéis**:
- `metadataPanel` — metadados do item selecionado.
- `filtersPanel` (`FiltersPanel`) — filtros salvos e ativos.
- `evidencePanel` — detalhes da evidência.

**Busca/filtros**:
- `QueryComboBox`, `FilterComboBox` — histórico de queries e filtros.
- `FilterManager` — combinação AND/OR/NOT de filtros.
- `SimilarImagesFilterPanel` + `SimilarImagesFilterer`.
- `SimilarFacesFilterPanel` + `SimilarFacesSearchFilterer`.
- `SimilarDocumentFilterer`, `DuplicatesFilterer`.

**Visualização**:
- `ViewerController` — orquestra `MultiViewer` (de `iped-viewers`) + viewers específicos.
- `AppGraphAnalytics` — grafo Neo4j interativo.
- `IpedChartsPanel` — timeline.
- Aba "Map" — fornecida por `MapViewer` (em `iped-geo`).

**Docking**: `dockingControl` (`CControl` da `DockingFrames`) hospeda todos os `DefaultSingleCDockable`s. Layout é persistido via `PanelsLayout` em `ui/utils/`.

### Ciclo de vida típico

```
App.get().init(...)
   ├─ SwingUtilities.invokeAndWait(this::createGUI)
   │   ├─ inicializa JTable/JTree/JPanel
   │   ├─ dockingControl.addDockable(...) para cada aba
   │   ├─ registerKeyBindings()
   │   └─ ThemeManager.applyTheme()
   └─ UICaseDataLoader (SwingWorker)
       ├─ appCase = new IPEDMultiSource(...)
       ├─ resultsTable.setModel(...)
       └─ firePropertyChange("iped", null, appCase)
```

## 5. Visualizações especializadas

### `graph/` — Análise de comunicações (Neo4j)

Renderização interativa via **Kharon** (`com.github.filipesimoes:kharon:0.1.6`).

O Neo4j 5 roda **out-of-process** (servidor Bolt em JVM filha, classpath `lib/neo4j/` do módulo [`iped-graph-server`](../iped-graph-server/)). A UI fala com ele via `GraphService` do engine (`neo4j-java-driver`). O `lib/neo4j/` vem do `Neo4jChildLauncher` do engine, relativo ao jar do engine (no caso, `<caso>/iped/lib/`; [iped-engine/CLAUDE.md](../iped-engine/CLAUDE.md) §23).

Classes-chave:
- `AppGraphAnalytics` — componente Swing principal; integra com Neo4j via `GraphService` (engine). A GUI RCP deste release não tem grafo (decisão DS-08, 2026-12-08).
- `GraphModel` — converte nós Neo4j em `Node` da Kharon (sizing, labels, types).
- `GraphSidePanel`, `GraphStatusBar`, `GraphToolBar` — UI auxiliar.
- `GraphVizIpedResolver` — usa GraphViz (em `tools/graphviz/`) para layouts.
- Renderers por tipo de nó em [`graph/renderers/`](src/main/java/iped/app/graph/renderers): `PersonNodeRenderer`, `EmailNodeRenderer`, `PhoneNodeRenderer`, `CarNodeRenderer`, `MoneyNodeRenderer`, etc.
- Ações: `ExpandSelectedAction`, `ConnectSelectedAction`, `FindPathsAction`, `SearchLinksDialog`, `ApplyGraphLayoutAction`, `FilterSelectedEdges`, `ExportImageAction`, `ExportLinksAction`/`ExportLinksWorker`.
- Workers: `AddNodeWorker`, `AddRelationshipWorker`.

### `timelinegraph/` — Timeline

Estende JFreeChart via dependência custom `com.github.sepinf-inc:jfreechartextensions`.

Classes-chave:
- `IpedChartsPanel` — painel com múltiplos plots. A seam `IpedChartsPanel.GUIHost` do fork, por onde a GUI RCP injetava o host dela na timeline bridgeada, saiu em 2026-12-22 (T143, DS-07(h), decisão do usuário de 2026-12-08) com as outras correções que só serviam ao bridge: o painel, o `IpedChartPanel`, o `IpedTimelineDataset`, os popups e o `ui/CaseSearcherFilter` voltaram ao código do upstream (`7af4f001a`), com os casts para `App`/`ColumnsManager`. O fork mantém neste pacote só o que vale na UI Swing — `ensureEventNamesPopulated()` (T077), que o `IndexTimeStampCache` chama antes de montar o cache, porque nada faz o build esperar a thread que preenche os nomes de evento, e a espera guardada do mesmo `IndexTimeStampCache` (T076) — e a migração Java 21 (`HexFormat` no `CachePersistance`, `System.arraycopy` no `CacheTimePeriodEntry`). A GUI RCP tem o gráfico dela, em SWT, sobre o núcleo `iped.rcp.core.timeline` (T140/T141, 2026-12-15).
- `IpedChartPanel` — chart individual; `IpedXYPlot`, `IpedCombinedDomainXYPlot`.
- Eixos customizados: `IpedDateAxis`, `IpedHourAxis`, `IpedNumberAxis`.
- Renderers: `IpedStackedXYBarRenderer`.
- Cache: `EventTimestampCache`, `TimelineCache`, [`cache/persistance/PersistedArrayList`](src/main/java/iped/app/timelinegraph/cache/persistance) — armazenamento em disco para datasets grandes.
- Interação: `IpedTimelineMouseWheelHandler`.
- Subpacotes `datasets/`, `dialog/`, `popups/`, `swingworkers/`.

### `metadata/` — Agregações para filtros

Estatísticas sobre valores únicos por campo (counts, ranges, money).
- `MetadataSearch`, `MetadataSearchable` (marker).
- `ValueCount`, `SingleValueCount`, `RangeCount`, `MoneyCount`.
- `ValueCountQueryFilter`, `LookupOrd`.

### 5.1 Relação com a nova GUI RCP (`iped-rcp`, features 004/005)

Este módulo é, ao mesmo tempo, **fonte** da GUI RCP e **dependência** dela:
- O jar **`classes`** (execution `attach-classes-jar`, todas as classes) era embutido no wrapper OSGi `iped.rcp.libs`, que levava **todo** o `iped-app`, inclusive a UI Swing, para o class space da GUI RCP. Pela decisão PRJ-2 (a) do usuário (2026-12-08), saiu do wrapper no T144 (2026-12-20): o wrapper passou a depender de `iped-engine`, `iped-geo` e `iped-bfac`, sem os jars que só a UI Swing usa (DockingFrames, Kharon, JFreeChart, jcalendar, viewer do IcePDF, DeltaHex Swing), e o jar `classes` serve só ao harness de paridade (dependência de teste, oráculos legados) até a poda; a RCP lê cópias próprias dos ícones (T207). O jar sem classifier é sobrescrito pelo subset do hashdb, e por isso o harness usa o classifier.
- Classes legadas que a GUI RCP **hospedava sem reescrita** via `SWT_AWT`: `timelinegraph/IpedChartsPanel` (até o T141, 2026-12-15) e o `MapViewer` de `iped-geo` (até o T137 (2/2), mesma data). Desde a onda 5 nenhuma classe de UI deste módulo roda na RCP, e desde o T143 (2026-12-20), que apagou o bridge da RCP, nenhuma classe da RCP preenche campos do singleton `App.get()` (`appCase`, `casesPathFile`) nem importa o `App`: um comportamento novo aqui que a RCP deva ter é porte, em `iped-rcp/`.
- Também usados pela RCP: `processing/ui/{ProgressUiChooser,SwtProgressBridge,ProgressWindowClassLoader}` (janela de progresso SWT na JVM de processamento, §3.3). O `~/.iped/UiScale.txt` é compartilhado, mas desde o T124 (2026-12-01) a RCP o lê e grava com o próprio `UiScaleSettings` (`iped.rcp.app.settings`, mesmo formato), sem a classe `ui/utils/UiScale`.
- A UI Swing continua sendo o **default** do build até o cut-over (**T059**: remover `ui/**`, `BootstrapUI`/`AppMain`, `create-search-jar` e deps exclusivas; pela decisão do usuário de 2026-12-08, sai também o `tools/graphviz`, execution `unpack-graphviz`, que só o grafo da UI Swing usa). Mudanças de comportamento em `ui/` e `timelinegraph/` valem só para a UI Swing desde a onda 5 (a RCP não as hospeda mais): enquanto as duas UIs coexistem, leve-as também à RCP, por porte, ou registre a lacuna na 004 (paridade, FR-028).
- Mapa completo do acoplamento: [iped-rcp/CLAUDE.md](../iped-rcp/CLAUDE.md) §4.2.

## 6. Build e empacotamento

[`iped-app/pom.xml`](pom.xml) é o pom **mais complexo** do projeto. Estratégia: depender de **artefatos zip** (publicados em `https://gitlab.com/iped-project/iped-maven` e jitpack) que contêm binários nativos, e usar `maven-dependency-plugin` para descompactar em `target/release/`.

### Dependências Maven (jar) diretas

```xml
<dependency> <groupId>iped</groupId> <artifactId>iped-engine</artifactId> </dependency>
<dependency> <groupId>iped</groupId> <artifactId>iped-geo</artifactId>    </dependency>
<dependency> <groupId>iped</groupId> <artifactId>iped-graph-server</artifactId> <classifier>neo4j</classifier> <type>zip</type> </dependency> <!-- só p/ o unpack-graph-server; exclusions=* -->
<dependency> <groupId>com.beust</groupId>           <artifactId>jcommander</artifactId>            <version>1.72</version>   </dependency>
<dependency> <groupId>org.dockingframes</groupId>   <artifactId>docking-frames-common</artifactId> <version>${dockingframes.version}</version> <!-- 1.1.2 --> </dependency>
<dependency> <groupId>com.github.filipesimoes</groupId> <artifactId>kharon</artifactId>            <version>0.1.6</version>  </dependency>
<dependency> <groupId>com.toedter</groupId>          <artifactId>jcalendar</artifactId>             <version>1.4</version>    </dependency>
<dependency> <groupId>com.github.sepinf-inc</groupId><artifactId>jfreechartextensions</artifactId> <version>5d6b903...</version></dependency>
```

### Artefatos descompactados (`maven-dependency-plugin` executions)

| Execution ID | Artefato | Versão | Destino |
|---|---|---|---|
| `unpack-jre` | `java:jre` | `21.0.11` (Liberica Full FX) | `${release.dir}` (zip com `jre/` no topo) |
| `unpack-graph-server` | `iped:iped-graph-server:neo4j` (zip) | `${project.version}` | `${lib.dir}` → `lib/neo4j/` (stack Neo4j 5 + antlr 4.13 isolado do `lib/` plano) |
| `unpack-python` | `org.python:python-jep-dlib` | `3.9.12-4.0.3-19.23.1-2` | `${release.dir}` |
| `unpack-esedbexport` | `libyal:libesedb` | `20151213.1` | `${tools.dir}` |
| `unpack-pffexport` | `libyal:libpff` | `20131028` | `${tools.dir}` |
| `unpack-msiecfexport` | `libyal:libmsiecf` | `20160421.1` | `${tools.dir}` |
| `unpack-agdbinfo` | `libyal:libagdb` | `20181111.1` | `${tools.dir}` |
| `unpack-evtexport` | `libyal:evtexport` | `20180317.1` | `${tools.dir}` |
| `unpack-evtxexport` | `libyal:evtxexport` | `20170122.1` | `${tools.dir}` |
| `unpack-sccainfo` | `libyal:sccainfo` | `20240427` | `${tools.dir}` |
| `unpack-rifiuti` | `abelcheung:rifiuti2` | `0.7.0` | `${tools.dir}` |
| `unpack-imagemagick` | `org.imagemagick:imagemagick-zip` | `7.1.1-43-q8-x64+dlls` | `${tools.dir}` |
| `unpack-tesseract` | `tesseract:tesseract-zip` | `5.3.2-24-g3922_1` | `${tools.dir}` |
| `unpack-mplayer` | `mplayer:mplayer-zip` | `6.2.0-r38109` | `${tools.dir}` |
| `unpack-sleuthkit-dlls` | `org.sleuthkit:sleuthkit-dlls` | `4.11.1-p3` | `${tools.dir}` |
| `unpack-graphviz` | `graphviz:graphviz` | `2.38` | `${tools.dir}/graphviz` |
| `unpack-die` | `led:die` | `20230125` | `${release.dir}/models` |
| `unpack-vosk-model-en` | `vosk:vosk-model-small-en-us` | `0.15` | `${release.dir}/models/vosk` |
| `unpack-vosk-model-pt` | `vosk:vosk-model-small-pt` | `0.3` | `${release.dir}/models/vosk` |
| `unpack-nativeview` | `libre-office:nativeview-dll` | `1.0.1` | `${lib.dir}` |
| `copy-libreoffice` | `libre-office:libreoffice` | `6.1.5-p3` | `${tools.dir}/libreoffice.zip` |
| `copy-caffviewer` | `de.caff:caffviewer` | `3.13.07` | `${tools.dir}/caffviewer` |
| `copy-stanfordCoreNLP` | `edu.stanford.nlp:stanford-corenlp` | `3.8.0` | `${plugin.dir}` |
| `copy-java-dbx` | `net.sf:java-dbx` | `1.1-p6` | `${plugin.dir}` |
| `copy-telegram-decoder` | `com.github.sepinf-inc.telegram-decoder:telegram-decoder-impl` | `1.0.16` (`${telegram.version}`) | `${plugin.dir}` |
| `copy-nsfw-model` | `yahoo:nsfw-keras` | `1.0.0` | `${release.dir}/models` |
| `download-regripper` | RegRipper3.0 (via GitHub, `download-maven-plugin`) | `3.0-p3` | `${tools.dir}/regripper` |

### Outputs do `maven-jar-plugin`

| Execução | Saída | Main-Class |
|---|---|---|
| `create-jar` | `${release.dir}/iped.jar` | `iped.app.bootstrap.Bootstrap` |
| `create-search-jar` | `${lib.dir}/iped-search-app.jar` | `iped.app.bootstrap.BootstrapUI` |
| `create-webapi-jar` | `${lib.dir}/iped-webapi.jar` | `iped.engine.webapi.Main` |
| `create-hashdb-jar` | `${lib.dir}/iped-hashdb.jar` | `iped.engine.hashdb.HashDBTool` (apenas `**/hashdb/*`) |
| `attach-classes-jar` | artefato anexado `iped-app-<ver>-classes.jar` (todas as classes) | — (consumido só pelo harness de paridade da GUI RCP, como dependência de teste, desde o T144; antes, também pelo wrapper `iped.rcp.libs`) |
| `create-searchapp-launcher-jar` *(só `-P rcp`)* | `${lib.dir}/iped-searchapp-launcher.jar` | `iped.app.bootstrap.SearchAppLauncher` (apenas essa classe) |

`copy-dependencies` joga todos os JARs em `${lib.dir}`. Splash-screen é `iped/app/splash/iped.png` (embutido).

**Launchers nativos** (perfil `windows-launchers`, ativo só no Windows, `launch4j-maven-plugin`): `l4j-iped` → `iped.exe` (console, embrulha `iped.jar`) e `l4j-searchapp` → `bin/IPED-SearchApp.exe` (GUI, embrulha `${searchapp.launcher.jar}`: `lib/iped-search-app.jar` no build default; o shim RCP `lib/iped-searchapp-launcher.jar` com `-P rcp`). Os `.exe` não estão mais versionados em `resources/root/`.

**Perfil `rcp`** (mesmo id do perfil raiz que adiciona o reactor `iped-rcp`): troca `searchapp.launcher.jar`, gera o jar do shim e copia `resources/rcp/bin/IPED-SearchApp.sh` para `release/bin/`, com `chmod 755` (T240: execução `chmod-rcp-searchapp-sh` do `maven-antrun-plugin` 3.1.0, na fase `package` da cópia e declarado só no perfil, como último plugin dele, para o Maven rodá-lo depois da cópia — conferido pelo `SearchAppLauncherTest`; no Windows o `chmod` do Ant não faz nada). A cópia na raiz do caso ganha o bit no processamento (`Manager.prepareOutputFolder`, T240). O produto RCP em `release/ui/` **não** é copiado aqui: quem faz isso é `iped-rcp/products/iped.rcp.product/pom.xml` (`copy-product-to-release-ui`, fase `verify`), porque o reactor RCP depende do `iped-app`. Recursos extras: `copy-yara-x` (`../tools/yara-x` → `tools/yara-x`, fase `validate`).

### `maven-resources-plugin` executions

- `copy-resources` — `resources/root` + `LICENSE.txt`/`ThirdParty.txt`/`ReleaseNotes.txt` em `${release.dir}`.
- `copy-localization` — `resources/localization/` em `${release.dir}/localization`.
- `copy-licenses` — `licenses/` em `${release.dir}/licenses`.
- `copy-config` — `resources/config/` em `${release.dir}/` (vira `IPEDConfig.txt`, `LocalConfig.txt`, `conf/`, `profiles/`).
- `copy-plugin-resources` — `resources/plugins/` em `${plugin.dir}`.
- `copy-scripts` — `resources/scripts/` em `${release.dir}/scripts`.

### Resultado final em `target/release/iped-4.4.0/`

```
├── iped.jar                         (Bootstrap)
├── iped.exe (Windows launcher; gerado por launch4j → jre/ embarcado. Perfil `windows-launchers` no pom; `iped.bat` é fallback)
├── jre/                             (JRE embutido)
├── lib/
│   ├── iped-search-app.jar          (BootstrapUI)
│   ├── iped-searchapp-launcher.jar  (só -P rcp: shim SearchAppLauncher)
│   ├── iped-webapi.jar              (Web API)
│   ├── iped-hashdb.jar              (HashDB CLI)
│   ├── neo4j/                       (stack Neo4j 5 out-of-process — iped-graph-server)
│   ├── nativeview/                  (NOA native libs)
│   └── *.jar                        (todas as deps)
├── ui/                              (só -P rcp: produto Eclipse RCP iped-ui[.exe] + plugins-ext/ — copiado pelo reactor iped-rcp; Manager copia p/ <caso>/iped/ui)
├── tools/                           (binários nativos descompactados, incl. yara-x/)
├── conf/                            (configs)
├── profiles/                        (presets)
├── scripts/{tasks,parsers,regex_validators}/
├── localization/
├── plugins/
├── models/                          (DIE, NSFW, Vosk)
├── licenses/
├── bin/ (IPED-SearchApp.exe via launch4j; IPED-SearchApp.sh só -P rcp), help/, htmlreport/
├── LICENSE.txt, ThirdParty.txt, ReleaseNotes.txt
└── python/                          (do JEP)
```

## 7. UI: convenções e padrões

| Sufixo | Significado | Exemplos |
|---|---|---|
| `*Manager` | Gerencia ciclo de vida/estado | `BookmarksManager`, `FilterManager`, `ColumnsManager`, `IconManager`, `ThemeManager` |
| `*Controller` | Orquestra lógica | `ViewerController`, `FilterTableHeaderController`, `BookmarksController` |
| `*Listener` | `ActionListener`/`MouseListener`/`*Listener` | `ResultTableListener`, `TreeListener`, `HitsTableListener`, `GalleryListener` |
| `*Model` | `TableModel`/`TreeModel` | `ResultTableModel`, `CategoryTreeModel`, `GalleryModel`, `DuplicatesTableModel` |
| `*Renderer` | Renderização Swing | `TableCellRenderer`, `TreeCellRenderer`, `BookmarkTreeCellRenderer`, `CategoryTreeCellRenderer` |
| `*Dialog` | `JDialog` | `HashDialog`, `ReportDialog`, `ExportLinksDialog` |
| `*Panel` | `JPanel` | `MetadataPanel`, `FiltersPanel`, `GraphSidePanel` |
| `*Action` | `AbstractAction` (menu/toolbar) | `ExpandSelectedAction`, `FindPathsAction`, `ExportImageAction` |
| `*Worker` | `SwingWorker` async | `UICaseDataLoader`, `AddNodeWorker`, `ExportLinksWorker` |
| `*Filterer` | Combina filtros (`IResultSetFilterer`) | `SimilarImagesFilterer`, `DuplicatesFilterer`, `DynamicDuplicateFilter`, `CaseSearcherFilter` |

## 8. Threading

- **EDT do Swing**: toda manipulação de componente `JFrame`/`JTable`/`JTree`/... deve estar lá. `App.createGUI()` é chamado via `SwingUtilities.invokeAndWait`.
- **`SwingWorker` (e `CancelableWorker` em `iped-viewers-api`)** para I/O e processamento pesado. Exemplo: `UICaseDataLoader` carrega o caso assíncrono.
- **`UIPropertyListenerProvider`** — event bus singleton para comunicação entre threads do engine e a UI (progresso, evidências encontradas, exceções).
- **JavaFX** em viewers (HTML, áudio, metadata): `Platform.runLater(...)`. `Platform.setImplicitExit(false)` para não fechar JVM quando última `Stage` fecha (#2874 fixou race conditions no shutdown).
- **DockingFrames + Themes**: chamadas a `dockingControl.addDockable(...)` na EDT.

## 9. Como adicionar elementos

### 9.1 Nova aba dockável
```java
// 1. Crie seu painel
public class MyPanel extends JPanel { ... }

// 2. Em App.java, declare e adicione ao dockingControl
private DefaultSingleCDockable myDock;

// em createGUI():
myDock = new DefaultSingleCDockable("my-dock-id",
        Messages.getString("App.MyTab"), new MyPanel());
dockingControl.addDockable(myDock);
```
Registre listeners se precisar reagir a seleção (`appCase.addItemSelectionListener` etc.).

### 9.2 Nova coluna na tabela de resultados
1. Defina a propriedade onde for criada (em `BasicProps`/`ExtraProperties` no `iped-api`, populada por um parser/task).
2. Em `ColumnsManager` adicione a coluna ao mapa de ordens.
3. Para renderização customizada:
   ```java
   resultsTable.getColumn("myProperty").setCellRenderer(new MyRenderer());
   ```

### 9.3 Novo filtro
Implemente `iped.viewers.api.IResultSetFilter` (ou `IResultSetFilterer`, ambos em `iped-viewers-api`) e registre no `FilterManager` (`iped.app.ui.FilterManager.addResultSetFilterer(...)` / `addQueryFilterer(...)` para `IQueryFilterer`). Na GUI RCP o equivalente é o `FilterStateService` (`iped.rcp.core.filters`). Para UI dedicada, estenda `FiltersPanel` ou crie um `*FilterPanel` separado.

### 9.4 Novo item de menu / ação
Adicione em `MenuClass` (popup contextual da tabela) ou `App` (menu principal). Implemente `ActionListener` ou `AbstractAction` com chave de localização em `iped-app.properties`.

### 9.5 Ações em bookmark
Estenda `BookmarksController` ou adicione listeners em `BookmarksTreeListener`. Para persistência, use o `IMultiBookmarks` do `appCase`.

### 9.6 Internacionalização (i18n)
1. Adicione a chave no bundle certo em [`iped-app/resources/localization/`](resources/localization): strings da UI de análise → `iped-desktop-messages.properties` (é também o catálogo da GUI RCP, chaves `Rcp*`); engine → `iped-engine-messages`; viewers → `iped-viewer-messages`; mapa → `iped-geo-messages`; etc.
2. Replique **no mínimo** em `_pt_BR` (constituição: PT-BR + EN). Os demais locales (`_es_AR`, `_de_DE`, `_fr_FR`, `_it_IT`) caem no bundle default (EN) se a chave faltar. Vários commits RCP recentes só adicionaram EN + PT-BR.
3. Use o `Messages.getString("MyKey")` do módulo (`iped.app.ui.Messages`, `iped.engine.localization.Messages`, ... — há um por bundle; confira o usado na classe que está editando). Na GUI RCP, use `iped.rcp.core.i18n.Messages`.

### 9.7 Nova ferramenta externa no release
1. Publique zip no repo Maven `iped-project/iped-maven` (ou jitpack).
2. Em `pom.xml`, adicione novo `<execution>` no `maven-dependency-plugin`:
   ```xml
   <execution>
       <id>unpack-mytool</id>
       <phase>package</phase>
       <goals><goal>unpack</goal></goals>
       <configuration>
           <artifactItems>
               <artifactItem>
                   <groupId>mytool</groupId>
                   <artifactId>mytool-zip</artifactId>
                   <version>1.0.0</version>
                   <type>zip</type>
                   <outputDirectory>${tools.dir}</outputDirectory>
               </artifactItem>
           </artifactItems>
       </configuration>
   </execution>
   ```
3. Use o caminho via `Bootstrap.getRootPath() + "/tools/mytool"` no código que invoca.

### 9.8 Novo profile
1. Crie `iped-app/resources/config/profiles/myprofile/`.
2. Coloque arquivos que sobrescrevem o default (apenas o que muda).
3. Use via `-profile myprofile`.

## 10. Configurações que mexem na UI

| Arquivo | Para que |
|---|---|
| `IPEDConfig.txt` | Flags de feature do processamento (mas várias afetam UI: `enableHTMLReport`, `enableLanguageDetect`, etc.). |
| `LocalConfig.txt` | Ambiente local: `locale`, `indexTemp`, `indexTempOnSSD`, `outputOnSSD`, `numThreads`, `pluginFolder`. |
| `conf/AnalysisConfig.txt` | `embedLibreOffice`, `copyJREToUserHome`, `searchThreads`, `maxBackups`/`backupInterval` (bookmarks), `autoManageCols`, `preOpenImagesOnSleuth`, warmup do cache de imagens, `openWithDoubleClick`. |
| `~/.iped/UiScale.txt` (por usuário, fora do release) | `uiScale` (DPI) — lido por `UiScale.loadUserSetting()` (Swing) **e** pela GUI RCP (`EarlyStartup`/`UiScaleHandler`, pelo `UiScaleSettings` próprio desde o T124, sem a classe `UiScale`): mudou o formato, mude os dois. |
| `conf/SplashScreenConfig.txt` | Splash. |
| `conf/HTMLReportConfig.txt` | Relatório final. |
| `conf/DefaultFilters.txt` | Filtros pré-instalados. |
| `conf/CategoriesConfig.json` | Árvore de categorias. |
| `conf/AIFiltersConfig.json` | Categorias para a aba "AI Filters". |
| `conf/ResultSetViewersConf.xml` | ResultSetViewers (Map, etc.) ativos. |
| `conf/ProcessingPriorityConfig.txt` | Filas. |
| `conf/Log4j2ConfigurationConsoleOnly.xml`, `conf/Log4j2ConfigurationFile.xml` | Logging. |
| `conf/GraphConfig.json` | Grafo de vínculos (Neo4j out-of-process). |

## 11. ⚠️ Áreas sensíveis

| Local | Cuidado |
|---|---|
| `Bootstrap.run()` | Mudança quebra inicialização de toda a aplicação. Teste manualmente em Windows e Linux. |
| Splash + `StartUpControl` | Comunicação JVM pai ↔ filha via system properties e arquivos em `<pasta temporária de base>/iped-start` (`LocalConfig.getBaseTempDir()`, a mesma pasta nas duas JVMs desde o T213, em que a JVM de processamento sobe com outro `java.io.tmpdir`); alterações podem deixar usuário sem feedback. |
| `App.createGUI()` | Construção do `dockingControl` define o layout salvo no perfil do usuário; mudar IDs invalida layouts persistidos. |
| `PanelsLayout` | Versionamento de layout; trate compatibilidade ao mudar estrutura. |
| `pom.xml` executions | A ordem (`phase=package`) e diretórios são consumidos por todo o resto. Mude com cuidado. |
| Shutdown JavaFX (`#2874`) | `Platform.exit` deve esperar JavaFX terminar antes do `System.exit` — race conditions causam exceções de `EmbeddedScene`/`GlassScene`. |
| `ThemeManager` + DockingFrames | Mexer em cores pode quebrar contraste em temas escuros. |
| Heap factor (`getRAMToHeapFactor`) | Subir demais quebra UIs em máquinas com pouca RAM; cair demais limita processamento. |

## 12. Dependências externas (runtime)

Cargo de plugins/tools que o release espera encontrar:
- **Plugins** (`plugins/`): Stanford CoreNLP 3.8.0, java-dbx 1.1-p6, telegram-decoder-impl 1.0.16, qualquer drop-in do usuário (TSK jar customizado, PhotoDNA jar restrito, etc.). Carregados pelo `PluginConfig` (engine).
- **Tools** (`tools/`): RegRipper, ImageMagick, Tesseract, MPlayer, GraphViz, libpff/libesedb/libagdb/libmsiecf/evt*export/sccainfo/rifiuti2, Sleuthkit DLLs, CaffViewer, LibreOffice zip, YARA-X (`tools/yara-x/<os>/`, copiado de `../tools/yara-x`).
- **Neo4j** (`lib/neo4j/`): stack completo do Neo4j 5 para as JVMs filhas do grafo (módulo `iped-graph-server`).
- **Models** (`models/`): DIE (rfdie.dat), NSFW (Yahoo Keras h5), Vosk pt/en.
- **JRE**: `jre/` (Windows) — Liberica 21.0.11 Full FX (artefato `java:jre:21.0.11` do repo iped-maven, descompactado pela execution `unpack-jre`).
- **Python**: distribuído junto (JEP + dlib) em `python/`.

Em Linux, várias dessas ferramentas vêm de pacotes `apt` (vide [`.github/workflows/maven.yml`](../.github/workflows/maven.yml)).

## 13. Checklist de PR

- [ ] Mudanças na UI testadas com `App` rodando contra caso real, em pelo menos um locale (PT-BR e EN).
- [ ] Se tocou `processing/ui/` (carrega a janela SWT de progresso do reactor RCP, de `ui/progress/`, §3.3): testado também com `-P rcp`; se mudou o comportamento de `timelinegraph/` (que a GUI RCP não hospeda desde o T141, §5.1): portado para a timeline SWT da RCP (`iped.rcp.core.timeline` e `TimelinePart`) ou registrado como lacuna na 004; se mudou o formato do `~/.iped/UiScale.txt` (`ui/utils/UiScale`), mudou também o `UiScaleSettings` da RCP.
- [ ] Layout dock IDs estáveis (não renomeei sem migração).
- [ ] Strings novas adicionadas em **todos** os bundles (`localization/*.properties`).
- [ ] Não bloqueei a EDT — operações longas em `SwingWorker`/`Platform.runLater`.
- [ ] Não modifiquei `Bootstrap`/`BootstrapUI`/`AppMain` sem testar shutdown limpo (JavaFX + Manager).
- [ ] Se adicionei ferramenta externa, criei `<execution>` no `pom.xml` e documentei em `ThirdParty.txt`.
- [ ] Se mexi em `pom.xml`, fiz `mvn clean package` e validei o conteúdo de `target/release/iped-${version}/`.
- [ ] Atualizei [`CLAUDE.md`](../CLAUDE.md) raiz se a mudança afeta build/empacotamento/UI principal.
