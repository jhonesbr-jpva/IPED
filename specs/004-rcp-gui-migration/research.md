# Research — Migração da GUI do IPED para Eclipse RCP

**Feature**: `004-rcp-gui-migration` | **Date**: 2026-06-10
**Input**: [spec.md](spec.md) | Constituição v1.2.0

Decisões de pesquisa que resolvem os pontos técnicos em aberto do Technical
Context. Cada decisão registra alternativas consideradas. Nada aqui altera o
"o quê" da spec; tudo é "como".

---

## R1. Plataforma-alvo: Eclipse 4 (e4) puro, release train corrente

**Decision**: Eclipse Platform 4.3x (release train mais recente disponível no
início da implementação; baseline mínima 4.32/2024-06, que já exige Java 21) como
*target platform* p2. Aplicação **e4 pura** (modelo `Application.e4xmi` com
`MPart`/`MPerspective`), sem a camada de compatibilidade 3.x (`org.eclipse.ui`).

**Rationale**: O usuário pediu explicitamente o modelo e4/MParts. A camada 3.x
traz bagagem de IDE (views/editors legados) irrelevante para um produto novo.
O requisito de runtime Java 21 da plataforma casa com a baseline do projeto
(constituição: `release = 21`). SWT entrega o requisito central FR-025
(widgets nativos do SO).

**Alternatives considered**:
- *Workbench 3.x compat* — rejeitado: API legada, contraria a motivação (e4).
- *NetBeans Platform* — rejeitado: Swing (não resolve FR-025).
- *JavaFX puro* — rejeitado: não usa widgets nativos; não tem workbench/docking
  maduro nem OSGi nativo.

## R2. Build: reactor Tycho dedicado (`iped-rcp/`), integrado ao Maven raiz

**Decision**: Novo diretório `iped-rcp/` com reactor **Eclipse Tycho 4.x**
(packaging `eclipse-plugin`/`eclipse-feature`/`eclipse-repository`), incluído
como módulo do `pom.xml` raiz **por perfil** (`-P rcp`) e buildável standalone.
O reactor Tycho consome `iped-engine` e demais módulos como dependências
binárias do repositório local (build raiz primeiro). Target platform definida
em arquivo `.target` versionado (`iped-rcp/target-platform/`).

**Rationale**: Tycho é o build de facto para produtos e4/p2 (materialização de
produto por SO via `tycho-p2-director-plugin`, multi-plataforma
`win32.win32.x86_64` + `gtk.linux.x86_64`). Misturar packaging Tycho e jar puro
num mesmo reactor é frágil; o perfil isola o build RCP e mantém o CI atual
verde enquanto a feature evolui (FR-028: divergência contida).

**Alternatives considered**:
- *Bndtools/bnd-maven* — rejeitado: ótimo para OSGi puro, fraco para produto
  e4 + p2 + launchers nativos.
- *Maven puro + jars do SWT* — rejeitado: perde product export, splash nativo,
  launcher equinox, gestão de target platform.

## R3. OSGi-ficação do engine: bundle "biblioteca" único, sem reengenharia

**Decision**: `iped-engine` e sua árvore de dependências (Lucene, Tika, etc.)
entram no runtime OSGi como **um bundle wrapper** (`iped.rcp.libs`) com
`Bundle-ClassPath` embutindo os jars e `Export-Package` apenas dos pacotes que
a UI consome. O engine continua rodando como classpath plano dentro desse
bundle; nenhuma dependência é convertida individualmente.

**Rationale**: A árvore tem ~200 jars não-OSGi com `split packages` e
`ClassLoader` assumptions (JNA, JNI, Jep, scripts). Wrappear individualmente é
frágil e violaria FR-028 (mexer no engine). Um único class space preserva o
comportamento atual do engine.

**Alternatives considered**:
- *p2-maven-plugin wrappeando jar a jar* — rejeitado: explosão de metadados,
  quebra com split packages, alto custo de manutenção.
- *`pomDependencies=consider` para tudo* — parcialmente usado (para jars já
  OSGi), mas não como estratégia única: muitos jars não têm manifesto OSGi.

**Atualização (2026-11-30, achado I9)**: o reactor ganhou, além do wrapper único, o bundle
host `iped.rcp.sleuthkit` (o `org.sleuthkit.datamodel` num class space próprio, construído
também pelo Felix `maven-bundle-plugin`; T091) e o bundle de UI `iped.rcp.casecreation`
(feature 005). Com a decisão SWT/JFace-only (R4), o wrapper deixa de embutir os jars
só-Swing e — decisão PRJ-2 (a) do usuário, de 2026-12-08 — o jar `classes` do `iped-app`
(T144): passa a depender explicitamente de `iped-engine`, `iped-geo` (parsers e recursos
do mapa) e `iped-bfac` (o cliente BFAC que o T114 porta, opção (a′), decisão do usuário
de 2026-12-12), com cópias próprias dos ícones legados que a RCP
lê (no `iped.rcp.core`, `icons/legacy/`, T207). As classes Swing/JavaFX dos módulos de que
o engine depende (`iped-viewers-api`/`-impl`, `iped-engine/pom.xml:89,94`) seguem no
wrapper, dormentes — no máximo carregadas, nunca inicializadas nem instanciadas pela UI
(decisão INT-9 (a) do usuário, 2026-12-08; R17). Com a retirada do grafo deste release
(DS-08, 2026-12-08), o cliente Bolt do Neo4j (`neo4j-java-driver`) e o Kharon saem do
wrapper no T144; o `neo4j-graphdb-api` fica, dormente, enquanto o `GraphTask` do engine
referenciar `org.neo4j.graphdb.Label`: a configuração do caso instancia as tasks do
`TaskInstaller.xml` na JVM da UI (`Configuration.java:216-220`,
`TaskInstallerConfig.java:80`), e a verificação do `GraphTask` carrega o tipo
(`GraphTask.java:290,349`; conferido em 2026-12-08 sobre o `lib/` do release `rel-3`: sem
o `neo4j-graphdb-api`, carregar o `GraphTask` falha no verificador de bytecode com
`NoClassDefFoundError` de `org/neo4j/graphdb/Label`; sem o `neo4j-java-driver`, carrega).
O jar sai com a feature 010: o alcance da DS-08, decidido pelo usuário na mesma data, tira
o grafo só da GUI RCP e deixa o processamento como está, com a 010 (salvo o envio de
estatísticas de uso do Neo4j, desligado no `iped-graph-server` pela T247, exceção aprovada
pelo usuário em 2026-12-14); o engine pular, com aviso no log, uma task que não carrega,
para tirar o jar já na 004 (a A+ da linha "DS-08 (jar da API)"), não foi adotado pelo
usuário na mesma data: o jar fica dormente até a 010, sem mudança no engine.

## R4. Estratégia de widgets: **somente SWT/JFace** (decisão do usuário, 2026-11-30)

**Decision**: toda a UI RCP em SWT/JFace e no workbench e4 (FR-031). A estratégia
original em duas camadas — SWT nativo no shell e bridge `SWT_AWT` para os viewers de
conteúdo, o grafo e a timeline, com "os viewers não são reescritos nesta feature" —
está **superada**: o usuário decidiu "Quero remover toda dependência de AWT / Swing do
IPED RCP. Vamos utilizar somente SWT / JFace" (spec, Clarifications 2026-11-30). Os
componentes legados não podem ser hospedados, porque são Swing/JavaFX por construção: o
`AbstractViewer` guarda um `JPanel` (`iped-viewers/iped-viewers-api/src/main/java/iped/viewers/api/AbstractViewer.java:40-68`),
o `HtmlViewer` cria um `JFXPanel` no construtor (`HtmlViewer.java:102-103`), o mapa é um
`WebView` JavaFX dentro de Swing (`iped-geo`), o grafo desenha com Kharon/Java2D e a
timeline com JFreeChart. Eles são **reescritos em `iped-rcp/`** (o grafo, não: saiu deste
release, decisão DS-08 de 2026-12-08): a lógica sem toolkit do upstream é reaproveitada
por chamada, e a lógica presa a classes Swing (métodos privados, classes internas, workers
`SwingWorker`) é portada com teste de equivalência ou golden. `iped-viewers`, `iped-geo` e
as UIs de `iped-app` não são modificados (FR-028).

Camadas:
1. **SWT/JFace nativos** — workbench, menus, toolbars, diálogos e wizards, tabelas,
   árvores, galeria (Nebula), painéis, progresso, splash e, agora, Texto (`StyledText`),
   Hex, Imagem/TIFF e timeline (`Canvas` próprios — R16/R17), metadados do item
   (`TableViewer` JFace por aba — DS-10 (b), decisão do usuário de 2026-12-08) e o Office
   (janela do LibreOffice embutida num `Composite` SWT pelo UNO — DS-02 (a), mesma data;
   R15.9); o grafo saiu deste release (DS-08, mesma data).
2. **Widget `Browser` do SWT** (Edge/WebView2 no Windows, WebKitGTK no Linux;
   pré-requisitos do sistema — DS-03 (a)) só para conteúdo inerentemente web: HTML,
   e-mail, chats e áudio, a página Leaflet do mapa e o PDF (pdf.js, DS-01 (a)), com
   bloqueio de rede para conteúdo de evidência (R15).
3. **Fronteira headless única** — `iped.rcp.core.awt`: as APIs de imagem do engine
   devolvem `BufferedImage` (headless) e o modelo de bookmarks usa `java.awt.Color` e
   `javax.swing.KeyStroke` como valores (`iped-api/src/main/java/iped/data/IMultiBookmarks.java:8,17,86-106`);
   só esse pacote os nomeia, convertendo para `ArgbImage`/RGB inteiro. A JVM da UI roda
   com `-Djava.awt.headless=true` (R17).

**Substituição por componente**:

| Componente legado (toolkit) | Substituto SWT/JFace | Reaproveitado por chamada | Portado (livro-razão) | Tarefa |
|---|---|---|---|---|
| Bridge `SWT_AWT` (`SwtAwtBridgeHost`, `UiThreads`, `AbstractBridgedViewerPart`, `AbstractBridgedPart`, `LegacyUiBridge`, `MirrorResultsModel`, `RcpLegacyProviders`, `LegacyApp`) | removido | — | estampas de seleção, gating por visibilidade, construção no READY, deduplicação por geração, `resolveRows` → bases SWT | T126, T143 |
| `MultiViewer` + `ViewerController` + `FileProcessor` | `SwtMultiViewer` (`StackLayout`, ordem legada, último compatível) + `ViewerLoadCoordinator` | `MediaTypes`, `IndexItem.getItem(doc, case, true)` | `MultiViewer.getSupportedViewer`, subida de tipo pai do `AbstractViewer`, `ViewerController.loadInViewer/updateViewer`, efeitos do `FileProcessor` | T126, T127 |
| `TextViewer`/`ATextViewer`/`TextParser`/`TextHighlighter` e o `RcpTextViewer` (Swing) | `StyledText` com `StyledTextContent` em arquivo temporário; Ocorrências em `TableViewer` virtual | `ParsingTask`, `ParsingReader`, `StandardParser`, `Highlighter`/`QueryScorer` do Lucene | paginação de 1M do `TextParser`, fragmentos de 100 caracteres e teto de 10.000 do `TextHighlighter` | T129 |
| `HexViewerPlus` (DeltaHex Swing) + `RcpHexSearcher` | `Canvas` SWT próprio (`iped.rcp.viewers.hex.HexCanvas`; o spike S5 descartou o `bined-swt`, ver **Hex** no R17) + diálogos JFace | — | `ByteArraySeekData`, KMP e laço de buffer deslizante do `HexSearcherImpl`, semântica das configurações, formatos do `CodeAreaUtils` do DeltaHex; configurações num arquivo próprio, `~/.iped/hexviewer.properties`, sem ler o `iped.hvp` (DS-09 (a), decisão do usuário de 2026-12-08) | T130 |
| `MetadataViewer` (JavaFX `TabPane` + 3 `HtmlViewer`) | `TableViewer` JFace por aba, abas à direita num `ToolBar` vertical e painel de detalhe (DS-10 (b), decisão do usuário de 2026-12-08) | `LocalizedProperties`, `DateUtil`, `LocalizedFormat`, `IndexItem.isNumeric`, `MetadataUtil.ignorePreviewMetas`, `EmojiUtil.replaceByImages` (os emoji: chamado sobre uma página com uma linha por texto e lido de volta, T131, 2026-12-14) | `MetadataViewer.generatePreview` e `fill*` (como linhas, `MetadataRows`), `FieldComparator`, o realce do `HtmlViewer.highlightNode` e as cores da página (`MetadataCells`) | T131 |
| `ImageViewer`/`TiffViewer`/`ImageViewPanel` | `Canvas` SWT + decodificação pela fronteira | `ImageUtil`, `ExternalImageConverter`, `ImageMetadataUtil`, `SimilarFacesSearch.getMatchLocations` | zoom/pan, filtros, sobreposição de faces, mosaico de vídeo, páginas TIFF | T132 |
| `HtmlViewer` (JavaFX WebView) | `Browser` + entrega local + CSP | HTML que os parsers gravaram no caso | realce e rolagem (JS), página > 10 MB | T128, T133 |
| `HtmlLinkViewer` + `AudioViewer` | `Browser` + shims `app`/`msgApp` (`BrowserFunction`) + shim de user agent | `AttachmentSearcher`, `MessageSelector` (`iped-viewers-api`), `chat.js`/`threema.js` gravados no caso | scripts/ponte do `HtmlLinkViewer`, `AudioViewer.generatePreview` | T134 |
| `EmailViewer`/`MsgViewer` | `Browser` + rotas `att/` da entrega local | mime4j, POI HSMF, `RTFParser` do Tika | `EmailViewer.MailContentHandler`, `MsgViewer.createEmailHtml/parseMsg` | T135 |
| `IcePDFViewer` | pdf.js no `Browser` (DS-01 (a), 2026-12-08) | PDFBox (raster da primeira página no modo degradado) | ajuste à largura, realce e navegação por termo, mensagem de PDF inválido, links de URI externa ao navegador do sistema (`MyAnnotationCallback` do icepdf-viewer) | T136 |
| `LibreOfficeViewer` (NOA `NativeView` AWT + UNO) | janela do LibreOffice num `Composite` SWT (`SWT.EMBEDDED`) pelo UNO, sem NOA nem officebean (DS-02 (a), decisão do usuário de 2026-12-08; R15.9) | `LibreOfficeFinder.getLOPath(true)`, `UNOLibFinder.addUNOJars` (class loader filho, S3), runtime UNO `libreoffice-7.2.2` | argumentos de partida, carga, realce e navegação Writer/Calc/Impress, PPS/PPSX, vigia de travamento e cópia de tela do `LibreOfficeViewer`; quadro UNO como o `LocalOfficeConnection.getOfficeFrame` do NOA | T095 |
| `CADViewer` | botão SWT + CaffViewer em outro processo | — | localização do jar | T095 |
| `ReferencedFileViewer` | delegação no `SwtMultiViewer` | `AttachmentSearcher`, `PreviewStreamSource` | `loadFile`/`detect*` | T095 |
| Mapa: `MapViewer`/`AppMapPanel`/`MapCanvasOpenStreet` (JavaFX WebView, Swing) | `Browser` com o mesmo `main.html` + shim `window.app` + `BrowserFunction`, com o Leaflet 1.9.4 e o GoogleMutant 0.15.0 embutidos (DS-06(a), 2026-12-08) | recursos web do `iped-geo` (`main.html`, `L.KML.js`, plugins, `toolbar.html`, ícones), `iped.geo.localization.Messages`, `MapPanelConfig` | lotes de marcadores, KML, regras de seleção, arquivos das fontes de tiles (~300 linhas); correções dos defeitos D-1..D-5, D-8 e D-9 (DS-06(e)) | T137 |
| Grafo: `AppGraphAnalytics` + Kharon | **fora deste release** (decisão do usuário DS-08, 2026-12-08); volta como plugin opcional da RCP (Draw2D 3.16, PRJ-1 (b)) | — | — | T206 (T138 e T139 superados) |
| Timeline: `IpedChartsPanel` (JFreeChart, jcalendar) | `Canvas` SWT próprio + núcleo `iped.rcp.core.timeline` | `TimelineResults`, `QueryBuilder`, `LoadIndexFields`, `MultiBitmapBookmarks` | contagem por período/evento (doc values), eixo de datas, regras de zoom, consultas de intervalo | T140, T141 |
| BFAC: `BfacDialog` | JFace (`iped.rcp.views.bfac.BfacDialog` e as páginas de login, submissão e progresso; T114 (a′), decisão do usuário de 2026-12-12; no código desde 2026-12-20) | `BfacApiClient` + DTOs, `BfacConfig` (pelo `BfacHome`), `FileUploadTask`, `FileUploadResult`, `Messages` | `SubmissionWorker` (`iped.rcp.core.bfac.BfacSubmissionJob`, com o fim do log de um cancelamento da DV-143), `BfacDialog` e `BfacBackendSync` (a janela, a checagem de alcance, a sessão guardada, as cargas), `ui/{LoginPanel,SubmissionPanel,BookmarkSelectionPanel,UploadProgressPanel}` (as páginas; o `BookmarkColorIcon` pelo `BookmarkIcons` das views), `BfacDialog.confirmApplicationClose` (`iped.rcp.app.ExitConfirmation`, no File ▸ Exit e no `IWindowCloseHandler`) | T114 |
| Galeria/ícones: `SwtImages` (`Graphics2D`) | `SwtImageData` (puro Java) + fronteira `iped.rcp.core.awt` | APIs de imagem do engine (headless) | — | T122 |
| `ProgressWindow` (sonda `GraphicsEnvironment`) | sonda SWT de display | — | — | T123 |
| `UiScale` (`iped-app`) | leitor/gravador próprio | — | formato de `~/.iped/UiScale.txt` | T124 |
| Prompt de contêiner movido e de imagem do Sleuthkit movida (`SelectImagePathWithDialog`) | pré-checagem na abertura pela RCP + `FileDialog`/`DirectoryDialog` SWT; mapeamento do engine gravado no caso como o legado (DS-11 (b), 2026-12-08); a imagem do Sleuthkit movida, na falha "Image not found" da abertura: a mesma pergunta, só de arquivo, e os caminhos passados ao `SleuthkitCase` em cache, gravados no `sleuth.db` como o legado (CI-09 (a), 2026-12-08) | `IndexItem.SOURCE_PATH`/`SOURCE_DECODER`, fábricas do engine, `Util.getRelativePath`, `UTF8Properties`; `SleuthkitInputStreamFactory.openSleuthkitCase`, `SleuthkitCase.getImagePaths`/`setImagePaths` | regra, chave e formato do `checkIfExistsAndAsk`/`saveDataSourcePath`/`loadDataSourcePath` (`data/newDataSourceLocations.txt`); derivação dos segmentos do `IPEDSource.askNewImagePath` | T125, T209 |
| Abertura externa (`IOUtil.confirmOpenDialog`, `Desktop`) | `MessageDialog` + `Program.launch` | `IOUtil.isDangerousExtension`, `Util.getFileWithRightExt` | política `openWithDoubleClick` | T127 |

**Livro-razão de portes** (custo do FR-028: a cada re-baseline do upstream, a triagem
estilo T090 confere estes arquivos; mudança em qualquer um exige porte manual na RCP):
- `iped-viewers/iped-viewers-impl/src/main/java/iped/viewers/`: `EmailViewer.java`
  (`MailContentHandler`), `MsgViewer.java`, `MetadataViewer.java`, `AudioViewer.java`,
  `HtmlViewer.java` (realce/rolagem), `HtmlLinkViewer.java`, `ImageViewer.java` +
  `components/ImageViewPanel.java`, `TiffViewer.java`, `HexViewerPlus.java`,
  `ReferencedFileViewer.java`, `CADViewer.java`, `MultiViewer.java`,
  `ATextViewer.java` + `components/HitsTableModel.java` (Ctrl+C das linhas inteiras,
  anterior/próxima sem dar a volta, cores do realce e linhas das Ocorrências; T129),
  `IcePDFViewer.java` (ajuste à largura e coluna única, realce dos termos, mensagem de PDF
  inválido e links de URI externa; porte de comportamento no T136, DS-01 (a)),
  `LibreOfficeViewer.java` (DS-02 (a): processo, carga, realce, navegação, vigia, PPS/PPSX
  e cópia de tela; T095);
- `iped-app/src/main/java/iped/app/ui/`: `ViewerController.java`, `FileProcessor.java`,
  `TextParser.java`, `TextHighlighter.java`, `TextParserListener.java`,
  `HitsTableListener.java`, `viewers/HexSearcherImpl.java`,
  `viewers/AttachmentSearcherImpl.java`, `MessageSelectorImpl.java`, `App.java` (ações dos
  docks de viewer e atalhos);
- `iped-app/src/main/java/iped/app/timelinegraph/**` (em especial `IpedChartsPanel`,
  `IpedDateAxis`, `DateUtil`, `ChartTimePeriodConstraint`, `datasets/IpedTimelineDataset`,
  `popups/*`, `dialog/IntervalDefinitionDialog`) — desde 2026-12-22 (DS-07(h), decisão do
  usuário de 2026-12-08; T143), o fork só mantém ali o T076 e o T077 (a espera guardada do
  `cache/IndexTimeStampCache.java` e `IpedChartsPanel.ensureEventNamesPopulated()`) e o
  Java 21 (`cache/{CacheTimePeriodEntry,persistance/CachePersistance}.java`); o resto é o
  do `7af4f001a`; o `iped-app/src/main/java/iped/app/graph/**` saiu deste livro-razão com a
  DS-08 (2026-12-08), e o plugin opcional do grafo o retoma (o T206 devolveu o
  `LoadGraphDatabaseWorker` ao texto do upstream ao desfazer a costura do T082);
- `iped-geo/src/main/java/iped/geo/`: `openstreet/MapCanvasOpenStreet.java`,
  `js/GetResultsJSWorker.java`, `kml/GetResultsKMLWorker.java`, `kml/KMLResult.java`,
  `impl/{MapViewer,AppMapPanel,AppMapMarkerEventListener,AppMapSelectionListener,AppMarkerCheckBoxListener,JMapOptionsPane}.java`,
  `AbstractMapCanvas.java`; os recursos (`main.html`, `L.KML.js`, `toolbar.html`, plugins)
  entram sozinhos, mas uma chamada `window.app.*` ou um `{{placeholder}}` novo exige
  mudar o shim (o teste de contrato do T137 acusa); uma troca de versão do Leaflet, do
  markercluster ou do GoogleMutant no `main.html` (`:6-23`) ou no
  `MapCanvasOpenStreet.java` (`:257-261`) exige trocar as cópias embutidas na RCP
  (DS-06(a); o teste de SHA-256 do T137 acusa a do Leaflet, cujo `integrity` muda);
- `iped-engine/src/main/java/iped/engine/task/index/IndexItem.java`:
  `checkIfExistsAndAsk`, `saveDataSourcePath`, `loadDataSourcePath` e
  `NEW_DATASOURCE_PATH_FILE` (`:120,852-883,1035-1076`; regra da pergunta, chave e formato
  do mapeamento de contêiner movido que a pré-checagem do T125 reproduz, DS-11 (b); portados
  no `MovedDataSources` em 2026-12-12);
- `iped-utils/src/main/java/iped/utils/SelectImagePathWithDialog.java`: os textos
  `SelectImage.ImageNotFound` + caminho e `SelectImage.NewImgPath` + nome e a extensão do
  `ImageFilter` (`:40-78`), que o `MovedDataSources` e o `MovedDataSourceDialog` do T125
  reproduzem (2026-12-12; o T209 os reusa para a imagem do Sleuthkit);
- `iped-engine/src/main/java/iped/engine/data/IPEDSource.java`:
  `fixImagePathsToLocalEnvironment`, `updateImagePaths` e `askNewImagePath` (`:636-736`;
  procura da imagem antes da falha `"Image not found: "` que o `CaseSessionService`
  reconhece e derivação dos segmentos que o T209 reproduz, CI-09 (a));
- `iped-utils/src/main/java/iped/utils/UiUtil.java` (CSS do tema), `IOUtil.java` (política
  de abertura externa e extensões perigosas) e `EmojiUtil.java` (o T131, em 2026-12-14,
  chama o `replaceByImages` e lê de volta o HTML dele — as linhas `img.e<chave>{...base64,...}`
  do estilo e os `<img class="e<chave>">` do corpo — no `MetadataCells.Emoji`, sem portar o
  casamento das sequências: uma mudança nesse formato exige mudar o leitor, que o
  `MetadataRowsParityTest` acusa — DS-10 (b));
- `iped-bfac/src/main/java/iped/bfac/SubmissionWorker.java` (portado para o
  `BfacSubmissionJob` do T114, opção (a′), decisão do usuário de 2026-12-12) e, desde o
  porte (2026-12-20), `BfacDialog.java`, `BfacBackendSync.java` e
  `ui/{LoginPanel,SubmissionPanel,BookmarkSelectionPanel,UploadProgressPanel,BookmarkColorIcon}.java`
  do mesmo módulo (portados para o `iped.rcp.views.bfac` e, a pergunta de saída, para o
  `iped.rcp.app.ExitConfirmation`), e o item legado do menu de contexto e a pergunta da
  janela principal (`iped-app`: `MenuClass.java:337-343`, `MenuListener.java:445-455`,
  `App.java:1553-1558`; no `ResultMenu` e no `ExitConfirmation`);
- recursos copiados do `iped-app` para o `iped.rcp.core` (`icons/legacy/`; decisão
  PRJ-2 (a) do usuário, 2026-12-08; T207 e as tarefas que passarem a usar ícone legado
  depois dele): `iped/app/icon/search*.png`, `iped/app/ui/cat/*`,
  `iped/app/ui/{file,mime,tree}/*` (T110), `iped/app/ui/{time,timeon}.png`, os ícones de
  chrome do T126 (`pin`, `prev`, `next`, `search`, `copy`, `up`, `down` — o `down.png`
  vale também para a timeline do T141) e os da galeria do T105 (`video`, `gray-scale`,
  `blur-image`) — o upstream os redesenha (#3070, linha WS-07): mudança em qualquer um
  exige recopiar. Os `iped/app/graph/*-2x.png` do T139 saíram da lista com o grafo
  (DS-08).
Fluem sem porte: HTML gerado pelos parsers (inclusive `chat.js`/`threema.js` — mas uma
mudança na checagem de user agent exige reconferir o shim), arquivos de visualização e
preview, `ImageUtil` e as classes de parsing.

**Alternatives considered**:
- *Bridge `SWT_AWT`* (R4 original, 2026-06-10) — **superada** pela decisão do usuário;
  o código atual ainda a usa até o T143.
- *`FXCanvas` (javafx-swt)* — rejeitada: JavaFX vetado pelo FR-031.
- *Zest 1.12 / GEF MVC 3.18* — rejeitadas: exigem `org.eclipse.ui`/`org.eclipse.ui.workbench`
  (camada 3.x), incompatível com o produto e4 puro; GEF 5 (`zest.fx`) é JavaFX (R16).
- *Draw2D 3.16* — escolhido pelo usuário para o grafo (PRJ-1 (b), 2026-12-08; R16), que
  saiu deste release (DS-08): vale para o plugin opcional futuro; o produto da 004 não o
  leva.
- *SWTChart 0.14/1.0 e Nebula XYGraph* para a timeline — rejeitadas (R16).
- *Extrair a lógica sem toolkit para o engine/upstream* (ex.: `GraphModel`,
  `MailContentHandler`) — rejeitada agora (exigiria PR no upstream, FR-028); fica como
  possibilidade futura para reduzir o livro-razão.
- *Atualizar a target platform para Eclipse ≥ 4.35* (Edge como padrão, `setText` por
  arquivo, menu de contexto do Edge mapeado) — fora do escopo; risco registrado em R15.

**Riscos**: runtime WebView2 ausente em estações isoladas (pré-requisito documentado, sem
redistribuição — DS-03 (a); modo degradado); reentrância do Edge (`evaluate` dentro de
callback trava); limite de 2 MB do `setText` no Edge; CSP e o servidor de loopback
(DS-04 (a): token, `Host`, `Range`, estampas); ações do menu padrão e do DevTools mantidos
nos viewers de evidência que saem da CSP da página (DS-05 (b); limitação conhecida pela
opção (i) da linha "DS-05 (rede)", 2026-12-08);
WebKitGTK no CI e em distribuições antigas; deriva do upstream (livro-razão); SWTBot não
enxerga desenho de `Canvas` (sondas nas parts); paridade visual (SC-010, screenshots); XOR
indisponível no GTK3/Cocoa; HiDPI; desempenho da agregação da timeline em ≥ 1 M itens sem
cache persistido (T056, DS-07(g)); matemática de fuso horário do legado (corrigida com
`java.time`, DS-07(a); comparação com o Swing só num fuso de offset fixo); embutir a
janela de outro processo (LibreOffice, DS-02 (a)): UNO sob OSGi (nativa `jpipe`), chamadas
UNO fora da UI thread, filas de entrada acopladas no Win32, reparentar a part e Wayland
nativo — spike S3.

**Estimativa** (uma pessoa experiente, com testes): viewers ~35–50 pessoas-semana; mapa
~12–18 pessoas-dia com a DS-06 decidida (a limpeza opcional da pasta do `Browser`, T208,
~1–2 pessoas-dia); grafo fora deste release (DS-08; os ~40–55 pessoas-dia passam ao
plugin); timeline ~6–8 pessoas-semana; infraestrutura, remoção do bridge, poda e guardas
~3–5 pessoas-semana — **~47–70 pessoas-semana**, a confirmar depois dos spikes S1–S5 (R15,
R17; o embutimento do Office, DS-02 (a), pode pesar mais que a conversão estimada antes).

**Sequência** (tudo antes do T058; o grafo de dependências é o do `tasks.md`, seção
Dependencies): (1) guarda de toolkit, fronteira headless, sondas e base do pipeline
(T121–T127); (2) Texto e Hex, sem `Browser` (T129, T130), e metadados (T131, tabelas JFace
— DS-10 (b)), em paralelo com (3) spike S1 + infraestrutura do `Browser` (T128) — dependem
só do T126; (4) HTML, chats, e-mail e áudio (T133–T135), depois do T128; (5) imagem
(T132), depois do T122 e do T126, em paralelo com (2)–(4); (6) PDF (T136); (7) Office
(LibreOffice embutido — DS-02 (a); o spike S3 pode começar logo depois do T126), CAD e
referenciado (T095); (8) mapa (T137) e timeline (T140 → T141), paralelizáveis (o núcleo
T140 pode começar logo depois do T121); a retirada do grafo da RCP (T206) a qualquer
momento antes do T142; (9) suítes sem bridge, remoção, poda e catraca (T142–T145); (10)
passada do inventário (T146). As medições T056/T057 vêm depois do T145 (o produto do
gate).

## R5. Docking, perspectivas e persistência de layout

**Decision**: Docking/rearranjo via modelo e4 (`PartSashContainer`/`PartStack`
+ addons de DnD e min/max). Layout persistido pelo **mecanismo nativo do e4**
(persisted state / `workbench.xmi`), com área de persistência **no perfil do
usuário** (`~/.iped/ui-workspaces/<case-id>/`), nunca dentro do caso.
Estado corrompido → reset automático para o modelo padrão (equivalente a
`-clearPersistedState`).

**Rationale**: Substitui DockingFrames + `PanelsLayout` sem código próprio.
Persistir fora do caso resolve o edge case de mídia somente leitura e mantém o
caso imutável (Princípio IV).

**Alternatives considered**: persistir no caso (como hoje) — rejeitado: quebra
em mídia somente leitura e suja o artefato forense.

**Atualização (2026-12-07)**: o `PanelsLayout` legado não grava no caso: guarda um leiaute
só, por usuário, em `~/.iped/PanelsLayout.dat` (`PanelsLayout.java:35-37`), então o "como
hoje" acima não descreve o legado (auditoria do registro dos achados dos smokes da
integração da onda 3). A diferença real é a área por caso contra o leiaute único por
usuário: a divergência DV-12 do [parity-inventory.md](parity-inventory.md), aprovada
pelo usuário em 2026-12-22. No produto, a área por caso ainda não é aplicada (defeitos
T202 e T203 do [tasks.md](tasks.md)); o T203 a aplica e dá à segunda instância do mesmo
caso uma área própria, com o layout padrão na primeira vez (opção (i) da linha U1,
decidida pelo usuário na mesma data; T055).

## R6. Serviços e4 e API de extensão provisória

**Decision**: Usar os serviços padrão do e4: `ESelectionService` (seleção de
itens propagada entre parts), `IEventBroker` (substitui
`UIPropertyListenerProvider` no lado UI), Commands/Handlers + keybindings,
DI (`@Inject`/`@UIEventTopic`), Declarative Services para serviços headless.
A API de extensão provisória (FR-022) vive num bundle dedicado
**`iped.rcp.api`**: interfaces de serviço (sessão de caso, resultados,
seleção), tópicos de evento e o mecanismo de contribuição de parts via
**model fragments** (`fragment.e4xmi`) + DS. Bundles de terceiros entram por
drop-in (`dropins/`-like, via p2 directory watcher simples ou
`osgi.bundles`/`bundles.info` gerado no install — detalhe no contrato).

**Rationale**: É exatamente o conjunto de serviços que o usuário citou como
motivação. Model fragments são o caminho e4 idiomático para terceiros
contribuírem parts sem tocar o produto (US6/SC-007).

**Alternatives considered**: extension points clássicos (`plugin.xml`) —
usável, mas o registro de extensões 3.x adiciona dependência da camada compat;
DS + fragments mantém e4 puro.

## R7. i18n: adaptador sobre os bundles existentes

**Decision**: Manter `iped-app/resources/localization/*.properties` como fonte
única de strings; criar adaptador (`Messages` e4-friendly, com
`TranslationService`/locale via `-nl` herdando `iped-locale`) que resolve as
chaves existentes. Chaves novas (exclusivas da nova UI) entram nos mesmos
arquivos, em todos os locales (PT-BR, EN, es-AR, de-DE, fr-FR, it-IT).

**Rationale**: Princípio III (bundles centralizados) e FR-020 sem duplicar
catálogo. Evita re-tradução em massa.

**Alternatives considered**: catálogos OSGi por bundle (`OSGI-INF/l10n`) —
rejeitado: fragmentaria a fonte de tradução hoje centralizada.

**Atualização (2026-12-22)** — decisões do usuário sobre a G8, a G10 e a T215:
- **Chaves novas (G10; T157)**: entram nos 6 catálogos já traduzidas; uma chave só pode
  ficar em inglês num idioma em que a UI Swing também não tem o texto.
- **Rótulos do JFace e do e4 (G8, opção (a); T155)**: OK, Cancel, Back, Next e os demais
  não estão nos nossos catálogos e vêm dos fragmentos de idioma do Eclipse Babel.
  Conferido na mesma data: Babel R0.20.0, trem 2022-12, fragmentos
  `org.eclipse.jface.nl_<idioma>` e
  `org.eclipse.e4.ui.workbench.renderers.swt.nl_<idioma>` 4.26.0.v20230220105658 para
  pt_BR, de, es, fr e it, de 4 a 6 KB cada, EPL-2.0 e sem faixa de versão do host
  (prendem-se ao JFace 3.34 do alvo 4.32); os botões estão cobertos, e as chaves que
  faltam são textos iguais ao inglês, nomes de teclas e dois textos mais novos.
- **Idioma da UI (T215, opção (a))**: o do caso, como na UI Swing. Com um caso na
  subida, vale o `locale` do `LocalConfig.txt` dele, lido antes do primeiro texto de
  catálogo; um `iped-locale` dado à JVM ainda vence; e um caso de outro idioma aberto
  pelo menu abre num processo novo (T120).

## R8. Temas: nativo por padrão, escuro seguindo o SO

**Decision**: Default = widgets nativos sem CSS (FR-025). Tema escuro segue o
modo escuro do SO (Windows dark mode / GTK dark variant), com CSS e4 mínimo
apenas para superfícies não-nativas (galeria, statusline). Toggle manual
claro/escuro exposto em preferência (FR-018).

**Atualização (2026-11-30, FR-031; revista em 2026-12-08)**: o tema do FR-018 vale também
para o conteúdo gerado pela aplicação que o `Browser` do SWT mostra — elementos
`.ipedtheme` pelo CSS do `ViewerTheme` (T128, nos viewers HTML dos T133–T135), páginas de
Ajuda (T127, no viewer HTML do T133), cartão do áudio (T134), cabeçalhos de e-mail/MSG
(T135), moldura do pdf.js (T136, DS-01 (a): `viewerCssTheme`; as barras do pdf.js são
conteúdo, INT-8 (a)) e a página do mapa, escura no tema escuro (T137, DS-06(c)) —, e para
as tabelas de metadados do item (T131, em SWT desde a DS-10 (b), com as cores das células
tiradas do widget sob o tema, como a paleta do Hex do T130). O conteúdo de evidência é
mostrado como está, como na UI atual.

**Alternatives considered**: tema CSS completo estilo IDE — rejeitado:
descaracteriza a aparência nativa que motivou a migração.

## R9. Empacotamento, caso autocontido e launcher

**Decision**: `tycho-p2-director-plugin` materializa o produto por SO. O
produto RCP (`ui/` com launcher equinox nativo, `plugins/`, `configuration/`)
é integrado ao release atual em `target/release/iped-<ver>/ui/`, ao lado de
`iped.jar` (processamento CLI, inalterado). Caso autocontido: o `Manager`
passa a copiar também `ui/` para `<caso>/iped/ui/`; o launcher da raiz do caso
(`IPED-SearchApp.exe`, contrato do fix `b8b15735a`) passa a delegar para
`<caso>/iped/ui/<launcher equinox>` com `-vm <caso>/iped/jre/bin` e
`-data` apontando para a área de workspace do usuário. `BootstrapUI`/
`AppMain`/`iped-search-app.jar` são **aposentados no cut-over** (FR-023), e o
`tools/graphviz`, que só o grafo da UI Swing usa, sai do release no mesmo cut-over
(decisão do usuário de 2026-12-08; T059).

**Rationale**: Preserva o modelo autocontido (Clarifications 003 + 004) e o
hábito do usuário (duplo clique na raiz do caso). `-vm` para a JRE embarcada
mantém Windows sem dependência de Java instalado.

**Alternatives considered**: manter cadeia `BootstrapUI → JVM filha` lançando
OSGi por dentro — rejeitado: o launcher equinox já é o processo isolado
(crash da UI não derruba nada além dela; Princípio V satisfeito sem JVM dupla).

## R10. Progresso do processamento e splash (FR-024/026/027)

**Decision**: A janela de progresso vira **SWT/JFace standalone** (sem OSGi):
novo módulo `iped.rcp.progress` usável como jar simples no classpath da JVM
filha de processamento (`iped.app.processing.Main`), consumindo os mesmos
eventos do engine (`UIPropertyListenerProvider`). `--nogui` continua com
`ProgressConsole` (inalterado). Splash do produto de análise = splash nativo
do launcher equinox; feedback de inicialização do processamento = SWT.
Diálogos do inicializador → `MessageBox`/JFace dialogs.

**Atualização (2026-11-28)**: o splash nativo do equinox foi desligado
(`-nosplash` no `iped-ui.product`, commit `a4c7386b5`, 2026-06-17) porque trava
em ~1 de 3 subidas, antes de o `Display` SWT existir. A UI de análise hoje sobe sem
splash; a tarefa T104 trata a lacuna (FR-027, PG-13/AN-05) com um splash SWT, aberto
depois que o `Display` existe, com a versão, a mensagem configurável e o andamento
(decisão do usuário de 2026-12-22).

**Rationale**: O processamento é CLI numa JVM separada sem OSGi; SWT puro roda
ali sem custo. Mantém a regra de thread única de UI (análogo da EDT,
Princípio V: `Display.asyncExec`).

**Alternatives considered**: segundo produto e4 para progresso — rejeitado:
peso desnecessário para uma janela.

## R11. Testes e validação de paridade

**Decision**:
- **SWTBot** para os fluxos de UI: roda localmente (Windows) com
  `-DskipUiTests=false -Dcase.dir=<cópia descartável do caso>`; no CI
  (`.github/workflows/rcp.yml`, Ubuntu + `xvfb-run`) fica pulado por falta de caso (a
  variante sem caso entra no CI no T145) — o CI roda o reactor e os testes headless que
  não usam caso; as pernas Linux/GTK com caso e a perna sem display do
  `HeadlessProgressTest` estão no T154, que, pela decisão do usuário de 2026-12-13, roda
  numa fase Linux, depois do lado Windows do porte e antes do gate T058, num host Linux
  real (não no WSL da máquina de desenvolvimento, onde rodaram, antes dela, as etapas L1
  e L2a).
- **Tycho-surefire** para testes de bundle (serviços, adaptadores).
- **Harness de paridade headless**: consultas/filtragens executadas via API do
  engine comparando contagens entre baseline (UI atual) e nova UI — itens do
  inventário SC-001 automatizáveis. A comparação é contra o caminho de busca do engine
  que a UI Swing usa (`IPEDSearcher.multiSearch`) ou contra o código legado que o
  harness roda, e não contra um `baseline-counts.csv` capturado à mão na UI Swing:
  método aceito pelo usuário em 2026-12-22 (I2), com o §17 do inventário emendado.
- **Guardas do FR-031**: varredura de bytecode de toolkit em todo build do reactor
  (T121) e sonda de runtime no SWTBot com a JVM headless (T145) — R17.
- **Inventário de paridade**: arquivo versionado em
  `specs/004-rcp-gui-migration/parity-inventory.md`, congelado no início e
  re-baselinado por marcos (Clarifications).

**Alternatives considered**: RCPTT — rejeitado: ferramenta pesada e em
manutenção mínima; SWTBot cobre o necessário.

## R12. Tabela de resultados e galeria em escala (SC-003/SC-004)

**Decision**: `TableViewer SWT.VIRTUAL` com fetch preguiçoso sobre
`MultiSearchResult` (ordenação continua no lado engine/`parallelsorter`,
fora da UI thread). Galeria: Nebula Gallery em modo virtual, reusando a
lógica de produção de thumbnails do `GalleryModel` atual desacoplada de
Swing (`ImageIcon` → bytes/`ImageData`). Se `SWT.VIRTUAL` Table não bastar
nos testes com o caso de referência (≥ 1 M itens), fallback aprovado:
**Nebula NatTable**.

**Rationale**: `SWT.VIRTUAL` é o caminho de menor atrito; NatTable fica como
plano B já validado pela comunidade para milhões de linhas.

## R13. Licenciamento e CI

**Decision**: Novas dependências (Eclipse Platform/SWT/JFace/e4 — EPL-2.0;
Nebula — EPL-2.0; Tycho é build-time) registradas em `ThirdParty.txt` com
licenças em `licenses/`. CI ganha workflow dedicado (`.github/workflows/rcp.yml`:
`mvn -f iped-rcp/pom.xml verify` sob Xvfb + GTK; SWTBot com caso fora do CI, variante
sem caso no T145) sem alterar o job atual até o cut-over.

**Rationale**: Exigência expressa da constituição (seção Build/Distribuição:
licenciamento e CI no mesmo PR).

**Atualização (2026-11-30)** — achados C2/C3 do `/speckit-analyze` e decisão SWT/JFace-only:
- **C2**: o merge do upstream trouxe dependências redistribuídas sem entrada no
  `ThirdParty.txt`: o FFmpeg 8.1.2 do JavaCPP (classificadores `windows-x86_64` e
  `linux-x86_64`, `iped-engine/pom.xml:338-350`), build **LGPL v3 ou posterior**
  (configure com `--enable-version3`, sem `--enable-gpl` nem `--enable-nonfree`; os
  artefatos `-gpl` não são distribuídos), com componentes estáticos sob zlib, GNU
  Library GPL v2 (LAME), BSD, MIT, Apache-2.0, FreeType License e MPL-2.0 (SRT); o
  JavaCPP 1.5.14; o HttpClient 5.6.3 e o HttpCore 5.4.3 (`iped-bfac/pom.xml:39`);
  o lz4-java 1.14.1; o okio-jvm 3.6.0 e o kotlin-stdlib-jdk7/jdk8 1.8.21; e o Gson
  2.13.1 virou dependência direta do `iped-bfac`. Entradas aplicadas em 2026-11-30;
  os textos de licença que faltam e a indicação da fonte correspondente do FFmpeg
  (FFmpeg 8.1.2 + `javacpp-presets/1.5.14/ffmpeg`, por causa dos patches do bytedeco)
  ficam no T159. O FFmpeg só é usado pelo processamento (`VideoThumbsMaker`) e sai do
  `iped.rcp.libs` no T144.
- **C3**: o produto (98 bundles por SO) redistribui 31 bundles não-EPL — Felix SCR
  (iniciado no nível 2, `iped-ui.product:76`) e Gogo, Batik, XML Graphics, Commons
  IO/JXPath/Logging, 15 APIs OSGi, Jakarta Annotations (EPL-2.0 ou GPL-2.0 com
  Classpath Exception) e Jakarta Inject, JNA e JNA Platform (exigidos pelo
  `org.eclipse.urischeme`) — e o `org.eclipse.orbit.xml-apis-ext` (EPL-1.0 + Apache-2.0
  + W3C). Entradas aplicadas; a entrada do Felix foi corrigida (o produto distribui o
  SCR e o Gogo, e o `org.eclipse.osgi` embute o resolvedor do Felix). O `iped.rcp.libs`
  ainda embute `junit-4.10` e `hamcrest-core-1.1` (bibliotecas de teste; saem no T144).
  Os textos de licença que faltam entram no T159 (pré-requisito do T058; fecha a parte de
  licenças do Aceite do T090); a guarda automática `ui/plugins` + `Bundle-ClassPath` ×
  `ThirdParty.txt` é o T161 (pré-requisito do T059, depois do T144), com uma linha de base
  das lacunas anteriores ao merge que só encolhe — decisão DS-12 (b) do usuário,
  2026-12-08: elas ficam fora da 004; a linha de base guarda as que a guarda enxerga (jars
  e BSNs do produto RCP), e o `ReleaseNotes.txt` (T060(a)) cita todas, inclusive as DLLs
  de terceiros do GraphViz 2.38 (até o cut-over, que tira o `tools/graphviz` do release —
  decisão do usuário de 2026-12-08), as de `tools/` e da pasta `plugins/` e o ícone de
  telefone do grafo legado (`PhoneNodeRenderer`, enquanto o código Swing do grafo viajar no
  release; aprovado pelo usuário na mesma data), fora do alcance da guarda; a guarda cobre
  também as pastas de terceiros embutidas nos bundles (pdf.js do
  DS-01 (a), Leaflet do DS-06 (a)) — e é citada no Aceite do T059 e do T061.
- **Reescrita SWT/JFace-only**: a timeline em `Canvas` próprio não acrescenta dependência
  (R16); o grafo saiu deste release (DS-08, 2026-12-08), sem porte do Kharon nem ícones de
  nós na RCP; o `Kharon.txt` e as atribuições dos ícones seguem enquanto o código legado
  viajar no `lib/` e no `iped.jar` (o ícone de telefone, sem licença conferida, fica pelo
  mesmo tempo na lista do `ReleaseNotes.txt`, acima). Dependências novas, só no mesmo PR
  que as introduzir:
  pdf.js 6.5.438, adotado pelo DS-01 (a) (Apache-2.0, com CMaps, fontes padrão, decoders
  wasm e perfis ICC sob BSD, MIT, GPL com exceção de fonte e CC0, conferidos arquivo a
  arquivo no PR do T136); núcleo do Leaflet 1.9.4 (`leaflet.js`, `leaflet.css` e as
  imagens de `dist/images`; BSD-2-Clause) e Leaflet.GridLayer.GoogleMutant 0.15.0
  (Beerware, com o js-lru MIT embutido), aprovados no DS-06(a) e embutidos no
  `iped.rcp.specialized`, com entradas no `ThirdParty.txt` e textos em `licenses/` no PR
  do T137 (os CSS do markercluster vêm das cópias que o `iped-geo` já distribui); recurso
  de terceiros embutido em bundle fica numa pasta `vendor/` e é conferido pela guarda do
  T161 (`asset:`); Draw2D (EPL-2.0) só no plugin opcional do grafo (PRJ-1 (b)), fora da
  004; `bined-swt` descartado pelo spike S5. Os plugins Leaflet já redistribuídos no
  `iped-geo` (markercluster, GeometryUtil, arrowheads, L.KML) ganharam entrada. O
  fragmento SWT do Windows redistribui o `WebView2Loader.dll` (licença do tipo BSD da
  Microsoft), citado na entrada da Eclipse Platform; o runtime WebView2 não é
  redistribuído (DS-03 (a), 2026-12-08), e o release não traz binário da Microsoft além
  desse loader.
- **CI**: o `rcp.yml` passa a instalar o `libwebkit2gtk-4.1-0` (T128; regra da
  constituição: dependência nativa nova no mesmo PR).

**Atualização (2026-12-22)**: a opção (a) da G8, decidida pelo usuário, acrescenta ao
produto os fragmentos de idioma do Eclipse Babel (R7; EPL-2.0), com entrada no
`ThirdParty.txt` no PR do T155 e conferidos pela guarda do T161.

## R14. Modo interativo: leitura quase-ao-vivo cross-process

**Decision** (Clarifications 2026-06-10; remediação do achado I1 do
`/speckit-analyze`): a UI de análise abre o caso **em processamento** como
leitor somente leitura e se atualiza por um **CommitMonitor** no lado da UI:
detecção de nova geração do índice Lucene (poll da geração de `segments_N` /
`DirectoryReader.openIfChanged`) — **zero mudança no engine** para o sinal de
consolidação. Storages SQLite abertos em modo read-only com busy timeout. O
handshake in-process do modo atual (`Manager.setSearchAppOpen`,
`deleteTempDir`, leitura NRT via `IndexWriter` — `UICaseDataLoader:90`) deixa
de existir: cada processo gerencia o próprio temp e ciclo de vida.

**Spike obrigatório (GO/NO-GO antes da implementação)**: medir o impacto de um
leitor concorrente sobre os commits do processamento no caso de referência.
Precedente negativo conhecido neste fork: locks SHARED de um `AppMain` aberto
seguram `storage-*.db` e fazem o COMMIT do `ExportFileTask` entrar em
busy-wait (fluxo `--yara-only`). Se o spike mostrar contenção, os ajustes na
camada de storage do engine (ex.: WAL, flags de conexão read-only) serão
propostos como toque justificado (Princípio II) e adicionados ao Complexity
Tracking do plan.md. Gate quantitativo: FR-030 (≤ 5% de acréscimo no tempo
total; nenhuma consolidação bloqueada).

**Rationale**: preserva o valor de triage do modo interativo (analisar
enquanto processa) sem acoplar o workbench à JVM de processamento e sem
abrir mão do isolamento de processos (Princípio V). Divergência funcional
registrada: itens não consolidados só aparecem na consolidação seguinte.

**Alternatives considered**:
- *Degradar (abrir análise só ao final)* — rejeitada pelo usuário: o modo
  interativo é central no fluxo de triage.
- *Embutir o Equinox na JVM de processamento* — rejeitado: acoplamento de
  classloaders OSGi × classpath plano do engine na mesma JVM e perda do
  isolamento de crash que motivou a separação.

### Resultado do spike T062 (2026-06-11) — **GO**

**Protótipo**: `iped-rcp/tests/iped.rcp.tests.parity/src/main/java/iped/rcp/`
`tests/parity/spike/NearLiveReaderSpike.java`, rodando em JVM separada do
processamento. Perna Lucene: poll de `SegmentInfos.getLastCommitGeneration`
a cada 500 ms + `DirectoryReader.openIfChanged` + contagem MatchAllDocs.
Perna SQLite: conexões read-only aos 16 `storage-*.db` (journal TRUNCATE no
writer) com SELECTs curtos em autocommit sobre `thumbs` — incluindo leitura
do BLOB — busy timeout 10 s, ciclo ~150 ms por db.

**Método**: imagem de referência `RockPi4.E01` (7,98 GB, ~638 mil itens),
perfil `triage-spike` = triage + `enableHash` + `enableImageThumbs` (sem
eles o writer SQLite nunca roda no triage) + `enableExternalConv = false`
(conversão de thumbs java-only — a conversão externa ImageMagick levou o run
a >1 h com alta variância e foi removida do método) +
`commitIntervalSeconds = 45` (com o default de 1800 s um caso de ~6 min só
commita no final). Três runs alternados na mesma máquina (Windows 11, cache
de SO quente): baseline → live (leitor concorrente do início ao fim) →
baseline.

**Números** (gate FR-030: ≤ 5% de acréscimo e nenhuma consolidação
bloqueada):

| Run | Tempo total |
|---|---|
| baseline2 | 365,2 s |
| **live2 (com leitor)** | **340,4 s** |
| baseline3 | 358,3 s |

- Δ live vs média dos baselines (361,8 s): **−5,9%** — o run com leitor foi
  o mais rápido; a variância entre os próprios baselines foi 1,9%. Nenhum
  custo mensurável. **Gate atendido com folga.**
- Consolidações: o leitor viu 7 gerações com cadência de 44–46 s contra os
  45 s configurados — **zero atraso/stall** — e visibilidade progressiva
  (100k → 205k → 372k → 460k → 638k docs). Recargas de 23–269 ms.
- SQLite: 1302 leituras, **0× SQLITE_BUSY**, 0 erros, média < 1 ms, máximo
  16 ms, ~1 MB de thumbs lidos durante a escrita.

**Decisão: GO para T063, com zero mudanças no engine** — o ajuste WAL
condicional previsto no plan.md não se mostrou necessário sob a disciplina
abaixo.

**Disciplinas/fatos de design para o CommitMonitor (T063):**
1. As tabelas dos storages são **invisíveis cross-process até o primeiro
   COMMIT de cada db** (DDL dentro de transação, journal TRUNCATE): tratar
   `no such table` como estado normal pré-commit (244 ocorrências no spike),
   nunca como erro.
2. Leituras de storage sempre read-only + autocommit + curtas + busy
   timeout; NUNCA manter transação/cursor aberto entre interações
   (precedente do busy-wait `--yara-only` × `AppMain`).
3. `gen=1` pode ser o commit vazio da criação do índice → 0 docs é estado
   válido.
4. A cadência do quase-ao-vivo = `commitIntervalSeconds` (default 30 min);
   em casos curtos pode existir só o commit final. A UI deve comunicar isso
   (divergência já registrada: itens aparecem por consolidação).
5. Poll de geração a 500 ms tem custo desprezível; `openIfChanged` reusa os
   segmentos não alterados.

**Limitações**: caso pequeno (~6 min de processamento), perfil triage-spike
(sem carving/expansão/parsing pesado), Windows apenas, hardware único, wall
time com cache quente. Reavaliar na medição formal do T056 (protocolo abaixo),
no caso das decisões A1 e T057, do usuário, de 2026-12-22 (cópias descartáveis: a do
caso grande, no SC-003, e a do caso de referência, nas demais medições); o WAL permanece
como plano B aprovado (Complexity Tracking) caso a UI real exiba contenção que o spike
não capturou.

### Protocolo da medição formal do FR-030 (T056; achado A4)

- **Evidência e perfil**: a evidência e o perfil de produção do caso de referência
  (decisões A1 e T057, do usuário, de 2026-12-22); registrar hardware, SO, versão do
  release e `commitIntervalSeconds` no `perf-report.md`.
- **Produto medido**: o produto do gate — depois da catraca final do FR-031 (T145), das
  lacunas T092–T120 e da remediação que muda o produto; uma medição tirada antes do
  T145 não vale para o gate e é refeita.
- **Intervalo de consolidação**: o do perfil; se o processamento durar menos de 3
  intervalos, usar 120 s, registrado (sem consolidações intermediárias não há leitura
  concorrente a medir).
- **Carga da UI no run "com UI"**: o produto aberto em modo quase-ao-vivo desde o
  primeiro commit, rodando em laço o roteiro do SC-002 (buscar → filtrar → visualizar →
  marcar) e rolando a galeria (lê miniaturas dos storages) — nunca uma janela ociosa.
- **Repetições e estatística**: ≥ 3 runs com e ≥ 3 sem a UI, alternados (B, L, B, L, B, L),
  na mesma máquina, com o cache do SO no mesmo estado em todos (registrar quente ou frio);
  estatística = mediana; gate Δ = (mediana_L − mediana_B) / mediana_B ≤ 5%.
- **Consolidação bloqueada**: nenhuma ocorrência de `SQLITE_BUSY` ou espera de lock no
  log do processamento, e nenhum intervalo entre gerações consecutivas do índice (lidas
  pelo `CommitMonitor`) maior que o maior intervalo dos runs sem UI + 10%.
- **Registro**: tempo de cada run, Δ, gerações vistas e cadência no `perf-report.md`; o
  resultado fecha o PG-09 de ponta a ponta.

## R15. Conteúdo web no widget `Browser` do SWT (decisão SWT/JFace-only)

**Context**: o SWT da target (3.126, Eclipse 4.32) tem fatos que moldam o projeto (lidos
nos fontes do SWT 3.126 pelos leitores de 2026-11-30):
- No Windows o `Browser` padrão é o **IE**; o Edge exige `SWT.EDGE` ou
  `-Dorg.eclipse.swt.browser.DefaultType=edge`, e uma falha ao criar o Edge (runtime
  WebView2 ausente) imprime no stderr e **cai em IE em silêncio** (`Browser.java:143-200`,
  `BrowserFactory.java:22-29` do SWT). O Edge virou padrão só no Eclipse 4.35.
- `Edge.setText` é `NavigateToString`: limite de 2 MB, origem `about:blank`, sem
  subrecursos relativos (`Edge.java:850-853`); no WebKitGTK é `load_html` com base
  `about:blank`/`file:///`.
- Desligar o JavaScript (`setJavascriptEnabled(false)`) desliga também `execute` e
  `evaluate` nos dois motores (`Edge.java:499-501,518-520`; `WebKit.java:893-898`); o SWT
  não expõe DOM.
- `BrowserFunction` é chamada **síncrona**: host object no Edge
  (`hostObjects.sync.swt.CallJava`, `Edge.java:534-538`) e XHR síncrono a `swt://` no
  WebKitGTK (`WebKit.java:305-312`); `evaluate()` dentro de um callback trava (o Edge
  detecta e lança "deadlock detected", `Edge.java:299-307`); os nomes têm de ser
  identificadores simples; as funções são reinjetadas em cada navegação.
- `KeyListener`/`MouseListener` não funcionam no Edge (bindings e4 não disparam com o foco
  dentro do `Browser`); `ProgressListener.completed` = `DOMContentLoaded`.
- A pasta de dados do Edge é `%LOCALAPPDATA%\<AppName>` por padrão (`Edge.java:316-322` e
  `Display.java:2865` do SWT 3.126; o WebView2 acrescenta `\EBWebView`), e a property
  `org.eclipse.swt.browser.EdgeDataDir` a troca — nunca dentro do caso; o WebKitGTK usa o
  `WebKitWebContext` padrão (`WebKit.java:217-219,646`), com cache persistente nas pastas
  XDG do programa (`$XDG_CACHE_HOME/<programa>` e `$XDG_DATA_HOME/<programa>`), sem
  property no SWT 3.126 para trocá-las. **DS-06(d)** (decisão do usuário, 2026-12-08):
  `EdgeDataDir` = `~/.iped/webview`, definida no `LifeCycle` antes do primeiro `Browser`
  (T128); no Linux, as pastas XDG padrão do programa, documentadas e cobertas pela
  limpeza opcional do T208 (aprovado pelo usuário na mesma data); a entrega local manda
  `Cache-Control: no-store` (R15.2), então nada do conteúdo de evidência fica nessas
  pastas — ficam os tiles do mapa e os recursos do Google; o WebView2 só divide a pasta
  entre processos com as mesmas opções de ambiente (`EdgeArgs`, `EdgeLanguage`).
- O WebKitGTK do SWT liga `allow-universal-access-from-file-urls` (`WebKit.java:740-756`).

**R15.1 Criação e degradação** (T128): `BrowserFactory` cria com `SWT.EDGE` no Windows e
`SWT.NONE` no Linux e confere `getBrowserType()` (`edge`/`webkit`); IE ou `SWTError` →
viewer degradado (texto + "abrir externamente" + aviso localizado único sobre o runtime
ausente — VW-10). O produto e o `<argLine>` do SWTBot ganham
`-Dorg.eclipse.swt.browser.DefaultType=edge` (efeito só no Windows). Política de
distribuição do runtime: **DS-03** — decidido (a) pelo usuário em 2026-12-08: o WebView2
Evergreen e o WebKitGTK 4.1 do sistema são pré-requisitos documentados (notas de release
do T060(a), quickstart, contrato de empacotamento; no Windows 10 e em estações isoladas, o
administrador instala o Evergreen pelo bootstrapper ou pelo instalador standalone da
Microsoft), com o modo degradado (divergência DV-85 do inventário, aprovada pela decisão);
o release não redistribui binários da Microsoft além do `WebView2Loader.dll` do fragmento
SWT (entrada da Eclipse Platform no `ThirdParty.txt`). O user agent do motor vai ao log; o
PDF que o pdf.js não abre no motor (runtime abaixo da versão mínima da R15.8) cai no
raster da primeira página, e uma falha ao subir a entrega local cai no mesmo viewer
degradado. Descartadas: (b) WebView2 Fixed Version (> 250 MB, via
`org.eclipse.swt.browser.EdgeDir`; não roda de caminho UNC) e (c) instalador offline do
Evergreen no release. O SWT cria uma só `WebViewEnvironment` por `Display`
(`Edge.java:47-53,309-351`): `EdgeArgs` e pasta de dados (`EdgeDataDir`, DS-06(d)) valem
para todos os `Browser`; duas UIs com `EdgeArgs` diferentes na mesma pasta de dados podem
não abrir o segundo ambiente — conferir no S1.

**R15.2 Entrega do conteúdo local** — **DS-04** — decidido (a) pelo usuário em 2026-12-08:
**servidor HTTP de loopback** no processo da UI (`com.sun.net.httpserver.HttpServer`,
módulo `jdk.httpserver`, alcançável sob OSGi pelo boot delegation `com.sun.*`,
`iped-ui.product:55`; o S1 confere no produto e no SWTBot), em `127.0.0.1` com porta
aleatória e token aleatório de 128 bits no caminho, só GET/HEAD, `Range`/206, rotas por
estampa (`doc/`, `res/`, `att/`, `item/`, `pdfjs/`), sobe sob demanda e para no fim do
workbench: mesma origem para o viewer e o PDF, sem limite de 2 MB, sem extrair recursos de
jars nem gravar temporários para o `Browser`. Endurecimento (T128, sem decisão do
usuário): `Host` conferido (`127.0.0.1:<porta>`, contra DNS rebinding), caminhos opacos
(sem nome de item, hash ou caminho do caso), estampas retiradas quando o coordenador dos
viewers libera a entrada, `Cache-Control: no-store`, charset e MIME explícitos (`.mjs`,
`.wasm`), handlers em threads daemon fora da UI thread, URLs no log só em DEBUG e sem o
token. Descartadas: (b) arquivos temporários `file://` +
`EdgeArgs=--allow-file-access-from-files` (afrouxa todo o processo; módulos ES do pdf.js
podem falhar); (c) só `setText` (≤ 2 MB; inviabiliza pdf.js e HTML grande). A página do
mapa (≈ 480–500 KB com os recursos embutidos do DS-06(a)) usa `setText` (R15.7); o spike
S1 confere a origem que o `setText` lhe dá no WebKitGTK, onde o SWT liga o acesso
universal às URLs `file://` (`WebKit.java:750`), e a entrega local é o plano B.

**R15.3 Bloqueio de rede do conteúdo de evidência**: o legado bloqueava a rede dos viewers
HTML por `SecurityManager` + `DefaultPolicy` sobre o code source do `HtmlViewer`
(`Configuration.java:226,236`), que **não alcança** motores nativos. Camadas novas (T128):
CSP enviada como cabeçalho HTTP pela entrega local (DS-04 (a)) e em `<meta>` só na página
do mapa, que vai por `setText` (R15.7); veto em `LocationListener.changing` de toda
navegação que a aplicação não iniciou — passam só a URL exata do último `setUrl` (o
Recarregar e o `href=""` dos geradores de e-mail recarregam o mesmo item), a do `setText`,
marcada antes da chamada, e os fragmentos do mesmo documento; com o menu padrão mantido
pela DS-05 (b), é o veto que impede Voltar/Avançar de mostrar a página de outro item da
mesma origem fora da seleção (regra apertada em 2026-12-08; o SWT 3.126 só preenche o
`LocationEvent.top` no Edge, e a regra não depende dele); `OpenWindowListener` com
`required=true` sem browser; cabeçalhos `X-DNS-Prefetch-Control: off`,
`Referrer-Policy: no-referrer`, `Cache-Control: no-store`; opcional (spike):
`EdgeArgs=--host-resolver-rules=…`; desde a decisão do usuário de 2026-12-14 (opção (c)
da linha "T128 (rede do WebView2)"; S1, item (ii), da R15.11), também um proxy morto nos
`EdgeArgs` fixos, com a entrega por loopback direta, porque no WebView2 o veto para a
navegação, mas não a requisição dela. Desde a decisão do usuário de 2026-12-16 (opção (b)
da linha "T137 (rede do modo Google)"; R15.7), os hosts da Maps JavaScript API e dos tiles
dela ficam fora do proxy morto, na lista de desvio, no código desde o passo "T137 (b)"
(2026-12-18; `BrowserDataFolder.GOOGLE_MAPS_HOSTS`, uma regra `https://<host>:443` por
host): toda página, a de evidência inclusive, alcança esses hosts por
navegação e por conexões especulativas (exceção datada do FR-011). CSP dos viewers sem JS
de página (HTML simples, Ajuda): `default-src 'none'; img-src 'self' data:; style-src
'self' 'unsafe-inline' data:; font-src 'self' data:; script-src 'nonce-<n>'; connect-src
swt:; object-src 'none'; frame-src 'none'; form-action 'none'; base-uri 'none'`; dos
viewers com JS (chats, e-mail, MSG, áudio): igual, com `script-src 'self' 'unsafe-inline'`
(nonce desligaria os handlers inline e os `javascript:` dos chats; desde o T134,
2026-12-14, com `connect-src swt: data:`: o `lottie-player.js` dos chats do Discord busca
a animação da figurinha no `data:` do `src`, sem rede, e falha sem ele, conferido no
`ChatViewerTest`). CSP da página do pdf.js (T136; confirmada sem mudança na metade Windows
do S2, 2026-12-14, R15.11): `default-src 'none'; script-src 'self' 'wasm-unsafe-eval';
worker-src 'self'; connect-src 'self' swt:; img-src 'self' data: blob:; style-src 'self'
'unsafe-inline'; font-src 'self' data:; object-src 'none'; frame-src 'none'; form-action
'none'; base-uri 'none'`. O `connect-src swt:` é obrigatório no Linux (ponte
`BrowserFunction`). O mapa é a exceção: busca tiles por projeto. **Critério verificável**:
nenhuma requisição **originada pela página** (zero), salvo, depois do passo "T137 (b)", as
navegações e as conexões especulativas aos hosts do Google Maps da lista de desvio
(exceção datada do FR-011, decisão do usuário de 2026-12-16), com o DevTools fechado
(DS-05 (b); ações explícitas do menu mantido e o DevTools na R15.10), conferido pelos
eventos `securitypolicyviolation` repassados ao teste (o `PerformanceObserver` não vê o
que a CSP bloqueia nem o prefetch de DNS) e pelo log de requisições da entrega local e do
`LocationListener`; o tráfego de fundo do próprio runtime (SmartScreen, atualização e
telemetria do WebView2) não é originado pela página: o spike S1 o documenta e o desliga
por `EdgeArgs` onde for possível.

**R15.4 Política de JavaScript**: o JavaScript do widget fica **ligado** (senão
`execute`/`evaluate` param) e o da página é contido pela CSP; o HTML simples continua
sem script de página, como o `HtmlViewer` legado (`HtmlViewer.java:148`); realce,
navegação de ocorrências e rolagem são JS injetado pela aplicação (porte de
`HtmlViewer.java:341-614`), servido pelo nonce.

**R15.5 Pontes JS ↔ Java**: injeção no `<head>` em fluxo (depois do `meta charset` dos
primeiros 1024 bytes, nunca antes do doctype; UTF-16 recodificado em UTF-8); objetos
`app`/`msgApp` que repassam a `BrowserFunction`s de nome simples (`__ipedOpen`,
`__ipedCheck`, `__ipedCheckedOf`, `__ipedOpenExternal`, `__ipedSelectMsg`,
`__ipedSelectedOf`); callbacks só registram e fazem `Display.asyncExec`; código de
produção usa `execute`, nunca `evaluate` em callback; argumentos grandes fatiados (GTK).
**Shim de teclado** (T128): o Edge não entrega `KeyListener` e os bindings e4 não disparam
com o foco dentro do `Browser`; um `keydown` em captura repassa a uma `BrowserFunction` de
nome simples (`__ipedKey`) os atalhos de janela — `M1+B` (gerenciador de bookmarks,
KB-02), `M1+Q` (hoje o File ▸ Exit; o blur com o T105, decisão do usuário de
2026-12-22), `M1+W` (cinza, T105) e os demais bindings de janela do `Application.e4xmi`
(`iped.rcp.app.bindingtable.window`: hoje `M1+B` e `M1+Q`, `:105-107`) —, e o host
executa o comando e4 por `Display.asyncExec`. No legado esses atalhos são globais
(`KeyEventDispatcher`, `App.java:899-929`) e valem com o foco nos viewers (linha KB-07).
Vale para todo viewer com `Browser` e para o mapa. Com a DS-05 (b) (2026-12-08), o shim
repassa só esses bindings e não engole as teclas que o motor mantém nos viewers de
evidência (F12/Ctrl+Shift+I, F5/Ctrl+R, Ctrl+P, Ctrl+S; Alt+←/→ caem no veto da R15.3);
na página do mapa, as teclas de recarga seguem suprimidas (R15.7).

**Gesto do usuário nas pontes** (T252, opção (a), decisão do usuário de 2026-12-22): as
funções que abrem algo fora do `Browser` ou gravam no caso (`__ipedOpen`,
`__ipedOpenExternal`, `__ipedCheck` e `__ipedSelectMsg`) só agem durante um clique ou
uma tecla de quem usa a página, com a conferência do lado Java, porque os scripts da
página as alcançam sem o shim; uma chamada sem o gesto vai ao log e não faz nada
(DV-154). O mecanismo se escolhe na T252.

**R15.6 Shim de user agent dos chats**: `chat.js`/`threema.js`, gravados no HTML dos chats
dos casos existentes, trocam de comportamento por `navigator.userAgent.search("JavaFX")`
(`chat.js:2,18,34,138`): fora do JavaFX a página se comporta como relatório exportado,
**remove as caixas de anexo** e navega para caminhos de evidência. Como o HTML já está nos
casos e os parsers não mudam (FR-028), o shim acrescenta ` JavaFX` ao `userAgent` antes
dos scripts da página (T128/T134).

**R15.7 Página do mapa** (T137; **DS-06 decidida pelo usuário em 2026-12-08** — "Mapa
(137) - implementar suas propostas": (a)–(e) como propostos; divergências DV-88..DV-98 do
§18 do inventário, aprovadas pela decisão): mesma montagem do
`MapCanvasOpenStreet.getMainHtml` (placeholders `{{…}}`, recursos do `iped-geo` lidos por
classe-âncora sem toolkit), shim `window.app` com os 8 métodos chamados pelas páginas +
`getMap().fireChangeTileServer()`, override de `alert`, menu de contexto e teclas de
recarga suprimidos (a página do mapa não é viewer de evidência: o DS-05(b) não vale nela —
no legado, o menu padrão do `WebView` JavaFX ficava ligado, salvo onde o `L.KML.js` o
barra (`:155,212`): divergência DV-99, aprovada pelo usuário em 2026-12-22 —; a barra
`toolbar.html` fica com a aparência da página (INT-8 (a))), sinal de pronto no `load`,
fila de comandos Java → JS só com `execute` e literais em JSON, entrega por `setText` (≈
480 KB com o Leaflet embutido, ≈ 500 KB com o GoogleMutant; abaixo dos 2 MB do Edge; o
spike S1 confere a origem que o `setText` dá à página no WebKitGTK, onde o SWT liga o
acesso universal às URLs `file://` (`WebKit.java:750`); se for `file:///`, a entrega
local do T128 é o plano B). **Sem** o script `ipedgoogletile:` do legado
(`MapCanvasOpenStreet.java:259`): o Edge e o WebKitGTK decodificam WebP e buscam tiles
pela própria pilha — o T117 fica sem objeto.

- **(a) Recursos embutidos**: o legado busca no CDN unpkg, a cada exibição, o núcleo do
  Leaflet 1.9.4 (`main.html:6-8,16-18`, com SRI), os dois CSS do markercluster 1.4.1
  (`main.html:22-23`) e o GoogleMutant 0.15.0 (`MapCanvasOpenStreet.java:261`) — offline o
  mapa fica em branco (MP-12). Na RCP eles vão nos recursos do `iped.rcp.specialized`,
  numa pasta `…/map/vendor/` (convenção do T161), com os bytes dos pacotes npm: de
  `leaflet@1.9.4` (BSD-2-Clause), o `leaflet.js` (147.552 bytes) e o `leaflet.css`
  (14.806 bytes) — os SHA-256 são os do `integrity` do `main.html:7,17` — e as 5 imagens
  de `dist/images` (os `url(images/…)` do CSS e os ícones padrão viram `data:`, com
  `L.Icon.Default.imagePath = ''`: os pontos das feições GeoJSON do líder usam o ícone
  padrão, `L.KML.js:278-284`); de `leaflet.gridlayer.googlemutant@0.15.0` (Beerware, com o
  js-lru do Rasmus Andersson, MIT, embutido), o `dist/Leaflet.GoogleMutant.js`
  (23.080 bytes). Os dois CSS do markercluster saem das cópias que o `iped-geo` já
  distribui (`iped/geo/openstreet/MarkerCluster{,.Default}.css`, iguais às do CDN a menos
  do fim de linha; o `layers.png` do `iped-geo` também é o do Leaflet 1.9.4). Cada
  `<link>`/`<script src>` do unpkg vira `<style>`/`<script>` na mesma posição, para o
  `document.styleSheets[2]` do `applyDarkTheme`/`applyLightTheme`
  (`main.html:40-51,70-80`) seguir sendo o `MarkerCluster.css`, e o shim injetado no
  começo do `<head>` não traz folha de estilo. A Maps JavaScript API do Google não pode
  ser embutida (termos do Google Maps Platform) e segue no `maps.googleapis.com`.
- **(b) Google sob demanda**: o legado sempre põe na página a API, com a chave salva ou
  vazia, e o GoogleMutant (`MapCanvasOpenStreet.java:257-261`); na RCP o
  `{{googlemaps_scripts}}` só os leva com uma fonte do Google escolhida (a chave
  codificada na URL), só então a CSP da página lista os hosts do Google (a CSP que o
  Google documenta para a API), e entrar ou sair do Google, ou trocar a chave, remonta a
  página com o item líder e a seleção; entre fontes que não são do Google a troca segue
  pelo `setTileServerUrl` da página, como no legado.
- **(c) Mapa escuro**: o legado deixa o mapa sempre claro (chamadas do tema escuro
  comentadas, `MapCanvasOpenStreet.java:265-271,473-481`; upstream issue #1443); na RCP,
  com o tema escuro efetivo, `applyDarkTheme()` (`main.html:35-65`) depois do `load` e, na
  troca de tema em runtime, `applyDarkTheme()` ou `applyLightTheme()`. O filtro de
  inversão alcança só os tiles `img.leaflet-tile`: os do GoogleMutant são `div`s com as
  `img` do Google clonadas sem a classe e ficam claros; as fontes de imagem de satélite
  (ex.: `Esri_WorldImagery`, `GEOConfig.txt:9`), reconhecidas pela URL, ficam sem o filtro
  de inversão, com toolbar e fundo escuros (aprovado pelo usuário em 2026-12-08).
- **(d) Pasta de dados/cache**: a de todo `Browser` (R15, contexto; T128):
  `~/.iped/webview/` no Windows (`EdgeDataDir`) e, no Linux, as pastas XDG padrão do
  WebKitGTK do programa, documentadas (aprovado pelo usuário em 2026-12-08); limpeza
  opcional (T208).
- **(e) Defeitos legados corrigidos** (âncoras lidas no código em `398d3850f`): **D-1** —
  itens de várias localizações: o índice da localização não avança
  (`GetResultsJSWorker.java:212,222,224,430,440,453`), e as localizações dividem o id
  `…_-1`, de que o `L.KML.js:739` guarda só o último; o índice de tour é o do item, igual
  nas localizações, que se sobrepõem no `orderedVisiblePlacemarks`/`visibleMarkerCoords`
  (`L.KML.js:837-841`), e a navegação e a trilha (`L.KML.js:438-473,777-780`) acham
  posições vazias; o recarregamento põe o prefixo `marker_` no id
  (`GetResultsJSWorker.java:222`), que o `showMarkers` acrescenta de novo
  (`L.KML.js:921`), e os marcadores somem; a entrada recarregada não leva a marcação
  (`GetResultsJSWorker.java:227` × `:210`); a marcação vinda da tabela e o item líder usam
  o id sem a localização (`MapViewer.java:177,193`), que não existe, e o erro no laço do
  `checkMarcador` (`L.KML.js:354-364`) interrompe a marcação dos outros itens do lote
  (`MapCanvasOpenStreet.java:411-436`); **D-2** — destaque por faixa: o mapa destaca as
  linhas da faixa do evento de seleção da tabela, selecionadas ou não, e tira o destaque
  das selecionadas fora dela (`MapViewer.java:213-227`, o `selected` da linha 216 não é
  usado; `MapCanvasOpenStreet.java:362-385`); **D-3** — a primeira exibição mostra todos
  os itens geo do caso, sem os filtros da UI (`GetResultsJSWorker.java:343-348`;
  `App.java:1713-1719`), na ordem da busca, não na da tabela; só a recarga usa o resultado
  ativo na ordem da tabela (`GetResultsJSWorker.java:133-182`); **D-4** — uma chave nova
  do Google, ou a primeira escolha do Google numa sessão aberta com outra fonte, só
  devolve `true`, sem trocar a camada (`MapCanvasOpenStreet.java:58-64,546-551`), e o
  `AppMapPanel.java:176-194` só recarrega os marcadores (`GetResultsJSWorker.java:89-96`):
  a página, montada com a chave da abertura (`MapCanvasOpenStreet.java:257-261`), não é
  refeita na sessão; **D-5** — o rótulo de ordenação mostra `none` na primeira exibição
  (`L.KML.js:254`; a primeira carga não manda a ordenação à página,
  `GetResultsJSWorker.java:330-334`, `MapCanvasOpenStreet.java:598-618`) e a ordenação
  anterior nos recarregamentos (o `track.tourOrder` é atribuído depois do
  `orderVisibleMarkers()`, que já disparou o `doFullyLoaded`:
  `MapCanvasOpenStreet.java:580,584`, `L.KML.js:874-878`, `main.html:188-191`); **D-8** —
  o KML é gravado no charset padrão da JVM (`KMLResult.java:63-65`) com o cabeçalho
  `encoding="UTF-8"` (`GetResultsKMLWorker.java:73`; no Java 21 o padrão já é o UTF-8,
  salvo outro `-Dfile.encoding`); **D-9** — a feição GeoJSON do líder anterior fica no
  mapa quando o novo líder não tem `geo:featureString`
  (`AppMapMarkerEventListener.java:54-57`; o ramo que a esconde,
  `MapCanvasOpenStreet.java:646-647`, não é alcançado).

Fora do DS-06(e): o **D-6** (exceção benigna do `applyLightTheme` na inicialização: o
`{{applyTheme}}` roda no `<head>`, `main.html:136`, antes de existir o `barra_content`,
`:81`) vai ao log em DEBUG; o **D-7** (strings da evidência executadas como código — o
rótulo de ordenação entra em `innerHTML`, `main.html:189`, e o `geo:featureString` é
concatenado como código, `MapCanvasOpenStreet.java:645`; URLs entre aspas simples,
`:263,556`) é corrigido como endurecimento e não como paridade (divergência DV-23 do
inventário, aprovada pelo usuário em 2026-12-22): o rótulo é escapado para HTML antes do
`innerHTML`, o `geo:featureString` vai como string JSON a `JSON.parse` e todo literal
Java → JS é codificado em JSON (a página do mapa é a única com acesso à rede e com as
`BrowserFunction`s `__ipedMap*`). O shim de teclado do T128 vale também nela, e o veto
de navegação deixa passar o fragmento do próprio documento (o `<a href="#">` da toolbar,
`toolbar.html:32`).

**R15.7 — a exceção de rede do mapa (T137 passo 2/2, 2026-12-15)**: com o proxy morto do T128 (c)
(decisão do usuário de 2026-12-14), o processo do navegador do WebView2 fica sem rede, também na
página do mapa. Feita a opção (ii) para as fontes de modelo de URL: o `getTileUrl` do Leaflet (com
o `{quad}` do `L.KML.js`) põe cada URL de tile, codificada num segmento, no caminho de uma entrega
local do próprio mapa (`MapTileServer`, em `127.0.0.1`, porta e token próprios, fora da porta do
`ContentServer`), que só serve as URLs que casam o modelo da fonte atual da estampa da página (cada
`{…}` só parte de um segmento, sem `/`, `?` nem `#`, e no host sem `@` nem `:`), troca a fonte
permitida a cada escolha, nunca serve fonte do Google nem modelo com usuário, busca no Java sem
seguir redirecionamento, sem cookie nem credencial, e devolve só imagens, com `no-store`, guardadas
em memória pelos cabeçalhos do servidor; uma página de evidência não alcança a entrega (sem o
token; a CSP dela não carrega de outra origem), e o proxy morto fica sem exceção. O modo Google
não cabe em nenhuma das duas opções sem enfraquecer o proxy morto — a (ii) só serviria a Maps
JavaScript API reescrevendo ou guardando o código do Google, que monta as próprias requisições no
renderizador (vedado pelos termos, item (a) acima); a (i), um PAC fixo com os hosts do Google em
`DIRECT`, devolve o desvio implícito do loopback e do link-local (nenhum PAC o tira), não
distingue a página do mapa das de evidência, só vê o esquema e o host das URLs `https` e, como
todo `EdgeArgs` novo, faz falhar a UI de um build anterior na mesma pasta de dados —, então volta
ao usuário (nota de mesma data no T137 do [tasks.md](tasks.md)); até lá, o modo Google monta a
página com a API e o GoogleMutant, e a API não carrega (mapa sem tiles, o resto funciona).
A rede do modo Google é a linha "T137 (rede do modo Google)" de "Decisões pendentes do
usuário" do [tasks.md](tasks.md) (integração da onda 5, 2026-12-16), com as opções (a)–(c) e a
(a) — o modo Google sem rede, como limitação conhecida, com um aviso na faixa de status do mapa —
como proposta; nenhuma foi implementada.
**Decidida pelo usuário em 2026-12-16** (Clarifications 2026-12-16 da [spec](spec.md); registrada em
2026-12-18): a opção (b) — os hosts da Maps JavaScript API e dos tiles dela (a lista do upstream:
`maps` e `fonts` de `googleapis.com` e `gstatic.com`; `khm`, `khms`, `mt` e `mts`, com dígitos
opcionais, de `google.com` e `googleapis.com`) na lista de desvio (`--proxy-bypass-list`) dos
`EdgeArgs` fixos, mantidos nela o `<-loopback>` e o `127.0.0.1`, e sem PAC, com o proxy morto para
todo o resto —; o resíduo de rede, aceito pelo usuário — toda página do `Browser`, a de evidência
inclusive, alcança esses hosts por navegação e por conexões especulativas, o tempo todo —, é uma
exceção datada do FR-011, e o usuário aceitou também que trocar de novo o `EDGE_ARGS` faz falhar a
UI de um build anterior na mesma pasta de dados (T262); a (a) e a (c) não foram escolhidas, e a
linha saiu das decisões pendentes. Plano do orquestrador (não é decisão do usuário): o passo próprio
"T137 (b)" da onda 5, antes do build do `rel-5`, põe os hosts na lista e confere o que ainda não foi
conferido — que o Chromium do WebView2 os manda direto com o `<-loopback>` na lista, que a API
mostra o mapa só com eles e que todo outro destino, fora o `127.0.0.1` (direto em qualquer porta,
como desde o T128 (c)), segue para o proxy morto (o proxy gravador do `WebViewProbe`) —; se a API
pedir outros hosts, o passo não amplia a lista, e o T137 volta ao usuário; a metade Linux (o proxy
do próprio WebKitGTK) é da fase Linux (T154).
**Implementada no passo "T137 (b)" (2026-12-18, onda 5, lane G)**: a lista de desvio dos `EdgeArgs` fixos é
`<-loopback>;127.0.0.1;` seguido de uma regra `https://<host>:443` para cada host de
`BrowserDataFolder.GOOGLE_MAPS_HOSTS` (92: `maps` e `fonts` de `googleapis.com` e `gstatic.com` e `khm`, `khms`,
`mt` e `mts` de `google.com` e `googleapis.com`, sem dígito e com um dígito) — sem curinga, porque na lista de
desvio do Chromium o `*` casa também pontos e o `?` qualquer caractere, e só https na porta 443, como o padrão do
upstream (`https://<host>/`, o `GOOGLE_MAPS_FILES` do `AppMapPanel` em `bf4aa1d3e`, que admite dígitos em qualquer
número; aqui um nome com dois dígitos ou mais vai ao proxy morto). Conferido no WebView2 159.0.4402.55
(`WebViewDeadProxyTest`): os 92 vão diretos — também por uma navegação vetada e por um preconnect, o resíduo
aceito —, e os outros hosts dos mesmos domínios, `http` e outra porta dos decididos, os nomes e endereços de
loopback fora o `127.0.0.1` e os de link-local vão ao proxy; com a rede, a página do modo Google pediu só
`maps.googleapis.com`, `maps.gstatic.com`, `fonts.googleapis.com` e `fonts.gstatic.com` (por um proxy gravador com
túnel aos hosts do Google), e a Maps JavaScript API 3.67.5c carregou e mostrou os tiles (roadmap, sem chave) com só
os hosts decididos; sem chave, o satellite não pede imagens de satélite, e os servidores `khm*`/`mt*` ficam para a
perna MP-04 com a chave do usuário. A API não pediu host fora da lista, que não foi ampliada. O `MapPart` loga um
WARN por página só quando o `script#mapsapi` não carrega (o `ipedmap.js` repassa o evento `error` pela
`BrowserFunction` `__ipedMapApi`). Nota de mesma data no T137 do [tasks.md](tasks.md).

**R15.8 PDF** — **DS-01** — decidido (a) pelo usuário em 2026-12-08: pdf.js 6.5.438
(*legacy build*, Apache-2.0, ~10,7 MB sem `*.map` nem o PDF de exemplo; exige motor de
classe Chrome 125+/Safari 18 — WebView2 Evergreen e WebKitGTK 2.50+ atendem; a versão
mínima, pelo S2 de 2026-12-14: Chromium 125 e Safari 18, os alvos do build legacy —
`ENV_TARGETS` do `gulpfile.mjs` da tag —; no WebKitGTK, a conferir no T154) pela entrega
local, com `isEvalSupported:false` (CVE-2024-4367; opção que o pdf.js 6.5.438 não tem mais:
nenhum `eval` na distribuição, e a CSP da página não tem `'unsafe-eval'` — S2),
`enableScripting:false`, editor de anotações desligado, `disableAutoFetch`/`disableStream`
(só as faixas pedidas), botão de download religado por `BrowserFunction` ao salvar cópia
em Java (`FileDialog` SWT; nenhum download do runtime), abrir arquivo oculto, links de URI
externa repassados ao navegador do sistema como no legado
(`MyAnnotationCallback.java:80-82,112-114` do icepdf-viewer 7.0.0, ligado em
`IcePDFViewer.java:123-124`) e raster PDFBox da primeira página como modo degradado — sem
`Browser` ou quando o pdf.js não carrega no motor (falha detectada pela página, repassada
por `BrowserFunction`). As barras do pdf.js são conteúdo (INT-8 (a)), com o tema do
`ViewerTheme` por `viewerCssTheme`; CSP própria na R15.3; as diferenças para o IcePDF são
a DV-82 do inventário, aprovada pelo usuário em 2026-12-22. A (b), raster PDFBox num
`Canvas` com seleção, sumário, miniaturas e impressão próprios, foi descartada.

**R15.9 Office** — **DS-02** — decidido (a) pelo usuário em 2026-12-08 (reformula a
decisão LibreOffice do T095): a janela do LibreOffice é embutida num `Composite` SWT pelo
UNO. Saem do plano a conversão headless (b), proposta anterior, e a falta de
pré-visualização (c). **Sem NOA nem officebean**: o `LocalOfficeApplication` do NOA chama
`java.awt.Toolkit.getDefaultToolkit()` e carrega o `jawt` no inicializador estático, e o
`LocalOfficeConnectionGhost` carrega o `jawt` no construtor; o FR-031 e a JVM headless do
T145 proíbem as duas coisas. O caminho SWT do NOA
(`IDesktopService.constructNewOfficeFrame(Composite)`) lê `Composite.handle` com
`SystemDependent.SYSTEM_WIN32` fixo, então só serve ao Windows, e resolveria o `Composite`
no `swt-4.527.jar` embutido no wrapper. **Janela**: `Composite` com `SWT.EMBEDDED` e
`XSystemChildFactory.createSystemChild` (estendida pelo `XToolkit2`). O parâmetro é o HWND
(`Control.handle`, `SYSTEM_WIN32`) ou o XID do `GtkSocket` (`Composite.embeddedHandle`, só
X11; `SYSTEM_XWINDOW`, com os `NamedValue`s `WINDOW`/`XEMBED`); depois vêm
`Frame.initialize` e `Desktop.getFrames().append`. O LibreOffice ignora o `ProcessId` e
exige o tipo da plataforma (`VCLXToolkit::createSystemChild`). No Windows, o SWT
redimensiona sozinho, em pixels físicos e sem bloquear, a primeira janela filha de outro
processo (`Composite.resizeEmbeddedHandle`, `SWP_ASYNCWINDOWPOS`). **Threads**: toda
chamada UNO fica fora da UI thread. No Win32, a janela filha criada pelo `soffice` manda
mensagens síncronas à thread dona da janela pai, que no SWT é a UI thread (no legado era a
`AWT-Windows`). Um vigia por *heartbeat* da UI thread (5 s, como o
`monitorEventThreadBlocking` legado) mata o `soffice` e reinicia. **Processo**: a UI lança
e encerra o `soffice` (árvore do `ProcessHandle`, sem `wmic`), com perfil próprio (o
LibreOffice tem instância única por perfil) e `SAL_USE_VCLPLUGIN=gen` no Linux; processo
gerido pela UI: DV-84 do inventário. **Conexão**: `pipe`, como no legado. O
`NativeLibraryLoader` só acha a nativa `jpipe` como recurso ou ao lado dos jars de um
`URLClassLoader`, e o class loader do bundle não é um. Proposta: o código UNO num
`URLClassLoader` filho sobre o `libreoffice-7.2.2.jar` do wrapper e o `program` da
instalação (as entradas do `unoinfo java`), como o classpath plano do legado; as
alternativas vão para o S3. **Wayland**: no Wayland nativo, o `SWT.EMBEDDED` não cria o
socket, e o viewer degrada (aviso e "abrir externamente"; DV-83 do inventário). O SWT
3.126 não tem chave para forçar o X11, e o launcher do Equinox 4.32 não define o
`GDK_BACKEND`; só resta a variável de ambiente antes de o GTK iniciar. O
`IPED-SearchApp.sh` do caso a exporta (`GDK_BACKEND=x11`) numa sessão Wayland com
XWayland, quando a variável não está definida — opção (a) da linha "DS-02 (Wayland)",
decidida pelo usuário em 2026-12-08 (T095): a UI roda no XWayland, como a UI Swing; com
escala fracionária, o XWayland pode borrar a UI, e o `ui/iped-ui` aberto direto não passa
pelo shim. **Rede e macros**: o LibreOffice é outro processo, e o
bloqueio de rede do FR-011 vale só para o `Browser`. O descritor de carga leva
`MacroExecutionMode.NEVER_EXECUTE` e `UpdateDocMode.NO_UPDATE`; o S3 confere o que o
`DocumentDescriptor.DEFAULT` do NOA usava.

**R15.10 Menu de contexto do Edge** — **DS-05** — decidido (b) pelo usuário em 2026-12-08:
os viewers de evidência (HTML simples e Ajuda, chats e prévias com links, áudio, e-mail,
MSG e o visualizador de PDF) mantêm o menu padrão do motor — no Edge,
Voltar/Avançar/Recarregar/Salvar como/Imprimir/Inspecionar e os itens de link, imagem e
seleção; no WebKitGTK, o padrão dele, com "Inspecionar elemento", que o SWT liga
(`enable_developer_extras`, `WebKit.java:743`) — e o F12/DevTools, que o SWT 4.32 não
bloqueia (não mexe em `AreDefaultContextMenusEnabled`/`AreDevToolsEnabled`): divergência
DV-86 do inventário, aprovada pela decisão. A proposta (a), suprimir o menu nesses
viewers, saiu. Consequências, no T128: (i) veto apertado (R15.3), para Voltar/Avançar e
links da página não trocarem o item mostrado (DV-87); (ii) "Abrir link em nova janela" cai
no `OpenWindowListener` com `required=true` sem browser; (iii) o shim de teclado não
engole as teclas do motor (R15.5); (iv) o "Salvar como" da página completa, os itens de
download sobre links e mídia de rede (no WebKitGTK, pela janela de download do SWT,
`WebKit.java:1833`) e o DevTools aberto (mapas de fonte, `sourceMappingURL`, citados no
conteúdo) saem da CSP da página — o S1 mede cada um; pela opção (i) da linha
"DS-05 (rede)", decidida pelo usuário em 2026-12-08, são limitação conhecida (parte (2) da
DV-87, aprovada), e o critério de zero requisições da R15.3 vale para o que a página
origina, com o DevTools fechado; a opção (ii), esconder o menu sobre links e mídia de fora
da origem própria, não foi adotada. A página do mapa não é viewer de evidência: mantém a
supressão do menu e das
teclas de recarga da R15.7 (DV-99); nela, o F12 segue abrindo o DevTools.

**R15.11 Spikes** antes de fechar as estimativas: **S1** (Edge + WebKitGTK: CSP bloqueia
rede e prefetch; `execute`/`evaluate`/`BrowserFunction` sob CSP, inclusive o XHR `swt:` no
GTK; shim de user agent antes dos scripts inline; veto e pop-ups; momento do `completed`;
memória de 3 instâncias; shim de teclado com o foco no `Browser`, no Edge e no WebKitGTK;
tráfego de fundo do runtime — SmartScreen, atualização, telemetria — documentado e, onde
possível, desligado por `EdgeArgs`; SWTBot sob Xvfb; desde 2026-12-08, também o veto
apertado — Voltar/Avançar pelo menu mantido, Alt+←/→, botões do mouse, gestos do WebKitGTK
e cache de voltar/avançar —; os itens do menu padrão nas duas plataformas e o tráfego de
cada um ("Salvar como" da página completa, downloads de link e de imagem, DevTools aberto
sobre `sourceMappingURL`); token, `Host` e DNS rebinding; proxy do sistema no Linux com
`127.0.0.1`; SmartScreen e telemetria sobre as URLs da entrega (caminhos opacos);
resolução do `com.sun.net.httpserver` no produto e no SWTBot; duas UIs com a mesma pasta
de dados do WebView2; e a origem que o `setText` dá à página do mapa no WebKitGTK, com a
entrega local do T128 como plano B, R15.7); **S2** (pdf.js pela entrega local: `find`
multi-termo com `entireWord`, contagens, impressão nos dois motores, botão de download
religado ao salvar em Java, sem download do runtime, locales pt-BR/es/de/fr/it, tema
escuro, cópia da página, PDF de 500 MB por `Range`; desde 2026-12-08, também a CSP da
página (`'wasm-unsafe-eval'`, worker), `disableAutoFetch`/`disableStream` com o PDF de
500 MB, links externos ao navegador do sistema, modo de apresentação no `Browser`
embutido, versão mínima do motor e modo degradado); **S3** (LibreOffice embutido,
DS-02 (a); no Windows, o LibreOffice 6.1.5 extraído do `tools/libreoffice.zip`; no Linux,
o do sistema, em X11 e no XWayland). Pontos a conferir no S3: partida e conexão sob OSGi
(`pipe` com a `jpipe` por um `URLClassLoader` filho, a proposta, contra uma JVM auxiliar;
`socket` em loopback só se o `pipe` falhar); runtime UNO 7.2.2 contra o LibreOffice 6.1.5
do release e o do sistema; `createSystemChild` com HWND e XID, chamado com a UI thread
livre; carga somente leitura de DOCX, XLSX, PPTX, PPS/PPSX, ODS, CSV, DBF, DXF e CDR, sem
arquivo de trava ao lado; foco (clique dentro e fora, atalhos de janela);
redimensionamento e HiDPI (100/150/200%); mover a part para outra pilha ou janela e
maximizar (no GTK, reparentar um `GtkSocket` pode desfazer o XEmbed, e o frame tem de ser
reconstruído); latência fria e quente; `soffice` suspenso, que não pode segurar a UI
thread além do vigia; `soffice` morto, que reinicia; perfil por processo contra perfil por
usuário; lançar o `soffice.bin` direto ou guardar o PID dele; macros e vínculos externos
com o descritor endurecido (um DOCX com imagem vinculada por `http` não pode gerar
requisição); sessão Wayland nativa (degradação) e `GDK_BACKEND=x11`.

**S1, metade Windows — go/no-go do WebView2 (2026-12-13, T128 passo 1/2; a metade WebKitGTK fica para o T154)**: **passou**. No harness SWTBot, como as suítes rodam (Windows 11 com a sessão bloqueada — o `LogonUI` ativo na sessão do harness —, WebView2 Evergreen 158.0.4370.61, SWT 3.126; `WebContentSafetyTest`): o `BrowserFactory` cria o `Browser` com `SWT.EDGE` (`getBrowserType()` = `edge`, 326 ms a frio, user agent `… Chrome/158.0.0.0 … Edg/158.0.0.0` no log); a página servida pela entrega local (`ContentServer`: `127.0.0.1`, token no caminho, a CSP dos viewers sem JavaScript de página no cabeçalho, com nonce) carrega em 231 ms e roda só o script do nonce, e os eventos `securitypolicyviolation` relatam o script inline sem nonce (`script-src-elem inline`) e a imagem remota (`img-src http://192.0.2.1/…`), barrados antes de qualquer requisição; `evaluate` e `execute` funcionam sob a CSP; a `BrowserFunction` responde a um script da página depois do carregamento, mas **ainda não existe quando os scripts inline rodam** (no Edge o SWT 3.126 a injeta por `ExecuteScript` no `NavigationStarting`, `Edge.java:633`; o script do nonce viu `ReferenceError`), o que a 2/2 do T128 e os viewers seguem: os objetos `app`/`msgApp` e o shim de teclado só chamam as `BrowserFunction`s por eventos (clique, tecla), e o shim de user agent não depende delas; a captura `PrintWindow` da janela com `PW_RENDERFULLCONTENT` mostra a página e acompanha o repaint feito por `execute` (verde, depois vermelho), e a do `Control.print` do SWT (`PrintWindow` com flags 0, `Control.java:2306`) sai branca — as capturas de evidência das pernas manuais usam `PW_RENDERFULLCONTENT`, como o `wshot.py` dos smokes das ondas 3 e 4; o `com.sun.net.httpserver` resolve pelo boot delegation de `com.sun.*` no bundle `iped.rcp.viewers` (do class loader `platform`) e, no produto, um bundle sem imports no Equinox 3.20 do produto, com o boot delegation do launcher e sem o fallback de compatibilidade, sobre o JRE do release `rel-4` (que tem o módulo `jdk.httpserver`), serve uma página em `127.0.0.1` (`WebRuntimeProductTest`); a pasta de dados do WebView2 é a do harness (`target/webview/EBWebView`, pelo `-Diped.rcp.webview.dir`), sem nada novo em `%LOCALAPPDATA%\IPED Analysis` nem no `~/.iped/webview` do usuário. Lido no fonte do SWT 3.126 no S1 (corrige a leitura de 2026-11-30 do contexto acima): com o runtime ausente, o construtor do `Browser` com `SWT.EDGE` lança `SWTError` ("WebView2 runtime not found", `Edge.java:347`, de dentro do `webBrowser.create`, `Browser.java:99`) e deixa o `Browser` sem descartar; o IE só aparece quando a própria classe `Edge` não pode ser criada (`BrowserFactory.java:24-29` do SWT) — o `BrowserFactory` do IPED trata os dois casos e um `LinkageError` com o viewer degradado. Ficam para o passo 2/2 do T128: o tráfego de fundo do runtime (SmartScreen, atualização, telemetria) documentado e desligado por `EdgeArgs` onde possível, o veto (Voltar/Avançar pelo menu, Alt+←/→, botões do mouse), os pop-ups e o "Abrir link em nova janela", o shim de teclado com o foco no `Browser`, o shim de user agent antes dos scripts inline, a memória de 3 instâncias e duas UIs com a mesma pasta de dados; os itens do menu padrão, o DevTools e o F5, manuais, no smoke do `rel-5`.

**S1, metade Windows — passo 2/2 do T128 (2026-12-13)**: no harness SWTBot (`WebContentSafetyTest`, WebView2 158.0.4370.61, sessão bloqueada) e em JVMs filhas do harness de paridade (`WebViewSharingTest`, programas SWT puros com o class path do `ChildClassPath`): (i) **sub-recursos e scripts**: uma página de evidência sem script de página com `<img>`, `srcset`, `<link rel=prefetch|preload|stylesheet|icon>`, `@import`, `@font-face`, fundo em CSS, `<iframe>`, `<object>`, `<embed>`, `<video poster>`, `<audio>`, `<image>` de SVG e formulário, mais os `fetch`/XHR/`sendBeacon`/WebSocket/`EventSource`/`Image` de um script da aplicação, e outra com scripts de página (`CSP_WITH_PAGE_SCRIPTS`) com os mesmos pedidos, `import()` e `Worker`, todos para uma armadilha de loopback (outra porta de `127.0.0.1`, que registra a linha e os cabeçalhos de cada requisição), não deram nenhuma requisição nela; os eventos `securitypolicyviolation`, repassados pelo shim ao log, relataram `default-src` (o prefetch), `img-src` (inclusive o ícone), `style-src-elem`, `script-src-elem`, `font-src`, `media-src`, `frame-src`, `object-src`, `connect-src` e `form-action`; (ii) **achado — o veto para a navegação, não a requisição dela**: o `LocationListener.changing` veta e a página do item fica, mas a requisição do documento sai mesmo com o cancelamento no `NavigationStarting` — a armadilha recebeu `GET` com `Sec-Fetch-Mode: navigate` e `Sec-Fetch-Dest: document` (sem `Referer`, pela `Referrer-Policy: no-referrer`) de um link clicado, de um `location.href` e de um `meta refresh` vetados, e o motor repetiu a requisição três vezes quando a armadilha fechava a conexão sem responder; ele também abre conexões especulativas sem requisição (visto com um `<iframe>` barrado pelo `frame-src`, que ainda passou pelo veto do `FrameNavigationStarting`) e, numa janela nova recusada (`required=true`), uma conexão para a origem dela. Por isso o shim da página (`ipedshim.js`) não deixa a página começar essas navegações: o clique (e o do meio) num link ou `area` de HTML ou de SVG para outra página não faz nada (o link de SVG com `href` ou com o `xlink:href` antigo, do namespace XLink, que o seletor `a[href]` não pegava: a revisão da lane B da onda 5, em 2026-12-14, achou na armadilha o `GET` do clique num link `xlink:href` e passou o shim a subir pelos ancestrais do alvo do clique), e o `window.open` devolve `null`, sem pedido de janela — conferido: nenhuma requisição de link —; seguem saindo, até decisão do usuário, a requisição das navegações que a página começa sozinha (o `meta refresh`, em todo viewer; o `location`/`history` de um script, só nos viewers com scripts de página), as conexões especulativas e a do "Abrir link em nova janela" do menu do motor; uma sonda com `sandbox allow-same-origin` na CSP sem script de página mostrou que o Chromium então recusa o `meta refresh` antes de navegar (nada na armadilha, nada no veto), que o script injetado pelo nonce não roda e que `execute`/`evaluate` rodam (**decisão do usuário, 2026-12-14**: a linha "T128 (rede do WebView2)" de "Decisões pendentes do usuário" do [tasks.md](tasks.md) ficou com a opção (c), um proxy morto nos `EdgeArgs` fixos (`BrowserDataFolder.EDGE_ARGS`), com a entrega por loopback direta, que tira da rede o processo do navegador do WebView2, a implementar no passo "T128 (c)" — implementado em 2026-12-15: parágrafo "S1, metade Windows — o proxy morto do T128 (c)", abaixo —; o mapa do T137 ganha a rede por uma exceção que ele desenha, e o FR-011 não muda. Precedente do upstream (fato, não decisão do usuário): o PR #3036 ("Upgrade to Java 25 LTS (#1522)", mesclado em 2026-12-05; fontes no `master` do upstream em `bf4aa1d3e`) trocou a política do `SecurityManager` dos viewers JavaFX `WebView`, desativado de vez no Java 24 (JEP 486; a descrição do PR e o Javadoc do `WebKitNetworkGuard` dizem "removed"), por duas camadas: o `WebKitNetworkGuard`, um `ProxySelector` Java padrão instalado pelo `Configuration`, que barra toda requisição do `WebView` (achada pelas classes de rede do WebKit ou do JavaFX Media na pilha) menos as URLs que o mapa registra, dando ao carregador HTTP/2 um proxy no endereço de loopback, porta 0, onde nada escuta (um proxy morto, como na opção (c)); e uma Content-Security-Policy no documento em que o HTML de evidência é escrito (`default-src` só com `'unsafe-inline'`, `'unsafe-eval'`, `data:` e `blob:`, e `form-action 'none'`; URLs `file:` recusadas, porque um `file://host/share` é um compartilhamento de rede que pode receber as credenciais do Windows do usuário), já que o guarda não sabe qual `WebView` fez a requisição (a navegação da página inteira fica só com o guarda). O mecanismo Java não serve ao WebView2 nem ao WebKitGTK, que fazem as requisições nos próprios processos, que um `ProxySelector` da JVM nunca vê: a RCP já tem a camada do documento (os cabeçalhos `Content-Security-Policy` e `X-DNS-Prefetch-Control` do `ContentServer`, o veto do `WebSurface` e o shim da página), e a opção (c) é a camada de rede — as mesmas duas camadas, noutro motor); (iii) Voltar/Avançar (`Browser.back()`/`forward()`, o caminho do menu, de Alt+←/→ e dos botões laterais) e `history.go` são vetados e a página do item fica; o `href=""` recarrega o mesmo item e o fragmento passa; (iv) Recarregar (`Browser.refresh()`) mostra o mesmo item com a mesma contagem de `ipedHit-*` (5, nenhuma em `script`/`style`, o `<details>` aberto), e a navegação de ocorrências e a busca no viewer ("1/1", com volta) funcionam; (v) o `target=_blank` vai ao `OpenWindowListener` com `required=true`, sem janela visível nova dos processos `msedgewebview2` nem shell nova; (vi) com o foco dentro do `Browser` (tomado mesmo com a sessão bloqueada), o `keydown` de `M1+Q` rodou o comando do binding (num handler de teste de um contexto filho) e o de `M1+B` abriu o gerenciador de bookmarks, e F5, F12, Ctrl+S, Ctrl+Shift+I, Alt+← e `b` seguiram para a página; no runtime do SWTBot o `BindingToModelProcessor` do `org.eclipse.ui.workbench` (bundle do runtime de teste, ausente do produto) troca os bindings da tabela de janela pelos 49 atalhos do Eclipse IDE (Ctrl+B Build All, Ctrl+Q, F5, F12...), e o teste monta a tabela do `Application.e4xmi`; (vii) o user agent já tem ` JavaFX` no script inline do `<head>`, o teste do `chat.js` dá verdadeiro, `app.isChecked`, `msgApp.selectMessage` e `app.open` de um clique chegam ao Java, e `window.close()` não descarta o `Browser`; (viii) parts com `Browser` renderizam depois de criadas, escondidas atrás de outra aba, fechadas, reabertas e movidas para outra pilha (VW-14, captura `PrintWindow` com `PW_RENDERFULLCONTENT`); (ix) **duas UIs com a mesma pasta de dados**: com os mesmos argumentos, a segunda cria o `Browser` em cerca de 100 ms (o processo do navegador é compartilhado); com outros argumentos na mesma pasta, o construtor lança `SWTError` ("No more handles [0x8007139f]", `ERROR_INVALID_STATE`) e o viewer degrada — confirma a R15.1, e por isso os `EdgeArgs` são fixos (`BrowserDataFolder.EDGE_ARGS`); (x) **tráfego de fundo**: três `Browser` em páginas de um servidor de loopback por 60 s, com o `netstat` amostrado a cada segundo: sem argumentos, duas conexões HTTPS remotas dos processos do runtime (150.171.22.17:443 e 150.171.27.11:443); com `--disable-features=msSmartScreenProtection --disable-background-networking --disable-component-update --disable-domain-reliability --no-pings`, nenhuma; com `setText` (sem navegação HTTP), nenhuma em 20 s nos dois casos — a amostragem não vê conexões de menos de 1 s nem o DNS; (xi) memória de 3 instâncias: cerca de 390 a 420 MB de working set somado dos processos `msedgewebview2`; (xii) **armadilha do SWT 3.126**: um `evaluate` em andamento quando a página chama `window.open` nunca volta — o SWT responde o pedido de janela num `asyncExec`, e o laço de espera do `evaluate` (`Edge.callAndWait`) só despacha mensagens do SO, nunca `asyncExec`: a UI thread gira para sempre (visto no harness, com o despejo das threads); o código de produção não usa `evaluate` (só o user agent do primeiro `Browser`, numa página vazia), e os testes esperam a UI ficar ociosa antes de avaliar. Ficam para o smoke do `rel-5` (com os viewers do T133 da lane C): o menu padrão, o F12/DevTools, o F5, o Ctrl+B com o teclado de verdade, o "Abrir link em nova janela" e os botões laterais do mouse, duas UIs de casos diferentes juntas e a pasta de dados do produto; para o T154, a metade WebKitGTK.

**S1, metade Windows — o proxy morto do T128 (c) (2026-12-15, onda 5, lane E, passo 1; a metade WebKitGTK fica para o T154)**: fatos conferidos antes de implementar (`net/docs/proxy.md` e o fonte do Chromium em `HEAD`; a documentação do `AdditionalBrowserArguments` e do `CreateCoreWebView2EnvironmentWithOptions` do WebView2) e medidos no WebView2 158.0.4370.61 (programas SWT puros, as sondas `WebViewProbe` do `WebViewDeadProxyTest`, e o harness SWTBot, `WebContentSafetyTest`): (i) **o switch**: `--proxy-server=http://127.0.0.1:0` é aceito com a porta 0 (`ProxyServer::FromSchemeHostAndPort` não a recusa), e a requisição falha na hora — fetch, imagem, XHR e WebSocket de uma página em 4–8 ms —, sem a regra cair: sem o proxy, a armadilha TCP num endereço não loopback da máquina recebeu 9 a 10 conexões da mesma página, com ele nenhuma; uma lista manual sem `direct://` não tem volta direta (`ERR_PROXY_CONNECTION_FAILED`); a porta 9, plano B, não foi preciso (nela o serviço "Discard" opcional do Windows seguraria as requisições até o timeout); (ii) **o desvio**: o Chromium desvia implicitamente do proxy `localhost`, `*.localhost`, `127.0.0.0/8`, `[::1]`, `169.254.0.0/16`, `[fe80::]/10` e os endereços não especificados; o `<-loopback>` tira esse desvio, e as regras valem da última para a primeira (`SchemeHostPortMatcher::Evaluate`: "later rules override earlier rules"), então `<-loopback>;127.0.0.1` deixa direta só a entrega — com um proxy gravador no lugar do morto chegaram a ele, em `GET` absoluto, `localhost`, `127.0.0.2`, `[::1]`, `[fe80::1]`, `0.0.0.0`, `169.254.169.254` e o endereço da armadilha, e em `CONNECT` o `https://t128-dead-proxy.invalid/` (o nome vai ao proxy: nada é resolvido aqui) e o WebSocket, enquanto `127.0.0.1` noutra porta foi direto —, e com `127.0.0.1;<-loopback>` a própria página foi ao proxy; (iii) **precedência**: no WebView2 a última instância de um switch vence (só `--enable-features`/`--disable-features` se mesclam), o runtime acrescenta a variável `WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS` e a política `...\WebView2\AdditionalBrowserArguments` do registro depois dos argumentos da aplicação, e no Chromium `--no-proxy-server`, `--proxy-pac-url` e `--proxy-auto-detect` vencem o `--proxy-server` onde estiverem (`ChromeCommandLinePrefStore::ApplyProxyMode`): o `configure()` põe o proxy morto depois de um `EdgeArgs` da linha de comando e loga WARN para essas três na linha de comando e para qualquer switch de proxy na variável; (iv) **WebRTC**: o `--force-webrtc-ip-handling-policy=disable_non_proxied_udp` não tem efeito no WebView2 — no Chromium só o content shell o lê (`content/shell/browser/shell.cc`) — e uma `RTCPeerConnection` com um servidor STUN numa armadilha UDP da máquina mandou 5 a 6 datagramas com o proxy morto, com e sem o switch, e também com a CSP `webrtc 'block'` (não aplicada); a preferência de perfil `webrtc.ip_handling_policy` = `disable_non_proxied_udp`, gravada no `EBWebView/Default/Preferences` antes da partida do navegador, levou a zero datagramas e a nenhum candidato, e o navegador a manteve no arquivo — o `BrowserDataFolder.keepWebRtcOffUdp` a grava no primeiro `Browser` de cada processo, e o shim da página tira a `RTCPeerConnection` como segunda camada; (v) **tráfego de fundo**: três `Browser` em páginas de loopback por 60 s, com o `EDGE_ARGS` novo, nenhuma conexão TCP remota (como com o antigo; sem argumento, de nenhuma a 2 nas execuções do passo); (vi) **tempos**: três páginas de `127.0.0.1` carregaram em 277–291 ms sem o proxy morto e em 285–289 ms com ele (medianas 281 e 287 ms), e as quatro classes SWTBot dos viewers web levaram, antes (execução dirigida `b0`, no código de `b4c48cebe`) e depois (`r5` e `r6b`), `ChatViewerTest` 19,84 → 19,93/20,47 s, `MailViewerTest` 23,92 → 23,36/24,19 s, `PdfViewerTest` 22,04 → 22,41/21,79 s e `HtmlViewerTest` 19,97 → 21,16/21,46 s — a diferença deste fica no `htmlItemsOfTheCaseHighlightTheHitsOfTheLegacyViewer` (8,49 → 9,61/9,89 s) e não vem do proxy morto: com ele desfeito pela variável `WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS=--no-proxy-server` (execução `r6a`, que também mostrou o WARN do `configure()`), o mesmo teste levou 9,65 s, e numa verificação posterior do `HEAD` final (`r7`) 10,90 s — o tempo dele subiu a cada execução da manhã (8,45 s na suíte final da lane D, 8,49 em `b0`, depois 9,32, 9,61, 9,65, 9,89 e 10,90 s), com e sem o proxy morto; a origem não foi isolada (as outras mudanças do passo são a preferência do WebRTC e o shim, e uma deriva do ambiente é provável) — nenhum serviço de fundo que falha pelo proxy atrasou páginas nem mostrou aviso, e nenhum switch a mais foi preciso; (vii) **no harness**: a linha de comando do processo do navegador do SWTBot traz o proxy morto e o desvio; um catálogo de pedidos de rede (o do precedente do upstream: imagens, `srcset`, `picture`, fundo, `@import`, `@font-face`, folha de estilo, script, frame, `object`, `embed`, XHR, `fetch`, `EventSource`, `sendBeacon`, formulários GET e POST, WebSocket, vídeo, áudio, `track`, pôster, prefetch, preconnect, dns-prefetch, preload, modulepreload, `a[ping]`, `Worker`, `serviceWorker.register`, links, `location`, `history`, `meta refresh`, `window.open`, `target=_blank`, download, um redirecionamento e WebRTC) em quatro famílias de página (HTML de evidência e ajuda, chats/e-mails/áudio, a política do pdf.js e uma sem política e sem shim) não levou nada a armadilhas TCP num endereço não loopback e num link-local da máquina nem à UDP — nenhuma requisição, conexão especulativa ou datagrama, com 30 navegações vetadas e 4 janelas novas recusadas, todas começadas —, e URLs `file://<endereço da máquina>/…` (imagem, folha de estilo, frame, link, `meta refresh`, `location`) não abriram conexão às portas 445, 139 e 80 do endereço (o Chromium as recusa antes do veto; o controle, uma conexão SMB da JVM, apareceu no `netstat` como do processo `System`). Ficam para o smoke do `rel-5`: o "Abrir link em nova janela" do menu (o mesmo pedido de janela que o `OpenWindowListener` recusa, conferido por `window.open` e `target=_blank` sem o shim), o "Salvar como", os downloads do menu e o DevTools aberto (a mesma pilha de rede do runtime), duas UIs juntas e a pasta de dados do produto. **Decisão do usuário (2026-12-16)**: a linha "T137 (rede do modo Google)" de "Decisões pendentes do usuário" do [tasks.md](tasks.md) ficou com a opção (b) — os hosts da Maps JavaScript API e dos tiles dela (`maps` e `fonts` de `googleapis.com` e `gstatic.com`; `khm`, `khms`, `mt` e `mts`, com dígitos opcionais, de `google.com` e `googleapis.com`) na lista de desvio, ao lado do `<-loopback>` e do `127.0.0.1`, sem PAC (um PAC devolveria o desvio implícito do loopback e do link-local, R15.7) —, com o resíduo de toda página alcançar esses hosts por navegação e por conexões especulativas aceito pelo usuário (exceção datada do FR-011; R15.7). Pelo plano do orquestrador, que não é decisão do usuário, o passo "T137 (b)" muda o `EDGE_ARGS` e confere, com o proxy gravador das sondas `WebViewProbe`, o que ainda não foi conferido: que esses hosts vão direto e que todo outro destino — outros hosts, os outros endereços de loopback e os de link-local — segue para o proxy morto (o `127.0.0.1`, em qualquer porta, segue direto, como no item (ii) acima). **Conferido no passo "T137 (b)" (2026-12-18, onda 5, lane G; WebView2 159.0.4402.55)**: com a lista de desvio nova (`<-loopback>;127.0.0.1;` e uma regra `https://<host>:443` por host decidido, 92) e o proxy gravador no lugar do morto, com `--host-resolver-rules="MAP * 127.0.0.1:<porta>,EXCLUDE 127.0.0.1"` levando a um ouvinte TLS do loopback só o que vai direto (o proxy recebe o nome, sem resolução), os 92 hosts chegaram diretos (pelo nome do servidor do TLS hello) — o `mt3.google.com` só por uma navegação vetada e o `fonts.gstatic.com` só por um preconnect, o resíduo aceito —, e nenhum outro: foram ao proxy os outros hosts dos mesmos domínios (`storage.googleapis.com`, `maps.google.com`, `ssl.gstatic.com`, `mtalk.google.com`, `fonts.google.com`, o `www.google.com` de um `meta refresh` e o `www.gstatic.com` de um preconnect), nomes vizinhos (`mt0.gstatic.com`, `khms10.googleapis.com`, `xmaps.googleapis.com`, `maps.googleapis.com.t137b.invalid`, `khm0.google.com.t137b.invalid`, `lh3.ggpht.com`, `mapsresources-pa.googleapis.com`), o `http://` dos decididos (`GET` absoluto, sem atualização por HSTS) e a porta 8443 (`CONNECT`); e, com a lista nova, os destinos do item (ii) seguem no proxy, e só o `127.0.0.1` vai direto. Com a rede, a página do modo Google pediu só `maps.googleapis.com`, `maps.gstatic.com`, `fonts.googleapis.com` e `fonts.gstatic.com`, e a Maps JavaScript API 3.67.5c carregou e mostrou os tiles com só os hosts decididos (R15.7). O `WebContentSafetyTest` confere a lista nova na linha de comando do processo do navegador do harness; o catálogo dele não pede esses hosts.

**S2, metade Windows — o pdf.js do T136 (2026-12-14, onda 5, lane C, passo 4; a metade WebKitGTK fica para o T154)**: **passou**. No harness SWTBot (`PdfViewerTest`, 14 testes; WebView2 Evergreen 158.0.4370.61, SWT 3.126, a sessão do harness como nas suítes) e no de paridade (`PdfJsPageTest`, `PdfJsDistTest`, `AwtPdfPagesTest`): (i) **distribuição**: o `pdfjs-6.5.438-legacy-dist.zip` do release (sha256 `55138aa33b5f1f6f68809895338b947f395f344eb6381d424b2420d6daa6a844`) sem os `*.map`, o PDF de exemplo, o `pdf.sandbox.mjs` e o `quickjs-eval.{js,wasm}` — o motor QuickJS que só o sandbox carrega (`build/pdf.sandbox.mjs:2492`), com as duas licenças dele — e só com os locales dos 6 catálogos: 297 arquivos e 8.323.401 bytes, abaixo dos ~10,7 MB; o `pdf.renderer.mjs` (renderização num worker, desligada por padrão, `disableWorkerRendering:true`) fica; (ii) **versão mínima do motor**: os alvos do Babel e do browserslist do build legacy são `last 2 versions, Chrome >= 125, Firefox ESR, Safari >= 18, Node >= 22` (`ENV_TARGETS` do `gulpfile.mjs` da tag `v6.5.438`; o build moderno não passa pelo Babel): no Windows, o WebView2 125 ou mais novo (o Evergreen se atualiza); a página dá um Chromium mais velho por falha, e o viewer cai no raster (`PdfJsPage.MIN_CHROME`); no WebKitGTK (Safari 18), a conferir no T154; (iii) **`isEvalSupported`**: a opção não existe mais no pdf.js 6.5 (nenhuma ocorrência na distribuição, e nenhum `eval(` nem `new Function(` no `pdf.mjs`, no `pdf.worker.mjs`, no `pdf.renderer.mjs` nem no `viewer.mjs`; o CVE-2024-4367 era o `eval` das fontes de versões antigas); a CSP da página não tem `'unsafe-eval'`, só `'wasm-unsafe-eval'`; (iv) **CSP da página**: a `CSP_PDFJS` da R15.3, como cabeçalho, sem mudança; a meta de CSP do `viewer.html` da distribuição sai da página montada (com a do cabeçalho as duas interseccionariam, e o `connect-src *` dela não casa o esquema `swt:` da ponte do WebKitGTK); sob ela o worker (módulo da mesma origem), as faixas do item, os locales, o perfil CMYK (`iccs/CGATS001Compat-v2-micro.icc`) e o `qcms_bg.wasm` com que o pdf.js converte o DeviceCMYK carregam, e a página não levanta nenhum `securitypolicyviolation` nos PDFs do teste; (v) **opções**: só pelo `webviewerloaded` (o pdf.js genérico só lê opções do hash com o `pdfBugEnabled`); o download (`downloadOrSave`) é ligado com `bind` no `bindEvents`, então a troca por `__ipedSavePdf` vem antes, no mesmo evento; o `ViewHistory` do pdf.js grava a impressão digital e a posição de cada documento no `localStorage` (`pdfjs.history`) mesmo com o `disableHistory`, e as preferências (`pdfjs.preferences`): o `ipedpdf.js` troca o `localStorage` da página por um em memória; (vi) **achado**: o evento `documentloaded` só vem depois de o arquivo inteiro baixar (`getDownloadInfo`, `viewer.mjs:24911`), o que um documento lido por faixas nunca faz — o viewer dá o documento por aberto no `pagesinit`; (vii) **`find` multitermo com `entireWord`**: no PDF gerado (3 páginas; os termos `alpha` e `beta` com caixa, pontuação e prefixos, e a frase `gamma ray`) as ocorrências por página e por termo iguais às do oráculo da opção (b) da T205, e o `find` com os 3 termos dá a soma (`[6, 1, 4]`); em 3 PDFs da cópia do caso (`dtc-paper.pdf`, 7 páginas; `shared-mime-info-spec.pdf`, 19; `fontconfig-user.pdf`, 15), com as 2 palavras mais frequentes de cada, iguais ao oráculo, salvo a palavra hifenizada no fim da linha, que o `find` do pdf.js junta (+2 em `device` e +1 em `kernel` no `dtc-paper.pdf`): o oráculo com as metades juntas bate em todas (DV-82 estendida); as contagens de páginas iguais às do `Document` do IcePDF core; `matchDiacritics:true`, sem dobrar acentos, como o legado; (viii) **anterior/próxima** por ocorrência e sem volta, pela seleção do `findController`; (ix) **impressão**: o botão e o Ctrl+P do pdf.js chamam o `window.print` dele, que abre a prévia de impressão do WebView2, modal e fora do alcance do harness: perna manual do smoke do `rel-5`; (x) **download religado**: o botão grava, pelo diálogo da aplicação (um gravador no teste), uma cópia de hash igual ao do item, e o `downloadManager` do pdf.js não é chamado; (xi) **locales** `pt-BR`, `es-AR`, `de`, `fr`, `it` e `en-US`: cada um com o próprio `viewer.ftl` servido e o texto do botão de busca no idioma, e nenhum pedido de locale fora deles; (xii) **tema escuro**: `viewerCssTheme:2` põe o `color-scheme: dark` na página, a toolbar fica escura, e a página do PDF branca e sem filtro (FR-018); (xiii) **cópia da página**: o `canvas.toDataURL` da página corrente renderizada a 2× (1224×1584 numa página carta), mandado em partes pela `BrowserFunction`; (xiv) **PDF de 500 MB** (524.289.219 bytes, gerado com o enchimento no meio e as páginas e o xref no fim): aberto em ~0,2 s e levado à última página com 853.187 bytes do item servidos em 3 requisições (o GET inteiro, que o pdf.js cancela ao ver `Accept-Ranges`, e 2 faixas), `disableAutoFetch`/`disableStream`; (xv) **links**: `https`, `mailto` e `http` do PDF vão ao navegador do sistema (o `Program.launch`, um gravador no teste) e o `Browser` não navega (a armadilha não recebe nada); `ftp` não abre; o destino interno vai à página 2 no pdf.js; (xvi) **JavaScript do PDF**: com `enableScripting:false`, nem a ação de abertura nem a ação de link em JavaScript rodam, o sandbox não é pedido e a página não faz requisição (armadilha vazia; a entrega serve só a página, o item, o pdf.js e o `ipedpdf.*`); (xvii) **modo degradado**: sem o motor (`-Diped.rcp.browser.forceFailure`) e com o pdf.js recusado pela página (`-Diped.rcp.pdfjs.forceFailure`, o motor dado por antigo), o raster PDFBox da primeira página com o aviso de cada caso. Ficam para o smoke do `rel-5`: a impressão, o modo de apresentação no `Browser` embutido, o menu padrão e o DevTools sobre a página do pdf.js, o botão de download com o `FileDialog` de verdade e a comparação com a UI Swing (que, com o IcePDF 7.0.0 no Java 21, não desenha o texto das páginas: defeito que fica até o cut-over, decisão do usuário de 2026-12-22 na linha T205); para o T154, a metade WebKitGTK.

**S3, metade Windows — go/no-go da DS-02 (a) (2026-12-19, onda 6, lane A, passo 1 — T095 (1/4); a metade Linux fica para o T154)**: **passou** — nenhuma das condições de parada vale (há rota sob OSGi sem AWT nem NOA, a janela é parenteada, e nenhuma chamada UNO segura a UI thread). Medido com o LibreOffice 6.1.5.2 do `tools/libreoffice.zip` do release `rel-5` e o runtime UNO `libreoffice-7.2.2.jar` do wrapper, primeiro num programa SWT puro com as classes do runtime do `iped.rcp.viewers.office` (Windows 11, build 26300, a sessão das suítes) e depois, sob OSGi, no harness SWTBot (`OfficeViewerTest`, com o LibreOffice extraído em `target/libreoffice6` e passado por `-DlibreOfficePath`): (i) **rota**: um `URLClassLoader` filho-primeiro para `com.sun.star.*` e para o pacote `iped.rcp.viewers.office.uno` (`UnoClassLoader`, no padrão do `ProgressWindowClassLoader` do T098; as classes do pacote são definidas a partir dos arquivos de classe do bundle) sobre o jar UNO do wrapper e as entradas do `unoinfo java` da instalação (`program/classes/ridl.jar`, `jurt.jar`, `juh.jar`, `unoil.jar` e a própria pasta `program/`, em UTF-16LE com o código `1`; o `officebean.jar` que o `UNOLibFinder.addUNOJars` acrescenta sai) — o `PipeConnection` é definido pelo loader filho, o `NativeLibraryLoader` acha a `program/jpipe.dll` como recurso da entrada `program/`, o `System.load` dela funciona e o conector `pipe` do legado conecta, com o runtime UNO 7.2.2 contra o LibreOffice 6.1.5 (1,8 a 3,1 s do lançamento à conexão, com o reinício da primeira partida do perfil, item (vi)); sob OSGi o jar UNO sai do class loader do wrapper (o recurso `com/sun/star/uno/UnoRuntime.class`, resolvido pelo `FileLocator` no jar aninhado do bundle em pasta, `target/work/plugins/iped.rcp.libs_4.4.0.SNAPSHOT/lib/libreoffice-7.2.2.jar` no harness), e o registro `-Xlog:class+load` mostra o `PipeConnection` carregado desse jar e o `UnoOfficeBridge` com o domínio do bundle; o lado UNO é criado por reflexão no loader filho e falado pela interface `OfficeBridge`, do bundle; o loader é um por processo (uma biblioteca JNI fica presa ao primeiro class loader que a carrega); o `Export-Package` do wrapper não ganha `com.sun.star.*` (o `iped.rcp.viewers.office.uno` compila contra o jar pelo `jars.extra.classpath` do `build.properties` do bundle, e nada o importa); a JVM auxiliar e o conector `socket` não foram precisos; (ii) **janela**: `XSystemChildFactory.createSystemChild` com o HWND do `Composite` `SWT.EMBEDDED` (`Control.handle`, lido por reflexão) num `Any` `hyper` e `SystemDependent.SYSTEM_WIN32`, depois `Frame.initialize`, `setName`, `setCreator` e `Desktop.getFrames().append` — em 43 ms; a janela do contêiner do frame (o HWND do `XSystemDependentWindowPeer`) é o `GW_CHILD` do `Composite`, com o `GetParent` nele e o dono num processo da árvore lançada (o `soffice.bin`); o SWT a dimensiona sozinho na criação e a cada redimensionamento (884×661 e, depois de aumentar a shell, 984×711, iguais à área cliente); **nenhuma chamada UNO segurou a UI thread**: com uma sonda de 50 ms, 0 ms no início, no `createSystemChild`, nas cargas, no documento em branco, no descarte do frame e no fechamento, também matando o `soffice` com a janela ainda embutida (179 ms, 0 ms), e 0 ms no harness (o `UiThreadHold` do T168); o guarda do runtime recusa com `IllegalStateException` a partida, o `embed` e todo método de um frame na UI thread (no Win32 a janela filha que o `soffice` cria manda mensagens síncronas à UI thread, como o `WM_PARENTNOTIFY` que o `Composite` trata, `Composite.java:1476-1486` do SWT 3.126); (iii) **carga somente leitura**: com `ReadOnly`, `MacroExecutionMode` `NEVER_EXECUTE` (0), `UpdateDocMode` `NO_UPDATE` (0), `AsTemplate` falso e `Hidden` falso, o modelo devolve `isReadonly()` verdadeiro e os dois modos no `getArgs()`, sem arquivo de trava ao lado do item; o `DocumentDescriptor.DEFAULT` do NOA (lido com `javap` no `noa-libre-3.0-20190212.jar`) tinha `hidden`, `asTemplate`, `readOnly` e `asPreview` falsos e `MacroExecutionMode` 8 (`FROM_LIST_AND_SIGNED_NO_WARN`: macros de locais confiáveis e assinadas rodavam sem aviso), sem `UpdateDocMode` — o legado só punha `ReadOnly` verdadeiro, no próprio objeto estático (e falso nas planilhas de menos de 20 MB que copia); a primeira carga de um DOCX levou de 0,6 a 1,2 s e as seguintes de 0,4 a 0,6 s (a medição da latência fica para o passo 2/4); (iv) **vínculo por `http`**: um DOCX escrito à mão com uma imagem vinculada (`a:blip r:link`, relação `TargetMode="External"`) a uma armadilha TCP num endereço não loopback da máquina — **o descritor endurecido não basta**: com ele, a armadilha recebeu 27 conexões (`OPTIONS`, `GET` e `HEAD` do WebDAV do LibreOffice, que busca a imagem vinculada ao mostrá-la, qualquer que seja o `UpdateDocMode`), e com o `BlockUntrustedRefererLinks` também ligado, 9 (o bloqueio por "referer" não vale para a importação do DOCX); o controle, o mesmo DOCX convertido em PDF por um `soffice` sem o perfil do viewer, 12; com um **proxy morto** no perfil (`/org.openoffice.Inet/Settings`: `ooInetProxyType` 2, `127.0.0.1` porta 0 para HTTP, HTTPS e FTP, `ooInetNoProxy` vazio), nenhuma, com e sem o `BlockUntrustedRefererLinks` — o perfil do runtime leva os dois; **achado**: um vínculo por caminho UNC (`file://<endereço da máquina>/<compartilhamento>/…`) faz o sistema abrir uma conexão SMB (porta 445, do processo `System`) ao host na carga, com todas as variantes do perfil — o legado faz o mesmo (a T274; decisão do usuário de 2026-12-22: detectar o endereço antes de carregar, avisar e oferecer o botão "abrir assim mesmo", DV-155); (v) **perfil**: um por processo da UI, numa pasta `office-<8 dígitos hexadecimais>` da pasta da sessão (`LocalConfig.getIndexerTemp()`, a `iped-temp<n>` do T156), com o perfil em `u/` e o `TMP`/`TEMP` do `soffice` em `t/`, e o `user/registrymodifications.xcu` semeado antes da primeira partida (os itens do `DocThumbTask` — `FirstRun`, `UseLocking` desligado, sem autosave, backups, impressora e VBA, o caminho `Temp` — e, a mais, sem verificação de atualização, macros desligadas no nível mais alto, `BlockUntrustedRefererLinks`, sem JVM no LibreOffice, sem a checagem de associações de arquivo e o proxy morto); **achados**: (a) um item de um grupo extensível (os argumentos do job `UpdateCheck`) sem `oor:type` faz o LibreOffice parar de ler o arquivo ali e perder todos os itens seguintes (na primeira medição só os 13 primeiros ficaram, e o `AutoCheckEnabled` voltou verdadeiro); com `oor:type="xs:boolean"`, todos ficam, e o LibreOffice os mantém ao regravar o arquivo; (b) o LibreOffice 6.1 não trata caminhos de mais de 260 caracteres, e os arquivos de um perfil chegam a 118 caracteres abaixo da pasta dele (o cache dos kernels OpenCL e dos shaders): com o perfil sob o `target/` do harness (cerca de 150 caracteres até a pasta), a primeira partida trava — visto numa conversão sem cabeça —, e por isso os nomes da pasta do runtime são curtos e uma pasta funda dá WARN; o `netstat` não mostrou conexão TCP dos processos do `soffice`; o `%TEMP%` lista os mesmos nomes antes e depois de cada execução, também no harness; o fechamento apaga a pasta inteira (cerca de 112 arquivos do perfil, com o cache), e a pasta da sessão fica vazia; (vi) **lançamento**: o `soffice.bin` lançado direto num perfil novo termina com o código 81 (`EXITHELPER_NORMAL_RESTART`) em 0,76 s — a primeira partida de um perfil sincroniza as extensões e pede o reinício —, e só a segunda partida aceita; o lançador `soffice.exe` reinicia sozinho: o runtime lança o `soffice.exe`, lembra os descendentes depois da conexão (o `soffice.bin`) e mata a árvore pelos `ProcessHandle`s, o mais fundo primeiro, sem `wmic` (166 a 179 ms, nenhum processo vivo), no `close()`, num gancho de saída da JVM e, na UI, no `SWT.Dispose` do display, antes de as shells serem descartadas; (vii) **documento em branco**: um `private:factory/swriter` com `Hidden` carregado no frame fecha o documento anterior sem gravar arquivo e esconde a janela (53 ms; 2,1 s na primeira vez do processo); (viii) nenhuma thread do AWT nem do JavaFX no processo do programa puro e nenhuma nova durante as pernas do Office no harness (o `AWT-Windows` que aparece no harness vem do próprio SWTBot: o `SWTBotPreferences$KeyboardLayoutDetector` lê o `java.awt.im.InputContext` no primeiro uso de um widget do SWTBot — achado para o T145), e nenhuma classe `LocalOfficeApplication`, `NativeView` ou `com.sun.star.comp.beans.*` no registro `-Xlog:class+load` do harness. Ficam para o passo 2/4 a latência fria e quente, o `soffice` suspenso contra morto, o redimensionamento e o HiDPI e a part movida de pilha; para o T154, a metade Linux.

**S3, metade Windows — medidas do passo 2/4 (2026-12-19, onda 6, lane A, passo 4 — T095 (2/4); a metade Linux fica para o T154)**: com o viewer de Office registrado na Pré-visualização (`OfficeContentViewer`, `OfficeController`, `OfficeWatchdog`), medido no harness SWTBot (`OfficeViewerTest`, LibreOffice 6.1.5.2 do `rel-5`, a sessão das suítes, com a área de trabalho bloqueada) e em sondas SWT puras com as classes do viewer: (i) **latência**: a partida fria — o `soffice.exe` com um perfil novo, o reinício da primeira partida e a conexão — levou 1,7 a 3,1 s no harness (o `soffice` da Pré-visualização, iniciado quando a part é criada) e 2,0 a 2,4 s nas sondas; a primeira carga depois da partida, 0,76 a 0,90 s (um DOCX); as cargas quentes na Pré-visualização, da seleção ao documento carregado, 0,3 a 0,6 s — XLSX 0,48, PPTX 0,58, PPS (como `.ppt`) 0,36, PPSX (como `.pptx`) 0,29, ODS 0,29, CSV 0,32, DBF 0,54 e DXF (Draw) 0,46 s de carga, mais ~0,1 s da resolução do item e da cópia —; um reinício com recarga, 2,2 a 2,9 s; o fechamento (a árvore morta e a pasta apagada), ~0,16 s; (ii) **`soffice` suspenso contra morto**: suspenso (`NtSuspendProcess`), o `soffice` não segura a UI thread sozinho — o redimensionamento do SWT é assíncrono (`SWP_ASYNCWINDOWPOS`) e o UNO roda no worker —, mas uma mensagem síncrona da UI thread à janela dele (um `SendMessage`, como uma troca de foco ou uma operação de janela manda) a segura até o vigia matar a árvore: 5,7 a 9,7 s no harness e 8,8 s na sonda (o vigia age entre 5 e 10 s), e o `SendMessage` volta quando o processo morre; o `soffice` sobe de novo com a mensagem legada e o documento é recarregado uma vez; morto (`destroyForcibly` do `soffice.bin`), o `disposing` da ponte chega 0,1 s depois, e o reinício com recarga leva 2,2 a 2,8 s; uma segunda morte do mesmo documento reinicia sem recarga (o `numTries` legado); (iii) **redimensionamento e HiDPI**: a 100% (96 dpi), a janela do LibreOffice acompanha o `Composite` exatamente em toda perna (1084×781, 684×461 e 884×661 para shells de 1100×820, 700×500 e 900×700; o instantâneo da Pré-visualização tem o tamanho da janela, 682×425); 150% e 200% ficam para o T058 (AN-07), porque mudar a escala é configuração do sistema; (iv) **part movida**: a Pré-visualização movida para a pilha de baixo (`EModelService.move`, o que o arrasto da aba faz) mantém o HWND do `Composite`, a janela do LibreOffice segue filha dele, com o mesmo frame e o tamanho dele, visível quando a aba vem à frente, e carrega o documento seguinte ali (0,25 a 0,36 s), sem refazer o frame; o frame refeito quando o handle muda (o `GtkSocket` no GTK) está no código e é conferido na fase Linux; (v) **achado — CSV e dBase**: com o descritor visível (`Hidden` e `Preview` falsos, como o do legado), as importações de CSV e dBase do LibreOffice 6.1 abrem a caixa de opções (o `LoadEnv` do LibreOffice entra em modo de interface) e a carga esperou a resposta até o `soffice` ser morto (120 s, pela regra da carga presa atrás de um pedido mais novo); com `FilterName` e `FilterOptions` (CSV `44/59/9,34,76,1` ou `…,0,1`; dBase `IBM_850`) carregam em 0,3 a 0,5 s — divergência DV-139; (vi) **achado — PPSX**: o LibreOffice 6.1.5 grava o PPSX do `--convert-to ppsx` com o tipo de conteúdo de apresentação (`presentationml.presentation.main+xml`), e o processamento o tipava como PPTX: o caso sintético dá ao PPSX o tipo de slide show, como o PowerPoint o grava; com ele, a cópia `.pptx` com o tipo de apresentação abre em edição, sem slide show (`XPresentation2.isRunning` falso), como a `.ppt` do PPS; (vii) **achado — a imagem da janela**: o `XDevice.createBitmap` + `getDIB` da janela do contêiner dá um BMP com cabeçalho (1,75 MB a 884×661×24) que o `ImageLoader` do SWT lê, com o conteúdo também na área de trabalho bloqueada (100 cores amostradas), mas o `soffice` termina sozinho na carga seguinte: 5 de 6 vezes na sonda, também com a sequência legada (`createGraphics`, `createDisplayBitmap` e `draw` antes do `getDIB`), 6 de 6 com a janela do componente, 5 e 4 de 6 com as referências guardadas ou soltas logo — o legado, com as mesmas chamadas no mesmo LibreOffice, só o escondia pelo reinício da carga que falha; o `PrintWindow` (com e sem `PW_RENDERFULLCONTENT`, da shell ou da janela do LibreOffice, que não trata `WM_PRINT`) e o `GC.copyArea` não pegam a janela numa área de trabalho bloqueada (uma cor só); o controlador reinicia, com a mensagem legada, o `soffice` de uma imagem antes do documento seguinte (0 de 6 quedas na sonda; o harness confere a carga seguinte sem queda); numa das rodadas, o `soffice` também terminou sozinho ao redimensionar um DXF logo depois de uma imagem — coberto pelo reinício único; (viii) **cópias**: cada documento é uma cópia na pasta da sessão (`C:\iped\temp\iped-temp<n>` no harness), apagada pelo worker depois de cada pedido que a substitui; depois do fechamento, nenhuma cópia, perfil ou processo, e o `%TEMP%` sem `lu*.tmp`, `.~lock.*#`, `office-*` nem `iped<n>.doc` novos (o WebView2 da Ajuda do caso deixa `<uuid>.tmp` lá por um tempo, sem relação com o Office).

**S3, metade Windows — medidas do passo 3/4 (2026-12-19, onda 6, lane A, passo 5 — T095 (3/4); a metade Linux fica para o T154)**: com o realce e a navegação de ocorrências no viewer de Office (`UnoOfficeHits`, no lado UNO), medido no harness SWTBot (`OfficeViewerTest`, LibreOffice 6.1.5.2 do `rel-5`, a sessão das suítes, com a área de trabalho bloqueada): (i) **latência do realce**, no worker, depois da carga e do leiaute: DOCX com 4 acertos em 218 ms, XLSX em 155 ms e ODS em 126 ms (4 acertos cada), CSV em 143 ms (2), PPTX em 101 ms e PPS em 53 ms (3 cada); a UI thread ficou segura no máximo 26 ms nas pernas, e a troca da planilha gravável destacada por um DOCX levou 204 ms, sem reinício; (ii) **somente leitura e API**: o Writer e o Impress aceitam pela API, num documento carregado somente leitura, as mudanças de caractere do realce (`CharBackColor`, `CharColor`, `CharWeight`, `CharUnderline`), e o Writer, o cursor de vista sobre a faixa; o Calc as recusa em silêncio (no CSV, somente leitura, `CellBackColor` e `CharColor` seguem -1, `CharWeight` 100 e `CharUnderline` 0), como a leitura do `ScDocFunc` e do `ScEditableTester` previa — por isso o legado copiava as planilhas e as carregava graváveis —, e os acertos do CSV são navegados sem o realce, como no legado; (iii) **a cópia gravável**: a planilha modificada pelo realce é marcada como não modificada (`XModifiable.setModified(false)`) depois do realce e antes de outro documento entrar no frame, e a troca carrega sem caixa do LibreOffice e sem reinício; se o legado, que não fazia isso, mostrava a pergunta de salvar ao trocar de item não foi medido (vai ao lado a lado do T058); (iv) **constantes do UNO**: o `FontWeight.ULTRABOLD` do realce legado vale 175 (o `BLACK` é 200) e é lido de volta assim; (v) **ordem**: com a consulta `ipedofficealpha ipedofficebeta`, a ordem do `HashSet` legado põe o `ipedofficebeta` primeiro, e os acertos seguem termo por termo — no Impress, o slide com os dois termos aparece uma vez por termo —, como no legado. A metade Linux (T154): o realce e a navegação no X11 e no XWayland, a propriedade `org.eclipse.swt.internal.gdk.backend` que o SWT grava nas duas e o ramo degradado num Wayland nativo.

**Alternatives considered**: hospedar o `WebView` JavaFX (vetado); IE/MSHTML (não roda
`L.KML.js` nem pdf.js); motor embutido de terceiros (JxBrowser, CEF) — licença e tamanho,
sem ganho sobre WebView2/WebKitGTK.

## R16. Desenho nativo: grafo e timeline (decisão SWT/JFace-only)

**Decision (PRJ-1, decidida pelo usuário em 2026-12-08: opção (b))**: a timeline em
`Canvas` SWT próprio sobre o núcleo sem toolkit `iped.rcp.core.timeline`, testável pelo
harness headless, sem biblioteca nova no produto desta feature, com os defeitos e o
comportamento do legado tratados como o DS-07 decidiu na mesma data (texto **Timeline**
abaixo); o grafo com o Draw2D 3.16 (GEF Classic 3.20, EPL-2.0, só `org.eclipse.swt`;
permitido pelo FR-031) sobre um núcleo sem toolkit. Pelo DS-08 (mesma data), o grafo sai
deste release e volta como plugin opcional da RCP: o Draw2D vai com esse plugin (bundle e
entrada no `ThirdParty.txt` com ele), e o texto **Grafo** abaixo fica como registro para
ele.

**Grafo** (T138/T139): nada de `iped.app.graph` é chamável sem toolkit — até o
`GraphModel` devolve `org.kharon.Node` —, e o Kharon 0.1.6 (MIT, "simple Swing graph
visualizer built using Java2d") carrega `java.awt.Color`/`Rectangle` no modelo, recebe
`java.awt.FontMetrics` no layout e `MouseEvent` em todo ouvinte. A camada reaproveitada é
`iped.engine.graph` (sem AWT/Swing/Kharon). Comportamentos a reproduzir (do bytecode do
Kharon): zoom em [0,25; 5] pela roda (±0,2 no cursor); pan arrastando o palco; arrastar nó
move os selecionados; caixa de acerto do nó = ícone ∪ rótulo; aresta acertada a ≤ 5
unidades do modelo; retângulo (Ctrl, Shift ou botão direito) seleciona nós e, só sem nós,
as arestas agregadas (que filtram a tabela); arestas agregadas por par com `[N]`, espessura
`ceil(ln(N+1))` e setas; rótulo de 30 caracteres com reticências no meio; ajustar à tela
1,2; histórico de 50 ações; exportação de imagem = viewport visível; minimapa com janela de
visualização; layout GraphViz por um processo `-T plain -y`, subgrafos com uma aresta por
par dirigido, escala ×200, espaço 30. Achados que mudam o plano: **F1** "mostrar evidência"
inalcançável no legado desde 2020 (`AppGraphAnalytics.java:378`, `NodePopup.java:79`,
`GraphConfig.json:14`) — correção de extração da GR-03 + **DS-08(a)**; **F2** fonte 0 no
multicaso (**DS-08(b)**); **F3** "Buscar links" desabilitado no legado — não portar; **F4**
slot de arestas logo depois de `BOOKMARKS`, e a DV-04 afeta as contagens com duplicatas
ligadas; **F5** "limpar tudo" deixa as arestas desenhadas como selecionadas (**DS-08(c)**);
**F7** `GraphServiceImpl.start` é no-op já iniciado (`GraphServiceImpl.java:67-71`) — troca de
caso exige `stop()` (até 30 s); **F8** o wrapper precisa exportar `org.neo4j.graphdb`;
**F12** `iped.neo4j.lib.dir` só é definido uma vez por processo no legado; **F13** momento
da carga (**DS-08(d)**). Demais decisões: marcador "filtro ativo" na aba (**DS-08(e)**),
exportar links sem escolha de pasta (**DS-08(f)**), copiar propriedades como TSV
(**DS-08(g)**), cache do grafo multicaso (**DS-08(h)**).

**Nota (2026-12-08, decisão do usuário DS-08)**: o grafo saiu deste release por
incompatibilidade de licença do Neo4j e volta como plugin opcional da RCP; o alcance,
decidido pelo usuário na mesma data, tira o grafo só da GUI RCP e deixa o processamento
como está, com a feature 010 (R3). O T138 e o T139 foram superados pelo T206, que tira a
`GraphPart` bridgeada e, por aprovação do usuário da mesma data, desfaz a costura do T082
(o `ensureNeo4jLibDir` do `LoadGraphDatabaseWorker` e o override `iped.neo4j.lib.dir` do
`Neo4jChildLauncher`, achado F12; pela decisão do usuário de 2026-12-13, opção (a) do item
(5) do T206, o override fica no engine, sem quem o defina na produção, como gancho dos
testes do T210 e de IDE, e o T206 desfez só o `ensureNeo4jLibDir`); o parágrafo acima
(comportamentos do Kharon, F1..F13,
DS-08(a)–(h)) fica como registro para o plugin. **Encaixe proposto para o plugin (fora da
004)**: (1) a parte do engine é a da feature 010: SPI
`iped.engine.graph.GraphServiceProvider` (`CURRENT_SPI_VERSION = 1`; o plugin declara
`IPED-Graph-SPI-Version` e só carrega com versão igual), registro `GraphPluginRegistry`
(ABSENT/AVAILABLE/REJECTED) e pacote `iped-graph-neo4j` extraído na pasta de plugins
(`LocalConfig.txt` → `pluginFolder`) e copiado para `<caso>/plugins/`. Na RCP ela chega
pelo `EnginePlugins` do T119, que anexa os jars dessa pasta ao class loader do
`iped.rcp.libs`; a conferir: o `ServiceLoader` do registro com o class loader do wrapper,
e o `pluginHome()` do provedor quando o jar vem de uma entrada `external:` do
`Bundle-ClassPath`. (2) A UI vem num bundle SWT/JFace próprio, com o Draw2D 3.16
(PRJ-1 (b)), instalado por drop-in em `ui/plugins-ext/` (copiado para o caso com o `ui/`,
T053) e contribuído por `fragment.e4xmi` em `ModelAnchors.PART_STACK_CENTER`, como a
extensão de exemplo (`iped.rcp.sample.view`, `DropinExtensionTest`). Sem o plugin não há
aba, como a 010 faz na UI Swing: lá o `App` só cria o `graphDock`, o `AppGraphAnalytics` e
o `FilterSelectedEdges` com o plugin disponível, e mostra um aviso único e não modal
quando o caso tem `iped/neo4j/data` (010 FR-006/FR-007). (3) Compatibilidade: valem a
versão do SPI do engine e a faixa de versão do `iped.rcp.api` no `Require-Bundle` do
bundle; fora da faixa, o bundle não resolve e o `DropinBundleLoader` loga e segue
(critério 4 do contrato de empacotamento). (4) O `iped.rcp.api` provisório ainda não dá ao
plugin o slot de filtro de result set (GR-04, GR-18), o item no menu de contexto da tabela
(GR-17), o aviso do "limpar todos os filtros" nem o rótulo no painel de filtros; são
acréscimos da feature do plugin, sem ciclo de deprecação enquanto a API for provisória
(FR-022). (5) Licença: com a 010, a JVM da UI só carrega o driver Bolt (Apache-2.0,
sombreado no jar do plugin) e os tipos neutros do IPED, e o motor GPL roda em outro
processo — a conferir na feature do plugin; a análise jurídica fica fora, como na 010.

**Timeline** (T140/T141): nada de `iped.app.timelinegraph` é chamável — tudo estende
JFreeChart/Swing ou alcança `App.get()`, e o `App` é um `JFrame` que lança sob headless.
Comportamento a reproduzir: o gráfico conta itens **distintos** por (período, evento) do
**resultado corrente menos os filtros da própria timeline**
(`IpedTimelineDataset.java:162,329-341`); o bridge atual conta o caso inteiro
(`CaseSearcherFilter.java:70-77,111-114,185-189,201-205`), não chega ao "limpar tudo" e
mantém o cache do primeiro caso. Agregação nova por doc values de cada campo de evento, em
Job com `SourceSnapshot`, **sem gravar no caso** (tira a timeline do I1; o `timecache`
legado nunca é lido). Divisão só por bookmark: a por categoria é inalcançável no legado
(`SeriesAxisPopupMenu.java:38-50`). Defeitos de tempo do legado (**DS-07(a)**): offset
bruto do fuso da JVM sem horário de verão (`DateUtil.java:57,82`), horas corrompidas a
leste de UTC (`DateUtil.java:82-85`), troca de fuso que só re-rotula, consultas de
intervalo 1 h fora no horário de verão (`IpedDateAxis.java:306-322`) e, achado de
2026-12-08, rótulos do menu do gráfico e diálogo de intervalos no fuso da JVM, não no do
gráfico (`PlotPopupMenu.java:22`; no diálogo de intervalos, os formatadores de data e hora
usam o fuso da JVM, `IntervalDefinitionDialog.java:327-328`, embora o calendário use o do
gráfico, `:325`). **Decidido pelo usuário em 2026-12-08** (recomendações do DS-07
aprovadas): (a) corrigir com `java.time` no fuso do gráfico, como divergência aprovada
(DV-100 do §18 do inventário), comparando com o Swing só num fuso de offset fixo (UTC, com
a JVM e o gráfico do Swing no mesmo fuso) e com um oráculo de força bruta nos demais; (b)
corrigir o "filtrar/destacar antes", que deixa de cortar em 1970 (`new Date(0)`,
`PlotPopupMenu.java:63,79`: início aberto), e o rótulo da data, que passa ao ano civil
(`dd/MM/yyyy`; o legado usa `dd/MM/YYYY`, o ano da semana, `PlotPopupMenu.java:22`;
DV-101); o "depois" segue até `Long.MAX_VALUE`; (c) "itens no intervalo" = os períodos
desenhados (faixa visível e séries visíveis), como as entidades da renderização que o
`HighlightWorker` percorre (`HighlightWorker.java:52-63`) — paridade; (d) janela de 1 dia
do destacar, como no Swing (`DataItemPopupMenu.java:89-94`); (e) o marcar alterna, como no
Swing (`CheckWorker.java:26-28`); (f) corrigir o bug de 12 h do diálogo (`Calendar.HOUR`
no lugar do `HOUR_OF_DAY`, `IntervalDefinitionDialog.java:100`; DV-102); (g) sem cache
persistido: a agregação fica em memória, por geração do índice, e um cache fora do caso só
entra se a medição do T056 (item 7) mostrar a primeira exibição lenta, acima de 110% do
tempo da UI Swing na primeira sessão dela, sem `timecache` (limite aprovado pelo usuário
na mesma data; DV-103); (h) as costuras e
correções do fork em `iped-app/timelinegraph` que só existem para o bridge (`GUIHost`, as
leituras mortas do `IpedTimelineDataset`, o clamp de cor do hover) e as guardas de
`filterManager` nulo do `CaseSearcherFilter` saem com ele no T143 (feito em 2026-12-22, `a52eb691e`); ficam a espera guardada
e a população síncrona dos nomes de evento (T076/T077), que corrigem corridas do legado
alcançáveis no Swing, e as mudanças da migração Java 21; (i) menus também no clique
esquerdo, como no Swing (`IpedChartPanel.java:223-281`); (j) legenda como no Swing: lista
em fluxo horizontal com quebra sob o gráfico (`IpedChartsPanel.java:291-298`), num painel
de peso 0,85 com Shift+clique no divisor alternando a orientação; (k) resíduo do T081 como
no Swing — ao ligar a visão de timeline da tabela, ordenação por `timeStamp` crescente com
a anterior guardada; ao desligar, a anterior devolvida se o `timeStamp` ainda for a
primeira chave; a visão desligada pelo "limpar todos os filtros"
(`TimelineListener.java:41-44,71-96`; T153).

**Bibliotecas avaliadas**:

| Opção | Disponibilidade (2024-06) | Bloqueio | Veredito |
|---|---|---|---|
| Draw2D 3.16.0 (GEF Classic 3.20) | no train pinado; requer só `org.eclipse.swt`; EPL-2.0; sem AWT | ainda exige pan, retângulo com fallback para arestas, agregação e rótulos próprios | **escolhido pelo usuário para o grafo** (PRJ-1 (b), 2026-12-08); como o grafo saiu deste release (DS-08), vale para o plugin opcional — o produto da 004 não leva o bundle |
| Zest core 1.12 / GEF MVC 3.18 | no train | exigem `org.eclipse.ui`/`org.eclipse.ui.workbench` (3.x) | rejeitado (e4 puro) |
| Zest core 1.19 (GEF Classic 3.29) | repositório próprio | `org.eclipse.ui` opcional; compatibilidade com o 4.32 não verificada | só com spike |
| GEF 5 (`zest.fx`) | — | JavaFX | vetado |
| SWTChart 0.14 (no train) / 1.0 | core só com SWT; EPL-2.0; sem AWT | sem eixo de datas alinhado ao calendário, sem barras empilhadas por período, um gráfico por `Chart`; extensões 1.1 exigem `org.eclipse.ui` | rejeitado (fallback só para eixos, se um spike de 1 dia mostrar ticks aceitáveis) |
| Nebula XYGraph 3.1.1 | Nebula 3.1.1; requer Draw2D | sem barras empilhadas; toolbar não localizada | rejeitado |
| `Canvas` próprio | — | mais código (~3–4k linhas, com testes); cuidados de plataforma | **escolhido para a timeline** |

**Cuidados de plataforma**: sem `GC.setXORMode` no GTK3/Cocoa (cursor e faixas por buffer
duplo + sobreposição); texto girado por `Transform`; métricas de fonte por SO; HiDPI por
pontos (`swt.autoScale` do `EarlyStartup`); Shift+roda pode chegar como roda horizontal;
SWTBot não vê desenho — sondas nas parts e eventos sintéticos.

## R17. Garantia do "somente SWT/JFace" e técnicas de Texto, Hex e Imagem

**Varredura de build** (T121): teste JUnit 5 `RcpToolkitFreeBytecodeTest` no módulo de
paridade, ligado como o `RcpReactorLockstepTest` (roda na fase `test` de todo
`mvn -f iped-rcp/pom.xml verify` e no CI), com leitor próprio do *constant pool* (o ASM
7.3.1 que o nashorn traz não lê a versão 65 do Java 21): nomes de classe, tipos em
descritores e assinaturas, `Methodref`/`Fieldref` e strings (pega `Class.forName("javafx…")`,
`UiThreads.java:107`). O `jdeps` (via `java.util.spi.ToolProvider`) fica só como relatório:
não vê strings, não tem regra por membro, e o módulo `java.desktop` mistura pacotes headless
(`java.beans`, `javax.imageio`) com o toolkit. Regras: toolkit (`java/awt/**`, `javax/swing/**`,
`javax/imageio/**` — este só como `boundary` —, `javafx/**`, `com/sun/javafx/**`,
`org/eclipse/swt/awt/**`, `sun/awt/**`, `sun/swing/**`),
UI legada (`iped/app/{ui,graph,timelinegraph}/**`, UI do `iped-geo`, implementações de
`iped/viewers/**`, Swing do `iped-bfac`, Swing do `iped-utils`, DockingFrames, JFreeChart,
Kharon, jcalendar, viewer do IcePDF, DeltaHex Swing; desde 2026-12-01 também as classes AWT
do pacote de topo `iped.geo` e o `ProgressFrame` Swing do processamento, ajuste abaixo) e
membros (`IOUtil#isToOpenExternally`,
`#confirmOpenDialog`; construtores `IPEDSource(File)`, `IPEDSource(File, IndexWriter)`,
`IPEDMultiSource(File)`, que perguntam o caminho por diálogo Swing). Allowlist por classe,
de tipos `permitted` (tipo legado sem toolkit no fecho, ex.: `iped/viewers/api/IFilter`),
`boundary` (só com origem em `iped/rcp/core/awt/`) e `migration:Txxx` (dívida da tarefa
citada); a lista só encolhe (entrada sem violação falha) e o modo estrito (T145) proíbe
`migration:`. Por isso o T121 semeia só entradas que casam violações de hoje, e toda
tarefa que mover ou apagar uma referência negada atualiza a allowlist no mesmo PR (as
`permitted` entram com o primeiro uso). **Isenções de teste**: a varredura lê só classes
de produção; os valores AWT headless do harness (`BookmarkStateDump.java:3`,
`EquivalenceEvidence.java:3`) e o `-Djava.awt.headless=true` que o
`NearLiveProcessingTest.java:131` passa ao processamento (suprime o splash no teste)
ficam fora das regras do FR-031 e do T123.

**Ajuste das regras (2026-12-01, revisão do T121 na onda 1a)**: a regra da UI do `iped-geo`
negava só os pacotes de implementação (`impl`, `openstreet`, `googlemaps`, `webkit`, `kml`,
`js`) e deixava passar as classes AWT do pacote de topo `iped.geo`. Lidas do jar do
`iped-geo` (constant pool), elas são duas: `AbstractMapCanvas` (estende `java.awt.Canvas`,
com `ActionListener`) e `MarkerEventListener` (recebe `java.awt.event.MouseEvent`), agora
negadas por classe; `MapSelectionListener`, `MarkerCheckBoxListener`, `iped.geo.parsers` e
`iped.geo.localization` não usam AWT nem JavaFX e seguem liberados. Entrou também o
`ProgressFrame` Swing do processamento (`iped/app/processing/ui/ProgressFrame`), que a janela
SWT do `iped.rcp.progress` substitui. Nenhuma classe da RCP os referencia hoje (a guarda
segue com as mesmas referências negadas), então a allowlist não muda; o unitário
`topLevelGeoAwtClassesAndTheProcessingProgressFrameAreDenied` confere as regras novas.

**Sonda de runtime** (T145): `-Djava.awt.headless=true` no produto e no SWTBot;
`ToolkitProbe.assertToolkitFree()` em todo `@AfterClass` (nenhuma thread `AWT-EventQueue-*`,
`AWT-Shutdown`, `AWT-Windows`, `AWT-XAWT`, `AWT-AppKit`, `TimerQueue`, `JavaFX Application
Thread`, `QuantumRenderer-*`, `InvokeLaterDispatcher`; o `Java2D Disposer` é permitido);
`AllPartsToolkitTest` abre toda part e todo diálogo. Opcional: `-Xlog:class+load` sem
`java.awt.Component`, `javax.swing.JComponent`, `javafx.*`, `SWT_AWT`.

**Catraca**: (1) varredura com as sementes `migration:` (T121); (2) cada tarefa de reescrita
apaga as suas; (3) sem `migration:`, a remoção do bridge (T143) tira o `javafx.*` do boot
delegation e o `sun.awt.xembedserver`, e a catraca final (T145) liga `-Djava.awt.headless=true`
e o modo estrito. Os `--add-exports` do leitor PNG corrigido **ficam**: a decodificação
headless da galeria e dos viewers de imagem os exige (`iped-ui.product:50-51`).

**Classes dormentes (INT-9 (a), decisão do usuário de 2026-12-08)**: as classes
Swing/JavaFX dos módulos de que o engine depende (`iped-viewers-api`/`-impl`,
`iped-utils`, `iped-geo` e `iped-bfac`, que fica pela opção (a′) do T114, decisão do
usuário de 2026-12-12) seguem embutidas no
`iped.rcp.libs`; a garantia de que a UI não as usa é a varredura (regras de UI legada, que
negam referências da RCP a elas) e a JVM headless (qualquer caminho do engine que as
acorde falha de imediato). Caminhos do engine conhecidos que as tocam na JVM da UI: o
`DefaultPolicy` carrega, sem inicializar, o `iped.viewers.HtmlViewer` para obter a origem
do código dele (`Configuration.java:226`, `DefaultPolicy.java:28-34`) — o
`-Xlog:class+load` opcional do T145 aceita essa classe e nega só tipos de toolkit —; o
`SelectImagePathWithDialog` do contêiner movido deixa de ser alcançado com o T125
(DS-11 (b)); o `IPEDSource` abre sempre com `askImagePathIfNotFound=false`. Os jars
só-Swing de terceiros desses módulos saem do wrapper no T144 sem filtrar classes do
upstream.

**Texto** (T129; de projeto): `StyledText` com `StyledTextContent` próprio sobre arquivo
temporário (índice de linhas `long[]`, quebras virtuais). Ocorrência = **fragmento**, como no
legado (`TextParser.java:285,333-336`): porte do `TextFragmenter(100)` e do
`TextHighlighter.getHighlightedFrags` (`TextHighlighter.java:39-63`), fragmentos com score > 0
até 10.000 (`App.java:293,295`) — os offsets dos tokens só desenham os `StyleRange`s dentro
do fragmento —, em vez do casamento literal com cortes de 2M caracteres/5.000 ocorrências
do bridge (C9). Ctrl+C copia as linhas inteiras da seleção, com CRLF, como o `ATextViewer`
(`ATextViewer.java:256-275`). Spike **S4**: 200 MB de texto, rolagem, seleção, 10k
`StyleRange`s, GTK.

**Hex** (T130): `Canvas` virtual próprio ou `bined-swt` (Apache-2.0, sucessor do DeltaHex,
construído contra o SWT 4.3, maturidade desconhecida); decide o spike **S5** (API, dados
paginados só leitura, seleção, clipboard, pintura de ocorrências; e, com as regras do T121,
que o `bined-swt` e o `bined-core` não referenciam AWT/Swing). Adotado, o `bined-swt` entra
no mesmo PR do T130 com wrapping como bundle (não está no p2), entrada no `ThirdParty.txt` e
texto em `licenses/`. `javahexeditor` (GPLv2) e `hexeditswt` (CPL) são incompatíveis.
**Resultado do S5 (2026-12-05, T130)**: `Canvas` virtual próprio (`iped.rcp.viewers.hex`). O
`bined-swt` não é publicado como artefato (nem no Maven Central nem num repositório p2: só
fontes) e as fontes do módulo SWT referenciam `java.awt.Toolkit`, `java.awt.datatransfer`,
`java.awt.BasicStroke` e `javax.swing.DefaultBoundedRangeModel`, que as regras do T121
negam; adotá-lo exigiria um fork. Nenhuma dependência nova entrou (sem `ThirdParty.txt` nem
`licenses/`).

**Configurações (DS-09 (a), decisão do usuário de 2026-12-08)**: arquivo novo, próprio da
RCP: `~/.iped/hexviewer.properties`, em texto UTF-8, com chaves próprias e `version`. As
cores entram só quando o usuário as escolhe; senão, seguem o tema. O arquivo é lido no
primeiro uso do viewer e gravado pelo "salvar padrão", e "carregar/salvar arquivo" usam o
mesmo formato. Nenhum `.hvp` é lido: são objetos Java serializados de
`iped.viewers.HVPSettings` com `java.awt.Color`, que a fronteira do T122 não admite.
Divergências DV-105 e DV-106 no §18 do inventário (VW-02).

**Imagem** (T132): `Canvas` com buffer duplo e decodificação pela fronteira
`iped.rcp.core.awt` (cadeia do `ImageViewer`: subamostragem, ImageMagick, miniatura EXIF,
TwelveMonkeys). O `ImageLoader` do SWT não basta (sem WebP, PSD, JBIG2, CMYK, ImageMagick nem
subamostragem na decodificação), mas decodifica as miniaturas JPEG do índice sem AWT.

## R18. Pasta temporária do processamento no Java 21 (teste de bancada de 2026-12-08)

**Causa**: o `LocalConfig` cria a pasta da execução (`<indexTemp>/iped-temp<n>`, ou sob a
pasta temporária de base) e troca o `java.io.tmpdir` para ela em tempo de execução
(`LocalConfig.java:63-94`), depois de a JVM subir. Desde o JDK 17, o `File.createTempFile`
e o `Files.createTempFile` não leem mais a propriedade: usam o valor que o
`jdk.internal.util.StaticProperty` guarda na subida da JVM (no JDK 21 da instalação, as
classes `java.io.File.TempDirectory` e `java.nio.file.TempFileHelper`, conferidas no
`src.zip`); no JDK 11 da 4.3.1, a classe interna do `File` lia a propriedade no primeiro
uso, já depois da troca (por isso o upstream #3028 evita um `createTempFile` antes dela,
`LogConfiguration.java:50`). Quem lê a propriedade a cada uso (`System.getProperty`: o
`SleuthkitClient`, o `ForkParser`, o `ExternalImageConverter`) segue a troca; o
`TemporaryResources` do Tika, as fontes do Java 2D e o cache do ImageIO, não.

**Evidência** (teste de bancada da UI RCP de 2026-12-08; relatório em
`F:\agent-generated-iped-case-for-bench\test_iped_rcp_rel3_20261208-2059\bench-comparison\RELATORIO.md`):
uma sonda que troca a propriedade e cria os dois temporários (`TmpDirProbe`, em
`F:\iped_compare_tools\bench\runs\test_iped_rcp_rel3_20261208-2059\tmpdir-test\`) grava no
`%TEMP%` com o JRE 21 da instalação e na pasta definida em tempo de execução com o JRE 11
da 4.3.1; o processamento deixou 10.095 `apache-tika-*.tmp` (380 MB) no `%TEMP%`, como a
rodada T091 da feature 010, e o Windows Defender bloqueou 113 deles (anexos com malware):
82 anexos `.doc` ficaram sem tamanho e hashes, 30 itens falharam no parsing e 1 item de
carving perdeu a assinatura. A 4.3.1 não deixa nenhum.

**Decision** (aprovação do usuário de 2026-12-09; T213): a pasta só vale para os
temporários padrão do JDK se estiver na linha de comando da JVM. O `Bootstrap` cria a
pasta da execução como o `LocalConfig` (lendo só o `indexTemp`) e lança a JVM de
processamento com `-Djava.io.tmpdir=<pasta>` e
`-Djava.io.basetmpdir=<pasta temporária do Bootstrap>`; o `LocalConfig` da JVM de
processamento adota a pasta em vez de criar outra, e a remoção no fim (`Manager`) e a
limpeza na saída (`Bootstrap`) não mudam; o `java.io.basetmpdir` segue como a pasta de
base (o log do processamento quando `<raiz>/log` não aceita escrita, os bookmarks
temporários, a cópia do `sleuth.db`); as JVMs que o processamento lança sem pasta
(conversão externa de PDF, Neo4j) passam a recebê-la. A mesma correção vai depois para a
feature 010.

**Rationale**: volta ao comportamento da 4.3.1 (Java 11): todo temporário do
processamento, de qualquer biblioteca, fica no `indexTemp` configurado e some com a pasta
da execução no fim.

**Alternatives considered**:
- *Passar só o `indexTemp` (`-Djava.io.tmpdir=<indexTemp>`)* — rejeitada: os temporários
  ficariam fora da pasta da execução, sem a remoção do fim, misturados aos de outras
  execuções.
- *Apontar cada biblioteca para a pasta* (`TemporaryResources.setTemporaryFileDirectory`,
  `ImageIO.setCacheDirectory`, ...) — rejeitada: incompleta (fontes do Java 2D,
  bibliotecas de terceiros) e espalhada pelos parsers.
- *Trocar por reflexão o valor guardado no JDK* — rejeitada: estado interno encapsulado do
  JDK, frágil entre versões.

**Nota (2026-12-12, integração da onda 4)**: as JVMs da UI de análise têm o mesmo efeito e
ficaram fora do T213: a da RCP (`ui/iped-ui`, pelo launcher do Equinox, sem o `Bootstrap`)
e a do `AppMain` da UI Swing (pelo `BootstrapUI`, que o T213 deixou como estava) gravam no
temp do sistema os temporários delas — o `TemporaryResources` do Tika dos viewers, o
`iped-text-*.tmp` do Texto da RCP, as cópias para abrir no programa externo. Vale para
elas a mesma decisão: a pasta só vale na linha de comando da JVM. Na RCP, o T229 (sem
decisão do usuário) faz os lançadores do fork — o shim `IPED-SearchApp` e o "Abrir
análise" da janela de progresso — passarem a pasta da execução e põe os temporários da
própria RCP na pasta da sessão; o `ui/iped-ui` aberto direto, sem lançador do fork, fica
com os do Tika e do engine no temp do sistema (divergência a registrar no T229). Na UI
Swing, a mesma correção no `BootstrapUI` era a proposta T219 (FR-028), recusada pelo
usuário em 2026-12-22: os temporários dela seguem no temp do sistema até o cut-over, em
que ela sai.

**Nota (2026-12-19, T229, passo 3 da lane A da onda 6)**: no código. Os lançadores do fork
criam a pasta da execução da JVM da UI antes de subi-la, como o `Bootstrap` do T213: o
`SearchAppLauncher` (o shim do `IPED-SearchApp.exe`, só do JDK) e o `IPED-SearchApp.sh` leem o
`indexTemp` do `<caso>/iped/LocalConfig.txt` e nomeiam a pasta como o `LocalConfig` (o
`SearchAppLauncherTest` compara os dois), e o `AnalysisUiLauncher` do "Abrir análise" usa o próprio
`LocalConfig`; a pasta vai depois de `--launcher.appendVmargs -vmargs` como `-Djava.io.tmpdir`,
`-Djava.io.basetmpdir` e `-Diped.runTempDir`, o `LocalConfig` da sessão a adota, e o `LifeCycle`
a entrega ao auxiliar do T156 no boot, com ou sem caso. Os temporários da própria RCP vão para a
pasta da sessão (`SessionTempFiles`), nunca para a pasta do `createTempFile` sem pasta; pelo
`ui/iped-ui` aberto direto, os do Tika e do engine ficam no temp do sistema (DV-138, a aprovar no
T058). Faltam a perna Windows no release `rel-6` e a Linux (T154).

---

## Resumo dos NEEDS CLARIFICATION resolvidos

| Item do Technical Context | Resolução |
|---|---|
| Versão da plataforma RCP | R1 — e4 puro, train corrente (≥ 4.32, Java 21) |
| Sistema de build | R2 — Tycho 4.x, reactor dedicado por perfil |
| Convivência OSGi × engine não-OSGi | R3 — bundle wrapper único |
| Destino dos viewers Swing/JavaFX/LibreOffice, do mapa, do grafo e da timeline | R4 — **somente SWT/JFace** (decisão do usuário, 2026-11-30): reescrita em `iped-rcp/` planejada (T121–T146), bridge a remover no T143; o grafo saiu deste release (DS-08, 2026-12-08) |
| Docking e persistência de layout | R5 — modelo e4, persistência no perfil do usuário |
| Mecanismo de extensão (FR-022) | R6 — `iped.rcp.api` + model fragments + DS |
| Estratégia i18n | R7 — adaptador sobre bundles atuais |
| Tema claro/escuro × nativo | R8 — segue o SO |
| Empacotamento/caso autocontido/launcher | R9 — produto p2 dentro do release; `ui/` no caso |
| Progresso/splash/diálogos | R10 — SWT standalone na JVM de processamento |
| Estratégia de testes | R11 — SWTBot + Tycho-surefire + harness de paridade |
| Escala da tabela/galeria | R12 — SWT.VIRTUAL/Nebula; fallback NatTable |
| Licenças/CI | R13 — EPL-2.0 em ThirdParty.txt, mais as entradas não-EPL de 2026-11-30 (dependências do merge e bundles do produto, C2/C3); textos de licença que faltam no T159 e guarda automática no T161; workflow CI dedicado (`rcp.yml`) |
| Modo interativo (UI durante processamento) | R14 — quase-ao-vivo cross-process com spike de contenção |
| Conteúdo web na UI (HTML, e-mail, chats, mapa, PDF) | R15 — `Browser` do SWT (Edge/WebKitGTK, pré-requisitos do sistema — DS-03 (a)), servidor de loopback (DS-04 (a)), CSP, veto de navegação apertado, proxy morto nos `EdgeArgs` fixos do WebView2 (opção (c) da linha "T128 (rede do WebView2)", decisão do usuário de 2026-12-14; R15.3 e R15.11), com os hosts do Google Maps na lista de desvio para o modo Google do mapa (opção (b) da linha "T137 (rede do modo Google)", decisão do usuário de 2026-12-16, no código desde o passo "T137 (b)" (2026-12-18); o resíduo de toda página alcançá-los é exceção datada do FR-011; R15.7), menu padrão e DevTools nos viewers de evidência (DS-05 (b)), pdf.js (DS-01 (a)) e shims |
| Grafo e timeline nativos | R16 — timeline em `Canvas` SWT próprio sobre núcleo sem toolkit (DS-07 decidida em 2026-12-08); grafo fora deste release (DS-08), com o Draw2D no plugin opcional futuro (PRJ-1 (b)) |
| Garantia do FR-031 | R17 — varredura de bytecode + JVM headless + sonda de runtime |
| Pasta temporária do processamento no Java 21 (teste de bancada de 2026-12-08) | R18 — a JVM de processamento sobe com a pasta da execução no `indexTemp` (`-Djava.io.tmpdir` pelo `Bootstrap`), adotada pelo `LocalConfig`; aprovada pelo usuário em 2026-12-09 (T213) |
