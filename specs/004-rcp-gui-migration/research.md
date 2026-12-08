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

**Atualização (2026-11-30, achado I9)**: o reactor ganhou, além do wrapper único, o
bundle host `iped.rcp.sleuthkit` (o `org.sleuthkit.datamodel` num class space próprio,
construído também pelo Felix `maven-bundle-plugin`; T091) e o bundle de UI
`iped.rcp.casecreation` (feature 005). Com a decisão SWT/JFace-only (R4), o wrapper
deixa de embutir os jars só-Swing e — escolha de projeto PRJ-2, corrigível pelo usuário —
o jar `classes` do `iped-app` (T144): passa a depender explicitamente de `iped-engine`,
`iped-geo` (parsers e recursos do mapa) e, conforme o T114, `iped-bfac`, com cópias
próprias dos ícones legados que a RCP lê. As classes Swing/JavaFX dos módulos de que o
engine depende (`iped-viewers-api`/`-impl`, `iped-engine/pom.xml:89,94`) seguem no
wrapper sem ser carregadas pela UI (interpretação/proposta INT-9).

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
timeline com JFreeChart. Eles são **reescritos em `iped-rcp/`**: a lógica sem toolkit do
upstream é reaproveitada por chamada, e a lógica presa a classes Swing (métodos
privados, classes internas, workers `SwingWorker`) é portada com teste de equivalência
ou golden. `iped-viewers`, `iped-geo` e as UIs de `iped-app` não são modificados (FR-028).

Camadas:
1. **SWT/JFace nativos** — workbench, menus, toolbars, diálogos e wizards, tabelas,
   árvores, galeria (Nebula), painéis, progresso, splash e, agora, Texto (`StyledText`),
   Hex, Imagem/TIFF, grafo e timeline (`Canvas` próprios — R16/R17).
2. **Widget `Browser` do SWT** (Edge/WebView2 no Windows, WebKitGTK no Linux) só para
   conteúdo inerentemente web: HTML, e-mail, chats, áudio e metadados do item (HTML
   gerado), a página Leaflet do mapa, o PDF (pdf.js, se o DS-01(a) for aprovado) e o
   Office convertido (se o DS-02(b) for aprovado), com bloqueio de rede para conteúdo de
   evidência (R15).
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
| `HexViewerPlus` (DeltaHex Swing) + `RcpHexSearcher` | `Canvas` SWT próprio (`iped.rcp.viewers.hex.HexCanvas`; o spike S5 descartou o `bined-swt`, ver **Hex** no R17) + diálogos JFace | — | `ByteArraySeekData`, KMP e laço de buffer deslizante do `HexSearcherImpl`, semântica das configurações, formatos do `CodeAreaUtils` do DeltaHex | T130 |
| `MetadataViewer` (JavaFX `TabPane` + 3 `HtmlViewer`) | `Browser` com o HTML gerado (DS-10(a)) ou tabelas JFace (DS-10(b)) | `LocalizedProperties`, `DateUtil`, `EmojiUtil` | `MetadataViewer.generatePreview` e `fill*` | T131 |
| `ImageViewer`/`TiffViewer`/`ImageViewPanel` | `Canvas` SWT + decodificação pela fronteira | `ImageUtil`, `ExternalImageConverter`, `ImageMetadataUtil`, `SimilarFacesSearch.getMatchLocations` | zoom/pan, filtros, sobreposição de faces, mosaico de vídeo, páginas TIFF | T132 |
| `HtmlViewer` (JavaFX WebView) | `Browser` + entrega local + CSP | HTML que os parsers gravaram no caso | realce e rolagem (JS), página > 10 MB | T128, T133 |
| `HtmlLinkViewer` + `AudioViewer` | `Browser` + shims `app`/`msgApp` (`BrowserFunction`) + shim de user agent | `AttachmentSearcher`, `MessageSelector` (`iped-viewers-api`), `chat.js`/`threema.js` gravados no caso | scripts/ponte do `HtmlLinkViewer`, `AudioViewer.generatePreview` | T134 |
| `EmailViewer`/`MsgViewer` | `Browser` + rotas `att/` da entrega local | mime4j, POI HSMF, `RTFParser` do Tika | `EmailViewer.MailContentHandler`, `MsgViewer.createEmailHtml/parseMsg` | T135 |
| `IcePDFViewer` | pdf.js no `Browser` (DS-01(a)) ou raster PDFBox (DS-01(b)) | PDFBox (modo degradado) | realce e navegação por termo | T136 |
| `LibreOfficeViewer` (NOA `NativeView` AWT + UNO) | conforme DS-02 | `LibreOfficeFinder.getLOPath(true)` | padrão do `DocThumbTask` (conversão) ou UNO | T095 |
| `CADViewer` | botão SWT + CaffViewer em outro processo | — | localização do jar | T095 |
| `ReferencedFileViewer` | delegação no `SwtMultiViewer` | `AttachmentSearcher`, `PreviewStreamSource` | `loadFile`/`detect*` | T095 |
| Mapa: `MapViewer`/`AppMapPanel`/`MapCanvasOpenStreet` (JavaFX WebView, Swing) | `Browser` com o mesmo `main.html` + shim `window.app` + `BrowserFunction` | recursos web do `iped-geo` (`main.html`, `L.KML.js`, plugins, `toolbar.html`, ícones), `iped.geo.localization.Messages`, `MapPanelConfig` | lotes de marcadores, KML, regras de seleção, arquivos das fontes de tiles (~300 linhas) | T137 |
| Grafo: `AppGraphAnalytics` + Kharon | `Canvas` SWT próprio sobre núcleo sem toolkit (`iped.rcp.core.graph`) | `iped.engine.graph.*` (`GraphService`, consultas, multicaso, `Neo4jChildLauncher`) | `GraphModel`, `FilterSelectedEdges`, `LoadGraphDatabaseWorker`, layout GraphViz do Kharon (MIT), formatos CSV | T138, T139 |
| Timeline: `IpedChartsPanel` (JFreeChart, jcalendar) | `Canvas` SWT próprio + núcleo `iped.rcp.core.timeline` | `TimelineResults`, `QueryBuilder`, `LoadIndexFields`, `MultiBitmapBookmarks` | contagem por período/evento (doc values), eixo de datas, regras de zoom, consultas de intervalo | T140, T141 |
| BFAC: `BfacDialog` | JFace (T114 (a′)/(b′)) | `BfacApiClient` + DTOs, `BfacConfig`, `FileUploadTask`, `Messages` | `SubmissionWorker` | T114 |
| Galeria/ícones: `SwtImages` (`Graphics2D`) | `SwtImageData` (puro Java) + fronteira `iped.rcp.core.awt` | APIs de imagem do engine (headless) | — | T122 |
| `ProgressWindow` (sonda `GraphicsEnvironment`) | sonda SWT de display | — | — | T123 |
| `UiScale` (`iped-app`) | leitor/gravador próprio | — | formato de `~/.iped/UiScale.txt` | T124 |
| Prompt de contêiner movido (`SelectImagePathWithDialog`) | conforme DS-11 | — | — | T125 |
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
  `LibreOfficeViewer.java` (só no DS-02(a));
- `iped-app/src/main/java/iped/app/ui/`: `ViewerController.java`, `FileProcessor.java`,
  `TextParser.java`, `TextHighlighter.java`, `TextParserListener.java`,
  `HitsTableListener.java`, `viewers/HexSearcherImpl.java`,
  `viewers/AttachmentSearcherImpl.java`, `MessageSelectorImpl.java`, `App.java` (ações dos
  docks de viewer e atalhos);
- `iped-app/src/main/java/iped/app/graph/**` (em especial `GraphModel`,
  `FilterSelectedEdges`, `LoadGraphDatabaseWorker`, `AppGraphAnalytics`, os diálogos e
  `renderers/*`) e `iped-app/src/main/java/iped/app/timelinegraph/**` (em especial
  `IpedChartsPanel`, `IpedDateAxis`, `DateUtil`, `ChartTimePeriodConstraint`,
  `datasets/IpedTimelineDataset`, `popups/*`, `dialog/IntervalDefinitionDialog`);
- `iped-geo/src/main/java/iped/geo/`: `openstreet/MapCanvasOpenStreet.java`,
  `js/GetResultsJSWorker.java`, `kml/GetResultsKMLWorker.java`, `kml/KMLResult.java`,
  `impl/{MapViewer,AppMapPanel,AppMapMarkerEventListener,AppMapSelectionListener,AppMarkerCheckBoxListener,JMapOptionsPane}.java`,
  `AbstractMapCanvas.java`; os recursos (`main.html`, `L.KML.js`, `toolbar.html`, plugins)
  entram sozinhos, mas uma chamada `window.app.*` ou um `{{placeholder}}` novo exige
  mudar o shim (o teste de contrato do T137 acusa);
- `iped-utils/src/main/java/iped/utils/UiUtil.java` (CSS do tema) e `IOUtil.java`
  (política de abertura externa e extensões perigosas);
- `iped-bfac/src/main/java/iped/bfac/SubmissionWorker.java` (se o T114 portar);
- recursos copiados do `iped-app` para os bundles da RCP (T144 e as tarefas que passarem a
  usar ícone legado depois dele): `iped/app/icon/*`, `iped/app/ui/cat/*`,
  `iped/app/ui/{time,timeon,down}.png`, os ícones de chrome do T126 (`pin`, `prev`, `next`,
  `search`, `copy`, `up`) e da galeria do T105 (`video`, `gray-scale`, `blur-image`) e
  `iped/app/graph/*-2x.png` (T139) — o upstream os redesenha (#3070, linha WS-07): mudança
  em qualquer um exige recopiar.
Fluem sem porte: HTML gerado pelos parsers (inclusive `chat.js`/`threema.js` — mas uma
mudança na checagem de user agent exige reconferir o shim), arquivos de visualização e
preview, `ImageUtil` e as classes de parsing.

**Alternatives considered**:
- *Bridge `SWT_AWT`* (R4 original, 2026-06-10) — **superada** pela decisão do usuário;
  o código atual ainda a usa até o T143.
- *`FXCanvas` (javafx-swt)* — rejeitada: JavaFX vetado pelo FR-031.
- *Zest 1.12 / GEF MVC 3.18* — rejeitadas: exigem `org.eclipse.ui`/`org.eclipse.ui.workbench`
  (camada 3.x), incompatível com o produto e4 puro; GEF 5 (`zest.fx`) é JavaFX (R16).
- *Draw2D 3.16* — fallback documentado do grafo (EPL-2.0, +1 bundle; R16).
- *SWTChart 0.14/1.0 e Nebula XYGraph* para a timeline — rejeitadas (R16).
- *Extrair a lógica sem toolkit para o engine/upstream* (ex.: `GraphModel`,
  `MailContentHandler`) — rejeitada agora (exigiria PR no upstream, FR-028); fica como
  possibilidade futura para reduzir o livro-razão.
- *Atualizar a target platform para Eclipse ≥ 4.35* (Edge como padrão, `setText` por
  arquivo, menu de contexto do Edge mapeado) — fora do escopo; risco registrado em R15.

**Riscos**: runtime WebView2 ausente em estações isoladas (DS-03); reentrância do Edge
(`evaluate` dentro de callback trava); limite de 2 MB do `setText` no Edge; CSP e
entrega local (DS-04); WebKitGTK no CI e em distribuições antigas; deriva do upstream
(livro-razão); SWTBot não enxerga desenho de `Canvas` (sondas nas parts); paridade
visual (SC-010, screenshots); XOR indisponível no GTK3/Cocoa; HiDPI; desempenho da
agregação da timeline em ≥ 1 M itens (T056); matemática de fuso horário do legado (DS-07(a)).

**Estimativa** (uma pessoa experiente, com testes): viewers ~35–50 pessoas-semana; mapa
~10–15 pessoas-dia; grafo ~40–55 pessoas-dia; timeline ~6–8 pessoas-semana; infraestrutura,
remoção do bridge, poda e guardas ~3–5 pessoas-semana — **~55–80 pessoas-semana**, a
confirmar depois dos spikes S1–S5 (R15, R17).

**Sequência** (tudo antes do T058; o grafo de dependências é o do `tasks.md`, seção
Dependencies): (1) guarda de toolkit, fronteira headless, sondas e base do pipeline
(T121–T127); (2) Texto e Hex, sem `Browser` (T129, T130), em paralelo com (3) spike S1 +
infraestrutura do `Browser` (T128) — os três dependem só do T126; (4) HTML, chats,
e-mail, metadados e áudio (T131, T133–T135), depois do T128; (5) imagem (T132), depois do
T122 e do T126, em paralelo com (2)–(4); (6) PDF (T136); (7) Office, CAD e referenciado
(T095); (8) mapa (T137), grafo (T138 → T139) e timeline (T140 → T141), paralelizáveis (os
núcleos T138 e T140 podem começar logo depois do T121); (9) suítes sem bridge, remoção,
poda e catraca (T142–T145); (10) passada do inventário (T146). As medições T056/T057 vêm
depois do T145 (o produto do gate).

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
usuário: a divergência DV-12 do [parity-inventory.md](parity-inventory.md), a aprovar no
T058. No produto, a área por caso ainda não é aplicada (defeitos T202 e T203 do
[tasks.md](tasks.md)); recusada a DV-12, o T203 ajusta também esta seção.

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

## R8. Temas: nativo por padrão, escuro seguindo o SO

**Decision**: Default = widgets nativos sem CSS (FR-025). Tema escuro segue o
modo escuro do SO (Windows dark mode / GTK dark variant), com CSS e4 mínimo
apenas para superfícies não-nativas (galeria, statusline). Toggle manual
claro/escuro exposto em preferência (FR-018).

**Atualização (2026-11-30, FR-031)**: o tema do FR-018 vale também para o conteúdo gerado
pela aplicação que o `Browser` do SWT mostra — elementos `.ipedtheme` pelo CSS do
`ViewerTheme` (T128, nos viewers HTML dos T133–T135), HTML de metadados (T131, conforme
o DS-10), páginas de Ajuda (T127, no viewer HTML do T133), cartão do áudio (T134),
cabeçalhos de e-mail/MSG (T135) e moldura do pdf.js (T136, conforme o DS-01) —, e o
conteúdo de evidência é mostrado como está, como na UI atual.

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
`AppMain`/`iped-search-app.jar` são **aposentados no cut-over** (FR-023).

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
em ~1 de 3 subidas, antes de o `Display` SWT existir. A UI de análise hoje sobe
sem splash; a tarefa T104 trata a lacuna (FR-027, PG-13/AN-05).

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
  `HeadlessProgressTest` estão no T154.
- **Tycho-surefire** para testes de bundle (serviços, adaptadores).
- **Harness de paridade headless**: consultas/filtragens executadas via API do
  engine comparando contagens entre baseline (UI atual) e nova UI — itens do
  inventário SC-001 automatizáveis. Hoje a comparação é contra o caminho de busca do
  engine que a UI Swing usa (`IPEDSearcher.multiSearch`), não contra um
  `baseline-counts.csv` capturado do Swing como pede o §17 do inventário: método
  pendente de decisão (I2).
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
  Os textos de licença que faltam entram no T159 (pré-requisito do T058; fecha a parte
  de licenças do Aceite do T090); a guarda automática `ui/plugins` + `Bundle-ClassPath`
  × `ThirdParty.txt` é o T161 (pré-requisito do T059, depois do T144), com uma linha de
  base das lacunas anteriores ao merge que só encolhe, conforme a decisão DS-12, e é
  citada no Aceite do T059 e do T061.
- **Reescrita SWT/JFace-only**: o grafo e a timeline em `Canvas` próprio não acrescentam
  dependência (R16); o layout GraphViz portado do Kharon mantém o aviso MIT (entrada do
  Kharon aplicada, por estar redistribuído hoje no `lib/` e no `iped.rcp.libs`); os ícones
  de nós do grafo trazem atribuições próprias (Open Iconic; CC BY 3.0 para dois deles),
  conferidas no T159. Dependências novas só se aprovadas e no mesmo PR que as introduzir:
  pdf.js 6.5.438 (Apache-2.0, com CMaps, fontes e decoders sob BSD, MIT, GPL com exceção
  de fonte e CC0 — DS-01(a)); núcleo do Leaflet 1.9.4 (BSD-2 — DS-06(a)); Draw2D
  (EPL-2.0) só no fallback do R16; `bined-swt` (Apache-2.0; fora do p2, exigiria
  wrapping como bundle) só se o spike S5 o escolher, com entrada no `ThirdParty.txt`,
  texto em `licenses/` e wrapping no mesmo PR do T130. Os plugins Leaflet já
  redistribuídos no `iped-geo` (markercluster, GeometryUtil, arrowheads, L.KML) ganharam
  entrada. O fragmento SWT do Windows redistribui o `WebView2Loader.dll` (licença do
  tipo BSD da Microsoft) — citado na entrada da Eclipse Platform; o runtime WebView2 não
  é redistribuído na opção (a) do DS-03; nas opções (b) (Fixed Version) e (c)
  (instalador offline do Evergreen) o release passaria a redistribuir binários da
  Microsoft, com entrada no `ThirdParty.txt` e conferência dos termos de redistribuição
  da Microsoft no mesmo PR.
- **CI**: o `rcp.yml` passa a instalar o `libwebkit2gtk-4.1-0` (T128; regra da
  constituição: dependência nativa nova no mesmo PR).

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
no caso definido pelas decisões A1/T057; o WAL permanece como plano B aprovado
(Complexity Tracking) caso a UI real exiba contenção que o spike não capturou.

### Protocolo da medição formal do FR-030 (T056; achado A4)

- **Evidência e perfil**: a evidência e o perfil de produção do caso de referência
  (decisões A1/T057); registrar hardware, SO, versão do release e
  `commitIntervalSeconds` no `perf-report.md`.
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
- A pasta de dados do Edge é `%LOCALAPPDATA%\<AppName>` por padrão
  (`org.eclipse.swt.browser.EdgeDataDir` a troca) — nunca dentro do caso; o WebKitGTK usa o
  `WebKitWebContext` padrão, com cache persistente.
- O WebKitGTK do SWT liga `allow-universal-access-from-file-urls` (`WebKit.java:740-756`).

**R15.1 Criação e degradação** (T128): `BrowserFactory` cria com `SWT.EDGE` no Windows e
`SWT.NONE` no Linux e confere `getBrowserType()` (`edge`/`webkit`); IE ou `SWTError` →
viewer degradado (texto + "abrir externamente" + aviso localizado único sobre o runtime
ausente — VW-10). O produto e o `<argLine>` do SWTBot ganham
`-Dorg.eclipse.swt.browser.DefaultType=edge` (efeito só no Windows). Política de
distribuição do runtime: **DS-03** (pendente) — (a) exigir o WebView2 Evergreen e o
WebKitGTK 4.1 do sistema como pré-requisitos documentados, com o modo degradado
(proposta); (b) distribuir o WebView2 Fixed Version (> 250 MB, via
`org.eclipse.swt.browser.EdgeDir`; não roda de caminho UNC); (c) distribuir o instalador
offline do Evergreen junto do release. (b) e (c) redistribuem binários da Microsoft:
entrada no `ThirdParty.txt` e conferência dos termos de redistribuição da Microsoft no
mesmo PR.

**R15.2 Entrega do conteúdo local** — **DS-04** (pendente): (a) **servidor HTTP de
loopback** no processo da UI (`com.sun.net.httpserver.HttpServer`, alcançável sob OSGi
pelo boot delegation `com.sun.*`, `iped-ui.product:53`), em `127.0.0.1` com porta aleatória
e token aleatório de 128 bits no caminho, só GET/HEAD, `Range`/206, rotas por estampa
(`doc/`, `res/`, `att/`, `item/`, `pdfjs/`), sobe sob demanda e para no fim do workbench
(proposta: mesma origem para o viewer e o PDF, sem limite de 2 MB, sem extrair recursos
de jars); (b) arquivos temporários `file://` + `EdgeArgs=--allow-file-access-from-files`
(afrouxa todo o processo; módulos ES do pdf.js podem falhar); (c) só `setText` (≤ 2 MB;
inviabiliza pdf.js e HTML grande). A página do mapa (~317 KB, recursos embutidos) usa
`setText` em qualquer opção.

**R15.3 Bloqueio de rede do conteúdo de evidência**: o legado bloqueava a rede dos viewers
HTML por `SecurityManager` + `DefaultPolicy` sobre o code source do `HtmlViewer`
(`Configuration.java:226,236`), que **não alcança** motores nativos. Camadas novas
(T128): CSP enviada como cabeçalho HTTP (opção (a) do DS-04) ou `<meta>`; veto em
`LocationListener.changing` de toda navegação fora da origem própria e de fragmentos do
mesmo documento; `OpenWindowListener` com `required=true` sem browser; cabeçalhos
`X-DNS-Prefetch-Control: off`, `Referrer-Policy: no-referrer`, `Cache-Control: no-store`;
opcional (spike): `EdgeArgs=--host-resolver-rules=…`. CSP dos viewers sem JS de página
(HTML simples, Ajuda, metadados): `default-src 'none'; img-src 'self' data:; style-src
'self' 'unsafe-inline' data:; font-src 'self' data:; script-src 'nonce-<n>'; connect-src
swt:; object-src 'none'; frame-src 'none'; form-action 'none'; base-uri 'none'`; dos
viewers com JS (chats, e-mail, MSG, áudio): igual, com `script-src 'self'
'unsafe-inline'` (nonce desligaria os handlers inline e os `javascript:` dos chats). O
`connect-src swt:` é obrigatório no Linux (ponte `BrowserFunction`). O mapa é a exceção:
busca tiles por projeto. **Critério verificável**: nenhuma requisição **originada pela
página** (zero), conferido pelos eventos `securitypolicyviolation` repassados ao teste
(o `PerformanceObserver` não vê o que a CSP bloqueia nem o prefetch de DNS) e pelo log de
requisições da entrega local e do `LocationListener`; o tráfego de fundo do próprio
runtime (SmartScreen, atualização e telemetria do WebView2) não é originado pela página:
o spike S1 o documenta e o desliga por `EdgeArgs` onde for possível.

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
**Shim de teclado** (T128): o Edge não entrega `KeyListener` e os bindings e4 não
disparam com o foco dentro do `Browser`; um `keydown` em captura repassa a uma
`BrowserFunction` de nome simples (`__ipedKey`) os atalhos de janela — `M1+B` (gerenciador
de bookmarks, KB-02), `M1+Q` (File ▸ Exit, ou o blur conforme a decisão do T105), `M1+W`
(cinza, T105) e os demais bindings de janela do `Application.e4xmi` (`:97-99`) —, e o
host executa o comando e4 por `Display.asyncExec`. No legado esses atalhos são globais
(`KeyEventDispatcher`, `App.java:899-929`) e valem com o foco nos viewers (linha KB-07).
Vale para todo viewer com `Browser` e para o mapa.

**R15.6 Shim de user agent dos chats**: `chat.js`/`threema.js`, gravados no HTML dos chats
dos casos existentes, trocam de comportamento por `navigator.userAgent.search("JavaFX")`
(`chat.js:2,18,34,138`): fora do JavaFX a página se comporta como relatório exportado,
**remove as caixas de anexo** e navega para caminhos de evidência. Como o HTML já está nos
casos e os parsers não mudam (FR-028), o shim acrescenta ` JavaFX` ao `userAgent` antes
dos scripts da página (T128/T134).

**R15.7 Página do mapa** (T137): mesma montagem do `MapCanvasOpenStreet.getMainHtml`
(placeholders `{{…}}`, recursos do `iped-geo` lidos por classe-âncora sem toolkit), shim
`window.app` com os 8 métodos chamados pelas páginas + `getMap().fireChangeTileServer()`,
override de `alert`, menu de contexto e teclas de recarga suprimidos, sinal de pronto no
`load`, fila de comandos Java → JS só com `execute` e literais em JSON. **Sem** o script
`ipedgoogletile:` do legado (`MapCanvasOpenStreet.java:259`): o Edge e o WebKitGTK
decodificam WebP e buscam tiles pela própria pilha — o T117 fica sem objeto. O núcleo do
Leaflet e o CSS do markercluster vêm do CDN unpkg no legado (`main.html:6,16,22-23`):
offline o mapa fica em branco (MP-12); embutir é o **DS-06(a)**. Scripts do Google sempre
carregados no legado (`MapCanvasOpenStreet.java:260-261`) — carregar sob demanda é o
**DS-06(b)**; mapa escuro (`applyDarkTheme`) é o **DS-06(c)** (padrão: claro, paridade);
pasta de dados/cache persistente dos tiles é o **DS-06(d)** (vale para todo `Browser`:
proposta `~/.iped/webview/` com limpeza opcional); corrigir os defeitos legados D-1..D-5,
D-8 e D-9 do mapa (marcadores de multi-localização somem após recarregar, destaque por
faixa, primeira exibição ignora filtros, chave nova do Google ignorada até reconstruir,
rótulo de ordenação `none`/atrasado, KML no charset padrão, feição GeoJSON que fica) é o
**DS-06(e)** (padrão até a decisão: paridade). Fora do DS-06(e): o **D-6** (exceção benigna
do `applyLightTheme` na inicialização) vai ao log em DEBUG; o **D-7** (strings da evidência
executadas como código — o rótulo de ordenação entra em `innerHTML`, `main.html:189`, e o
`geo:featureString` é concatenado como código, `MapCanvasOpenStreet.java:645`; URLs entre
aspas simples, `:263,556`) é corrigido como endurecimento e não como paridade (divergência
DV-23 do inventário, a aprovar no T058): o
rótulo é escapado para HTML antes do `innerHTML`, o `geo:featureString` vai como string
JSON a `JSON.parse` e todo literal Java → JS é codificado em JSON (a página do mapa é a
única com acesso à rede e com as `BrowserFunction`s `__ipedMap*`). O shim de teclado do
T128 vale também nela.

**R15.8 PDF** — **DS-01** (pendente): (a) pdf.js 6.5.438 (*legacy build*, Apache-2.0,
~10,7 MB sem `*.map` nem o PDF de exemplo; exige motor de classe Chrome 125+/Safari 18 —
WebView2 Evergreen e WebKitGTK 2.50+ atendem) pela entrega local, com
`isEvalSupported:false` (CVE-2024-4367), `enableScripting:false`, editor de anotações
desligado, download/abrir ocultos (Salvar cópia em Java), raster PDFBox da primeira página
como modo degradado (proposta); (b) raster PDFBox (`BufferedImage` headless na fronteira)
num `Canvas` com seleção, sumário, miniaturas e impressão próprios.

**R15.9 Office** — **DS-02** (pendente; reformula a decisão LibreOffice do T095): (a)
embutir o LibreOffice num `Composite` SWT via UNO `XToolkit2.createSystemChild` (Win32/X11;
sem Wayland); (b) converter com LibreOffice headless (`soffice --headless --convert-to
pdf|html`, perfil isolado, ajustes do `DocThumbTask`) e mostrar no viewer de PDF ou de HTML
(proposta; divergências: renderização estática, latência); (c) sem pré-visualização Office.

**R15.10 Menu de contexto do Edge** — **DS-05** (pendente): (a) suprimir o menu padrão
(Voltar/Recarregar/Inspecionar/Salvar como) nos viewers de evidência via shim e aceitar o
F12/DevTools, que o SWT 4.32 não bloqueia (proposta); (b) manter o padrão.

**R15.11 Spikes** antes de fechar as estimativas: **S1** (Edge + WebKitGTK: CSP bloqueia
rede e prefetch; `execute`/`evaluate`/`BrowserFunction` sob CSP, inclusive o XHR `swt:` no
GTK; shim de user agent antes dos scripts inline; veto e pop-ups; momento do `completed`;
memória de 3 instâncias; shim de teclado com o foco no `Browser`, no Edge e no WebKitGTK;
tráfego de fundo do runtime — SmartScreen, atualização, telemetria — documentado e, onde
possível, desligado por `EdgeArgs`; SWTBot sob Xvfb); **S2**
(pdf.js pela entrega local: `find` multi-termo com `entireWord`, contagens, impressão nos
dois motores, supressão de download, locales pt-BR/es/de/fr/it, tema escuro, cópia da página,
PDF de 500 MB por `Range`); **S3** (conversão LibreOffice: latência fria/quente, fidelidade
Calc→HTML com todas as planilhas, matar processo e limpar; Windows com LO extraído, Linux com
LO do sistema).

**Alternatives considered**: hospedar o `WebView` JavaFX (vetado); IE/MSHTML (não roda
`L.KML.js` nem pdf.js); motor embutido de terceiros (JxBrowser, CEF) — licença e tamanho,
sem ganho sobre WebView2/WebKitGTK.

## R16. Desenho nativo: grafo e timeline (decisão SWT/JFace-only)

**Decision (de projeto; o usuário pode corrigir — linha PRJ-1 de "Decisões pendentes do
usuário" do `tasks.md`)**: `Canvas` SWT próprio sobre núcleos sem toolkit em
`iped.rcp.core.graph` e `iped.rcp.core.timeline`, testáveis pelo harness headless;
nenhuma biblioteca nova.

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

**Timeline** (T140/T141): nada de `iped.app.timelinegraph` é chamável — tudo estende
JFreeChart/Swing ou alcança `App.get()`, e o `App` é um `JFrame` que lança sob headless.
Comportamento a reproduzir: o gráfico conta itens **distintos** por (período, evento) do
**resultado corrente menos os filtros da própria timeline** (`IpedTimelineDataset.java:162,333-345`);
o bridge atual conta o caso inteiro (`CaseSearcherFilter.java:70-77,111-118,189-193,205-209`),
não chega ao "limpar tudo" e mantém o cache do primeiro caso. Agregação nova por doc values
de cada campo de evento, em Job com `SourceSnapshot`, **sem gravar no caso** (tira a
timeline do I1; o `timecache` legado nunca é lido). Divisão só por bookmark: a por categoria
é inalcançável no legado (`SeriesAxisPopupMenu.java:38-50`). Defeitos de tempo do legado
(**DS-07(a)**): offset bruto sem horário de verão, horas corrompidas a leste de UTC
(`DateUtil.java:82-85`), troca de fuso que só re-rotula, consultas de intervalo 1 h fora no
horário de verão; proposta: corrigir com `java.time` e registrar como divergência
(correção), comparando com o Swing só num fuso sem DST e com um oráculo de força bruta.
Demais decisões da timeline: **DS-07(b)–(k)** (limites de filtrar/destacar antes/depois —
1970 e `Long.MAX_VALUE` — e o rótulo da data em `dd/MM/YYYY`, com o ano da semana,
`PlotPopupMenu.java:22,35-99`; escopo de
"itens no intervalo"; janela de 1 dia do destacar; alternância do marcar; bug de 12 h do
diálogo; cache persistido opcional fora do caso; destino das costuras e correções do fork
em `iped-app/timelinegraph` depois da reescrita; menus também no clique esquerdo; legenda em
`Table` vertical; resíduo do T081 — auto-ordenação por `timeStamp` e desligar no "limpar
tudo").

**Bibliotecas avaliadas**:

| Opção | Disponibilidade (2024-06) | Bloqueio | Veredito |
|---|---|---|---|
| Draw2D 3.16.0 (GEF Classic 3.20) | no train pinado; requer só `org.eclipse.swt`; EPL-2.0; sem AWT | ainda exige pan, retângulo com fallback para arestas, agregação e rótulos próprios | **fallback do grafo** (+1 bundle, entrada no `ThirdParty.txt`) |
| Zest core 1.12 / GEF MVC 3.18 | no train | exigem `org.eclipse.ui`/`org.eclipse.ui.workbench` (3.x) | rejeitado (e4 puro) |
| Zest core 1.19 (GEF Classic 3.29) | repositório próprio | `org.eclipse.ui` opcional; compatibilidade com o 4.32 não verificada | só com spike |
| GEF 5 (`zest.fx`) | — | JavaFX | vetado |
| SWTChart 0.14 (no train) / 1.0 | core só com SWT; EPL-2.0; sem AWT | sem eixo de datas alinhado ao calendário, sem barras empilhadas por período, um gráfico por `Chart`; extensões 1.1 exigem `org.eclipse.ui` | rejeitado (fallback só para eixos, se um spike de 1 dia mostrar ticks aceitáveis) |
| Nebula XYGraph 3.1.1 | Nebula 3.1.1; requer Draw2D | sem barras empilhadas; toolbar não localizada | rejeitado |
| `Canvas` próprio | — | mais código (~3–4k linhas cada, com testes); cuidados de plataforma | **escolhido** |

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
`NearLiveProcessingTest.java:120` passa ao processamento (suprime o splash no teste)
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

**Imagem** (T132): `Canvas` com buffer duplo e decodificação pela fronteira
`iped.rcp.core.awt` (cadeia do `ImageViewer`: subamostragem, ImageMagick, miniatura EXIF,
TwelveMonkeys). O `ImageLoader` do SWT não basta (sem WebP, PSD, JBIG2, CMYK, ImageMagick nem
subamostragem na decodificação), mas decodifica as miniaturas JPEG do índice sem AWT.

---

## Resumo dos NEEDS CLARIFICATION resolvidos

| Item do Technical Context | Resolução |
|---|---|
| Versão da plataforma RCP | R1 — e4 puro, train corrente (≥ 4.32, Java 21) |
| Sistema de build | R2 — Tycho 4.x, reactor dedicado por perfil |
| Convivência OSGi × engine não-OSGi | R3 — bundle wrapper único |
| Destino dos viewers Swing/JavaFX/LibreOffice, do mapa, do grafo e da timeline | R4 — **somente SWT/JFace** (decisão do usuário, 2026-11-30): reescrita em `iped-rcp/` planejada (T121–T146), bridge a remover no T143 |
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
| Conteúdo web na UI (HTML, e-mail, chats, mapa, PDF) | R15 — `Browser` do SWT (Edge/WebKitGTK), entrega local (DS-04), CSP, veto de navegação e shims |
| Grafo e timeline nativos | R16 — `Canvas` SWT próprio sobre núcleos sem toolkit |
| Garantia do FR-031 | R17 — varredura de bytecode + JVM headless + sonda de runtime |
