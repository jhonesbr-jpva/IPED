# Inventário de Paridade Funcional — Migração da GUI para Eclipse RCP

**Feature**: `004-rcp-gui-migration` | **Tarefa**: T005 | **Gate**: SC-001 (T058)

**Baseline**: UI Swing do fork no commit `514485a9d` (master no início da
feature), versão `4.4.0-SNAPSHOT`. **Congelado em 2026-06-10.**

**Regras** (Clarifications 2026-06-10):
- Alterações neste inventário só por **re-baseline em marco** (registrar no log
  ao final) ou correção de erro material de extração (registrar igualmente).
- `Status`: `pendente` → `paridade` | `divergência justificada` (com link para a
  justificativa). O gate T058 exige 0 itens `pendente`.
- `Evidência`: `SWTBot` | `harness` | `manual` (checklist com screenshots).
  Itens `manual` são verificados em **Windows e Linux**.

> **Re-baseline pendente (merge upstream 2026-11)**: o fork está 745 commits
> atrás do `upstream/master` (`7af4f001a`; base de merge `ff8a22d31`, de
> 2026-05-20). Desde a base, o upstream mudou 32 arquivos da UI Swing
> (`iped-app/src/main/java/iped/app/{ui,graph,timelinegraph}`: 5 novos, 27
> alterados) e 17 de `iped-viewers`/`iped-geo`, que os bridges herdam. O
> baseline `514485a9d` só volta a representar a UI atual quando o **T090**
> ([tasks.md](tasks.md), merge + re-baseline controlado) classificar cada
> mudança do upstream numa de quatro classes e registrar a entrada
> correspondente no log de re-baseline: `port` (linha nova `pendente` + tarefa);
> `herdada` (efeito visível que o código bridgeado já traz: linha em `paridade`
> depois de conferência pontual na RCP, evidência "herdado pelo código
> bridgeado"); `divergência justificada` (linha + aprovação); `sem efeito
> visível` (sem linha; só listada no log de re-baseline). As linhas novas da
> revisão de 2026-11-28 (VW-11..VW-14, MD-05, MD-06, TB-07, PG-12, PG-13, GR-03,
> GR-04, TL-03, MP-02) citam o legado pré-merge e são revalidadas no mesmo T090.

## 1. Busca (FR-006)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| BU-01 | Sintaxe de consulta atual aceita integralmente (mesmos resultados por consulta) | `QueryComboBox`, `UICaseSearcherFilter` | **paridade** (2026-06-11) | harness (T015 verde — contagens idênticas p/ conjunto congelado de consultas) |
| BU-02 | Histórico de consultas da sessão/persistido | `QueryComboBox` | **paridade** (2026-06-11) | SWTBot (T014 verde no produto — histórico contém a consulta executada; persistência em prefs do workspace) |
| BU-03 | Busca disparada por Enter e por botão; indicador de execução; cancelável | `App` toolbar | pendente | SWTBot |
| BU-04 | Contagem de itens retornados exibida (status bar) | `App` status | pendente | SWTBot |

## 2. Tabela de resultados (FR-007)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| TB-01 | Ordenação por qualquer coluna, asc/desc, fora da UI thread | `ResultTableModel`, `parallelsorter` | **paridade** (2026-06-11) | SWTBot (T014 — clique no header reordena, verificado ordenado) + harness (T015 — conjunto preservado, asc/desc determinístico; nota: descendente = inverso exato, ver log) |
| TB-02 | Seleção múltipla (Ctrl/Shift) propagada a viewers/painéis | `ResultTableListener` | pendente | SWTBot |
| TB-03 | Checkbox de marcação por item + marcar seleção (Espaço) | `App.java:1717` (VK_SPACE) | pendente | SWTBot |
| TB-04 | Colunas visíveis/ordem/largura configuráveis e persistidas | `ColumnsManager` | pendente | SWTBot (T018) |
| TB-05 | Renderização especial (ícones por tipo, realce de hits, cores de bookmark) | renderers em `ui/` | pendente (lacuna T110 — a tabela RCP só mostra texto) | manual |
| TB-06 | Rolagem fluida com milhões de linhas (virtual) | `HitsTable` | pendente | harness/smoke (T056) |
| TB-07 | Diálogo de colunas agrupado como o legado (grupos `ColumnsManager.{Basic,HashDB,Advanced,Common,Communication,Audio,Image,Video,PDF,Office,HTML,Regex,Language,NamedEntity,PeerToPeer,UFED,WindowsEvt,Yara,Other,All}`, com os campos do caso; o grupo YARA lista os `yara:*`) | `ColumnsManager.groupNames`/`updateDinamicFields` (`ColumnsManager.java:53-64,274-380`), `ColumnsSelectUI` | pendente (lacuna T097 — `ResultColumns.availableFields` é lista plana) | harness + SWTBot (T097) |

## 3. Tabelas auxiliares (FR-007)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| TA-01 | Aba de subitens do item selecionado | `subItemTable` | pendente | SWTBot (T019) |
| TA-02 | Aba do item pai | `parentItemTable` | pendente | SWTBot |
| TA-03 | Aba de duplicatas (por hash) | `duplicatesTable` | pendente | SWTBot |
| TA-04 | Abas de referências / referenciado-por | `referencesTable`, `referencedByTable` | pendente | SWTBot |

## 4. Galeria (FR-008)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| GA-01 | Miniaturas de imagens com carregamento incremental | `GalleryTable`, `GalleryModel` | **paridade** (2026-06-12) | SWTBot (T024 verde — galeria virtual espelha o resultado ativo; pipeline de decode 1:1 do `GalleryModel`) |
| GA-02 | Miniaturas de vídeo (frames múltiplos no hover/tile) | `GalleryModel` | pendente (lacuna T105 — `GalleryThumbProvider.setUseVideoThumbsInGallery` sem toggle na UI) | manual |
| GA-03 | Tamanho de célula ajustável (zoom da galeria) | `GalleryTable` | pendente | SWTBot |
| GA-04 | Seleção/marcação sincronizadas com a tabela; atalhos próprios | `GalleryTable` (getKeyStroke) | pendente (lacuna T106) | SWTBot (parcial: galeria→seleção implementado; tabela→galeria, checkbox e atalhos pendentes) |
| GA-05 | Rolagem responsiva com ≥ 100 mil imagens (SC-004) | `GalleryModel` cache | pendente | smoke (T056) (parcial: T024 rola 502k itens virtuais sem bloquear a UI thread > 1 s) |

## 5. Árvores de navegação (FR-009)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| AR-01 | Árvore de evidências/filesystem (lazy), filtro por subárvore | `TreeViewModel`, `TreeListener` | pendente | SWTBot (T027) (implementado — queries/filtros 1:1; sem teste SWTBot dedicado ainda) |
| AR-02 | Árvore de categorias com contagens, seleção múltipla combinável | `CategoryTreeModel` | **paridade** (2026-06-12) | SWTBot (T024 — seleção no produto filtra à contagem do label) + harness (T025 — contagem == árvore == composição legada) |
| AR-03 | Árvore de bookmarks (cores, contagens) | `BookmarksTreeModel` | pendente (cores: lacuna T110) | SWTBot (parcial: filtro de seleção validado no harness T025; contagens no label; cores pendentes) |
| AR-04 | Árvore de filtros de IA | `AIFiltersTreeListener`, `AIFiltersConfig.json` | pendente | SWTBot (implementado — porte do `AIFiltersLoader`; sem evidência dedicada) |

## 6. Metadados / facetas (FR-010)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| MD-01 | Agregação de valores por campo (contagens ordenáveis) | `MetadataSearch`, `ValueCount` | **paridade** (2026-06-12) | harness (T025 — contentType particiona o resultado; cada valor == query legada `field:"valor"`) |
| MD-02 | Faixas numéricas e monetárias | `RangeCount`, `MoneyCount` | **paridade** (2026-06-12) | harness (T025 — ranges de `size` == queries `[min TO max]`; `MoneyCount` portado 1:1, sem leg específica — caso sem `regex:MONEY`) |
| MD-03 | Filtrar por valores selecionados (combinável) | `ValueCountQueryFilter` | **paridade** (2026-06-12) | harness (T025 — `ValueCountFilter`/`getIdsWithOrd` com o mesmo aggregator dos counts; valores e ranges) |
| MD-04 | Painel de metadados do item selecionado | `metadataPanel` | pendente | SWTBot |
| MD-05 | Valores selecionados de facetas de valor literal (`Regex:*`, NER, `yara:match:*`) entram nos termos e na consulta de realce (Texto e Ocorrências), somados aos termos da query | `MetadataPanel.getHighlightTerms`/`getHighlightQuery` (`MetadataPanel.java:419-447,449`), `UICaseSearchFilterListener.saveHighlightTerms` (`UICaseSearchFilterListener.java:75-89`) | pendente (lacuna T096 — RCP realça só a query, `SearchService.getHighlightTerms`) | harness + SWTBot/manual (T096) |
| MD-06 | Painel de facetas com grupos de propriedades, escala sem faixas/linear/log para campos numéricos e ordenação por contagem ou alfabética | `MetadataPanel` (`MetadataPanel.java:89-125,288-289`) | pendente (lacuna T109 — `MetadataPanelPart` só tem campo + Update/Filtrar/Limpar; registrado na passada US2) | harness + SWTBot (T109) |

## 7. Filtros e similaridade (FR-013/016)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| FI-01 | Combinação E/OU/NÃO de filtros ativos | `FilterManager`, `filterdecisiontree` | **paridade** (2026-06-12) | harness (T025 — OR/AND/NOT/árvore mista (leaf de result-set) == álgebra de conjuntos; avaliação por bitsets como o `CombinedFilterer`) |
| FI-02 | Filtros salvos: criar, aplicar, persistir no formato atual | `FiltersPanel` | pendente | SWTBot + harness (parcial: harness T025 carrega/compõe o formato atual; perna SWTBot do diálogo pendente) |
| FI-03 | Filtros default pré-instalados | `conf/DefaultFilters.txt` | **paridade** (2026-06-12) | harness (T025 — DefaultFilters.txt do caso carregado, OBSOLETE removido, expressões compostas == baseline) |
| FI-04 | Filtro de duplicatas | `DuplicatesFilterer` | **paridade** (2026-06-12) | harness (T025 — porte do `DynamicDuplicateFilter`) + SWTBot (T024 — toggle no produto combinado com categoria) |
| SI-01 | Busca por imagens similares (a partir de item/arquivo externo) | `SimilarImagesFilterer` | pendente ("arquivo externo": lacuna T107) | harness (T025) (leg implementada e guardada por capacidade: skip no caso de referência sem `imageSimilarity`; rodar contra caso com a task habilitada; "arquivo externo" pendente) |
| SI-02 | Busca por faces similares | `SimilarFacesSearchFilterer` | pendente (a partir de arquivo externo: lacuna T107, depende do JEP/Python no launcher) | harness (leg implementada e guardada: skip sem `face_encodings` no caso) |
| SI-03 | Busca por documentos similares | `SimilarDocumentFilterer` | **paridade** (2026-06-12) | harness (T025 — query do `SimilarDocumentSearch` (70%) composta == baseline) |

## 8. Viewers de conteúdo (FR-011)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| VW-01 | Texto extraído com realce e navegação entre ocorrências (atalhos Q/W = anterior/próxima) + lista de ocorrências (`App.Hits`) | `TextViewer`, `App.java:891/898`, `HitsTable`/`hitsDock` | **paridade** — exibição (`RcpTextViewer`, T083) + **realce** dos termos da busca (amarelo/laranja) + navegação prev/next (botões `< >`, T087) + **aba Ocorrências** clicável (`HitsViewerPart`, T088). Pendente: realce Lucene-fragment fiel (match literal por ora) e trim de linhas em branco | SWTBot (T020); verificado manual pelo usuário (Windows) |
| VW-02 | Hex com busca | `HexSearcherImpl` | **paridade** — exibição + busca (`HexViewerPart`+`RcpHexSearcher`, T083) | manual (usuário, Windows) |
| VW-03 | Imagens (zoom/rotação/cópia) | viewers impl | pendente | manual |
| VW-04 | Áudio/vídeo (player embutido) | viewers impl (JavaFX/MPlayer) | pendente (lacuna T095 — `AudioViewer` não registrado na Pré-visualização) | manual |
| VW-05 | HTML/e-mail (renderização segura, anexos clicáveis) | `HtmlLinkViewer` (JFXPanel) | pendente (lacuna T095 — `HtmlLinkViewer` e `MsgViewer` não registrados) | manual |
| VW-06 | Documentos Office (LibreOffice embutido) | NOA/nativeview | pendente (lacuna T095 — `LibreOfficeViewer` não registrado; as classes UNO já resolvem pelas cópias embutidas no `iped.rcp.libs`, mas o launcher não define `IOfficeApplication.NOA_NATIVE_LIB_PATH` nem acrescenta os jars da instalação do LibreOffice, como faz o `Bootstrap.fillClassPathWithLibreOfficeJars`) | manual |
| VW-07 | PDF | IcePDF/PDFBox viewer | pendente | manual |
| VW-08 | CAD e demais formatos especiais | CaffViewer etc. | pendente (lacuna T095 — `CADViewer` e `ReferencedFileViewer` não registrados) | manual |
| VW-09 | Troca automática de viewer por tipo; aba de metadados do viewer | `ViewerController`/`MultiViewer` | parcial — aba **Metadados** standalone ✅ (`MetadataViewerPart`, T083); 4 abas de topo (Pré-vis/Texto/Metadados/Hex) substituem os 4 dockables legados. **Auto-switch de aba por tipo removido de propósito** (renderiza a aba visível, como os dockables legados) | SWTBot; manual (usuário, Windows) |
| VW-10 | Degradação graciosa com ferramenta externa ausente | `ViewerController` | pendente | manual |
| VW-11 | Pré-visualização usa o arquivo de visualização/preview gerado no processamento (`viewItem`, tipo detectado pelo Tika); Texto/Metadados/Hex usam o item original | `FileProcessor.java:167-171`, `ViewerController.loadInViewer`/`updateViewType` (`ViewerController.java:333-375`) | pendente (lacuna T094 — a RCP sempre carrega o item bruto) | harness + manual (T094) |
| VW-12 | Realce das faces similares na imagem após busca por faces similares | `FileProcessor.java:178-183` (`ImageViewer.HIGHLIGHT_LOCATION`) | pendente (lacuna T094) | manual (caso com `face_encodings`) |
| VW-13 | Carga do conteúdo nos viewers fora da EDT (o conteúdo bridgeado não congela durante a carga) | `FileProcessor` (`CancelableWorker`, `FileProcessor.java:118-143,185`) | pendente (lacuna T092 — `AbstractBridgedViewerPart.renderNow` carrega na EDT) | SWTBot (sonda de latência da EDT) + manual |
| VW-14 | Toolkit JavaFX sobrevive a fechar/reabrir parts FX em qualquer ordem (mapa, HTML, metadados) | `HtmlViewer.java:102` (`Platform.setImplicitExit(false)`), executado na subida da UI Swing, quando o `ViewerController` (`App.java:654`) constrói todos os viewers — a primeira vez nos `HtmlViewer` internos do `MetadataViewer` (`ViewerController.java:91`, `MetadataViewer.java:79-81`) | pendente (lacuna T093) | SWTBot + log |

## 9. Views especializadas (FR-012)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| MP-01 | Mapa com itens georreferenciados; seleção bidirecional | `MapViewer` (iped-geo) | paridade (plumbing) | SWTBot (T033); clique de marker = manual |
| MP-02 | Viewers de result set configuráveis por `conf/ResultSetViewersConf.xml` (classes `ResultSetViewer` carregadas por nome — no release, `MapViewer` e `IpedChartsPanel` —, inclusive de terceiros; tirar uma classe do XML esconde a view) | `XMLResultSetViewerConfiguration` (`XMLResultSetViewerConfiguration.java:61-74`), lido só pelo `App` (`App.java:1061-1076,1265-1272`) | pendente (lacuna T111 — sem leitor na RCP: `MapPart`/`TimelinePart` fixos; port ou divergência justificada, Princípio I) | manual / SWTBot (T111) |
| GR-01 | Grafo: expansão de nós, busca de caminhos, layouts | `AppGraphAnalytics` + GraphViz | pendente (desbloqueado no T082 — hook `iped.neo4j.lib.dir` aponta o `lib/neo4j/` do caso; falta a evidência manual) | manual |
| GR-02 | Grafo: exportar imagem e links | `ExportImageAction`, `ExportLinksAction` | pendente (idem GR-01) | manual |
| GR-03 | Grafo: "mostrar evidência" de um nó carrega o item nos viewers | `AppGraphAnalytics.openEvidence` → `ShowEvidenceNodeWorker` (`ShowEvidenceNodeWorker.java:49-54`, via `FileProcessor`) | pendente (lacuna T099 — degrada com erro logado sem o `App` completo) | manual |
| GR-04 | Grafo: seleção de arestas filtra a tabela de resultados | `FilterSelectedEdges` (registrado como filterer em `App.java:848`) | pendente (lacuna T099 — achado de 2026-11-28 por leitura do código: `updateResults` chama `App.get().setGraphDefaultColor`/`getAppListener()`, nulos no RCP) | manual + harness |
| TL-01 | Timeline: zoom, pan, granularidade temporal | `IpedChartsPanel` | pendente | manual |
| TL-02 | Timeline: seleção de intervalo filtra a tabela | `IpedTimelineMouseWheelHandler` etc. | paridade (plumbing) | SWTBot (T033); gesto de drag = manual |
| TL-03 | Timeline: uma série por bookmark/categoria selecionado ("dividir por") | `IpedChartsPanel.createDataSets` (`IpedChartsPanel.java:394-411`) + `App.getSelectedBookmarks/getSelectedCategories` (`App.java:1690-1703`) | pendente (lacuna T100 — `RcpLegacyProviders` devolve seleção vazia) | harness + manual |

## 10. Bookmarks (FR-005/014)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| BM-01 | Criar/renomear/excluir bookmark; atalho B abre gerenciador | `BookmarksManager`, `App.java:905` | pendente | SWTBot (T014) |
| BM-02 | Cor e comentário por bookmark | `BookmarksManager` | pendente | SWTBot |
| BM-03 | Adicionar/remover seleção e itens marcados (checked) a bookmark | `BookmarksController` | pendente | SWTBot |
| BM-04 | União de bookmarks | `BookmarksManager` | pendente | SWTBot |
| BM-05 | Persistência no caso, formato atual, gravação assíncrona segura | `Bookmarks.saveState`/`SaveStateThread` | **paridade** (2026-06-11) | harness (T064 verde — incl. bookmark 100k itens/BitmapBookmarks e escrita concorrente) |

## 11. Exportação e relatório (FR-015)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| EX-01 | Exportar itens selecionados/marcados (arquivos + propriedades) | `ExportFiles*` | pendente | harness (saídas idênticas) |
| EX-02 | Exportar árvore de pastas / manter estrutura | export actions | pendente | manual |
| EX-03 | Wizard de relatório HTML (seleção de bookmarks, propriedades, thumbs) | `ReportDialog` | pendente | SWTBot (T023) + manual |
| EX-04 | Copiar propriedades/células para a área de transferência | `MenuClass` | pendente | manual |

## 12. Atalhos de teclado (FR-021 — mapa completo em T046/keybindings-map.md)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| KB-01 | Ctrl+Q/Ctrl+W: toggle de blur/grayscale da galeria (correção factual 2026-06-12: a descrição original "ocorrência anterior/próxima" não corresponde ao código em `App.java:891/898` — `toggleGlobalBlurFilter`/`toggleGlobalGrayScale`) | `App.java:891/898` | pendente (lacuna T105; conflito: na RCP `M1+Q` hoje é File ▸ Exit, `Application.e4xmi:91`) | manual (depende do blur/gray da galeria — pendência T026) |
| KB-02 | Ctrl+B: gerenciador de bookmarks | `App.java:905` | paridade | comando+binding e4 `M1+B` (T046); mesmo diálogo do menu de contexto, seleção da chave compartilhada; verificação manual por SO no T058 |
| KB-03 | Espaço: marcar/desmarcar (tabela e galeria) | `App.java:1717`, `GalleryTable` | paridade (tabela) / pendente (galeria: lacuna T106) | `ResultsTablePart.onKeyDown`+`CheckActions.toggleChecked` (semântica primeira-linha verbatim; space nativo de linha única suprimido); galeria depende do checkbox de célula (pendência T026) |
| KB-04 | Atalhos do gerenciador de bookmarks (atribuição rápida) | `BookmarksManager` | pendente (lacuna T108) | manual — entra com a iteração de paridade do gerenciador (BM-*) |
| KB-05 | Demais bindings extraídos em T046: Ctrl/Alt+R/P/F/D (check+relacionados, queries 1:1 via `RelatedItemsQueries`), Ctrl+C (cópia — divergência célula→linha justificada: `FULL_SELECTION` SWT não tem foco de célula), type-to-find nativo | `ResultTableListener`, `MenuClass` | paridade (com 1 divergência justificada) | `keybindings-map.md` (mapa completo); queries compartilhadas com as abas auxiliares (T019) |

## 13. Workspace, temas e escala (FR-017/018/019)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| WS-01 | Rearranjo de abas/painéis por arrastar; maximizar/restaurar | DockingFrames | paridade | addons e4 DnD/MinMax (T011); exercício manual no smoke visual (T058) |
| WS-02 | Layout persistido por usuário e restaurado | `PanelsLayout` | paridade (com divergência justificada) | `WorkspaceLocationResolver` (T043) + e4 `workbench.xmi`; divergência justificada: estado em `~/.iped/ui-workspaces/<case-id>/` em vez de dentro do caso (R5 — corrige mídia somente leitura, Princípio IV); reset automático de estado corrompido/incompatível (`layout.version`); evidência: `WorkspacePersistenceTest` (T042) |
| WS-03 | Temas claro/escuro consistentes | `ThemeManager` (legado: nativo Swing) | paridade (superset) | T044: nativo por padrão (FR-025), escuro segue o SO + toggle manual `View → Theme` (`~/.iped/UiTheme.txt`); CSS mínimo só no dark; troca em runtime aplica CSS e avisa restart p/ chrome nativo; inspeção visual AN-06 (T058) |
| WS-04 | Escala de UI (uiScale/HiDPI) | `UiScale` (`~/.iped/UiScale.txt`) | paridade | T045: mesmo arquivo/formato do legado; SWT via `swt.autoScale` (activator early SL4), AWT bridgeado via `UiScale.loadUserSetting`; diálogo `View → UI Scale...` (chave legada `MenuListener.UiScaleDialog`); nota: tasks.md citava `LocalConfig`, mas o legado lê `~/.iped/UiScale.txt` — paridade mantida com a fonte real; verificação multi-monitor manual (T058) |
| WS-05 | Locale da UI segue `iped-locale` com fallback EN | `iped-app.properties` (6 locales) | paridade | T009 (adaptador) + T047 (varredura: 142 chaves adicionadas, PT-BR/EN 100%, de/es/fr/it completos p/ chaves novas); labels de parts/menus do modelo e4 localizados em runtime (catálogos centrais, R7); teste anti-`!key!` em `WorkspacePersistenceTest.noRawI18nKeysOnWorkbenchSurfaces` (SC-006) |

## 14. Progresso do processamento (FR-026 — contrato progress-ui-events)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| PG-01 | Progresso global (%, itens processados/total) | `ProgressFrame` | **paridade (porte 1:1)** (2026-06-12) | smoke real T038 + inspeção visual no T058 (AN-04) |
| PG-02 | Progresso e status por evidência | `ProgressFrame` | **paridade (porte 1:1)** (2026-06-12) | smoke real T038 (mensagem/decodingDir + tabela de workers) + manual T058 |
| PG-03 | Taxa (GB/h, itens/s) + gráfico de throughput | `ProgressFrame` | **paridade (porte 1:1 + adições)** (2026-06-12) | GB/h média/atual = fórmulas verbatim; items/s e sparkline são ADIÇÕES do contrato (legado não tinha) |
| PG-04 | Tasks ativas por worker / fase corrente | `ProgressFrame` | **paridade (porte 1:1)** (2026-06-12) | tabelas de tasks/parsers/workers com shading pct idêntico; manual T058 |
| PG-05 | Contadores (encontrados, processados, carved, subitens, erros) | `ProgressFrame` | **paridade (porte 1:1)** (2026-06-12) | 18 linhas de stats + ambiente, mesmas fontes (`Statistics`/`BaseCarveTask`/`ExportFileTask`/`StandardParser`) |
| PG-06 | Erros/alertas não-fatais consultáveis sem interromper | `ProgressFrame` | **paridade (porte 1:1)** (2026-06-12) | contadores ParsingErrors/ReadErrors/Timeouts + log (como hoje — o legado também não tem lista própria) |
| PG-07 | ETA | `ProgressFrame` | **paridade (porte 1:1)** (2026-06-12) | mesma fórmula max(volume,itens); smoke real exibiu "Finish in" |
| PG-08 | Pausar/continuar; abortar com confirmação | `ProgressFrame` | **divergência justificada** (2026-06-12) | pause/continue = toggle legado verbatim; ABORTAR virou botão explícito com confirmação e FECHAR a janela deixou de abortar (exigência do contrato progress-ui-events; legado abortava no fechar) |
| PG-09 | Abrir análise (durante = quase-ao-vivo FR-029; ou ao final) | `ProgressFrame`/`AppMain` | **paridade (plumbing)** (2026-06-12) | T040: botão lança o produto e4 como processo separado; T063: `CommitMonitor`+`reloadSources` com `NearLiveReloadTest` verde; validação ponta-a-ponta (produto aberto DURANTE processamento real) fica com T056/T057 |
| PG-10 | `--nogui` → saída de console idêntica | `ProgressConsole` | **paridade** (2026-06-12) | código intacto + smoke real no release (console legado, exit 0) + harness T037 |
| PG-11 | Fallback automático sem display | novo (contrato) | **paridade** (2026-06-12) | harness T037 (matriz do chooser + janela recusa headless); perna real sem display = CI Linux/Xvfb |
| PG-12 | Janela SWT empacotada no release (`ui/progress/`) e carregada sem variável de ambiente | novo (contrato) — no legado o `ProgressFrame` está sempre presente | pendente (lacuna T098 — nenhum pom popula `ui/progress/`; os smokes de PG-01..07 usaram `IPED_PROGRESS_UI_DIR`) | smoke real no release (Windows e Linux) |
| PG-13 | Feedback de inicialização (FR-027): splash com versão, `customMessage` de `conf/SplashScreenConfig.txt` e progresso, ao abrir a UI de análise e ao iniciar o processamento | `SplashScreenManager`/`StartUpControl` (`Bootstrap.configLoaded`, `Bootstrap.java:233-234`; a UI de análise passa pelo mesmo `Bootstrap` via `BootstrapUI`) | pendente (lacuna T104 — a UI de análise sobe sem splash: `-nosplash` em `iped-ui.product:31-40`; no processamento, a janela SWT aberta cedo do T041) | manual (Windows e Linux) + inspeção AN-05 |

> Conjunto de propriedades CONGELADO (publicadas via
> `UIPropertyListenerProvider`, consumidas por `ProgressWindow`,
> `ProgressFrame` e `ProgressConsole`): `discoverEnded`, `update`,
> `decodingDir`, `mensagem`, `workers` (payload `Worker[]`). O publicador
> não muda (FR-028); a janela SWT registra-se como listener NÃO-UI e faz o
> próprio marshaling via `Display.asyncExec`.

## 15. Interoperabilidade de bookmarks (SC-009 — T064)

| ID | Comportamento | Status | Evidência |
|---|---|---|---|
| IB-01 | Ida: gravado pela pilha RCP (contexto OSGi) → lido pelo engine plano | **paridade** (2026-06-11) | harness (T064 verde — JVM filha plana, dump canônico com CRC de pertencimento; perna OSGi-real coberta pelo passo de bookmark do T014) |
| IB-02 | Volta: gravado pelo engine plano/UI atual → lido pela pilha RCP | **paridade** (2026-06-11) | harness (T064 verde — nomes/cor/comentário/membros/checked idênticos após `loadState`) |
| IB-03 | Relatório HTML gerado a partir de bookmarks gravados pela nova UI | pendente | harness/manual |
| IB-04 | Acentuação/caracteres especiais em nomes e comentários | pendente | harness |
| IB-05 | Bookmark ≥ 100 mil itens (`BitmapBookmarks`) | pendente | harness |
| IB-06 | Multicase | pendente | harness |
| IB-07 | Escrita concorrente (disciplina de lock atual) | pendente | harness |

## 16. Aparência nativa (SC-010 — inspeção por SO, screenshots no T058)

| ID | Tela | Status Win | Status Linux |
|---|---|---|---|
| AN-01 | Janela principal (chrome, menus, toolbars) | pendente | pendente |
| AN-02 | Diálogos de arquivo (abrir caso, exportar) | pendente | pendente |
| AN-03 | Wizards (relatório) e diálogos modais | pendente | pendente |
| AN-04 | Janela de progresso do processamento | pendente | pendente |
| AN-05 | Splash e diálogos do inicializador | pendente | pendente |
| AN-06 | Tema escuro seguindo o SO | pendente | pendente |

## 17. Procedimento de captura do baseline (harness — A3)

1. Caso de referência processado pelo release do commit-baseline (perfil
   `forensic`), em hardware documentado em `perf-report.md`.
2. Roteiro de consultas/filtros/similaridades executado na **UI Swing atual**;
   contagens registradas em `baseline-counts.csv` ao lado deste arquivo
   (gerado pelo roteiro; commitado).
3. O harness (T015/T025) compara a nova UI contra `baseline-counts.csv` — não
   contra chamadas diretas à API (evita o falso-verde de medir o engine contra
   ele mesmo).
4. Tempos (SC-002/003) medidos no mesmo roteiro, mesma máquina, 3 execuções,
   mediana.

## Log de re-baseline

| Data | Marco | Mudança incorporada | Aprovado por |
|---|---|---|---|
| 2026-06-10 | Congelamento inicial | — (baseline `514485a9d`) | — |
| 2026-06-10 | Remediação I1 (analyze) | PG-09 reescrito: modo interativo → quase-ao-vivo (FR-029); visibilidade NRT de itens não consolidados registrada como **divergência justificada** | usuário (opção A) |
| 2026-11-28 | Revisão de código (correção de extração) | Linhas VW-11, VW-12, VW-13, VW-14, MD-05, TB-07, PG-12, GR-03, GR-04 e TL-03 adicionadas como `pendente` (lacunas T092–T100 de [tasks.md](tasks.md); fonte: [iped-rcp/CLAUDE.md](../../iped-rcp/CLAUDE.md) §4.3 + GR-04, achado novo); VW-04/05/06/08 passam a citar o T095; GR-01 desbloqueado pelo T082. As divergências provisórias da passada US3 "Grafo 'mostrar evidência'" e "Timeline split por bookmark/categoria" viram as lacunas GR-03 (T099) e TL-03 (T100) e saem da lista a aprovar no T058. Na revisão das tarefas (mesma data): linhas MD-06, PG-13 e MP-02 adicionadas como `pendente` (T109, T104, T111) — a MD-06 substitui a divergência provisória "MetadataPanel" da passada US2 —, e GA-02, GA-04, SI-01/SI-02 (arquivo externo), KB-01, KB-03 (galeria), KB-04, TB-05 e AR-03 (cores) passam a citar as lacunas T105–T110. O re-baseline do merge upstream 2026-11 segue **pendente** (T090) | pendente (usuário) |

---

## Log de atualizações

### 2026-06-11 — Passada US1 (Phase 3, harness headless)

Evidência: `mvn -f iped-rcp/pom.xml -pl tests/iped.rcp.tests.parity test`
`-Dcase.dir=F:\test_yara_java21` — **11 testes, 0 falhas** (T015 + T064 +
smoke de sessão; 2 skips = pernas multicase sem `-Dcase.dir2`).

Status alterados: BU-01, BM-05, IB-01, IB-02 → `paridade`.

Evidência parcial obtida (linhas continuam `pendente` até a perna SWTBot/
manual): TB-01 (ordenação engine-side validada no harness — conjunto
preservado, asc/desc determinístico), BU-02/BU-03 (implementados, T014
escrito), BM-01..03 (escritas validadas via serviço no T064), EX-01/EX-03
(implementados, sem comparação de saída ainda).

Divergências justificadas REGISTRADAS nesta iteração (a aprovar no gate
T058):

- **TB-01**: ordem descendente na nova UI = inverso exato da ascendente
  (determinístico); o sorter legado baseado em toggle podia divergir em
  empates. Sem efeito em contagens/conjuntos.
- **TB-04**: colunas visíveis/ordem persistem nas preferências do workspace
  e4 (`~/.iped/ui-workspaces/...`, R5) em vez de `visibleCols.dat` — fronteira
  estado-de-workspace × configuração do data-model.
- **TA-01..04**: exibição das tabelas auxiliares cap em 1000 linhas neste
  incremento (título mostra o total real); queries idênticas às legadas.
  **T086 (2026-06-22)**: selecionar uma linha (subitem/duplicata/pai/ref)
  agora dirige os viewers (publica `SelectionContext` no app-context, igual à
  Tabela) — `ItemId` guardado por linha.
- **VW-xx**: viewers registrados neste incremento: Metadata, Image, Tiff,
  Html, Email (com attachment searcher), IcePDF. **Texto** (exibição do
  texto extraído) adicionado depois via `RcpTextViewer` — App-free
  (`StandardParser`+`ParsingReader`), pois o `TextViewer` legado é acoplado
  ao singleton `App`. **T087/T088**: realce dos termos da busca
  (amarelo/laranja) + navegação prev/next + a **aba Ocorrências**
  (`HitsViewerPart`, hits clicáveis no rodapé) — VW-01 em paridade.
  **Reestruturado no T083 (2026-06-22)**: o `ContentViewerPart` único (abas
  Swing internas) foi **substituído por 4 parts e4 de topo** — Pré-visualização
  (`MultiViewer` só de formato), Texto (`RcpTextViewer`), Metadados
  (`MetadataViewer` standalone) e **Hex** (`HexViewerPlus`+`RcpHexSearcher`
  App-free, VW-02 ✅) — cada um com seu `SwtAwtBridgeHost` (provisório, rumo a
  SWT nativo). LibreOffice, áudio/vídeo e CAD permanecem `pendente`.
- **T064 nota de método**: a perna "contexto OSGi real" da ida é exercitada
  pelo passo de bookmark do T014 dentro do produto lançado pelo harness
  tycho-surefire; o round-trip cross-classpath usa JVM filha plana (mesmo
  caminho do gerador de relatório).

### 2026-06-11 (2) — T014 verde no produto real (Windows)

Evidência: `mvn -f iped-rcp/pom.xml -pl tests/iped.rcp.tests.swtbot verify`
`-DskipUiTests=false -Dcase.dir=F:\test_yara_java21` — TriageFlowTest 1/1
em 26 s no workbench e4 lançado pelo tycho-surefire (Windows; perna Linux/
Xvfb fica com o CI `rcp.yml`).

Status alterados: BU-02, TB-01 → `paridade`.

Notas de harness (relevantes para reprodução): o UI harness do
tycho-surefire provisiona `org.eclipse.ui.ide.application` incondicionalmente
(adicionado ao `.target` só para o runtime de teste; fora da feature do
produto) e passa o caminho do `surefire.properties` como argumento de
programa (o `LifeCycle` passou a aceitar apenas diretórios/listas `.txt`
como caminhos de caso).

Cobertura parcial adicional do T014 (linhas seguem `pendente` até evidência
dedicada): BU-03 (busca por botão exercitada; Enter implementado),
BM-01..03 (criação/remoção via serviço dentro do produto; diálogo
gerenciador sem teste dedicado), EX-01 (exportação produz arquivos no
destino; comparação byte-a-byte com a saída legada pendente).

### 2026-06-12 — Passada US2 (Phase 4: galeria, árvores, facetas, filtros, similaridade)

Evidências: `mvn -f iped-rcp/pom.xml -pl tests/iped.rcp.tests.parity test`
`-Dcase.dir=F:\test_yara_java21` — **22 testes, 0 falhas** (T025
FilterParityTest 9 passes + 2 skips justificados; T015/T064/sessão
revalidados após a integração `SearchService`×`FilterStateService`); e
`mvn -f iped-rcp/pom.xml -pl tests/iped.rcp.tests.swtbot verify`
`-DskipUiTests=false -Dcase.dir=F:\test_yara_java21` — **3 testes, 0
falhas** (T024 FiltersGalleryTest 13 s + T014 TriageFlowTest 21 s no
produto e4 real, Windows).

Status alterados: GA-01, AR-02, MD-01, MD-02, MD-03, FI-01, FI-03, FI-04,
SI-03 → `paridade`.

Divergências justificadas REGISTRADAS nesta iteração (a aprovar no gate
T058):

- **FI-01/pipeline**: a ordem de aplicação dos result-set filters é FIXA e
  determinística na nova UI (duplicatas → bookmarks → metadados → faces →
  re-score de imagens → árvore combinada); no legado seguia a ordem de
  registro dos filterers no `FilterManager`. Afeta apenas o CONJUNTO do
  filtro de duplicatas quando combinado (primeira-ocorrência-por-hash sobre
  resultado já filtrado vs não-filtrado) — contagens por filtro individual
  idênticas.
- **AR-03**: seleção simultânea de bookmarks + "[Sem Marcadores]" usa
  `filterBookmarksOrNoBookmarks` (união — semântica do caminho bitmap
  legado); o caminho não-bitmap legado descartava os bookmarks
  selecionados nesse caso (comportamento considerado bug). Labels com
  contagem (legado mostrava só nomes na árvore).
- **BU/queries dos painéis**: histórico, colunas e demais preferências das
  novas parts persistem em prefs e4 do workspace (R5) — já registrado na
  passada US1.
- **GA**: blur/gray (proteção do perito), miniaturas multi-frame de vídeo,
  zoom de célula, checkbox de marcação e sync tabela→galeria ficam para
  iteração complementar (linhas GA-02/03/04 continuam `pendente`). → em
  2026-11-28: zoom de célula entregue no T069 (GA-03 aguarda evidência);
  o resto vira as lacunas T105 (vídeo multi-frame, cinza/blur, KB-01) e
  T106 (checkbox, sync tabela→galeria, atalhos, KB-03).
- **MetadataPanel**: grupos de propriedades/escala log/sem-ranges/ordenações
  alternativas do painel legado ainda não expostos na part (agregador
  portado já suporta; UI mínima Update/Filtrar/Limpar). → convertida na
  lacuna MD-06 (T109) em 2026-11-28; não vai a aprovação como divergência.
- **SI-01/SI-02**: legs de paridade implementadas e guardadas por
  capacidade do caso (skip explícito quando o caso não tem
  `imageSimilarity`/`face_encodings`) — executar contra caso processado com
  essas tasks antes do gate T058; busca por arquivo externo (imagem/face)
  não portada nesta iteração. → busca por arquivo externo convertida na
  lacuna T107 em 2026-11-28.

Notas de implementação relevantes ao gate (não-divergências):

- Fix latente da Phase 2 descoberto no .log do workbench: `UiEventsAddon`
  (T012) não instanciava no produto (CNFE de `MPart`) — faltava
  `org.eclipse.e4.ui.model.workbench` no Require-Bundle de `iped.rcp.core`.
  O T014 passava porque nada dependia do espelhamento de seleção no
  contexto; corrigido nesta passada.
- Lição JFace aplicada às 6 TreeViewers novas: o input do viewer não pode
  ser o próprio elemento raiz (o `getRawChildren` do JFace resolve filhos
  de elemento `equals` ao input via `getElements`, tornando a raiz filha de
  si mesma em cadeia infinita). Input agora é `Object[]{root}`.

### 2026-06-12 (2) — Passada US3 (Phase 5: mapa, grafo e timeline bridgeados)

Evidências: `mvn -f iped-rcp/pom.xml -pl tests/iped.rcp.tests.swtbot verify`
`-DskipUiTests=false -Dcase.dir=F:\test_yara_java21` — **4 testes, 0
falhas** no produto e4 real (Windows): T033 SpecializedViewsTest 37 s
(liveness das 3 parts + seleção tabela↔espelho nos 2 sentidos) com
T014/T024 revalidados na mesma janela; harness de paridade 23/23
revalidado após o wrapper passar a embutir o iped-app.

Status alterados: MP-01, TL-02 → `paridade (plumbing)` — a tubulação de
seleção bidirecional (espelho compartilhado ↔ tabela SWT) é a automatizável;
os gestos intra-canvas (clique de marker no WebView, drag de intervalo no
chart) são Swing/JS invisíveis ao SWTBot e ficam como evidência `manual`
para o T058.

Arquitetura do bridge (contexto p/ o gate): as views legadas NÃO foram
reescritas (FR-028) — `iped.rcp.specialized` as hospeda via `SwtAwtBridgeHost`
e reproduz a disciplina legada da tabela-compartilhada com um `JTable`
espelho oculto (col 1 = checked via `BookmarkService`); `MapViewer` e
`IpedChartsPanel` são inicializados pelo MESMO `init(table, provider,
guiProvider)` de sempre.

Divergências justificadas REGISTRADAS nesta iteração (a aprovar no gate
T058):

- **GR-01/GR-02 (bloqueio de empacotamento)**: neste fork o grafo é
  out-of-process via Bolt (`iped-graph-server` materializado em
  `lib/neo4j/`); o produto RCP ainda não embarca essa árvore → o load do
  grafo degrada graciosamente ("no Bolt port reported", painel
  desabilitado). Resolver na integração de release (T052) e só então
  validar GR-01/GR-02. → resolvido no T082 (2026-06-22, hook
  `iped.neo4j.lib.dir`); GR-01/GR-02 seguem `pendente` só pela evidência
  manual.
- **Grafo "mostrar evidência" do nó**: usa o pipeline `FileProcessor` do
  App Swing completo — degrada com erro logado no bridge; navegação ao
  item entra em iteração complementar. → convertida em lacuna GR-03
  (T099) em 2026-11-28; não vai a aprovação como divergência.
- **Diálogos legados (grafo/timeline/mapa)**: abrem com owner no frame
  invisível do `App` (centrados na tela, não sobre a janela) — cosmético.
- **Timeline split por bookmark/categoria**: `getSelectedBookmarks()/
  getSelectedCategories()` do provider RCP retornam vazio nesta iteração
  (série única "Items"); integração com a seleção das árvores em iteração
  complementar. → convertida em lacuna TL-03 (T100) em 2026-11-28; não vai
  a aprovação como divergência.
- **Multicase `casesPathFile`**: aproximado como `<pai do 1º caso>/multicase`
  (grafo multicase/timecache); o legado usava a localização do txt
  `-multicases`. Sem efeito em caso único.
- **Costura `IpedChartsPanel.GUIHost` (toque no legado, aditivo)**: os 7
  call-sites que castavam o provider para `(App)` agora passam por uma
  interface com default que reproduz o wiring antigo verbatim — Swing
  legado inalterado; pré-requisito para o código bridgeado sobreviver ao
  cut-over (T059 mantém timeline/grafo bridgeados).
- **Filtro de intervalo da timeline**: materializado como slot de query
  filter (`iped.rcp.specialized.timeline`) no `FilterStateService` +
  refresh — composição AND idêntica ao `CaseSearcherFilter` legado.

Notas de implementação relevantes ao gate (não-divergências):

- **Seleção determinística no contexto**: o espelhamento do `UiEventsAddon`
  (T012) passa pelo agregador de seleção da part ativa do e4, que depende
  de foco REAL do SO — inerte sob o harness SWTBot (descoberto pelo T033:
  `received=0`). Os publicadores (`ResultsTablePart`, `LegacyUiBridge`)
  agora gravam `iped.rcp.selection` diretamente no contexto da aplicação;
  o addon permanece como espelho genérico para parts de terceiros.
- **Wrapper × iped-app**: o jar `iped-app` instalado era o subset hashdb
  (execuções classifierless do maven-jar-plugin sobrescrevem o artefato
  principal — a última vence); novo `attach-classes-jar` anexa o jar
  completo com classifier `classes`, consumido pelo wrapper. bnd exigiu
  `_fixupmessages` para referência legada a classe em default package
  (irrelevante: o wrapper não importa nada).
- A tabela de resultados segue seleções de origem `iped.rcp.specialized.*`
  (allowlist por prefixo) — continua FONTE de seleção para o resto do
  workbench (sync tabela↔galeria inalterado, sem loops de eco).

### 2026-06-12 (3) — Passada US4 (Phase 6: janela de progresso SWT + quase-ao-vivo)

Evidências: harness de paridade **28 testes, 0 falhas, 4 skips justificados**
(`mvn -f iped-rcp/pom.xml -pl bundles/iped.rcp.core,tests/iped.rcp.tests.parity
install -Dcase.dir=F:\test_yara_java21`), incluindo os novos
`HeadlessProgressTest` (T037, 4/4 — matriz do chooser, recusa headless,
storm de eventos no console, janela real com probe) e `NearLiveReloadTest`
(T063 — swap atômico + listeners + contagens idênticas + graça do source
aposentado + 2º ciclo). **Smokes reais no release** (`target/release`,
pasta de 4 arquivos): `--nogui` → console legado intacto, exit 0; com
`IPED_PROGRESS_UI_DIR` → "SWT progress window loaded from …", janela SWT
dirigiu o processamento inteiro, 0 ERROR no log, exit 0, caso íntegro.

Status alterados: PG-01..07, PG-09..11 → `paridade` (variantes anotadas);
PG-08 → `divergência justificada`.

Divergências justificadas REGISTRADAS nesta iteração (a aprovar no gate
T058):

- **PG-08 — fechar ≠ abortar**: o contrato progress-ui-events exige que
  fechar a janela NÃO aborte o processamento (legado: `windowClosing` →
  `cancel(true)` sem confirmação). Novo: fechar pede confirmação e apenas
  fecha; abortar é botão dedicado com confirmação.
- **Mensagem de progresso em `Label` acima da barra**: `ProgressBar` SWT
  não pinta texto sobreposto como o `JProgressBar`; mesmo conteúdo, posição
  diferente (cosmético).
- **`EmojiUtil.clean` não aplicado ao caminho do item**: era workaround de
  bug de quebra de linha do JLabel Swing (#2102); SWT Table renderiza
  unicode/emoji corretamente.
- **Taskbar**: SWT `TaskItem` usa INDETERMINATE durante a descoberta e
  NORMAL+pct depois (o legado mapeava INDETERMINATE após a descoberta — 
  peculiaridade do enum AWT); intenção visual preservada.
- **Adições permitidas pelo contrato** (não-regressões): linha "items/s",
  sparkline de throughput, botão Abort.
- **Quase-ao-vivo (já registrada na spec, reiterada)**: itens aparecem POR
  CONSOLIDAÇÃO (`commitIntervalSeconds`); sem visibilidade NRT de itens não
  commitados. Bookmarks são `flush`ados antes de cada reload para o estado
  recarregado incluí-los.

Notas de implementação relevantes ao gate (não-divergências):

- **Resiliência do loop SWT**: diferente da EDT Swing, exceção dentro de
  `Display.readAndDispatch` MATA o loop de eventos (descoberto pelo probe
  do T037 com `Worker[0]` vazio); o loop da janela agora captura por
  dispatch (equivalente funcional da EDT) e os acessos `workers[0]`
  ganharam guarda de array vazio.
- **Empacotamento provisório do progresso**: até o T052, a janela é
  carregada por descoberta (`Class.forName` → `-Diped.progress.ui.dir`
  / env `IPED_PROGRESS_UI_DIR` → `<root>/ui/progress`) via URLClassLoader
  — o build padrão do iped-app NÃO depende de SWT em compilação nem em
  runtime; sem os jars, o fallback é o `ProgressFrame` legado (até T059).
- **SWT em jar plano**: perfis `swt-windows`/`swt-linux` no parent do
  reactor resolvem `org.eclipse.platform:${swt.bundle}:3.126.0` (nível da
  target platform 4.32); perfis de pom de DEPENDÊNCIA não ativam
  transitivamente — cada módulo consumidor declara a dep com a property.
- **Reload do quase-ao-vivo reabre a fonte inteira** (`IPEDMultiSource`
  novo + swap atômico na `CaseSession`), e NÃO `openIfChanged` interno:
  os mapas id↔doc, categorias e bookmarks do `IPEDSource` precisam ser
  reconstruídos por consolidação e são privados do engine (FR-028 = zero
  toque). Custo medido no caso de referência: ~1,4 s por ciclo (cadência
  mínima = `commitIntervalSeconds`). A fonte antiga fica "aposentada" um
  ciclo inteiro antes de fechar (leitores em voo).

### 2026-06-12 (4) — Passada US5 (Phase 7: workspace, temas, escala, atalhos, i18n)

Atualizações: KB-01 (correção factual + pendente justificado), KB-02/03/05 →
paridade (KB-03 galeria pendente), WS-01..05 → paridade (WS-02 com divergência
justificada de local de persistência — R5). Evidências: harness de paridade
28/0 (4 skips justificados) + suíte SWTBot **11/11 no produto real** (Windows,
2026-06-12, caso `F:\test_yara_java21`), incluindo o novo
`WorkspacePersistenceTest` (T042, 7 testes) e T014/T024/T033 revalidados.

- **Divergência justificada (WS-02)**: layout/preferências de apresentação
  persistem em `~/.iped/ui-workspaces/<case-id>/` (e4 `workbench.xmi` +
  carimbo `layout.version`), não mais dentro do caso (`PanelsLayout`) —
  decisão R5 (mídia somente leitura; caso imutável, Princípio IV). Reset
  automático de estado corrompido/incompatível com `.bak` de diagnóstico.
- **Divergência justificada (KB-05/Ctrl+C)**: cópia por LINHA (campos
  visíveis, tab-separado) em vez de célula — `FULL_SELECTION` do SWT não tem
  foco de célula. Mapa completo em `keybindings-map.md`.
- **Divergência justificada (menu bar)**: a UI nova tem menu `View` (tema/
  escala) — o legado não tinha menu bar; FR-018 exige toggle manual.
- **Aprendizados de plataforma (registrados nas notas do T043/T044/T045)**:
  ordem `lifecycle→loadApplicationModel→lock` verificada em bytecode; chave
  de contexto `cssTheme` é sobrescrita pós-lifecycle (canal correto = pref
  InstanceScope `themeid`); `swt.autoScale` exige activator early (SL4).
- **Aprendizado de harness**: o produto agora localiza labels de
  parts/menus em runtime (T047) — lookups SWTBot por label devem resolver
  pelos catálogos centrais (o harness herda o locale do sistema, pt_BR
  nesta máquina). Labels EN hardcoded quebraram T024/T033 e foram
  corrigidos na própria suíte.
- **Aprendizado de build**: builder Java do IDE (JDT.LS/m2e) pode
  reempacotar bundles em `target/` durante o build do reactor SEM o header
  `Service-Component` (sem a injeção do tycho-ds-plugin) → SCR ignora o
  bundle e os serviços DS somem no harness (sintoma: `ICaseSessionManager`
  null, exit 13). Mitigação: suíte SWTBot via subset
  `-pl tests/iped.rcp.tests.swtbot` (provisiona do `.m2`); rebuilds parciais
  de bundle exigem rebuildar `iped.rcp.feature` junto (pina qualifiers
  exatos).

### 2026-11-29 — Revisão da feature 005 (correções que tocam a 004)

Sem mudança de status. Evidências da suíte completa em `f6a70836f` (Windows,
cópia descartável do caso de referência, `F:\test_yara_java21_uitest`):
harness de paridade com 127 testes, 0 falhas (4 skips de ambiente: sem
`-Dcase.dir2`; caso sem features de similaridade de imagem/face); SWTBot com
29 testes, 0 falhas (2 skips opt-in do `DropinExtensionTest`).

- **TB-01 / T014 (correção de evidência)**: a etapa de ordenação do
  `TriageFlowTest` clicava a coluna de índice 2, que é a de bookmark (a tabela
  começa com nº da linha, score e bookmark), e a checagem de ordem passava
  vácua (log "Sorted ... by $bookmark"). Desde `94fd4a7cd` ela acha a coluna
  Nome pelo campo (`BasicProps.NAME`), espera o result set ordenado e confere
  a ordem com a chave de sort do engine (`IndexItem.normalize` + ordem de
  `BytesRef`) nas primeiras linhas e numa amostra da tabela inteira; o
  primeiro e o último nome amostrados têm de diferir (log "Sorted 502281 items
  by name"). TB-01 segue `paridade` (o harness T015 também cobre a ordenação).
- **Caso de referência deixado como encontrado**: `TriageFlowTest`,
  `BookmarkRoundTripTest` (T064) e `NearLiveReloadTest` gravavam
  `iped/bookmarks.iped` e, pela rotação de backups do `SaveStateThread`,
  sobrescreviam o backup mais antigo de `iped/bkp/`; o T064 ainda zerava os
  itens checked do caso. Desde `71c2dbbc3` + `94fd4a7cd` os testes repõem
  esses arquivos byte a byte (`CaseBookmarkFiles`: conteúdo e timestamps) e o
  `TriageFlowTest` apaga a cópia exportada em `%TEMP%`. Conferido na suíte
  final: `bookmarks.iped` e `bkp/` idênticos (sha256 e mtime) antes e depois.
- **Troca de caso em runtime** (005): ao fechar o caso, tabela e galeria
  esvaziam e o resultado ativo é descartado junto com a última consulta e o
  modo timeline (`52ac0faea`, `18b97f33b`); ao abrir outro caso nada é listado
  até rodar uma busca — o cenário 1 da US1 e o **BU-04** ficam para o gate
  T058. O título da janela segue o caso (`a231d8661`). Evidência: SWTBot
  `CaseSwitchTest`.
- **Quase-ao-vivo (FR-029)**: no `case/RELOADED` as árvores de evidências,
  categorias e filtros de IA se reconstroem mantendo expansão e seleção, com
  as raízes de topo expandidas (`18b97f33b`, `f87a1f946`); a galeria refaz o
  provider de miniaturas e o painel de metadados recarrega os campos.
  Evidência: SWTBot `NewCaseWizardTest.b_` (o caso abre em near-live durante o
  processamento). Lacunas que seguem: `BookmarkFilters`/`ValueCountFilter`
  guardam o source substituído; `LegacyApp.bind` não refaz o `App.appCase` no
  recarregamento (grafo e timeline bridgeados, GR/TL).
- **Escrita no caso (FR-004)**: abrir a timeline bridgeada cria
  `iped/data/timecache/` pelo `CachePersistance` legado, e a aba de grafo sobe
  o Neo4j sobre `iped/neo4j` (store, lock e logs), como na UI Swing.
  Considerar na verificação de imutabilidade do T057 e no gate T058.
- **Drop-ins (T048)**: as pernas opt-in rodaram verdes no harness SWTBot em
  `a903d1bc3`, em execuções separadas (só `-Dsample.jar`; só `-Ddropins.dir`;
  as duas, em que a perna de instalação é pulada por assumption desde
  `e308256b7`).
- **i18n (FR-020)**: as chaves `RcpAbout.*`, `RcpMenu.Exit/Help/About` e
  `RcpGallery.ZoomIn/ZoomOut` existem só em EN + pt_BR;
  de_DE/es_AR/fr_FR/it_IT caem no inglês.
