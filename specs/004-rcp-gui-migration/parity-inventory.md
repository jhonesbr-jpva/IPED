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
- Linha `paridade` cuja evidência manual cobre só o Windows conta como `pendente` no T058 até a perna Linux (achado A3, 2026-11-30); as pernas Linux das linhas nessa situação em 2026-11-30 (PG-01..PG-07, WS-01, KB-02) estão no T154; a WS-04 voltou a `pendente` e tem a perna Linux também no T154.
- Divergências: uma linha por divergência no §18, com status `divergência justificada — a aprovar no T058` até a aprovação; qualificadores fora do vocabulário ("parcial", "plumbing", "porte 1:1", "superset") não são status — as linhas que os usavam voltaram a `pendente` com a evidência que falta ou ficaram em `paridade` com o qualificador na evidência (achado A3).
- Linha absorvida por outra numa correção de extração recebe o status `mesclada na <ID>` (ex.: EX-04 → KB-05) e não conta no gate.
- Desde 2026-11-30 (spec FR-031), "herdado pelo código bridgeado" não é evidência: o código bridgeado sai da RCP (T143).

> **Re-baseline proposto (merge do upstream, 2026-11-29) — pendente de
> aprovação do usuário**: o merge `250918a74` trouxe ao fork o
> `upstream/master` `7af4f001a` (745 commits desde a base `ff8a22d31`, de
> 2026-05-20). Na triagem do **T090** ([tasks.md](tasks.md)), cada mudança do
> upstream na UI Swing
> (`iped-app/src/main/java/iped/app/{ui,graph,timelinegraph}`: 32 arquivos
> Java, 5 novos e 27 alterados, mais os 15 PNGs de `iped/app/ui`) e em
> `iped-viewers`/`iped-geo` (17 arquivos), e o que toca a UI fora desses
> caminhos, foi classificada por PR numa das quatro classes: 32 entradas, com
> 12 `port` (tarefas T112–T118; 2 já implementados na RCP, `pendente` até o
> teste, e 2 absorvidos por tarefas existentes), 7 `herdada`, 2
> `divergência justificada` propostas (WS-06, tema Dracula; FI-07, arrastar e
> soltar na árvore de filtros combinados) e 11 `sem efeito visível`. Linhas
> novas: TA-05, FI-05..FI-08, VW-15..VW-20, MP-03..MP-05, GR-05, EX-05, EX-06,
> WS-06..WS-08 e PG-14 (a FI-07 e a FI-08 são correções de extração; a VW-20 é
> a lacuna T119, que o merge deixou visível). Aprovada a proposta, o baseline
> acima passa a ser a UI Swing do fork em `250918a74`; a aprovação cobre
> também as extensões das classes do T090 e a evidência só de código das
> linhas `herdada`. Tabela completa e evidências: linha de 2026-11-29 do [Log
> de re-baseline](#log-de-re-baseline) e entrada "2026-11-29 (2)" do [Log de
> atualizações](#log-de-atualizações). As referências `arquivo:linha` ao
> legado foram revalidadas em 2026-11-29 contra o tree mesclado (`04686702c`):
> as das linhas da revisão de 2026-11-28 (VW-11..VW-14, MD-05, MD-06, TB-07,
> PG-12, PG-13, GR-03, GR-04, TL-03, MP-02) no `2960f1997` e, na correção dos
> achados da verificação, as das linhas do baseline que citam linhas do
> `App.java` (TB-03, VW-01, BM-01, KB-01..KB-03); só os números de linha
> mudaram.

> **Decisão SWT/JFace-only (2026-11-30)**: o usuário decidiu que a RCP usa só SWT/JFace
> (spec FR-031; research R4). As linhas cuja evidência era o código bridgeado voltaram a
> `pendente` (VW-01, VW-02, VW-09, VW-18, VW-19, MP-01, MP-03, MP-05, TL-02, WS-04 e
> WS-07; a WS-03 pelo achado G12), com as tarefas T121–T146 do [tasks.md](tasks.md); a
> KB-03 e a KB-05 voltaram a `pendente` na normalização (achado A3: só tinham referência
> de código; evidência no T151); VW-13 e VW-14, já pendentes, foram reescritas como
> comportamento. Entraram
> correções de extração e lacunas da leitura do legado, a seção §18 (uma linha por
> divergência) e a §19 (abertura e integridade do caso). Detalhes na entrada
> "2026-11-30" do [Log de atualizações](#log-de-atualizações).

## 1. Busca (FR-006)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| BU-01 | Sintaxe de consulta atual aceita integralmente (mesmos resultados por consulta) | `QueryComboBox`, `UICaseSearcherFilter` | **paridade** (2026-06-11) | harness (T015 verde — contagens idênticas p/ conjunto congelado de consultas) |
| BU-02 | Histórico de consultas da sessão/persistido | `QueryComboBox` | **paridade** (2026-06-11) | SWTBot (T014 verde no produto — histórico contém a consulta executada; persistência em prefs do workspace) |
| BU-03 | Busca disparada por Enter e por botão; indicador de execução; cancelável | `App` toolbar | pendente (evidência no T151) | SWTBot |
| BU-04 | Contagem de itens retornados exibida (status bar) | `App` status | **paridade** (2026-11-30, T150 `6b7a8095b`) | SWTBot (T150): `TriageFlowTest.openingTheCaseListsEveryItemWithTheCount` — reabrir a cópia do caso lista, sem busca, o total da listagem legada (`MatchAllDocsQuery` como no `UICaseDataLoader.java:130-133`; 502.283 itens na `F:\test_yara_java21_uitest`) e a linha de status mostra a contagem — e `triageFlowEndToEnd` (contagem de uma busca); `CaseSwitchTest` (o caso aberto pelo Recent Cases lista o seu total; sem caso, linha de status vazia); harness `SearchParityTest.initialListingMatchesTheLegacyListingOfALoadedCase`. Na UI Swing a contagem fica no cabeçalho da primeira coluna da tabela (`UICaseSearchFilterListener.java:50`; o `App.status` mostra o caminho do item, `FileProcessor.java:92`); a RCP a mostra na linha de status (`StatusLineControl`), como esta linha e o T150 pedem. Total comparado pelo caminho de engine da listagem legada, como no BU-01 (método do baseline: decisão I2). Revisão (2026-11-30, `e3fe93b85`): o `NewCaseWizardTest.b_` confere que um caso diferente do de referência (o recém-processado) lista ao abrir o próprio total, com a contagem |
| BU-05 | Multicaso: contagens de busca e de filtros iguais às da UI atual para o mesmo conjunto de casos (FR-002; correção de extração 2026-11-30 — só havia a IB-06, de bookmarks) | `IPEDMultiSource` (abertura `-multicases`) | **paridade** (2026-12-06, T158 `05a09d865`) | harness (`-Dcase.dir2`, duas cópias do caso): `SearchParityTest.multicaseCountsMatchSumOfSingles` (8 consultas congeladas: RCP == engine no multicaso == soma dos casos sozinhos), `MulticaseFilterParityTest` (as pernas do `FilterParityTest` sobre o multicaso, numa JVM filha em que ele é a primeira sessão: 11 verdes e 2 puladas por falta de features de similaridade, como no caso único) e `MulticaseLuceneIdTest` (todo item volta a si pelo documento) + manual (cenário 9 no Windows, 2026-12-06: produto do reactor da branch com o JRE do release, título com os dois casos e "Itens: 1.004.566"; o release `rel-1b`, anterior à correção do `CaseSessionService`, não abria o multicaso; no release integrado `rel-2`, com a correção, o cenário 9 passou em 2026-12-06: título com os dois casos, "Itens: 1.004.566" 20 s depois do lançamento e, no log, a config do primeiro caso carregada antes da abertura paralela, `Loaded 2 cases.` e `Case session READY`); perna Linux no T154 (com ela o T158, reaberto na auditoria da integração da onda 2, fecha). Fora desta linha: um multicaso aberto depois de outra sessão (Open Case, Recent Cases) mapeia itens para documentos de outro caso (`iped-rcp/CLAUDE.md` §4.3, decisão do T120) |
| BU-06 | Importar palavras-chave de arquivo (menu de contexto) | `MenuClass.java:201-203` (`MenuClass.ImportKeywords`), `MenuListener.java:334-341`, `KeywordListImporter.java` | **paridade** (2026-12-06, T153 `1c1656a72`: "Importar lista de palavras-chave" no menu de contexto da tabela e da galeria, habilitado com caso aberto; o diálogo pede a lista e as duas opções legadas — todos os resultados num marcador, os de cada palavra num marcador separado; desmarcadas no início e lembradas no processo, como no file chooser legado, criado uma vez —, com o arquivo num campo e o `FileDialog` do sistema no botão "..." (DV-55); cada linha não vazia, sem os brancos das pontas, é uma busca no caso inteiro, sem os filtros da UI, como no `KeywordListImporter`, num Job com a janela de progresso legada, cancelável entre as palavras (`search/KeywordImport`, core, e `KeywordImportUi`); a palavra com ocorrências conta como importada e, pedidos, o marcador `<prefixo> <arquivo>`, comentado com a lista das importadas, e o `<prefixo> <palavra>`, comentado com o nome, recebem as ocorrências, numa gravação só; as palavras que a busca recusa saem na mensagem legada `KeywordListImporter.SyntaxError`, uma por linha, e a contagem na `KeywordListImporter.Msg.1`/`Msg.2`, emendada sem espaços como no legado; as importadas vão ao histórico da barra de busca, a última primeiro (DV-55); correção de extração 2026-11-30, G6; fora da linha, nas duas UIs, no catálogo francês do upstream: a linha do `KeywordListImporter.Msg.2` termina com uma barra invertida, que emenda nela a linha seguinte — a chave `KeywordListImporter.SyntaxError` falta, as duas UIs mostram o texto inglês dela, e a contagem mostra a linha emendada —, achado do T153) | SWTBot (T153): `ContextMenuViewsTest.importKeywordsBookmarksTheHitsAndFillsTheHistory` — na cópia do caso de referência, uma lista com uma palavra com ocorrências (um `type:` das primeiras linhas, com brancos nas pontas), linhas em branco, uma palavra sem ocorrências e uma que a busca recusa: o OK espera um arquivo existente, as opções têm os textos legados, as mensagens do fim listam a recusada e contam as importadas, os dois marcadores têm as ocorrências e os comentários legados, nenhum para a palavra sem ocorrências, e o histórico e a lista da barra de busca começam pelas importadas + harness (T153): `KeywordImportParityTest.keywordListImportsAsTheLegacyImporter` — o laço legado de verdade (`KeywordListImporter.doInBackground`, numa JVM filha com o `App` criado e nunca mostrado) e o da RCP sobre a mesma lista (palavras do caso, sem ocorrências, recusadas, repetida, acentos e linhas em branco), nas quatro combinações das opções e com cancelamento antes da primeira palavra: as mesmas palavras lidas, importadas e recusadas e os mesmos marcadores (nomes, contagens, comentários e membros); na cópia do caso, 9 palavras, 6 com ocorrências e 2 recusadas; `KeywordImportSessionTest` — sem caso, ou com o caso fechado ou trocado durante a importação, ela acaba como cancelamento, sem buscar nem gravar |
| BU-07 | Limpar o histórico de buscas (menu de contexto) | `MenuClass.java:205-207` (`MenuClass.ClearSearches`), `MenuListener.java:349-352` | **paridade** (2026-12-06, T153 `1c1656a72`: "Limpar expressões pesquisadas" no menu de contexto da tabela e da galeria esvazia o histórico da barra de busca e a lista dela na hora (`SearchHistory.clear`); o histórico da RCP fica nas preferências da área do caso (DV-07), e o item não mexe nas `typedWords` do caso nem grava o arquivo de bookmarks, que o legado limpa e grava: DV-56; correção de extração 2026-11-30, G6) | SWTBot (T153): `ContextMenuViewsTest.clearSearchHistoryEmptiesTheListOfTheSearchBar` — com duas buscas no histórico, listadas pela barra de busca, o item esvazia o histórico e a lista |

## 2. Tabela de resultados (FR-007)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| TB-01 | Ordenação por qualquer coluna, asc/desc, fora da UI thread | `ResultTableModel`, `parallelsorter` | **paridade** (2026-06-11) | SWTBot (T014 — clique no header reordena, verificado ordenado) + harness (T015 — conjunto preservado, asc/desc determinístico; nota: descendente = inverso exato, ver log) — desempate na ordem descendente: divergência DV-01 (§18); ordenação mantida entre resultados, como o legado (`AppListener.java:63-66`, `UICaseSearchFilterListener.java:52-54`; T164, 2026-12-05, `a4acb49c9`): SWTBot `ResultsSortTest` (depois de um clique no cabeçalho, a busca nova e o filtro de duplicatas ligado e desligado chegam ordenados pelas mesmas chaves, com o indicador na mesma coluna e direção; sem ordenação, ordem do engine e nenhum indicador; reabrir o caso limpa os dois) + unitários `SearchServiceNearLiveTest` (busca, refresh de filtro e refresh do recarregamento near-live com as chaves, limite de `1 << 24` linhas, fechamento) + harness `SearchParityTest.newResultsAreSortedByTheKeysOfTheLastSort` (ordem == `ResultSorter` com as mesmas chaves sobre o resultado do engine); as linhas da visão de timeline (T081) ordenam por `timeStamp`/`timeEvent` pelo próprio valor, como o `RowComparator.java:259-267` (revisão da lane C, `f3d7692b4`: unitário `ResultSorterTimelineTest` e harness `SearchParityTest.aTimeStampSortReachesTheTimelineViewRowByRow`) — uma chave reaplicada, e não duas: divergência DV-30 (§18) |
| TB-02 | Seleção múltipla (Ctrl/Shift) propagada a viewers/painéis | `ResultTableListener` | pendente (evidência no T151; o T168 corrigiu em 2026-12-06 a seleção presa nos índices numa mudança de resultado e as linhas nunca pintadas fora das ações — TB-14) | SWTBot |
| TB-03 | Checkbox de marcação por item na coluna de marcação (o atalho Espaço é a KB-03 — correção de extração 2026-11-30, D1) | `ResultTableModel.java:180-208` (coluna editável `Boolean`) | pendente (evidência no T151) | SWTBot |
| TB-04 | Colunas visíveis/ordem/largura configuráveis e persistidas | `ColumnsManager` | pendente (evidência no T151; local de persistência: DV-02 no §18) | SWTBot (T018) |
| TB-05 | Renderização especial (ícones por tipo, realce de hits, cores de bookmark) | renderers em `ui/` | pendente (T110, `e7f127480`: ícone por tipo, pasta ou disco no nome, como o `TableCellRenderer`/`IconManager`; hits da query no nome em preto sobre amarelo, como o `ResultTableModel`; na coluna de bookmarks uma pílula na cor de cada bookmark, como o `BookmarkCellRenderer`; nas tabelas auxiliares, a coluna de ícone de bookmark e o ícone do item no nome; a troca de cor repinta as células; falta a conferência manual lado a lado com o Swing no caso de referência, com screenshots no Windows e no Linux — T058/T154; o contorno do ícone de bookmark nas tabelas auxiliares segue a cor de frente do controle: DV-47) | manual + harness (T110: `ItemIconsTest`, `QueryHighlightsTest`, `BookmarkColorsTest` e `BookmarkIconRasterTest`, contra o legado por reflexão, os ícones pixel a pixel) + SWTBot (T110: `TableIconsTest`) |
| TB-06 | Rolagem fluida com milhões de linhas (virtual) | `HitsTable` | pendente | harness/smoke (T056) |
| TB-07 | Diálogo de colunas agrupado como o legado (grupos `ColumnsManager.{Basic,HashDB,Advanced,Common,Communication,Audio,Image,Video,PDF,Office,HTML,Regex,Language,NamedEntity,PeerToPeer,UFED,WindowsEvt,Yara,Other,All}`, com os campos do caso; o grupo YARA lista os `yara:*`) | `ColumnsManager.groupNames`/`updateDinamicFields` (`ColumnsManager.java:53-64,274-380`), `ColumnsSelectUI` | pendente (porte T097 feito em `344fd973b`, com harness e SWTBot verdes na cópia descartável; fecha com a decisão I2 — método do baseline do §17, que lista o T097 —, ver a nota do T097) | harness (T097 — `ColumnGroupsParityTest`: grupos, ordem, membros e ordem de listagem == o `ColumnsManager.updateDinamicFields` do Swing rodado sobre a cópia do caso numa JVM filha; grupo YARA == os 12 `yara:*` do caso) + SWTBot (`ColumnsDialogTest`: o diálogo lista os grupos e os campos do caso) |
| TB-08 | Visão de timeline na tabela: botão com ícone desligado/ligado, uma linha por (timestamp, evento), colunas `timeStamp`/`timeEvent` movidas para as posições 5 e 14, ordenação por `timeStamp` ao ligar e a anterior restaurada ao desligar, entrada no painel de filtros, desligada pelo "limpar todos os filtros" (correção de extração 2026-11-30, A3) | `TimelineListener.java:57-64,71-96,98-135`, `App.java:789-795` | pendente (o T081 entregou o toggle e a expansão; auto-ordenação e "limpar tudo": T153 conforme DS-07(k); mover colunas e a entrada no painel: DV-17 no §18) | SWTBot |
| TB-09 | Menu de contexto: itens de topo "marcar destacados" e "desmarcar destacados" (acelerador Espaço) e submenu "marcar avançado" com marcar/desmarcar destacados + subitens, pai, referências e referenciado-por (os atalhos são a KB-03 e a KB-05) | `MenuClass.java:69-77,79-126` | **paridade** (2026-12-06, T153 `2a58b083e`; correção de extração 2026-11-30, G6; os itens de topo "marcar destacados" e "desmarcar destacados", com o Espaço, entraram no T170 — 2026-12-06, `2bee23a41` —, no menu da tabela e no da galeria, conferidos pelo `FiltersGalleryTest` e pelo `ContextMenuCatalogTest`; o submenu "marcar avançado" entrou no T153, no `ResultMenu` — tabela e galeria —, com os oito itens do legado nos pares e com os separadores dele, cada um com a tecla que faz o mesmo depois do texto, como o Swing mostra o acelerador — `Ctrl+R`, `Alt+R`...; `Strg` no alemão; ⌘ e ⌥ no macOS —, e chamando a ação dessa tecla, `CheckActions.checkWithRelated`) | SWTBot (T170: `FiltersGalleryTest`; T153: `BookmarkActionsTest.theAdvancedCheckItemsShowTheirKeysAndDoWhatTheKeysDo` — na cópia do caso de referência, sobre um item com subitens destacado, o submenu lista os oito itens legados com as teclas; cada item marca, ou desmarca, exatamente o item e os relacionados da sua consulta — subitens, pai, referências, referenciado-por, as consultas do `RelatedItemsQueries` —, e a tecla Ctrl/Alt da letra faz o mesmo; o menu da galeria é igual ao da tabela pelo `FiltersGalleryTest`) + `ContextMenuCatalogTest` (os nomes Ctrl e Alt do Swing nos 6 catálogos, `RcpKey.Ctrl`/`RcpKey.Alt`, e os textos legados dos itens) |
| TB-10 | Fixar as primeiras colunas | `MenuClass.java:154-156` (`MenuClass.PinFirstCols`), `MenuListener.java:378-384`, `ColumnsManagerUI.java:82-88,204-240` | **paridade** (2026-12-06, T153 `1c1656a72`: "Fixar Primeiras Colunas...", no submenu "Gerenciar Colunas" do menu de contexto da tabela e da galeria, abre o diálogo legado (`PinColumnsDialog`: o título `MenuListener.PinFirstCols`, o rótulo com dois-pontos, de 2 a 12, só o OK) com o valor atual, 10 no início, que conta as duas colunas fixas da tabela (número da linha e marcação), como o `firstColsToPin` legado; o valor vale ao fechar o diálogo e diz quantas colunas o gerenciamento automático de colunas (T162, `AutoManagedColumns`) mantém no lugar e a partir de onde ele põe as colunas novas (`ResultColumns.getPinnedColumns`, o valor menos as duas fixas); vale para o processo, sem persistir, como no legado; correção de extração 2026-11-30, G6) | SWTBot (T153): `ContextMenuViewsTest.theColumnsSubmenuPinsSavesResetsAndLoadsTheLayout` — o diálogo tem o título, o rótulo e a faixa legados e começa no valor atual; o valor escolhido vale ao fechar, com as colunas de campo fixadas iguais ao valor menos 2 |
| TB-11 | Salvar e carregar o último layout de colunas e restaurar o layout | `MenuClass.java:158-168`, `MenuListener.java:460-467`, `ColumnsManager.java:167-195`, `ColumnsManagerUI.java:258-300` | **paridade** (2026-12-06, T153 `1c1656a72`: no submenu "Gerenciar Colunas" do menu de contexto da tabela e da galeria, "Salvar Layout das Colunas" guarda as colunas visíveis da tabela, na ordem, com as larguras (`ResultColumns.saveLayout`), "Resetar Layout das Colunas" mostra as colunas e as larguras padrão do `ColumnsManager` e "Carregar Último Layout Salvo" mostra de novo as salvas (sem layout salvo, nada muda, como no legado, que só registra a falha), as duas mantendo as colunas de score e de bookmark que estão à vista, como o `resetColumns` legado; a tabela começa com as larguras do layout salvo, como a legada começa com as do estado salvo; o layout salvo fica nas preferências da área do caso: DV-57 (e DV-02); correção de extração 2026-11-30, G6) | SWTBot (T153): `ContextMenuViewsTest.theColumnsSubmenuPinsSavesResetsAndLoadsTheLayout` — "Salvar" guarda as colunas e as larguras da tabela; "Resetar" mostra as colunas e as larguras padrão (±1 px); "Carregar" mostra de novo as salvas, com as de score e de bookmark do padrão mantidas, e as larguras salvas |
| TB-12 | Filtro por nome no diálogo de colunas: o campo com a dica "[Digite para filtrar]" mostra só os campos cujo rótulo contém o texto digitado, sem espaços nas pontas e sem diferenciar maiúsculas (correção de extração 2026-12-01, revisão do T097) | `ColumnsManagerUI.java:121-137,310-328` (`ColumnsManager.Filter`) | **paridade** (2026-12-04, T162 `43f4e4dcb`) | SWTBot (T162): `ColumnsDialogTest.theNameFilterKeepsTheFieldsWhoseLabelContainsTheText` — a dica legada no campo; com `  YARA ` cada grupo lista exatamente os campos cujo rótulo contém o texto (sem caixa, sem espaços nas pontas), só os grupos com campo, expandidos; limpar o filtro volta os 20 grupos — + harness `ColumnNameFilterTest` (regra sobre campos sintéticos). Na RCP o filtro vale para todos os grupos da árvore; no legado, para o grupo escolhido no combo; revisão independente (2026-12-04, `56c2d27c4`): o Enter no filtro não aperta mais o OK do diálogo (o legado não tem ação no Enter), conferido no mesmo teste pelo veto da travessia |
| TB-13 | Colunas gerenciadas automaticamente: caixa "Gerenciar colunas automaticamente" no diálogo de colunas, inicial pelo `autoManageCols` do `conf/AnalysisConfig.txt` (ligado), não persistida; ligada, depois de cada busca cujo resultado não é o caso inteiro nem vazio, as colunas passam a seguir uma amostra do resultado (um item a cada tamanho/50): somem as não usadas, salvo as primeiras (`firstColsToPin`) e o tamanho, entram no fim os campos usados, e as de mensagem/comunicação e de UFED novas vão para logo depois das primeiras (correção de extração 2026-12-01, revisão do T097) | `ColumnsManagerUI.java:52,116-119,179-256,333-334`, `ColumnsManager.java:109,117-122,157-158,239-272`, `UICaseSearchFilterListener.java:61`, `AnalysisConfig.java:24,76-78` | **paridade** (2026-12-04, T162 `43f4e4dcb`) | SWTBot (T162): `ColumnsDialogTest` — caixa com o texto legado, ligada por padrão; desligada, a busca `isDir:true` não muda as colunas; ligada, a mesma busca mostra todos os campos da amostra legada (lidos direto do índice) e só mantém fora dela as primeiras colunas e o tamanho; a listagem do caso inteiro não muda as colunas — + harness `AutoManagedColumnsTest` (regra sobre campos sintéticos) e `AutoManagedColumnsCaseTest` (`-Dcase.dir`: busca `isDir:true`, 35.632 de 502.283 itens, 51 na amostra, 42 campos em uso, os mesmos lidos direto do índice); amostra sem diálogo de progresso: divergência DV-24 (§18), a aprovar no T058; as trocas ficam em memória e o layout gravado volta ao fechar o caso; revisão independente (2026-12-04, `56c2d27c4`): a caixa ligada por padrão é conferida na primeira abertura do diálogo, em qualquer ordem dos testes, contra o `autoManageCols` do caso, e o total que decide se o result set é o caso inteiro é o do source em que ele foi calculado (near-live); com uma ordenação ativa (T164, 2026-12-05, `a4acb49c9`: `ColumnsDialogTest.theColumnsFollowEachSortedSearchAndAHeaderClickLeavesThem`), a busca ordenada pelas chaves da sessão ainda reorganiza as colunas, com a amostra na ordem do engine (`ResultSet.engineOrder`, como o legado amostra o modelo sob a visão ordenada), e o clique no cabeçalho não mexe nelas (guarda pelo marcador `ResultSet.fromSort`) |
| TB-14 | Seleção depois de uma mudança de resultado: uma busca ou um filtro novo limpa a seleção (e os viewers), a ordenação devolve o destaque ao item líder, e as ações sobre os destacados (Espaço, Ctrl/Alt+R/P/F/D, teclas de bookmark, menu, gerenciador de bookmarks, exportações, similares) agem sobre todas as linhas destacadas, também as nunca pintadas da tabela virtual | `UICaseSearchFilterListener.java:47-60`, `ResultTableListener.java:82-89`, `ResultTableRowSorter.java:126-149`, `BookmarksManager.java:550-551` | **paridade** (2026-12-06, T168 `555280e37`, `9cf863f7a`, `2f380ef10`) | SWTBot `ResultsSelectionTest` (T168, 5 testes): depois de busca, filtro de duplicatas (ligado e desligado), duas ordenações pelo cabeçalho e um recarregamento near-live, nenhuma linha destacada mostra item diferente da seleção compartilhada e do que os viewers mostram (amostra de até 100 linhas destacadas, as nunca pintadas inclusive; viewers sem carga pendente) — a busca e o filtro limpam o destaque, a galeria e os viewers; a ordenação destaca só o item líder, na linha nova, e a galeria o segue; o recarregamento mantém os itens destacados e a mesma seleção; Ctrl+A no resultado de 502.283 linhas destaca e publica todas, e o Adicionar do gerenciador de bookmarks põe as 502.283 num bookmark (contagem == total, também a última linha, nunca pintada); Espaço com o result set novo já ativo e a tabela ainda com as linhas anteriores marca o item visto destacado, não o do resultado novo — + unitários `CheckActionsTest` (linhas fora do tamanho, a primeira linha dentro decide, Ctrl/Alt+R/P/F/D sem Job), `SelectionCarryTest` (o que cada mudança mantém) e `SearchServiceNearLiveTest` (linhagem do `ResultSet`). Ctrl+A: a list view do `Table` do SWT no Windows não tem a tecla (sonda de 2026-12-06), e a tabela a trata como o `selectAll` do `JTable` (keybindings-map); a galeria não tem Ctrl+A (achado do T168, sem tarefa) |

## 3. Tabelas auxiliares (FR-007)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| TA-01 | Aba de subitens do item selecionado | `subItemTable` | pendente (evidência no T151; teto de 1000 linhas: DV-03 no §18) | SWTBot (T019) |
| TA-02 | Aba do item pai | `parentItemTable` | pendente (evidência no T151; teto de 1000 linhas: DV-03 no §18) | SWTBot |
| TA-03 | Aba de duplicatas (por hash) | `duplicatesTable` | pendente (evidência no T151; teto de 1000 linhas: DV-03 no §18) | SWTBot |
| TA-04 | Abas de referências / referenciado-por | `referencesTable`, `referencedByTable` | pendente (evidência no T151; teto de 1000 linhas: DV-03 no §18) | SWTBot |
| TA-05 | Aba de referências de arquivos `known.met` do eMule com o tipo novo `application/x-emule-known-met` (upstream #2424/#3076) e com o legado `application/x-emule` (casos processados antes): os itens referenciados saem do hash eDonkey. Na aba "referenciado por" a consulta não depende do tipo, mas selecionar um `known.met` na lista rola a pré-visualização HTML dele até a entrada do item (o #3076 estendeu a rolagem ao tipo novo) | `ReferencingTableModel.java:86` (`KnownMetParser.isKnownMetMimeType`); rolagem: `ReferencedByTableModel.java:61-75` (`HtmlLinkViewer.setElementNameToScroll`) | pendente (T134 — a consulta das referências já usa o mesmo `KnownMetParser.isKnownMetMimeType`, `RelatedItemsQueries.java:108`, adaptação `fea23d972`, sem teste dedicado; a rolagem entra com o viewer de chats e prévias com links SWT do T134) | harness (`RelatedItemsQueries.referencing` com os dois tipos de `known.met`) + manual (rolagem, T134) |
| TA-06 | Ir para o item pai e ir para o chat (rolando até a mensagem; habilitado para mensagens de chat, mensagens UFED e vCards com remetente e destinatário) — menu de contexto | `MenuClass.java:271-286`, `MenuListener.java:476-491` | pendente (T134 — a rolagem do viewer de chat até a mensagem, `PARENT_VIEW_POSITION`, com o viewer de chat do T134, decisões DS-03/DS-04; 2026-12-06, T153 `1c1656a72`: "Navegar para item pai na árvore" no menu de contexto da tabela e da galeria, habilitado com caso aberto, traz à frente a árvore de evidências com a pasta pai do primeiro item destacado escolhida e as pastas acima expandidas — com a árvore ainda carregando, a navegação espera a carga —, e a escolha filtra o resultado pela pasta, como o clique nela e como o `navigateToParent` legado (`EvidenceTreePart.navigateToParent`, `EvidenceTreeModel.parentPath`); "Navegar para posição no chat pai" tem a habilitação legada — mensagem de chat, mensagem UFED e vCard com remetente e destinatário, `ParentChat` (core) — e mostra nos viewers o chat do primeiro item destacado, sem mudar as linhas e o destaque do resultado nem os itens relacionados, como o `FileProcessor` legado sem `listRelated`, ou a mensagem legada `MenuListener.ChatNotFound` quando o item não tem pai: DV-61; correção de extração 2026-11-30, G6) | SWTBot (T153): `ContextMenuViewsTest.goToParentSelectsTheFolderOfTheItemInTheEvidenceTree` — um item a duas pastas de profundidade: a árvore à vista, com a pasta pai escolhida, e o resultado filtrado por ela, menor e com o item; `goToChatShowsTheChatOfAMessageInTheViewers` — uma mensagem com chat: a seleção compartilhada é o chat, com a origem `iped.rcp.views.results.goToChat`, e a tabela mantém as linhas (pulado na cópia do caso de referência, que não tem mensagem de chat); `theMenuHasTheLegacyItemsInTheirGroups` — a habilitação do "ir para o chat" no item da primeira linha igual à regra legada (`ParentChat.isEnabledFor`); a perna da rolagem fica com o T134 |
| TA-07 | Coluna de marcação nas tabelas auxiliares (caixa editável com o mesmo estado da coluna de marcação da tabela de resultados) | `BaseTableModel.java:62-76,85-87`, `BookmarksController.updateUISelection` | **paridade** (2026-12-06, T172 `255e773a3`; correção de extração 2026-12-06, integração da onda 2: até então as tabelas auxiliares não tinham coluna de marcação) | SWTBot (T172): `AuxTablesTest` — com o pai destacado, a caixa de um filho na aba de subitens marca e desmarca o item no modelo, na coluna de marcação da tabela e na caixa da célula da galeria (lida da tela), com a contagem de marcados do modelo (`getTotalChecked`) seguindo; a coluna de marcação da tabela e o Ctrl+P/Alt+P da galeria aparecem nas abas de subitens e do pai; a RCP não mostra contagem de marcados (o contador "marcados / total" da caixa do topo da janela legada, `App.checkBox`, não tem linha — achado do T172) |

## 4. Galeria (FR-008)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| GA-01 | Miniaturas de imagens com carregamento incremental | `GalleryTable`, `GalleryModel` | **paridade** (2026-06-12) | SWTBot (T024 verde — galeria virtual espelha o resultado ativo; pipeline de decode 1:1 do `GalleryModel`). Desde o T122 (2026-12-01, `35b7e86cd`) a decodificação passa pela fronteira headless `iped.rcp.core.awt` (pixels `ArgbImage` → `SwtImageData`, sem AWT na galeria): harness `GalleryThumbParityTest` (`-Dcase.dir`, numa JVM filha) — 50 miniaturas da cópia descartável, todas idênticas pixel a pixel ao caminho anterior (só imagens: a amostra não achou vídeo com miniatura; 12 itens sem miniatura nos dois caminhos) —, `FiltersGalleryTest` verde, inclusive o `imageSearchShowsThumbnailsInTheGallery` (miniaturas de uma busca `type:jpg` no produto), na suíte completa de 2026-12-01 |
| GA-02 | Miniaturas de vídeo (frames múltiplos no hover/tile) | `GalleryModel` | pendente (lacuna T105 — `GalleryThumbProvider.setUseVideoThumbsInGallery` sem toggle na UI; as fachadas `AwtImages.videoFrames`/`bestFramesFit`, `blur` e `grayscale` que o T105 usa existem desde o T122, `35b7e86cd`) | manual |
| GA-03 | Tamanho de célula ajustável (zoom da galeria) | `GalleryTable` | pendente (zoom de célula entregue no T069; falta a perna SWTBot — T151) | SWTBot |
| GA-04 | Seleção/marcação sincronizadas com a tabela; atalhos próprios | `GalleryTable` (getKeyStroke) | **paridade** (2026-12-05, T106 `e9470385d`) | SWTBot (T106): `FiltersGalleryTest.aTableSelectionSelectsAndScrollsTheGallery` (a seleção da tabela seleciona a célula e rola até ela), `shiftArrowsAndShiftClickSelectFromTheAnchorAndTheTableFollows` (âncora e líder do `GalleryTable`: Shift+setas e Shift+clique a partir da âncora; a tabela segue a galeria), `theCellCheckBoxAndTheTableCheckColumnAreTheSameState` (a caixa da célula e a coluna de marcação da tabela são o mesmo estado) e `spaceAndTheCheckKeysActOnTheSelectedCells` (Espaço, Ctrl+P/Alt+P); galeria→seleção desde o T085; limite de 10.000 células selecionadas: DV-25 no §18; `Home`/`End`: DV-27; teclas de bookmark desde o T108 (KB-04: `QuickBookmarkKeysTest.theKeyAddsTheHighlightedItemsAndAltKeyRemovesThemInTheTableAndTheGallery`); atalhos por SO: perna manual do T106, reaberto em 2026-12-06 (Windows num release integrado; Linux no T154) |
| GA-05 | Rolagem responsiva com ≥ 100 mil imagens (SC-004) | `GalleryModel` cache | pendente | smoke (T056) (parcial: T024 rola 502k itens virtuais sem bloquear a UI thread > 1 s) |
| GA-06 | Menu de contexto pelo botão direito na galeria: o mesmo menu da tabela, com as mesmas habilitações, sobre os itens destacados | `GalleryListener.java:87-92`, `ResultTableListener.java:155-171,186-205` | **paridade** (2026-12-06, T170 `2bee23a41`; correção de extração 2026-12-06, integração da onda 2: a galeria não tinha menu) | SWTBot (T170): `FiltersGalleryTest.theRightClickOpensTheMenuOfTheTableOverTheSelectedCells` — na cópia do caso de referência, o botão direito numa de duas células destacadas mantém a seleção e abre o menu da tabela, igual item a item (textos, ordem, submenus e habilitações) ao menu da tabela sobre as mesmas linhas; "marcar destacados" e "desmarcar destacados" põem o estado das duas células (a coluna de marcação da tabela segue) sem tocar a terceira, e o gerenciador de bookmarks aberto pelo menu adiciona as duas a um bookmark; os dois menus saem de um só construtor (`ResultMenu`), então os itens novos do T153 entram nos dois; botão direito numa célula não destacada: DV-50 |
| GA-07 | Ícone das cores dos bookmarks do item na célula da galeria, com a lista de bookmarks como dica | `GalleryCellRenderer.java:104-109`, `GalleryCellEditor.java:101-106` | pendente (T171, `6c4997d83`: o ícone das cores dos bookmarks do item antes do nome, na linha do nome sob a miniatura, e a lista de bookmarks como dica sobre essa linha, separados por uma barra vertical entre espaços, com as barras dos nomes dobradas, como o `Util.concatStrings` legado; a troca de cor repinta as células; falta a conferência manual lado a lado com o Swing no caso de referência, com screenshots no Windows e no Linux — T058/T154; disposição da célula: DV-51; correção de extração 2026-12-06, integração da onda 2: fora da linha do T110) | SWTBot (T171: `TableIconsTest.theGalleryAndTheBookmarkManagerShowTheBookmarkIcons` — o ícone na cor do bookmark na célula, conferido nos dados da célula e na tela, e a dica com o nome sobre a linha do nome, nenhuma sobre a miniatura, repintados na troca de cor pela grade e por fora, cor fora da paleta inclusive; screenshots Windows `t171-gallery-*`) + harness (`BookmarkIconRasterTest`, o ícone contra o legado) + manual (screenshots Windows e Linux) |

## 5. Árvores de navegação (FR-009)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| AR-01 | Árvore de evidências/filesystem (lazy), filtro por subárvore | `TreeViewModel`, `TreeListener` | pendente (evidência no T151 — filtro por subárvore; a navegação já é coberta pelo `CaseSwitchTest`) | SWTBot (T027) (implementado — queries/filtros 1:1; sem teste SWTBot dedicado ainda) |
| AR-02 | Árvore de categorias com contagens, seleção múltipla combinável | `CategoryTreeModel` | **paridade** (2026-06-12) | SWTBot (T024 — seleção no produto filtra à contagem do label) + harness (T025 — contagem == árvore == composição legada) |
| AR-03 | Árvore de bookmarks (cores, contagens) | `BookmarksTreeModel` | pendente (T110, `e7f127480`: ícone na cor de cada bookmark, cinza no "[Sem Marcadores]", ícone `bookmarks-root` na raiz, contagem depois do nome só quando maior que zero e comentário como dica, como o `BookmarkTreeCellRenderer`; falta a conferência manual lado a lado com o Swing no caso de referência, com screenshots no Windows e no Linux — T058/T154; a cor é lida e gravada como RGB inteiro pela fronteira `AwtBookmarkValues` desde o T122, `35b7e86cd`, com o round-trip do `BookmarkRoundTripTest` verde; o contorno do ícone segue a cor de frente da árvore, não a de seleção: DV-47) | SWTBot (filtro de seleção validado no harness T025; `TableIconsTest` do T110: ícone na cor do bookmark e contagem depois do nome, repintados na troca de cor e conferidos na tela) + harness (T110: `BookmarkIconRasterTest` e `BookmarkColorsTest`, ícone e cores contra o legado) — união com "[Sem Marcadores]": DV-05 no §18 |
| AR-04 | Árvore de filtros de IA | `AIFiltersTreeListener`, `AIFiltersConfig.json` | pendente (evidência no T151) | SWTBot (implementado — porte do `AIFiltersLoader`; sem evidência dedicada) |

## 6. Metadados / facetas (FR-010)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| MD-01 | Agregação de valores por campo (contagens ordenáveis) | `MetadataSearch`, `ValueCount` | **paridade** (2026-06-12) | harness (T025 — contentType particiona o resultado; cada valor == query legada `field:"valor"`) |
| MD-02 | Faixas numéricas e monetárias | `RangeCount`, `MoneyCount` | **paridade** (2026-06-12) | harness (T025 — ranges de `size` == queries `[min TO max]`; `MoneyCount` portado 1:1, sem leg específica — caso sem `regex:MONEY`) |
| MD-03 | Filtrar por valores selecionados (combinável) | `ValueCountQueryFilter` | **paridade** (2026-06-12) | harness (T025 — `ValueCountFilter`/`getIdsWithOrd` com o mesmo aggregator dos counts; valores e ranges) |
| MD-04 | Painel de metadados do item selecionado | `metadataPanel` | pendente (evidência no T151; a part Metadados do item é reescrita em SWT no T131) | SWTBot |
| MD-05 | Valores selecionados de facetas de valor literal (`Regex:*`, NER, `yara:match:*`) entram nos termos e na consulta de realce (Texto e Ocorrências), somados aos termos da query | `MetadataPanel.getHighlightTerms`/`getHighlightQuery` (`MetadataPanel.java:419-447,449`), `UICaseSearchFilterListener.saveHighlightTerms` (`UICaseSearchFilterListener.java:75-89`) | **paridade** (2026-12-05, T096, branch `w2/text`, `1bcc903ad` e `9e9874432`; antes a RCP realçava só a query. O "Filtrar" do painel de metadados leva o `FacetHighlight` dos valores selecionados no `ValueCountFilter`, e o `SearchService.getHighlight()` junta os termos e a query dele aos da busca para o `ViewerInput` e o `getHighlightTerms()`; como na RCP quem filtra é o "Filtrar" e no legado a própria seleção da lista, o realce segue o filtro aplicado: "Limpar" o tira e uma busca nova o mantém) | harness (T096): `FacetHighlightParityTest.facetScriptHighlightsTheLegacyUnion` — roteiro fixo de facetas na cópia do caso (sem faceta, valores de `Regex:EMAIL` e de `yara:match:*`, busca `content:linux` com a faceta regex, categoria e `yara:tag` sem termos, teto de 1.024 termos com os valores de `Regex:URL`, "Limpar"), termos e query iguais aos do `saveHighlightTerms` legado portado em cada passo, e Texto/Ocorrências dos itens com ocorrência iguais ao oráculo do `TextHitsParityTest` —; unitário `FacetHighlightTest` (prefixos, o de NER inclusive, teto, ordem, `removeIllegalChars`, slot `metadata`); SWTBot `FacetHighlightViewerTest.literalFacetValuesAreHighlightedUntilCleared` (o valor filtrado é o termo, as Ocorrências o listam e o Texto o realça; "Limpar" tira) e `otherFacetsAddNoHighlight` (categoria não acrescenta termo). NER só no unitário: a cópia do caso não tem entidades nomeadas; revisão da onda 2 (2026-12-05, `da2ee6206`): o mesmo passo `content:linux` com a faceta regex, ordenado por nome e na timeline, mantém termos e query |
| MD-06 | Painel de facetas com grupos de propriedades, escala sem faixas/linear/log para campos numéricos e ordenação por contagem ou alfabética | `MetadataPanel` (`MetadataPanel.java:89-125,288-289`) | **paridade** (2026-12-05, T109, branch `w2/text`, `022ba2769`, `100302909`, `014e58458` e `607ae1a68`; antes o `MetadataPanelPart` só tinha campo + Atualizar/Filtrar/Limpar. Agora tem o combo de grupos do `FieldGroups`, as propriedades do grupo como o `updateProps`, a ordenação por contagem ou alfanumérica e a escala sem faixas/linear/log habilitada só para campo numérico; escolher a propriedade conta, outra escala reconta, outra ordenação só reordena e mantém os valores escolhidos, escolher o grupo não conta e o "Limpar" esvazia o painel como o reset legado. Fica de fora a base da contagem, do T030: a RCP conta sobre o resultado ativo, com o filtro de faceta aplicado, e o legado reconta sem o próprio filtro — é a MD-07, T175; os filtros de propriedades e de valores e a cópia dos valores do painel legado são as MD-08..MD-10, T176) | harness (T109): `FacetPanelParityTest.groupsScalesAndSortAsTheLegacyPanel` — o oráculo é o próprio `MetadataPanel` Swing sobre o `MetadataSearch` legado, numa JVM filha com display: os mesmos 20 grupos e as mesmas 919 propriedades por grupo, na mesma ordem; `size` nas três escalas com as mesmas faixas, contagens e textos sobre a listagem (502.283 itens: 48.421 valores, 2 faixas lineares, 11 log) e sobre `content:linux` (109.917 itens), alternando a ordenação; 6 outros numéricos e categoria, `Regex:MONEY`, texto, data, evento, `yara:tag`, regex e `yara:match:` alternando a ordenação; a escala só nos numéricos; a propriedade mantida entre grupos; o reset —; SWTBot `FacetPanelTest` (4 testes: grupos e propriedades sem contar, escalas de `size` iguais ao agregador sobre o resultado ativo, propriedade mantida entre grupos, ordenação das categorias com os valores escolhidos mantidos, "Limpar") |
| MD-07 | Recontagem do painel de facetas com valores escolhidos: a listagem refeita com o próprio filtro suspenso e as contagens sobre ela; a seleção depois da recontagem conforme a ação (Atualizar desmarca os valores; outra propriedade marca os `ValueCount` iguais aos escolhidos, que se comparam só pelo `ord`; outra escala segue a última ação do painel) | `MetadataPanel.java:278-322,324-348,358,395-402,502-511` (`populateList` com `updatingResult`, `updateList`, `updateAction`, `isFiltering`, escala), `ValueCount.java:49-55` | pendente (T175; correção de extração 2026-12-06, integração da onda 2: a "base da contagem" que a MD-06 deixava de fora; hoje a RCP conta com o filtro de faceta aplicado e cada recontagem desmarca os valores; descrição por ação corrigida na auditoria da integração da onda 2, 2026-12-06: a anterior mantinha os valores em toda recontagem, o que o Atualizar do legado não faz) | harness (`FacetPanelParityTest`) + SWTBot (`FacetPanelTest`) |
| MD-08 | Filtro dos nomes de propriedades do grupo (campo com a dica "[Propriedades] ↑", a cada tecla, sem diferenciar maiúsculas) | `MetadataPanel.java:98,164-178,202-220` | pendente (T176; correção de extração 2026-12-06, integração da onda 2) | SWTBot (`FacetPanelTest`) |
| MD-09 | Filtro dos valores contados por texto (campo com a dica "[Valores] ↓", no Enter; não muda as contagens) | `MetadataPanel.java:95,191,222-254,364-365` | pendente (T176; correção de extração 2026-12-06, integração da onda 2) | SWTBot (`FacetPanelTest`) |
| MD-10 | Copiar os valores listados para a área de transferência, um por linha, na ordem da lista (botão com a dica "Copiar para a área transf.") | `MetadataPanel.java:96,136-139,187,256-276,367-368` | pendente (T176; correção de extração 2026-12-06, integração da onda 2) | SWTBot (`FacetPanelTest`) |

## 7. Filtros e similaridade (FR-013/016)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| FI-01 | Combinação E/OU/NÃO de filtros ativos | `FilterManager`, `filterdecisiontree` | **paridade** (2026-06-12) | harness (T025 — OR/AND/NOT/árvore mista (leaf de result-set) == álgebra de conjuntos; avaliação por bitsets como o `CombinedFilterer`) — ordem fixa do pipeline: DV-04 no §18 (afeta também a GR-04 com duplicatas ligadas) |
| FI-02 | Filtros salvos: criar, aplicar, persistir no formato atual | `FiltersPanel` | pendente (evidência no T151; a entrada pelo menu de contexto entrou no T153 — 2026-12-06, `1c1656a72`: "Gerenciar Filtros" no menu de contexto da tabela e da galeria traz à frente o painel de filtros, com o foco na lista dos filtros salvos, `NavigationActions.manageFilters`; o legado abre o diálogo `FilterManager`: DV-54; SWTBot `ContextMenuViewsTest.manageFiltersBringsTheFiltersPanelToTheFront`) | SWTBot + harness (parcial: harness T025 carrega/compõe o formato atual; perna SWTBot do diálogo pendente) |
| FI-03 | Filtros default pré-instalados | `conf/DefaultFilters.txt` | **paridade** (2026-06-12) | harness (T025 — DefaultFilters.txt do caso carregado, OBSOLETE removido, expressões compostas == baseline) |
| FI-04 | Filtro de duplicatas | `DuplicatesFilterer` | **paridade** (2026-06-12) | harness (T025 — porte do `DynamicDuplicateFilter`) + SWTBot (T024 — toggle no produto combinado com categoria) |
| FI-05 | Entrada especial `[Chats with Selected Messages]` do combo de filtros: só os chats com mensagens marcadas no viewer de chat (upstream #3018/#3027) | `FilterManager.ChatsSelMessagesFilter` (`FilterManager.java:504-513`, entrada em `:169`; rótulo em `App.java:290`) → `IMultiBookmarks.filterChatsWithSelectedMessages` (`IMultiBookmarks.java:120`) | pendente (porte T112 — a RCP não tem as entradas especiais do combo de filtros) | harness + SWTBot (T112) |
| FI-06 | Filtro padrão "Possibly Produced" (`modToInternalTimeDiff:[-60 TO 60]`, metadado calculado no processamento pelo `RefineMetadataTask.js`; upstream #2934/#2935), listado com o nome localizado; no mesmo PR, o rótulo EN do filtro padrão "Possibly encrypted (entropy)" passou a "Possibly Encrypted (entropy)" (`cbd8040a3`, `68e1e8c7a`) | `conf/DefaultFilters.txt` + `iped-filters*.properties` | **paridade** (2026-11-29, re-baseline T090) | herdado pela configuração do caso: o `SavedFiltersStore` lê o `<caso>/iped/conf/DefaultFilters.txt` (`SavedFiltersStore.java:48`) e localiza o nome pelo `iped-filters` (`:109-110`), e o `FiltersPanelPart` lista o resultado (`FiltersPanelPart.java:206-208`); conferência pontual no código, sem exercitar a GUI. Só existe em casos processados com o release mesclado, na RCP e no Swing (a cópia do caso de referência, pré-merge, não tem o filtro nem o metadado) |
| FI-07 | Árvore de filtros combinados montada por arrastar e soltar (Ctrl+arrastar copia o nó), com a dica "arraste e solte filtros…" quando vazia e um nó selecionado por vez (o arrastar e soltar já existia no baseline; a dica, a seleção única e a cópia vêm do upstream #2256) | `FiltersPanel.java:134-167,246,275-283`, `FilterTransferHandler`; chave `iped.app.ui.filterdecisiontree.CombinedFilterer.dragAndDropTooltip` | divergência justificada — pendente de aprovação do usuário: a RCP monta a árvore pelos botões AND/OR/+/NOT/X/Atualizar, sem arrastar e soltar (`FiltersPanelPart.java:144-168`), e a dica descreve um gesto que ela não tem; a seleção única já é igual (`SWT.SINGLE`, `:132`); alternativa: portar o arrastar e soltar com o DnD do JFace | código (a FI-01 cobre a semântica da combinação) |
| FI-08 | Entrada especial `[Checked]` do combo de filtros: só os itens marcados | `FilterManager.CheckedFilter` (`FilterManager.java:493-502`, entrada em `:168`; rótulo em `App.java:289`) → `IMultiBookmarks.filterChecked` | pendente (porte T112; correção de extração do re-baseline T090: o filtro já existia no baseline `514485a9d` e não tinha linha) | harness + SWTBot (T112) |
| FI-09 | Filtros ativos (bookmarks, valores de metadados) continuam válidos depois de um recarregamento quase-ao-vivo, sem erro "Filtered search failed" | novo (FR-029; a UI Swing não tem recarregamento) | pendente (T156; achado G9) | harness (`NearLiveReloadTest` com filtros ativos) |
| SI-01 | Busca por imagens similares (a partir de item/arquivo externo) | `SimilarImagesFilterer` | pendente ("arquivo externo": T107 no código em 2026-12-05 — referência igual byte a byte à da cadeia legada (`ExternalReferencesTest`) e, num caso processado com o perfil `forensic`, o mesmo conjunto, os mesmos scores e a mesma ordem do Swing, salvo a ordem dos empates, DV-01 (`ExternalSimilarityParityTest`); falta o manual; a ordenação devolvida ao limpar o filtro é a SI-04, T173) | harness (T025) (leg implementada e guardada por capacidade: skip no caso de referência sem `imageSimilarity`; rodar contra caso com a task habilitada); arquivo externo: `ExternalSimilarityParityTest` (mesma guarda com `-Dcase.dir`; caso processado com `-Diped.install.dir`) e SWTBot `ExternalSimilarityTest` + manual |
| SI-02 | Busca por faces similares | `SimilarFacesSearchFilterer` | pendente (a partir de arquivo externo: T107 no código em 2026-12-05 — o item de referência igual ao do extrator legado (`ExternalReferencesTest`); sem reconhecimento facial na instalação (sem Python/JEP ou sem os módulos), aviso i18n `RcpFaceSimilarity.*` em vez de buscar (SWTBot `ExternalSimilarityTest`; perna de caso processado do `ExternalSimilarityParityTest`, "unavailable MODULES" no `rel-1b`); falta a perna num caso com `face_encodings` e o manual; o diálogo de opções da busca é a SI-05, T174, e a ordenação devolvida ao limpar o filtro, a SI-04, T173) | harness (leg implementada e guardada: skip sem `face_encodings` no caso); arquivo externo: `ExternalSimilarityParityTest` (mesma guarda) e SWTBot `ExternalSimilarityTest` + manual |
| SI-03 | Busca por documentos similares | `SimilarDocumentFilterer` | **paridade** (2026-06-12) | harness (T025 — query do `SimilarDocumentSearch` (70%) composta == baseline) |
| SI-04 | Limpar o filtro de imagens ou de faces similares devolve a ordenação de antes da busca, se a tabela ainda estiver ordenada pelo score | `SimilarImagesFilterActions.java:39-51,131-140`, `SimilarFacesFilterActions.java:69-82,182-193` | pendente (T173; correção de extração 2026-12-06, integração da onda 2: fora da linha do T164; hoje a ordenação por score segue depois de limpar o filtro) | SWTBot (`ExternalSimilarityTest`) + unitário |
| SI-05 | Diálogo de opções da busca de faces similares: faces da referência clicáveis, Todas/Nenhuma com a contagem, score mínimo (1–100, passo 5) e modo OU/E (com mais de uma face), OK desligado sem face, Cancelar sem busca | `SimilarFacesFilterActions.java:62-63,169-180`, `SimilarFacesOptionsDialog.java:71-130,188-251,273-330,353-378` | pendente (T174; correção de extração 2026-12-06, integração da onda 2: diferença (a) do T107; hoje a RCP busca com os padrões do diálogo, sem ele) | SWTBot (`ExternalSimilarityTest`) + harness num caso com `face_encodings` (guardado por capacidade) |

## 8. Viewers de conteúdo (FR-011)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| VW-01 | Texto extraído com realce e navegação entre ocorrências (botões anterior/próxima do chrome do viewer, `App.java:1191-1203`; correção de extração 2026-12-06: a descrição dizia "atalhos Q/W = anterior/próxima", mas o Ctrl+Q/Ctrl+W é o desfoque e os tons de cinza da galeria, KB-01) + lista de ocorrências (`App.Hits`): realce por fragmentos do Lucene (até 10.000 ocorrências), progresso com contagem e cancelar, primeira ocorrência selecionada, contagem no título da aba Ocorrências, Ctrl+C copia linhas, clicar numa ocorrência traz o Texto à frente | `TextViewer`, `TextParser`, `TextHighlighter`, `App.java:1191-1203`, `HitsTable`/`hitsDock` | pendente (2026-11-30: a exibição atual é um `JTextArea` Swing num bridge, `RcpTextViewer.java:47,51-77`, com corte em 2M caracteres e 5.000 ocorrências por casamento literal, `TextExtraction.java:26`, `TextHitFinder.java:19` — achado C9; reescrita SWT no T129; 2026-12-05: Texto e Ocorrências em SWT no T129, branch `w2/text`, `ec89fb7b3`…`038c59e44`: contagem, offset de cada fragmento e termos realçados iguais ao oráculo do `getHighlightedFrags` em termo, frase, curinga e prefixo, com texto acima de 2M caracteres; contagem no rótulo, Ocorrências → Texto, anterior/próxima, Ctrl+C de linhas com CRLF e o S4 de 200 MB sem travar no SWTBot; faltam a amostra contra a aba Ocorrências do Swing e as pernas manuais Windows e Linux; os "atalhos Q/W" da descrição são o Ctrl+Q/Ctrl+W da KB-01, `App.java:905/912`, desfoque e tons de cinza, e anterior/próxima são os botões do chrome, `App.java:1191-1203`, portados) | harness (oráculo Lucene) + SWTBot + manual Windows e Linux (T129); T129 (2026-12-05): `TextHitsParityTest.hitsAndTextMatchTheLegacyViewer`, `TextHitsViewerTest` |
| VW-02 | Hex: área hex/texto só leitura paginada, posição e seleção em 4 bases, charset com filtro, Ctrl+C/F/G, menu com regras de habilitação, busca texto/hex (charset, relativa ao início ou ao cursor, até 10.000, caixa) com progresso, tempo restante e cancelar, ir para posição/ocorrência, selecionar bloco e configurações completas | `HexViewerPlus.java:228-2611,3011-3134`, `HexSearcherImpl.java:34-200` | pendente (2026-11-30: a exibição atual é o `HexViewerPlus` Swing num bridge; reescrita SWT no T130; configurações: DS-09; 2026-12-05: hex SWT do T130 na base do T126 — `Canvas` virtual próprio, busca num Job, diálogos JFace —, com o harness e o SWTBot verdes; faltam a persistência das configurações, DS-09, e a perna manual em Windows e Linux) | harness (posições de busca) + SWTBot + manual Windows e Linux (T130); T130 (2026-12-05): harness `HexViewerParityTest` (busca de texto em 4 charsets e hex nas posições do laço legado com o KMP legado; 5 GiB com no máximo 2000 páginas em memória; formatos; nenhuma referência a `org.exbin.deltahex`) e SWTBot `HexViewerTest` (Ctrl+F/G/C no canvas, seleção de bloco, Ctrl+A, configurações, 5 GiB no canvas) |
| VW-03 | Imagens: zoom (botões, clique, roda; 0,1–10; ajuste inicial ≤ 2×), girar, ajustar à janela/largura, brilho, cinza, blur, faces detectadas e filtro de idade com cores, mover arrastando, orientação EXIF, fallbacks ImageMagick e miniatura EXIF, copiar imagem | `ImageViewer.java:171-239,404-660`, `ImageViewPanel.java:112-340` | pendente (T132; 2026-12-05: porte SWT feito no `iped.rcp.viewers.image` — zoom por botões, clique e roda entre 0,1 e 10 com ajuste inicial ≤ 2×, girar, ajustar à janela/largura, brilho, cinza, blur, faces detectadas e filtro de idade com cores, arrastar, orientação EXIF, fallbacks ImageMagick e miniatura EXIF, copiar imagem —, com os pixels do `ImageViewer` legado no `ImageViewerParityTest` (fixtures e caso) e os limites conferidos no SWTBot `ImageViewerTest.toolsFollowTheLegacyLimits`; falta a conferência manual no Windows e a perna Linux, T154) | harness (pixels) + SWTBot + manual |
| VW-04 | Áudio: cartão de transcrição (texto, confiança, duração, tipo) com botão tocar que abre o arquivo no aplicativo padrão — **sem player embutido** (correção de extração 2026-11-30: a descrição original "player embutido" não corresponde ao legado); vídeo: VW-26 | `AudioViewer.java:121-254` | pendente (T134) | manual |
| VW-05 | HTML/e-mail/chats (renderização segura, anexos clicáveis) | `HtmlViewer`, `HtmlLinkViewer`, `EmailViewer`, `MsgViewer` (JavaFX `JFXPanel`) | pendente (T133 HTML simples, T134 chats e prévias com links, T135 e-mail e MSG — `Browser` SWT) | SWTBot + manual |
| VW-06 | Documentos Office (LibreOffice) | NOA/nativeview (`LibreOfficeViewer`) | pendente (T095 — o `LibreOfficeViewer` é AWT/NOA e não pode ser hospedado sob o FR-031; forma conforme a decisão DS-02) | manual |
| VW-07 | PDF: salvar cópia, imprimir, painel (sumário, miniaturas), navegação de páginas, zoom, tela cheia, ajustar, girar, realce automático dos termos com navegação, mensagem de PDF inválido, copiar página | `IcePDFViewer.java:43-44,123-174,217-325` | pendente (T136 — decisão DS-01) | SWTBot + manual |
| VW-08 | CAD e arquivo referenciado | `CADViewer`, `ReferencedFileViewer` | pendente (T095 — CAD e referenciado em SWT) | manual |
| VW-09 | Troca de viewer por tipo no multi-viewer (último viewer compatível, ordem legada) e aba de metadados do viewer | `ViewerController`/`MultiViewer` (`MultiViewer.java:88-96`, `ViewerController.java:105-137`) | pendente (2026-11-30: T126/T131 — multi-viewer SWT e part Metadados; a remoção da troca automática de aba é a DV-06 do §18; 2026-12-04: o `SwtMultiViewer` do T126, `e397ed4fc`, elege o último viewer registrado que suporta o tipo ou um tipo pai e limpa os outros — por ora só o `LegacyPreviewFallbackViewer` está registrado, até o T095 e os T132–T136 —; faltam a part Metadados, T131, o `ViewerStackTest` do T142 e o manual) | SWTBot (`ViewerStackTest`, T142) + manual Windows e Linux |
| VW-10 | Degradação graciosa com ferramenta externa ausente | `ViewerController` | pendente (T128 sem WebView2/WebKitGTK; T095 sem LibreOffice ou CaffViewer; T132 sem ImageMagick) | manual |
| VW-11 | Pré-visualização usa o arquivo de visualização/preview gerado no processamento (`viewItem`, tipo detectado pelo Tika); Texto/Metadados/Hex usam o item original | `FileProcessor.java:167-171`, `ViewerController.loadInViewer`/`updateViewType` (`ViewerController.java:333-375`) | pendente (lacuna T094, sobre o pipeline SWT do T126; 2026-12-05: feito no código pelo T094 — a Pré-visualização recebe o `viewItem` de `IndexItem.getItem(doc, case, true)` com o tipo detectado pelo Tika (`ItemAccessService.resolveForViewers`/`viewType`), Texto/Metadados/Hex o item original —, com `ViewItemParityTest` (17 itens com preview em 5 tipos: mesmo SHA-256 e mesmo tipo do caminho legado) e SWTBot `ViewItemTest`; falta o manual: preview de chat lado a lado com o Swing e arquivo de view num caso com pasta `view`) | harness + manual (T094) |
| VW-12 | Realce das faces similares na imagem após busca por faces similares | `FileProcessor.java:178-183` (`ImageViewer.HIGHLIGHT_LOCATION`) | pendente (lacuna T094 + sobreposição de faces do viewer de imagem SWT, T132; 2026-12-05: a sobreposição está feita — o `FaceOverlay` desenha em vermelho os locais com o prefixo literal `iped.viewers.ImageViewerHighlightLocation:` que chegam nos termos de realce, no lugar do retângulo legado (`ImageViewerParityTest`, com rotações e mosaico, e `FaceOverlayTest`) —; o repasse dos locais veio no T094 — o filtro de faces similares guarda o item de referência, o coordenador resolve de novo o item mostrado quando ela muda e o pipeline soma aos termos os locais de `SimilarFacesSearch.getMatchLocations` (`SimilarFacesReferenceTest`, `SimilarFaceTermsTest`, SWTBot `ViewItemTest`) —; a busca de faces por arquivo externo veio no T107 (2026-12-05: a referência externa guarda os encodings do arquivo, e o item mostrado realça as faces que casam com ela, `ExternalReferencesTest`); falta o manual) | manual (caso com `face_encodings`) |
| VW-13 | A carga do conteúdo nos viewers não bloqueia a UI thread > 1 s (reescrita em 2026-11-30 como comportamento; o legado carregava fora da EDT num `CancelableWorker`) | `FileProcessor` (`FileProcessor.java:117-143,185`) | pendente (T126; o T092 foi superado; 2026-12-04: perna SWTBot feita no T126, `e397ed4fc`, na Pré-visualização, a única part de viewer no pipeline SWT — maior intervalo da UI thread 78 ms —; Texto, Hex e Metadados entram no pipeline nos T129–T131; 2026-12-05: o Texto entrou no T129, branch `w2/text`, e o S4 de 100M caracteres rola sob a mesma sonda com maior intervalo de 75–77 ms; faltam o manual e a re-evidência do T146; 2026-12-05: o Hex entrou no pipeline no T130 — fluxo aberto e primeira página lida no Job do `prepare`, busca num Job —, sem perna de heartbeat própria) | SWTBot (sonda de *heartbeat* da UI thread) + manual; T126 (2026-12-04): `ViewerPipelineTest.heavyContentLoadsWithoutFreezingTheUiThread` (JPEG 7000×5000, TIFF de 12 páginas 3000×3000 e PDF de 40 páginas gerados, mais o maior JPEG e o PDF mais longo do caso); T129 (2026-12-05), Texto: `TextHitsViewerTest.aTextOfTwoHundredMegabytesScrollsWithoutFreezing` |
| VW-14 | Parts com conteúdo web (HTML, metadados, mapa) sobrevivem a fechar e reabrir em qualquer ordem, sem perder a renderização (reescrita em 2026-11-30 como comportamento; no legado, `Platform.setImplicitExit(false)` do toolkit JavaFX) | `HtmlViewer.java:102`, `ViewerController.java:91`, `MetadataViewer.java:79-81` | pendente (T128/T142; o T093 foi superado) | SWTBot |
| VW-15 | Seleção de mensagens individuais nos chats: caixa de seleção por mensagem no viewer de chat, gravada no estado de bookmarks do caso (`chatsMsgs` do `bookmarks.iped`) e mostrada de novo ao reabrir o chat (upstream #3018/#3027) | `MessageSelectorImpl.java:8-31`, `ViewerController.java:110`, `HtmlLinkViewer.java:68-76,148-194`, `IMultiBookmarks.setChatMessageSelected`/`isChatMessageSelected` (`IMultiBookmarks.java:116-118`) | pendente (porte T112, ligado ao viewer de chat SWT do T134, sobre o preview do T094) | harness (round-trip do T064) + manual (T112) |
| VW-16 | Os viewers ficam vazios quando nenhum item fica selecionado na tabela, sem manter o último item (upstream #3027: os cliques de seleção de mensagem não se perdem num chat que continua exibido) | `ResultTableListener.java:82-89` (`getViewerController().clear()`) | **paridade** (2026-12-04, T126 `e397ed4fc`) | SWTBot (T126): `ViewerPipelineTest.emptyingTheTableSelectionEmptiesTheFiveViewerParts` — com um item HTML ou PDF com ocorrências exibido na Pré-visualização, no Texto, nos Metadados, no Hex e nas Ocorrências, esvaziar a seleção da tabela esvazia a entrada do coordenador e as 5 parts. Já implementado na RCP antes do merge (a seleção vazia da tabela publica `activeItem` nulo, `ResultsTablePart.publishSelection`); o pipeline do T126 leva a entrada vazia às parts; o teste, previsto no T112, entrou no T126, e a perna VW-16 do SWTBot do T112 fica coberta |
| VW-17 | Parsing sob demanda dos viewers (Texto, Ocorrências) sempre no processo da UI, sem subir processo externo de parsing, mesmo com o parsing externo habilitado no caso (upstream #2561/#3101) | `UICaseDataLoader.java:120-124` (`autoParser.setForkParserAllowed(false)`) | pendente (porte T116 — o `TextExtraction` criava o `StandardParser` sem a trava, `TextExtraction.java:36`; 2026-12-05: trava no `TextParseJob.newParser()`, branch `w2/text`, `ec89fb7b3`, e o `TextExtraction` apagado no T129; com o `ForkParser` habilitado, 3 PDFs extraídos sem criar o `ForkParser` e com o texto do oráculo; falta a perna manual num caso processado com `enableExternalParsing = true`) | harness + manual (T116); T116 (2026-12-05): `TextHitsParityTest.viewersNeverParseInAnExternalProcess` |
| VW-18 | E-mail: acentuação correta em cabeçalhos e corpos UTF-8 rotulados como windows-1252/ISO-8859-1 ou sem rótulo (validação UTF-8 estrita do início do corpo; preview gravado em UTF-8; upstream #2908/#2916) | `EmailViewer` (`EmailViewer.java:392-418`) | pendente (2026-11-30: a evidência "herdado pelo código bridgeado" deixa de valer com o FR-031 — porte no T135) | golden HTML + manual (T135) |
| VW-19 | Imagem inválida não deixa a imagem anterior na tela: o painel é atualizado mesmo quando a carga falha (upstream #3088/#3099) | `ImageViewer.loadFile` (`ImageViewer.java:221-230`) | pendente (2026-11-30: idem — porte no T132; 2026-12-05: portado — conteúdo que nada decodifica limpa o painel e esconde a linha de toolbar, no SWTBot `ImageViewerTest.anInvalidImageClearsThePanel` e no harness (vazio nos dois caminhos); falta a conferência manual) | SWTBot + manual (T132) |
| VW-20 | Parsing sob demanda (Texto, Ocorrências, Pré-visualização) com os plugins da pasta de plugins do engine (ex.: `java-dbx` para caixas DBX do Outlook Express, a implementação do `telegram-decoder`, `jai-imageio-jpeg2000` para imagens JPX em PDF), e a falta de um plugin logada no nível da UI de análise (INFO/WARN, não ERROR) | `Bootstrap.java:144-145` (`<pasta de plugins>/*` no classpath da JVM da UI), `AppMain.java:84` (`iped.javaVersionChecked`) | pendente (lacuna T119 — a pasta de plugins não entra no class space da RCP; o log da UI na cópia do caso de referência mostra `DBX parser not found` e `Plugin JPEG2000 not found`) (com o pdf.js do DS-01(a), o JPEG 2000 só importa para a extração de texto) | manual + log (T119) |
| VW-21 | Página de Ajuda (`<caso>/iped/help/Help_<locale>.htm`, fallback `Help.htm`) na Pré-visualização ao abrir o caso e pelo botão/menu Ajuda | `FileProcessor.java:97-114`, `UICaseDataLoader.java:127-128`, `AppListener.java:157-160` | pendente (T127; correção de extração 2026-11-30; 2026-12-05: as demais pernas do T127 estão feitas; a Ajuda espera o viewer HTML do T133 e o `Browser` do T128, DS-03..DS-06, sem viewer de Ajuda provisório) | SWTBot |
| VW-22 | Caminho do item selecionado na barra de status (com o prefixo do caso no multicaso) | `FileProcessor.java:78-93` | **paridade** (2026-12-05, T127 `7c87fedd2`) | SWTBot (T127): `StatusLinePathTest.theStatusLineShowsThePathOfTheSelectedItem` — selecionar na tabela o item de caminho mais longo entre os 2.000 primeiros mostra na linha de status o caminho cortado nos últimos 200 caracteres com "...", sem part de viewer aberta, e a seleção vazia esvazia a linha; harness `ItemStatusTextTest.pathsFollowTheLegacyFormatting` (corte e prefixo do caso no multicaso, com as barras invertidas trocadas; o caso de teste é único, então o multicaso só pela formatação) |
| VW-23 | Indicador "Abrindo evidência" no primeiro acesso a evidência Sleuthkit/ZIP/AD1 | `FileProcessor.java:202-246` (chave `FileProcessor.OpeningEvidence`) | pendente (T127; correção de extração 2026-11-30; 2026-12-05: implementado em `8347bebd1`/`7c87fedd2`, indicador não modal na linha de status, DV-26; SWTBot verde; falta a perna manual numa E01, no T058) | manual (T058) + SWTBot (T127): `StatusLinePathTest.theOpeningIndicatorFollowsTheEvidenceEvents` (o rótulo `FileProcessor.OpeningEvidence` e a barra aparecem e somem com os eventos) e `theFirstAccessToAnEvidencePostsTheIndicator` (com a Pré-visualização aberta, a seleção de um item de evidência ainda não aberta no processo posta exatamente o início e o fim, e o indicador some); harness `ItemStatusTextTest.theFirstReadOfAContainerEvidenceOpensItOnce` (ZIP gerado pelo teste: um início e um fim, uma vez por evidência) |
| VW-24 | Duplo clique na tabela e nas tabelas auxiliares abre o item externamente, com confirmação para extensão perigosa conforme a política `openWithDoubleClick` | `ResultTableListener.java:158-160`, `BaseTableModel.java:121-125`, `IOUtil.java:92-118`, `AnalysisConfig.java:96` | **paridade** (2026-12-05, T127 `8347bebd1`) | SWTBot (T127): `ExternalOpenTest.aDoubleClickFollowsThePoliciesNeverAndAlways` (`NEVER` não abre nem pergunta; `ALWAYS` entrega ao SO o arquivo do item com a extensão do tipo; lançador trocado por um gravador) e `theDefaultPolicyAsksForADangerousTypeAndOpensTextDirectly` (padrão `ASK_IF_EXE`: `.exe` que pergunta, com "Não" que não abre nada, e `.txt` que abre direto (as duas pernas rodaram no caso de teste)); harness `ExternalOpenPolicyTest` (as 4 políticas, a leitura da chave como o engine a lê e o texto da pergunta); duplo clique nas tabelas auxiliares e na galeria pelo mesmo `ExternalOpenUi`, sem SWTBot próprio; abrir de fato no SO, por Windows e Linux, na inspeção manual do T058 |
| VW-25 | Chrome dos viewers: fixar viewer, mostrar/ocultar toolbar, anterior/próxima com a regra de habilitação legada, busca no viewer ("N/M") e copiar imagem do viewer (também no menu de contexto) | `App.java:1136-1222`, `ViewerController.java:160-162,302-331`, `MultiViewer.java:30-57,229-231`, `MenuClass.java:265-267` | pendente (T131: falta o chrome de Metadados — consolidado em 2026-12-06, auditoria da integração da onda 2; 2026-12-06, T153 `1c1656a72`: "Copiar imagem do visualizador" no menu de contexto da tabela e da galeria faz o mesmo que o botão da toolbar da Pré-visualização (`ContentViewer.snapshot`, T126), pela Pré-visualização registrada no `ResultMenu.registerViewerImageCopier`, habilitado só com ela à vista e com um viewer (`AbstractViewerPart.canCopy`, pelo `EPartService.isPartVisible`): DV-60; histórico: T126; correção de extração 2026-11-30, G6; 2026-12-04: chrome da Pré-visualização feito no T126, `e397ed4fc`; faltam o chrome de Texto, Hex e Metadados, que entra com a base nova nos T129–T131, e o "copiar imagem do viewer" do menu de contexto da tabela, `MenuClass.java:265-267`, que nenhuma tarefa lista — o T153 porta os outros itens do `MenuClass`; 2026-12-04, revisão do T126, `4e90b3ce2`: como no legado, cada clique no botão de busca desliga anterior/próxima até a próxima carga ou até a part aparecer de novo, também ao fechar a busca, `App.java:1146-1162,1172-1173`; 2026-12-04, integração da onda 1b: a perna do menu de contexto da tabela (`MenuClass.java:265-267`, `MenuListener.java:360-362`) passou ao T153, que porta os outros itens do `MenuClass`; 2026-12-05: o Texto está na base nova desde o T129, branch `w2/text`, com anterior/próxima sem dar a volta, como o `ATextViewer.scrollToNextHit`; faltam Hex e Metadados, T130–T131; 2026-12-05: chrome do Hex na base nova desde o T130 — anterior/próxima ligados com item exibido (`getHitsSupported() == 1`), entre as ocorrências da última busca; fixar viewer; botão de toolbar desligado, porque o hex legado não tinha toolbar própria —, com a próxima ocorrência coberta pelo SWTBot `HexViewerTest.ctrlFFindsWhatTheSearchFindsOnTheItemBytes`) | SWTBot; T126 (2026-12-04), Pré-visualização: `ViewerPipelineTest.fixedViewerKeepsTheSelectedTab`, `chromeFollowsTheLegacyRules` (regra de anterior/próxima, toolbar, busca "N/M" e copiar imagem por tipo, com e sem termos de realce) e `copyViewerImagePutsAnImageOnTheClipboard`; harness `ViewerChromeCatalogTest`; T129 (2026-12-05), Texto: `TextHitsViewerTest.hitsListTheFragmentsAndLeadTheText` (a próxima move a linha das Ocorrências); T130 (2026-12-05), Hex: `HexViewerTest.ctrlFFindsWhatTheSearchFindsOnTheItemBytes` (a próxima ocorrência da última busca); T153 (2026-12-06), menu de contexto: `ContextMenuViewsTest.copyViewerImageCopiesThePreviewBesideTheResults` (com a Pré-visualização atrás da tabela, o item fica desligado; posta ao lado da tabela, com um JPEG, ele liga e põe a imagem no clipboard; o "Restaurar Layout Padrão" a devolve para trás da tabela, e o item desliga) |
| VW-26 | Vídeo: mosaico de quadros do arquivo de visualização, re-arranjado ao tamanho do painel | `ImageViewer.java:213-216,630-632`, `IndexItem.java:917-941` | pendente (T132; correção de extração 2026-11-30; 2026-12-05: portado — o `VideoMosaic` re-arranja o mosaico ao tamanho do painel depois de cada redimensionamento, com *debounce*; pixels do legado em 3 tamanhos de painel no `ImageViewerParityTest` e re-arranjo conferido contra o `getBestFramesFit` no SWTBot `ImageViewerTest.aVideoMosaicIsRearrangedWhenThePanelIsResized`; falta a conferência manual) | manual |
| VW-27 | TIFF multipágina: primeira, anterior, campo de página, próxima, última e mensagem de página inválida | `TiffViewer.java:68-110,176-312` | pendente (T132; correção de extração 2026-11-30; 2026-12-05: portado — o `TiffContentViewer` tem primeira, anterior, campo de página, próxima e última (escondidos com uma página) e a mensagem legada de página inválida; páginas iguais às do `TiffViewer` no `ImageViewerParityTest`, inclusive sem compressão, e navegação com cada pixel das páginas no SWTBot `ImageViewerTest.tiffPagesNavigateAsTheLegacyViewer`; falta a conferência manual e a perna Linux, T154) | SWTBot + manual |
| VW-28 | HTML acima de 10 MB: página "muito grande" com link para abrir externamente | `HtmlViewer.java:45,50-54,147-155` | pendente (T133; correção de extração 2026-11-30) | SWTBot |
| VW-29 | Conteúdo HTML de evidência sem acesso à rede (nenhuma requisição originada pela página); JavaScript da página desligado no HTML simples | `DefaultPolicy` + `SecurityManager` (`Configuration.java:226,236`), `HtmlViewer.java:148` | pendente (T128/T133; correção de extração 2026-11-30 — requisito forense sem linha) | SWTBot (zero requisições da página: eventos `securitypolicyviolation` + log de requisições) + captura de tráfego manual (tráfego de fundo do runtime separado, spike S1) |
| VW-30 | Viewers re-renderizam ao trocar o tema | `App.java:964-972` | pendente (T126; correção de extração 2026-11-30; 2026-12-04: a Pré-visualização re-renderiza na troca de tema desde o T126, `e397ed4fc`, coberta pelo SWTBot `ViewerPipelineTest.themeChangeRerendersTheShownItem`; Texto, Hex e Metadados ganham o re-render com a base nova nos T129–T131; 2026-12-05: o Texto passou à base nova no T129, branch `w2/text`, e re-renderiza pela estampa nova do `reload`, sem teste próprio; falta a inspeção manual AN-06; 2026-12-06 (integração da onda 2): o Hex também está na base nova desde o T130 e recebe a estampa nova do `reload` que o coordenador faz na troca de tema (`ViewerLoadCoordinator.java:314-321`), e a paleta do `HexCanvas` é recalculada das cores de fundo e de frente do widget a cada pintura em que elas mudam (`HexCanvas.java:486,789-803`); Texto e Hex sem teste próprio de troca de tema (o `ViewerPipelineTest.themeChangeRerendersTheShownItem` cobre só a Pré-visualização); faltam o Metadados, que entra na base nova no T131, e a inspeção manual AN-06, no T058) | manual (AN-06) |
| VW-31 | Caixas de anexo dos chats sincronizadas nos dois sentidos com o estado checked do caso, atualizando as tabelas | `HtmlLinkViewer.java:228-236,249-281`, `UICaseDataLoader.java:98` | pendente (T134; correção de extração 2026-11-30) | SWTBot |
| VW-32 | Metadados do item: abas Básicas/Avançadas/Metadados, auto-seleção da aba Metadados para entradas de metadados (salvo viewer fixado), valores longos recolhíveis, formatação localizada, emoji como imagem, realce e navegação por aba | `MetadataViewer.java:60-61,74-114,185-187,193-406` | pendente (T131 — decisão DS-10; abas fora da direita: DV-21 no §18) | golden HTML + SWTBot |
| VW-33 | E-mail e MSG: anexos parciais de `.emlx` por `LINKED_ITEMS`, imagens `cid:` inline, anexos de imagem/texto acrescentados, abertura interna de anexo; MSG com corpo RTF, anexos por índice e mensagem de erro | `EmailViewer.java:159-181,299-348,489-531`, `MsgViewer.java:142-154,366,419-437,587-604` | pendente (T135; correção de extração 2026-11-30) | golden HTML + manual |
| VW-34 | Office em runtime: vigia de travamento com reinício, PPS/PPSX sem autoplay, realce em planilha numa cópia, navegação de ocorrências por planilha e por slide | `LibreOfficeViewer.java:328-409,425-564,636-910` | pendente (T095 — conforme o DS-02; na conversão, opção (b), parte disto vira divergência) | manual |
| VW-35 | CAD: botão que abre o arquivo no CaffViewer (outro processo; o legado usa o `java` do PATH) | `CADViewer.java:40-55,77-124` | pendente (T095; uso do JRE embarcado = DV-20 no §18) | manual |
| VW-36 | O Texto carrega mesmo com a aba oculta quando há ocorrências (a lista de Ocorrências se preenche) | `ViewerController.java:303` | **paridade** (2026-12-05, T129, branch `w2/text`, `ec89fb7b3`…`038c59e44`; correção de extração 2026-11-30; o gancho `loadsWhenHidden` da `AbstractViewerPart` veio do T126, `e397ed4fc`, e o Texto o liga quando a entrada tem termos de realce; as Ocorrências listam o documento da estampa com a aba Texto oculta) | SWTBot; T129 (2026-12-05): `TextHitsViewerTest.hitsListTheFragmentsAndLeadTheText` (o Texto oculto carrega o documento que as Ocorrências listam) e `hiddenTextStaysIdleWithoutHits` (sem termos de realce o Texto oculto não carrega) |
| VW-37 | Abrir o arquivo de visualização externamente (menu de contexto; habilitado com `getViewFile()`/`hasPreview()`) | `MenuClass.java:324-327` | **paridade** (2026-12-05, T127 `8347bebd1`) | SWTBot (T127): `ExternalOpenTest.openViewFileFollowsThePreviewOfTheItem` — o item do menu de contexto da tabela fica habilitado para um item com preview e entrega ao SO um arquivo de visualização que existe, e desabilitado para um subitem sem arquivo de visualização nem preview |
| VW-38 | Realce dos termos da busca e navegação entre ocorrências (anterior/próxima, com volta) em chats e prévias com links, e-mail, MSG e transcrição de áudio; busca no viewer ("N/M") nos chats, prévias, e-mail e MSG (o áudio não tem busca no viewer) | `HtmlLinkViewer.java:140-145`, `EmailViewer.java:78,116,155`, `MsgViewer.java:57,86,105`, `AudioViewer.java:102,257-258`, `HtmlViewer.java:178,283` | pendente (T134 chats, prévias e áudio; T135 e-mail e MSG; correção de extração 2026-11-30 — só a VW-01 cobria realce, e só no Texto) | SWTBot (`ViewerStackTest`, T142: contagem de `ipedHit-*` == legado num conjunto fixo) + manual |

## 9. Views especializadas (FR-012)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| MP-01 | Mapa com itens georreferenciados; seleção bidirecional (a seleção da tabela destaca e recentra os marcadores; a do mapa seleciona na tabela) | `MapViewer` (iped-geo; `MapViewer.java:202-239`) | pendente (2026-11-30: T137 — mapa SWT; a evidência do T033 era do bridge) | SWTBot (T142: `execute` de `window.app.markerMouseClickedBF`, área, sincronização) + manual Windows e Linux |
| MP-02 | Viewers de result set configuráveis por `conf/ResultSetViewersConf.xml` (classes `ResultSetViewer` carregadas por nome — no release, `MapViewer` e `IpedChartsPanel` —, inclusive de terceiros; tirar uma classe do XML esconde a view) | `XMLResultSetViewerConfiguration` (`XMLResultSetViewerConfiguration.java:61-74`), lido só pelo `App` (`App.java:1061-1076,1265-1272`) | pendente (lacuna T111 — sem leitor na RCP; com o FR-031 a RCP não hospeda classes `ResultSetViewer`, que são Swing: (a′) ler o XML só como chave das parts nativas ou (b) deixar de ler, decisão do usuário; Princípio I) | manual / SWTBot (T111) |
| MP-03 | Mapa com Leaflet 1.9.4 e GoogleMutant fixado em 0.15.0 (upstream #3040/#3096; o `mix-blend-mode` retirado pelo upstream fazia o WebView do JavaFX pintar os tiles só em parte do mapa) | `main.html:6-16`, `MapCanvasOpenStreet.java:259-261` | pendente (2026-11-30: a evidência "herdado pelo código bridgeado" deixa de valer com o FR-031 — o T137 carrega o mesmo `main.html` no `Browser` SWT) | SWTBot (`L.version` == 1.9.4 na página montada, T137) + manual |
| MP-04 | Tiles do Google Maps (roadmap, terrain e hybrid) visíveis: o WebView carrega os tiles WebP pelo esquema `ipedgoogletile:`, que os converte em PNG (upstream #3041/#3096) | `GoogleTileURLStreamHandlerProvider` (via `META-INF/services/java.net.spi.URLStreamHandlerProvider`), `GoogleTileURLConnection.java:87-92`, reescrita das URLs em `MapCanvasOpenStreet.java:259` | pendente (T137 — o `Browser` SWT decodifica WebP e busca os tiles pela própria pilha, sem o esquema `ipedgoogletile:`; o T117 foi superado) | manual (com chave de API, Windows e Linux; T137) |
| MP-05 | Contagem de itens mapeados atualizada quando nenhum item do resultado tem geolocalização, e o rótulo EN da contagem corrigido de "Mapped Itens" para "Mapped Items" (upstream #2237, PR #2970) | `MapCanvasOpenStreet.java:586,609` (`doFullyLoaded()` com a lista vazia); `toolbar.MappedItensCount` do `iped-geo-messages.properties` (`cad73edc6`), no `toolbar.html:34` do `iped-geo` | pendente (2026-11-30: idem — T137; o mesmo JS roda no `Browser` SWT) | SWTBot (`#resultsinfo` == contagem do harness da MP-07, T137) |
| MP-06 | Marcadores: um por localização (`common:geo:locations`; várias localizações geram vários marcadores), agrupamento com *spiderfy* e zoom de cluster, 4 ícones (normal, selecionado, marcado, selecionado e marcado), popup com caixa de marcação e nome escapado; nada carrega até a aba ser exibida, e as mudanças recebidas com a aba oculta são reaplicadas ao exibir | `GetResultsJSWorker.java:191-229,405-457`, `L.KML.js:253-264,717-737,1256-1270`, `MapViewer.java:69-81,125-128` | pendente (T137; correção de extração 2026-11-30) | SWTBot + manual |
| MP-07 | Conjunto plotado: itens geo do resultado ativo (com os filtros da UI) na ordem da tabela ("tour"), com a faixa de status "Carregando dados GPS…", a contagem e "Nenhum item com dados GPS"; clicar na faixa de status recarrega o mapa; no legado a primeira exibição mostra todos os itens geo do caso (defeito D-3 da research R15.7, DS-06(e)) | `GetResultsJSWorker.java:133-245,345-467`, `AppMapPanel.java:108-111,115-136,266-268,364-369` | pendente (T137; achado G11/US3-AS1; correção de extração 2026-11-30) | harness (conjunto `(item, lat, lon)` plotado == cálculo independente pelo Lucene na cópia do caso, conforme o DS-06(e): com o D-3 reproduzido, primeira exibição == todos os itens geo do caso e, depois da primeira mudança de resultado, == itens geo do resultado ativo com os filtros; com o D-3 corrigido, == itens geo do resultado ativo desde a primeira exibição) + SWTBot |
| MP-08 | Seleção no mapa: clique = seleção exclusiva (ou limpa tudo se já selecionado), Shift = alterna de forma aditiva, Ctrl = alterna a marcação; seleção por área (retângulo) e por raio (círculo), Esc cancela, resultado acrescentado à seleção da tabela; seleção da tabela destaca os marcadores e recentra (um: `setView`; vários: `fitBounds`); uma seleção da tabela sem itens geo mantém o destaque anterior | `L.KML.js:79-86,98-251,300-329,407-428,1338-1398`, `AppMapMarkerEventListener.java:22-79`, `AppMapSelectionListener.java:34-43`, `MapViewer.java:202-239`, `MapCanvasOpenStreet.java:350-394` | pendente (T137; correção de extração 2026-11-30) | SWTBot (`execute` dos callbacks do shim) + manual |
| MP-09 | Marcação sincronizada nos dois sentidos: popup e Ctrl+clique marcam o item; marcar na tabela (inclusive "marcar tudo") atualiza os ícones de forma incremental | `MapViewer.java:87-98,111-123,169-184`, `AppMarkerCheckBoxListener.java:16-32` | pendente (T137; correção de extração 2026-11-30) | SWTBot |
| MP-10 | Toolbar do mapa e item líder: primeiro/anterior/próximo/último na ordem do tour, "Mostrar todos", "Mostrar como trilha", rótulo de ordenação, toolbar recolhível, zoom por caixa (Shift+arrastar); feição GeoJSON do item líder (`geo:featureString`) e trilha dos irmãos quando o pai é trilha (`geo:isTrack`); rótulos `toolbar.*` localizados, com os literais ingleses do legado; mapa sempre claro no legado (DS-06(c)) | `toolbar.html:8-17,32-48,61-64`, `main.html:174,188-191,207-247,259-264`, `L.KML.js:278-292,390-473,761-784,826-916`, `AppMapPanel.java:499-548` | pendente (T137; correção de extração 2026-11-30; o rótulo de ordenação e a feição GeoJSON chegam à página escapados e como JSON — endurecimento do defeito D-7, não paridade: DV-23 no §18, a aprovar no T058) | SWTBot (inclusive a fixture maliciosa do T137) + manual |
| MP-11 | Exportar KML do resultado: itens geo na ordem da tabela, um Placemark por localização (descrição = valor da coluna de ordenação ou gid; altitude quando há `common:alt`), ExtendedData = colunas visíveis + `checked`/`selected`, TimeSpan da data de criação em GMT e `gx:Tour` com o nome da coluna de ordenação | `GetResultsKMLWorker.java:56-265`, `KMLResult.java:54-77` | pendente (T137; correção de extração 2026-11-30; o legado grava no charset padrão da JVM, `KMLResult.java:65` — DS-06(e)) | harness (KML golden) + manual |
| MP-12 | Fontes de tiles e acesso à rede: diálogo com a lista do `GEOConfig`, URL própria (`{s}`/`{z}`/`{x}`/`{y}`/`{quad}`) e Google (4 tipos + chave de API), última escolha em `~/.iped/last_tileserver.txt` e `~/.iped/googleApi.key`, diálogo aberto sozinho sem configuração e item líder restaurado depois da troca; a página busca o núcleo do Leaflet e o CSS do markercluster no CDN unpkg e sempre carrega os scripts do Google — offline o mapa fica em branco | `AppMapPanel.java:150-215,233-247`, `JMapOptionsPane`, `main.html:6,16,22-23`, `MapCanvasOpenStreet.java:260-261` | pendente (T137 — diálogo JFace = porte do `JMapOptionsPane`; offline e scripts do Google: DS-06(a)/(b); cache de tiles em disco do `Browser`: DS-06(d)) | manual (Windows e Linux; com e sem rede) |
| MP-13 | Troca de caso e recarregamento quase-ao-vivo atualizam os marcadores (só os novos no `case/RELOADED`; índice geo descartado no `case/CLOSED`) | novo (FR-029; a UI Swing abre um caso por JVM) | pendente (T137) | SWTBot (troca de caso) + harness (`NearLiveReloadTest`) |
| GR-01 | Grafo: expandir os nós selecionados (todos os vizinhos, em espiral), encontrar conexões entre os selecionados (≥ 2), caminhos mais curtos de até 5 saltos entre cada par selecionado, 6 layouts GraphViz (arestas únicas por par, subgrafos, ajuste depois do layout) | `AppGraphAnalytics.java:239-262,558-828`, `GraphModel.java:129-193` + GraphViz | pendente (2026-11-30: T138/T139 — grafo SWT; o desbloqueio do T082 valia para o bridge, que sai no T143) | SWTBot (sondas do T139) + harness (leitura do `-T plain` com fixtures) + manual Windows e Linux |
| GR-02 | Grafo: salvar imagem (PNG do viewport visível no zoom atual, `.png` acrescentado) e exportar links (origem/destino por rótulo, distância 1..5, arquivo ou pasta → `links.csv`, confirmação de sobrescrita, cabeçalho localizado, linhas entre aspas) | `ExportImageAction.java:21-28`, `AppGraphAnalytics.java:830-843`, `ExportLinksDialog.java:62-271`, `ExportLinksWorker.java:59-148` | pendente (T138/T139 — `LinksCsvWriter` byte a byte e PNG por `GC`; escolha de pasta: DS-08(f)) | harness (CSV byte a byte) + SWTBot + manual |
| GR-03 | Grafo: "mostrar evidência" de um nó (duplo clique ou menu) — correção de extração 2026-11-30: no legado o item só age em nós do tipo `EVIDENCIA`, tipo que não existe desde 2020 (`GraphConfig.json:14` usa `DOCUMENT`); o item fica sempre desabilitado e o duplo clique só carrega o painel lateral | `AppGraphAnalytics.java:226-237,376-383`, `NodePopup.java:79`, `ShowEvidenceNodeWorker.java:27-54` | pendente (T099 — porte literal ou da intenção, decisão DS-08(a); fonte no multicaso, DS-08(b)) | SWTBot (sondas do T139) + manual |
| GR-04 | Grafo: selecionar arestas (clique, Ctrl/Shift, retângulo sem nós) filtra a tabela pelas relações (arestas agregadas expandem para todas), com o rótulo "src->tgt,…" no painel de filtros | `FilterSelectedEdges.java:44-110,142-252` (registrado como filterer em `App.java:848`) | pendente (T099 — slot `GRAPH_EDGES` logo depois de `BOOKMARKS` no `FilterStateService`; com duplicatas ligadas vale a DV-04; UUID desconhecido: DV-19) | harness (contagem com duplicatas desligadas == Swing) + SWTBot |
| GR-05 | Durante o processamento, a aba de grafo não tenta carregar o banco, que o `GraphTask` só monta no fim, e mostra `GraphAnalysis.AwaitingProcessing` ("O grafo estará disponível após o término do processamento. Reabra o caso." no pt_BR; upstream #3054) | `LoadGraphDatabaseWorker.java:44-50,208-211` | pendente (T113 sobre o serviço SWT do T138 — hoje, no bridge, a checagem é `App.get().getProcessingManager()`, sempre nulo na RCP: numa sessão quase-ao-vivo a aba loga "Graph database not found" e termina em `GraphAnalysis.Ready` com o painel desabilitado) | SWTBot ou manual (T113) |
| GR-06 | Vista inicial do grafo: os 10 nós mais conectados, cada um expandido até 20 vizinhos, layout NEATO, ajuste à tela e mensagem `InitialGraphMsg` | `AppGraphAnalytics.java:419-469`, `ExpandConfigurationDialog.java:45` | pendente (T138; correção de extração 2026-11-30) | harness (mesmos nós e arestas do Swing na cópia do caso) + SWTBot |
| GR-07 | Diálogo "Expandir (filtro)": rádio Links (tipos de relação, padrão) ou Entidades (rótulos), tabela tipo/contagem, "expandir as entidades mais ligadas até" [20], botão ou duplo clique, Esc; não modal | `ExpandConfigurationDialog.java:61-154,172-194,207-234,280-285`, `AppGraphAnalytics.java:243-246,513-556` | pendente (T139; correção de extração 2026-11-30) | SWTBot |
| GR-08 | Remover os nós selecionados (tirando as arestas deles do filtro de arestas) e desfazer/refazer (50 passos) de adicionar, remover, mover e layout, com a habilitação da toolbar | `AppGraphAnalytics.java:248-251`, `FilterSelectedEdges.java:112-124`, `GraphToolBar.java:41-49,109-113` | pendente (T138/T139; correção de extração 2026-11-30) | SWTBot |
| GR-09 | Navegação: pan arrastando o palco, zoom na posição do mouse em [0,25; 5], arrastar move os nós selecionados, ajustar à tela (1,2), cursores de mão e de mover | `AppGraphAnalytics.java:272-289,330-337,392-416,961-964` | pendente (T139; correção de extração 2026-11-30) | SWTBot (eventos sintéticos) + manual |
| GR-10 | Clique, duplo clique e botão direito com a semântica do legado; clicar no palco limpa a seleção e o filtro de arestas; o retângulo (Ctrl, Shift ou botão direito) seleciona nós e, só sem nós, arestas agregadas, que filtram a tabela | Kharon 0.1.6 (comportamento lido do bytecode, research R16) | pendente (T139; correção de extração 2026-11-30) | SWTBot (eventos sintéticos) |
| GR-11 | Menus: do nó — Expandir, Expandir (filtro), Encontrar conexões e Encontrar caminhos (só com mais de um selecionado), Remover, Mostrar evidência (GR-03); do palco — Selecionar tudo | `NodePopup.java:36-82`, `StagePopup.java:24-28` | pendente (T139; correção de extração 2026-11-30) | SWTBot (`SWTBotMenu`) |
| GR-12 | Painel lateral: tabela de propriedades do nó (Tipo = rótulos, `id`, propriedades ordenadas; Ctrl+C copia, DS-08(g)) no clique ou duplo clique, e minimapa com a janela de visualização (clique ou arrasto recentra) | `GraphSidePanel.java:52-75,85-120,151-188` | pendente (T139; correção de extração 2026-11-30) | SWTBot + manual |
| GR-13 | Aparência: ícone por tipo de nó (pessoa, organização, telefone, carro, e-mail, conta bancária, transferência, documento, combinações com fonte de dados, grupo de contatos; círculo nos demais), tamanho `20 (25 p/ grupo de contatos) + 2·ceil(ln(grau+1))`, rótulo do primeiro campo padrão presente com reticências no meio (30 caracteres); arestas agregadas por par com `[N]`, espessura `ceil(ln(N+1))` e setas; cores dos temas claro e escuro | `AppGraphAnalytics.java:104-130,152-170`, `GraphModel.java:34-127`, `DarkTheme.java:31-37` | pendente (T138 — `GraphStyle` ≡ `GraphModel`; desenho no T139; tema Dracula: WS-06; correção de extração 2026-11-30) | harness (equivalência de estilo) + manual (AN-06) |
| GR-14 | Linha de status e progresso (Processando…, Pronto, Gerando imagem…, erros, mensagem inicial, aguardando processamento) e mensagem de erro quando falta o GraphViz (`GraphAnalysis.GraphvizError`) | `GraphStatusBar.java:36-54` + workers | pendente (T139; correção de extração 2026-11-30) | SWTBot (`probeStatusText`) + manual (Linux sem GraphViz) |
| GR-15 | Buscar entidades vinculadas (modal, ≥ 3 caracteres, Enter, adicionar ou duplo clique acrescenta e seleciona os nós) e Busca avançada Cypher (instância única, Ctrl+Enter, executar, cancelar, exportar CSV, colunas dinâmicas, "N resultados em X ms", adicionar à análise) | `EntitySearchDialog.java:52-285`, `AddNodeWorker.java:57-62`, `AdvancedSearchDialog.java:85-491`, `OpenAdvancedSearchAction.java:19-27` | pendente (T138 — `CypherCsvWriter`; T139 — diálogos JFace; correção de extração 2026-11-30) | harness (CSV byte a byte) + SWTBot |
| GR-16 | Estados de carga (recurso desligado = "Pronto." e painel desabilitado; banco ausente ou falha ao iniciar = erro no log, "Pronto." e painel desabilitado; carregado = habilitado + vista inicial), criação do grafo multicaso (confirmação, progresso com notas, cache, fallback temporário, limpeza de dados velhos) e banco aberto como cópia temporária somente leitura | `LoadGraphDatabaseWorker.java:51-54,183-187,195-198,207-214`, `GraphFileWriter.prepareMultiCaseCSVs`, `GraphGenerator.generate` | pendente (T138 — `GraphAnalysisService`; momento da carga: DS-08(d); cache multicaso: DS-08(h); correção de extração 2026-11-30) | harness (troca de caso com duas cópias) + SWTBot |
| GR-17 | "Adicionar à análise de vínculos" no menu de contexto da tabela: habilitado com o grafo carregado e o item líder com `COMMUNICATION_FROM`/`COMMUNICATION_TO`, age em todas as linhas selecionadas | `MenuClass.java:329-333`, `MenuListener.java:468-475` | pendente (T099; correção de extração 2026-11-30, G6) | SWTBot + harness (mesmos nós e arestas do Swing) |
| GR-18 | Filtro de arestas ativo: aba "Vínculos" na cor de alerta, e "limpar todos os filtros" limpa o filtro de arestas (no legado o desenho segue selecionado, DS-08(c)) | `FilterSelectedEdges.java:126-129,194-197`, `App.java:856-861,1328-1333,1384` | pendente (T099 — filtro; T139 — marcador na aba, DS-08(e); correção de extração 2026-11-30) | SWTBot |
| TL-01 | Timeline: zoom pela roda na posição do mouse (sem modificador = os dois eixos, Shift = datas, Ctrl = contagem; aceleração até ×4; eventos a menos de 25 ms descartados), zoom por arrasto ancorado na base, pan com Ctrl+arrastar, escalas Ano…Segundo (padrão Dia) com limites por escala e confirmação de troca, "Reset zoom"; eixo Y com ticks inteiros, margem superior de 10%, limite inferior ≥ 0 e rótulo = nome da divisão ("Items" ou o bookmark), reescalado só ao recarregar os dados (correção de extração 2026-11-30) | `IpedTimelineMouseWheelHandler.java:31-35,67-136`, `IpedChartPanel.java:89,134-149,353-419,946-980`, `ChartTimePeriodConstraint.java:15-37`, `TimePeriodSelectionPopupMenu.java:99-163,187-240`, `IpedChartsPanel.java:835-837,843-865,871-874,1155-1159`, `IpedNumberAxis.java:17-21,54-61` | pendente (T141 sobre o núcleo do T140 — `ZoomRules`) | SWTBot (sondas + eventos sintéticos) + manual Windows e Linux |
| TL-02 | Timeline: Shift+arrastar define um intervalo encaixado nos períodos (começar dentro de um intervalo o estende; arrastar da direita para a esquerda é ignorado), menu do intervalo (filtrar, destacar, apagar) e aplicar/limpar os intervalos definidos; o filtro aplicado (OU de `timeStamp:[a TO b]` em UTC) filtra a tabela; intervalos desenhados como faixa azul translúcida atrás das barras, com rótulos ISO de início e fim girados, e faixa cinza com linha e rótulo de fim durante o arrasto (correção de extração 2026-11-30) | `IpedChartPanel.java:88,128,324-358,360-402,421-488,546-587,589-636,826-838`, `IpedXYPlot.java:55-61,78-158`, `TimelineFilterSelectionPopupMenu.java:29-70`, `IpedChartsPanel.java:879-943` | pendente (2026-11-30: T140/T141 — a evidência do T033 era do bridge) | SWTBot (Shift+arrastar sintético aplica o slot e a tabela atualiza) + manual |
| TL-03 | Timeline: uma série (subgráfico) por bookmark selecionado na árvore, com "dividir por bookmark" ligado por padrão (correção de extração 2026-11-30: a divisão por categoria é inalcançável no legado, `SeriesAxisPopupMenu.java:38-50`) | `IpedChartsPanel.createDataSets` (`IpedChartsPanel.java:394-411`) + `App.getSelectedBookmarks` (`App.java:1690-1703`) | pendente (lacuna T100, sobre a timeline SWT do T141) | harness + manual |
| TL-04 | Distribuição: barras empilhadas por período e evento (`timeEvent`) contando itens distintos do resultado corrente menos os filtros da própria timeline (busca, categorias, árvores e filtros de result set); geometria das barras: cada barra cobre [início, fim] do período menos a margem e um corte extra de 1%, mínimo de 1 px, empilhamento na ordem das séries, sem rótulos nos itens | `IpedTimelineDataset.java:162,247-266,333-345`, `CaseSearcherFilter.java:89-138,191-222`, `IpedStackedXYBarRenderer.java:105-109,162-294`, `IpedChartsPanel.java:318-325` | pendente (T140 contagem, T141 desenho; achado G11/US3-AS3; correção de extração 2026-11-30 — no bridge atual o gráfico conta o caso inteiro, `CaseSearcherFilter.java:70-77,111-118,189-193,205-209`) | harness, conforme o DS-07(a) (com as correções: oráculo de força bruta em UTC, `America/Sao_Paulo` e `Europe/Berlin`, e == Swing num fuso sem horário de verão; sem elas: == Swing nos três fusos e == oráculo em UTC) + manual (geometria das barras) |
| TL-05 | Legenda: lista com amostra de cor sob o gráfico, num painel dividido (peso 0,85; Shift+clique no divisor alterna vertical/horizontal), ocultar/mostrar série (oculta em vermelho), remover/reincluir o evento no resultado (riscado), selecionar tudo/nada, marcar/desmarcar os itens do evento, botão direito seleciona o item sob o mouse, seleção preservada nos redesenhos; cores da paleta padrão do JFreeChart (atribuição: DV-18) (divisor e Shift+clique: correção de extração 2026-11-30) | `IpedChartsPanel.java:200-274,287-315,340-342,528-543`, `IpedSplitPane.java:20-48`, `IpedLegendTitle.java:41-102`, `LegendItemPopupMenu.java:38-72,120-145,155-319`, `IpedLegendItemCollection.java:22-23,80-107` | pendente (T141; correção de extração 2026-11-30; legenda em `Table` vertical: DS-07(j)) | SWTBot |
| TL-06 | Ações de barra, plano e intervalo: destacar/marcar os itens (e os itens do evento) no intervalo, filtrar/destacar antes/depois de uma data (o "destacar" também acrescenta um intervalo; rótulo da data em `dd/MM/YYYY`, com o ano da semana, e limites 1970 e `Long.MAX_VALUE` — DS-07(b)); destacar = selecionar as linhas da tabela com progresso cancelável; marcar = marcar ou alternar e gravar | `DataItemPopupMenu.java:36-123`, `PlotPopupMenu.java:22,35-99`, `BitSetHighlightWorker.java:57-67,139-206`, `HighlightWorker.java:42-76`, `CheckWorker.java:25-43`, `EventPeriodCheckWorker.java:28-50` | pendente (T141; correção de extração 2026-11-30; limites, escopo, janela de 1 dia e alternância: DS-07(b)–(e)) | SWTBot |
| TL-07 | Fuso horário: submenu com todas as `ZoneId` agrupadas por região ("zona(±HH:MM)"); rótulo do eixo "Date (escala) [fuso ±HH:MM]" e rótulos de data em dois níveis | `TimePeriodSelectionPopupMenu.java:93-97,167-183,241-243`, `IpedChartsPanel.java:143,351-354,814,1058-1062`, `IpedDateAxis.java:73-79,94-189,335-346` | pendente (T141; correção de extração 2026-11-30; reagrupar ao trocar o fuso: DS-07(a)) | SWTBot + manual |
| TL-08 | "Mostrar destaques da tabela no gráfico": cada seleção da tabela amplia a faixa visível para incluir os timestamps dos itens selecionados (margem de 2%), trocando para escala mais grossa se preciso | `IpedChartsPanel.java:646-706`, `IpedDateAxis.java:426-481`, `ChartPanelPopupMenu.java:56-61` | pendente (T141; correção de extração 2026-11-30) | SWTBot |
| TL-09 | Retorno visual: cursor vertical com a data do período sob o mouse, realce do eixo com cursor de mão e dica `<evento>:<contagem>` sem atraso | `IpedChartPanel.java:173-227,293-303,659-705`, `IpedDateAxis.java:620-628`, `IpedNumberAxis.java:23-31` | pendente (T141; correção de extração 2026-11-30) | manual |
| TL-10 | "Limpar todos os filtros" limpa os intervalos e os eventos excluídos da timeline; cada intervalo e evento excluído aparece no painel de filtros | `IpedChartsPanel.java:1024-1034,1161-1215`, chave `iped.app.timelinegraph.IpedChartsPanel.filtererName` | pendente (T140/T141; correção de extração 2026-11-30 — no bridge atual o "limpar tudo" não chega ao gráfico) | SWTBot |
| TL-11 | Diálogo de intervalos: uma linha por intervalo (data e hora de início e de fim, excluir), adicionar, editar com Enter ou perda de foco, entrada inválida pisca em vermelho, Esc restaura | `IntervalDefinitionDialog.java:60,73-114,152-207,232-313,315-394` | pendente (T141; correção de extração 2026-11-30; o bug de 12 h ao editar a data é o DS-07(f)) | SWTBot + manual |
| TL-12 | Botão de menu do gráfico (aplicar os filtros definidos, limpar, abrir o diálogo, mostrar os destaques da tabela, reset zoom), carga só com a aba visível, com animação e cancelamento do cálculo anterior, e mensagens de erro (memória insuficiente; erro de consulta) | `IpedChartPanel.java:160-171`, `ChartPanelPopupMenu.java:25-83`, `IpedChartsPanel.java:121,347-349,446-559,579-606,764-787`, `IpedTimelineDataset.java:323-331` | pendente (T141; correção de extração 2026-11-30; textos fixos do legado viram chaves: DV-16) | SWTBot + manual |
| TL-13 | Recarregamento quase-ao-vivo e troca de caso recalculam o gráfico; a timeline não grava nada no caso (o `timecache` legado em `<caso>/iped/data/timecache` não é lido nem gravado) | novo (FR-029/FR-004); legado: `CachePersistance.java:70-136,152-321` | pendente (T140) | harness (`NearLiveReloadTest` estendido; nenhuma escrita em `iped/data/timecache`) + SWTBot (troca de caso) |

## 10. Bookmarks (FR-005/014)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| BM-01 | Criar/renomear/excluir bookmark; atalho B abre gerenciador | `BookmarksManager`, `App.java:919` | pendente (evidência no T151; atalho: KB-02) | SWTBot (T014) |
| BM-02 | Cor e comentário por bookmark | `BookmarksManager` | pendente (evidência no T151) | SWTBot |
| BM-03 | Adicionar/remover seleção e itens marcados (checked) a bookmark | `BookmarksController` | **paridade** (2026-12-06, T153 `2a58b083e`: o gerenciador ganhou no topo o "Conjunto de dados" do legado — itens destacados ou itens marcados, com as contagens — e o "adicionar duplicatas (hash)" (BM-07); "Adicionar", "Remover", "Novo" e as teclas de bookmark agem sobre o conjunto escolhido, num Job, com os avisos legados quando não há itens; as opções valem para o processo, como no gerenciador singleton legado; a lista do gerenciador, relistada com as contagens novas, mantém a seleção e a rolagem depois de cada ação, como a legada, que não é relistada — `07b793cb6`; leitura da marcação e ordem da passada das duplicatas: DV-53) | harness (T153): `BookmarkDatasetParityTest` (`-Dcase.dir`; oráculo: o código do `BookmarksManager`, `getUniqueSelectedIds` e `includeDuplicates`, copiado sem o diálogo Swing e rodado sobre a mesma sessão) — os itens marcados são os do legado, na mesma ordem; as duplicatas de poucos itens (a busca dos hashes, quando o caso é grande o bastante para o legado escolhê-la) e de muitos (a passada pelos documentos) são as do legado, na mesma ordem, sem as do hash de dado vazio nem dos itens sem hash; fora da ordem do índice a RCP acha as mesmas (DV-53) e, cancelada no meio, guarda as achadas até ali; adicionar os marcados, e depois com as duplicatas, dá ao bookmark as contagens e os membros do legado, e remover os marcados deixa as duplicatas; SWTBot (T153): `BookmarkActionsTest.theManagerActsOnTheCheckedItemsAndTheirDuplicates` — as contagens nos rótulos do conjunto; com "itens marcados", "Adicionar" põe os três marcados (e não o destacado) e a lista mantém o bookmark selecionado, com "adicionar duplicatas" também as duplicatas deles, e "Remover" tira todos; sem marcados, o aviso legado; reaberto, o gerenciador mantém as opções, e a tecla de bookmark e Alt+tecla agem sobre o marcado e as duplicatas dele, avisando sem marcados |
| BM-04 | União de bookmarks: selecionar vários bookmarks na árvore filtra pela união (correção de extração 2026-11-30: o `BookmarksManager` não tem ação de união, `BookmarksManager.java:107-108,137-151`) | `BookmarksTreeListener.java:221,232` | pendente (evidência no T151; "[Sem Marcadores]": DV-05) | SWTBot + harness (T025) |
| BM-05 | Persistência no caso, formato atual, gravação assíncrona segura | `Bookmarks.saveState`/`SaveStateThread` | **paridade** (2026-06-11) | harness (T064 verde) — o round-trip com acentos, o bookmark de 100 mil itens e a escrita concorrente têm linha canônica própria: IB-04, IB-05 e IB-07 (achado D1) |
| BM-06 | Carregar e salvar bookmarks em arquivo pelo menu de contexto, no formato atual | `MenuClass.java:130,134` | **paridade** (2026-12-06, T153 `2a58b083e`: "Carregar bookmarks" e "Salvar bookmarks" no menu de contexto da tabela e da galeria, com o diálogo de arquivo `*.iped` que começa na pasta do caso e lembra a última, a extensão posta no nome salvo, um Job e as mensagens legadas de sucesso e de erro; o arquivo é o do engine — `IMultiBookmarks.saveState(File)`/`loadState(File)`, os mesmos do `BookmarksController` legado —, e carregar não grava o arquivo do caso, como no legado; o histórico de buscas do arquivo não vai à barra de busca, que guarda o seu nas preferências, DV-07; correção de extração 2026-11-30, G6; fora da linha, iguais nas duas UIs e do engine, que o FR-028 não deixa mudar: a carga não invalida o cache de uniões de bookmarks, os objetos carregados não têm a fonte — o `checkAll` falha, e a RCP não o chama — e gravam no `bookmarks.iped` do caminho de onde o arquivo foi salvo, achados do T153) | SWTBot (T153): `BookmarkActionsTest.theBookmarksSavedToAFileLoadBackAndAFileOfAnotherKindFails` — "Salvar bookmarks" grava o arquivo, com a extensão posta, e a mensagem legada; apagado o bookmark de teste, "Carregar bookmarks" o traz de volta com os membros e a cor, e a mensagem legada; um arquivo de outro tipo dá o erro legado e mantém os bookmarks + harness (T153): `BookmarkDatasetParityTest` — o arquivo salvo pela RCP, carregado como o Swing carrega numa JVM de engine puro (`BookmarkStateDump load-dump`), tem o bookmark com a contagem, a cor, o comentário, os marcados e os membros; o arquivo salvo como o Swing salva (`save-file`), carregado pela RCP, traz o bookmark com a contagem, a cor, o comentário e os marcados do arquivo; um arquivo de outro tipo falha e mantém os bookmarks |
| BM-07 | Gerenciador de bookmarks: "adicionar duplicatas (hash)" e cor inicial do bookmark novo com memória em `~/.iped/bkmclr.dat` | `BookmarksManager.java:107-108,137-151`, `BookmarkColorsUtil.java:24` | **paridade** (2026-12-06, T153 `2a58b083e`: o "adicionar duplicatas (hash)" do gerenciador, ver BM-03; a cor inicial do bookmark novo do gerenciador é a lembrada no `bkmclr.dat` para o nome, sem diferenciar maiúsculas, senão a primeira cor padrão que os bookmarks do caso não usam a partir de uma posição dada pelo nome, como o `BookmarkColorsUtil.getInitialColor`; a memória é lida e gravada pela fronteira do T122 no formato do legado — `AwtBookmarkValues.readColorMemo`/`storeColorMemo` —, e o "Editar" do gerenciador, do T171, grava nela a cor que muda, como o `storeNameToColor`, `BookmarksManager.java:518`; o "Novo" também adiciona ao bookmark novo o conjunto do gerenciador, como o legado; correção de extração 2026-11-30, G6) | harness (T153): `BookmarkInitialColorParityTest` (o `BookmarkColorsUtil` legado numa JVM filha com o `user.home` numa pasta do teste) — a cor inicial de 135 nomes com 5 conjuntos de cores usadas é a do legado; uma cor que a RCP lembra é a cor inicial no Swing e uma que o Swing lembra é a da RCP, com cada nome no lugar que tinha na memória; `BookmarkDatasetParityTest` — o "Novo" dá a cor lembrada e, sem memória, a cor do legado para as cores que o caso usa; unitários `BookmarkColorsTest` e `AwtBookmarkValuesTest` (a memória gravada no formato legado); SWTBot (T153): `BookmarkActionsTest.newGivesTheInitialColorAndEditRemembersTheColorOfTheName` — o "Novo" dá a cor inicial do nome e adiciona os dois destacados; o "Editar" troca a cor e a grava na memória, e um bookmark novo do mesmo nome, em outra caixa, nasce com ela; nos testes a memória é um arquivo do `target` (`-Diped.rcp.bookmarkcolors.file`), nunca o `~/.iped` |
| BM-08 | Gerenciador de bookmarks: ícone da cor de cada bookmark na lista e "Editar" com a grade das cores padrão (a cor atual marcada; fora do padrão, numa célula extra) | `BookmarkListRenderer.java:39-44`, `BookmarkEditDialog.java:100-135`, `BookmarksManager.java:494-498` | pendente (T171, `6c4997d83`: a lista mostra o ícone da cor de cada bookmark — a padrão para quem não tem —; "Editar" abre o `BookmarkEditDialog` JFace, com o nome, a grade das cores padrão nas posições do legado, a cor atual marcada e, fora da paleta, na célula extra, e a prévia do bookmark; o OK renomeia e troca a cor como o legado, e a lista e a galeria repintam; falta a conferência manual lado a lado com o Swing no caso de referência, com screenshots no Windows e no Linux — T058/T154; teclado da grade: DV-52; contorno do ícone na linha selecionada: DV-47; correção de extração 2026-12-06, integração da onda 2: fora da linha do T110; antes, a lista era só texto e a cor se escolhia no `ColorDialog` do SO) | SWTBot (T171: `TableIconsTest.theGalleryAndTheBookmarkManagerShowTheBookmarkIcons` — um ícone em cada linha da lista e o da cor na linha do bookmark; a grade com as 39 cores da paleta legada e o visto só na cor atual, lido da tela; um clique move o visto e a prévia; o OK troca a cor; uma cor fora da paleta na 40ª célula, marcada; o Cancelar não muda nada; screenshots Windows `t171-manager-*` e `t171-edit-*`) + harness (`BookmarkColorGridTest`: células e posições contra o `BookmarkStandardColors` legado; `BookmarkIconRasterTest`: o ícone marcável contra o `BookmarkIcon.getIcon(Color, boolean)` legado) + manual |

## 11. Exportação e relatório (FR-015)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| EX-01 | Exportar os itens destacados (arquivos) e exportar as propriedades dos destacados (CSV) (correção de extração 2026-11-30: as variantes dos marcados são a EX-07 e a EX-08) | `MenuClass.java:175,191` (`ExportFiles*`) | pendente (comparação de saída RCP × Swing no T152) | harness (saídas idênticas ao golden do Swing capturado à mão, T152) |
| EX-02 | Exportar árvore de diretórios (destacados, marcados e marcados para ZIP) mantendo a estrutura — pelo menu da tabela e pelo menu de contexto da árvore de evidências, onde o nó selecionado é a base e há aviso quando não há exatamente um nó selecionado (correção de extração 2026-11-30) | `MenuClass.java:60-64,351-364` (`ExportFileTree`), `TreeListener.java:206-209`, `MenuListener.java:343-347,538-549` (`MenuListener.ExportTree.Warn`) | pendente (T152) | harness (diff contra golden do Swing capturado à mão) + SWTBot (menus da tabela e da árvore) |
| EX-03 | Wizard de relatório HTML (seleção de bookmarks, propriedades, thumbs) | `ReportDialog` | pendente (T152 — relatório gerado a partir de bookmarks gravados pela RCP, com a IB-03) | SWTBot (T023) + harness (T152) + manual |
| EX-04 | Copiar propriedades/células para a área de transferência | `MenuClass` | mesclada na KB-05 (correção de extração 2026-11-30: a cópia para a área de transferência é o Ctrl+C da tabela; as propriedades vão para arquivo na EX-01 e na EX-08; não conta no gate) | manual |
| EX-05 | Cliente BFAC: o item "Open BFAC Client" do menu de contexto (só com o `enableBFACClient` do `conf/BFACConfig.txt`, padrão `true`) abre o diálogo que envia hashes e arquivos dos itens com bookmark a um servidor BFAC; fechar a janela principal com upload em andamento pede confirmação (upstream #2836) | `MenuClass.java:337-343`, `MenuListener.java:445-455` (`iped.bfac.BfacDialog`), `App.java:516,1555-1558` | pendente (T114 — decisão do usuário, reformulada em 2026-11-30: com o FR-031 o `BfacDialog` Swing não pode ser aberto na RCP — (a′) porte SWT reaproveitando o cliente, (b′) porte com TLS verificado ou (c) não oferecer; o cliente HTTP do `iped-bfac` aceita qualquer certificado TLS, sem opção de verificar o servidor, `BfacApiClient.java:207-238`; o inicializador estático da mesma classe desliga a verificação do nome do servidor em todo `java.net.http.HttpClient` da JVM, `jdk.internal.httpclient.disableHostnameVerification=true`, `:45-48`; e o `baseUrl` padrão é um endereço IP de rede interna) | manual (T114) |
| EX-06 | Exportação de arquivos com a cópia rápida do upstream (canal NIO com buffer direto de 1 MiB reutilizado por thread, `IOUtil.copyInputStreamToPath`; upstream #3064/#3065) | `CopyFiles.java:98`, `ExportFileTree.java:210` | pendente (porte T115 feito em `0c72876fe`: `ItemFileExporter` do `iped.rcp.core` com o `IOUtil.copyInputStreamToPath` e o `setLastModified` do legado; harness verde — `ItemFileExporterTest`, `ItemExportCaseTest` (numa JVM filha desde 2026-12-04, `64f0e0bee`) e `ItemExportTimingTest`, este com a medição preliminar RCP/Swing 1,013 em 2026-12-01; fecha com a medição do T056 no `perf-report.md`) | harness + medição de tempo (T115/T056) |
| EX-07 | Exportar os itens marcados (arquivos) e os marcados para um ZIP | `MenuClass.java:179,183` | pendente (T152; correção de extração 2026-11-30, G5) | harness (saídas idênticas) |
| EX-08 | Exportar as propriedades dos itens marcados (CSV) | `MenuClass.java:195` | pendente (T152; correção de extração 2026-11-30, G5) | harness (CSV idêntico) |
| EX-09 | Exportar a lista de termos indexados | `MenuClass.java:209` | pendente (T152; correção de extração 2026-11-30, G5) | harness |
| EX-10 | Arquivos exportados com a data de modificação original | `CopyFiles.java:102-103` | pendente (T152; correção de extração 2026-11-30, G5) | harness (datas de modificação iguais às do Swing) |

## 12. Atalhos de teclado (FR-021 — mapa completo em T046/keybindings-map.md)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| KB-01 | Ctrl+Q/Ctrl+W: toggle de blur/grayscale da galeria (correção factual 2026-06-12: a descrição original "ocorrência anterior/próxima" não corresponde ao código em `App.java:905/912` — `toggleGlobalBlurFilter`/`toggleGlobalGrayScale`) | `App.java:905/912` | pendente (lacuna T105; conflito: na RCP `M1+Q` hoje é File ▸ Exit, `Application.e4xmi:99`) — o blur e o cinza globais valem também para o viewer de imagem SWT (T132) | manual (depende do blur/cinza da galeria — lacuna T105) |
| KB-02 | Ctrl+B: gerenciador de bookmarks | `App.java:919` | paridade | comando+binding e4 `M1+B` (T046); mesmo diálogo do menu de contexto, seleção da chave compartilhada; verificação manual por SO no T058 |
| KB-03 | Espaço: marcar/desmarcar na tabela (a galeria passou à KB-06 na normalização de 2026-11-30) | `App.java:1748` | pendente (normalização A3 de 2026-11-30: o status "paridade (tabela)" só tinha referência de código; evidência no T151 — SWTBot do Espaço na tabela) | SWTBot (T151); implementação: `ResultsTablePart.onKeyDown`+`CheckActions.toggleChecked` (semântica primeira-linha verbatim; space nativo de linha única suprimido) |
| KB-04 | Atalhos do gerenciador de bookmarks (atribuição rápida) | `BookmarksManager` | **paridade** (2026-12-05, T108 `beb03f28a`) | harness (T108): `BookmarkKeyRoundTripTest` (`-Dcase.dir`; o lado Swing numa JVM filha de engine puro) — teclas gravadas como o `BookmarksManager` grava são lidas pela RCP (texto da lista, acelerador SWT, a tecla e Alt+tecla acham o bookmark), teclas dadas na RCP são lidas pelo Swing como os mesmos `KeyStroke` e achadas pelo mapa `keystrokeToBookmark` do gerenciador legado pela tecla e por Alt+tecla (inclusive Ctrl++ e a tecla sem código virtual, `VK_UNDEFINED`, do 'ç' do ABNT2), e a tecla removida na RCP some no Swing; SWTBot (T108): `QuickBookmarkKeysTest` — no gerenciador, a tecla digitada vai ao bookmark selecionado e aparece depois do nome, digitada de novo sai, e os avisos `KeyStrokeAlert1..4` (dois bookmarks selecionados, Alt, tecla de outro bookmark, Ctrl+B, Ctrl+C, R, Espaço, Ctrl+Q); na tabela e na galeria a tecla adiciona os destacados e Alt+tecla os remove; unitários `AwtBookmarkValuesTest` e `BookmarkKeysTest`; Enter/Esc não atribuíveis no diálogo: DV-28; Ctrl+B/Q/W e teclas dos bindings avisam: DV-29; fora da linha (anotado no T108): o gerenciador da RCP é modal e o legado não (DV-39), e no legado as teclas seguem as opções "itens marcados"/"adicionar duplicatas" do gerenciador (BM-03, BM-07, T153); busca por digitação da tabela: KB-08 (T169); tecla gravada no id -1 das fontes que não têm o bookmark num multicaso (defeito do engine, igual nas duas UIs): proposta T167, pendente de aprovação do usuário; atalhos por SO na inspeção manual do T058 |
| KB-05 | Demais bindings extraídos em T046: Ctrl/Alt+R/P/F/D (check+relacionados, queries 1:1 via `RelatedItemsQueries`), Ctrl+C (cópia — divergência célula→linha justificada: `FULL_SELECTION` SWT não tem foco de célula), busca por digitação (correção de extração 2026-12-06: a descrição dizia "type-to-find nativo", que o `Table` VIRTUAL do SWT não tem; o porte é a KB-08, T169) | `ResultTableListener`, `MenuClass` | pendente (normalização A3 de 2026-11-30: "paridade (com 1 divergência justificada)" não é status e a evidência era só o mapa de atalhos; evidência no T151 — SWTBot de Ctrl/Alt+R/P/F/D e Ctrl+C — a busca por digitação saiu para a KB-08, em paridade desde o T169 (2026-12-06) —; a divergência do Ctrl+C é a DV-13) | `keybindings-map.md` (mapa completo); queries compartilhadas com as abas auxiliares (T019) — SWTBot (T151); Ctrl+C copia a linha: DV-13 no §18; a EX-04 foi mesclada nesta linha |
| KB-06 | Espaço: marcar/desmarcar os itens selecionados na galeria | `GalleryTable` (`getKeyStroke`) | **paridade** (2026-12-05, T106 `e9470385d`) | SWTBot (T106): `FiltersGalleryTest.spaceAndTheCheckKeysActOnTheSelectedCells` — Espaço com duas células selecionadas dá às duas o inverso da primeira e, de novo, as devolve; Ctrl+P/Alt+P marcam e desmarcam as células e o pai (o mesmo `ResultKeyActions` da tabela); verificação manual por SO: perna manual do T106, reaberto em 2026-12-06 (Windows num release integrado; Linux no T154) |
| KB-07 | Atalhos de janela (Ctrl+B — gerenciador de bookmarks —, Ctrl+Q/Ctrl+W conforme a decisão do T105 e os demais bindings de janela) funcionam com o foco dentro de um viewer web (HTML, chats, e-mail, metadados, PDF) e do mapa — o Edge não entrega eventos de teclado ao SWT (correção de extração 2026-11-30) | `App.java:899-929` (`KeyEventDispatcher` global: vale com o foco em qualquer viewer) | pendente (T128 — shim de teclado; T137 no mapa) | SWTBot (`WebContentSafetyTest`, Edge e WebKitGTK) + manual |
| KB-08 | Busca por digitação na tabela de resultados ordenada por uma coluna de texto (prefixo pelo collator, sem as tags de realce, texto acumulado em 500 ms, a mesma letra repetida passa à linha seguinte, dá a volta; desligada quando algum bookmark tem tecla única) | `ResultTableListener.java:386-465`, `BookmarksManager.java:719-730` | **paridade** (2026-12-06, T169 `37c1d716f`; correção de extração 2026-12-06, integração da onda 2: a KB-05 a dava como "type-to-find nativo", que o `Table` VIRTUAL do SWT não tem) | SWTBot (T169): `ResultsTypeToFindTest` — na cópia do caso de referência ordenada por nome, um prefixo de 2 letras destaca e publica a linha que o algoritmo legado (restaurado no teste sobre os textos da coluna) destaca, a mesma letra repetida passa às linhas seguintes e dá a volta ao topo, um bookmark de tecla única (Q) desliga a busca e a tecla removida a religa, e a ordem do engine e as colunas Tamanho e Modificado não reagem; unitários `TypeToFindTest` (busca binária pelo collator == varredura, a volta, as manias do legado, regras dos 500 ms, filtro de teclas, campos de data), `AwtBookmarkValuesTest` (teclas únicas) e `SearchParityTest` (colunas de texto do `RowComparator`); colunas de data: DV-49 |

## 13. Workspace, temas e escala (FR-017/018/019)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| WS-01 | Rearranjo de abas/painéis por arrastar; maximizar/restaurar | DockingFrames | paridade | addons e4 DnD/MinMax (T011); exercício manual no smoke visual (T058) |
| WS-02 | Layout persistido por usuário e restaurado | `PanelsLayout` | paridade | `WorkspaceLocationResolver` (T043) + e4 `workbench.xmi`; estado (DV-12 no §18) em `~/.iped/ui-workspaces/<case-id>/` em vez de dentro do caso (R5 — corrige mídia somente leitura, Princípio IV); reset automático de estado corrompido/incompatível (`layout.version`); evidência: `WorkspacePersistenceTest` (T042) |
| WS-03 | Temas claro/escuro consistentes | `ThemeManager` (legado: nativo Swing) | pendente (2026-11-30, achado G12: o tema precisa valer para o chrome dos viewers e para o conteúdo gerado pela aplicação, em SWT e no `Browser` — o conteúdo de evidência é mostrado como está, FR-018 —, critério de aceite dos T126–T141; a troca em runtime que pede reinício para o chrome nativo é a DV-15) | T044: nativo por padrão (FR-025), escuro segue o SO + toggle manual `View → Theme` (`~/.iped/UiTheme.txt`); CSS mínimo só no dark; troca em runtime aplica CSS e avisa restart p/ chrome nativo; inspeção visual AN-06 (T058) — inspeção AN-06 com texto em contraste ≥ 4,5:1 nas superfícies do FR-018 (número proposto, A6) |
| WS-04 | Escala de UI (uiScale/HiDPI) | `UiScale` (`~/.iped/UiScale.txt`) | pendente (2026-11-30: a evidência citava o AWT bridgeado via `UiScale.loadUserSetting`, que sai; o leitor do `UiScale.txt` passa a ser da RCP no T124, e a inspeção é a AN-07; perna Linux no T154. 2026-12-01: T124 feito, `113a7c702`; seguem a AN-07 e o T154) | T045: mesmo arquivo/formato do legado; SWT via `swt.autoScale` (activator early SL4), AWT bridgeado via `UiScale.loadUserSetting`; diálogo `View → UI Scale...` (chave legada `MenuListener.UiScaleDialog`); nota: tasks.md citava `LocalConfig`, mas o legado lê `~/.iped/UiScale.txt` — paridade mantida com a fonte real; verificação multi-monitor manual (T058) — 2026-11-30: mesmo arquivo e formato no T124; sem AWT, o `sun.java2d.uiScale` deixa de ter efeito; inspeção a 100/150/200% e registro do comportamento com dois monitores de escalas diferentes: AN-07 — 2026-12-01 (T124): harness `UiScaleSettingsTest` (round-trip com o `UiScale` legado: o leitor da RCP lê o que o legado grava e o legado lê o que a RCP grava, bytes iguais); boot do produto materializado com `user.home` temporário: `uiScale = 1.5` → `swt.autoScale=150`, `auto`/arquivo ausente → escala nativa (Windows) |
| WS-05 | Locale da UI segue `iped-locale` com fallback EN | `iped-app.properties` (6 locales) | pendente (2026-11-30: botões do JFace/e4 em inglês em todos os locales — T155, decisão G8; regra de fallback para inglês das chaves novas — decisão G10. **Andamento (2026-11-30)**: as 19 chaves da 004 que faltavam em de/es/fr/it entraram no T157 (`1863d60b1`); a linha só vai a `paridade` com a regra de fallback decidida pelo usuário (G10, ainda não registrada) e com o T155; 2026-12-06, revisão do T147 (`3065d3fc2`): um `iped-locale` sem catálogo próprio, o `en` inclusive, cai no catálogo inglês, e não mais no do locale default da JVM (`MessagesLocaleFallbackTest`); o fallback por chave segue na G10) | T009 (adaptador) + T047 (varredura: 142 chaves adicionadas, PT-BR/EN 100%, de/es/fr/it completos p/ chaves novas); labels de parts/menus do modelo e4 localizados em runtime (catálogos centrais, R7); teste anti-`!key!` em `WorkspacePersistenceTest.noRawI18nKeysOnWorkbenchSurfaces` (SC-006); T157: as 19 chaves `RcpAbout.*`, `RcpMenu.About/Exit/Help` e `RcpGallery.ZoomIn/ZoomOut` nos 6 catálogos, sem cópia do inglês em de/es/fr/it, conferidas pelo `WorkbenchLabelsCatalogTest` |
| WS-06 | Tema Dracula, terceiro tema do menu de temas da UI Swing (chave `Theme.Dracula`; upstream #3070) | `DraculaTheme`, `ThemeManager.java:61`, `MenuClass.java:251` | divergência justificada — pendente de aprovação do usuário: a RCP usa widgets nativos por padrão e escuro seguindo o SO, com toggle em `View → Theme` (WS-03; research R8, FR-025), e não aplica temas de cores próprios ao chrome; alternativa: uma variante CSS "Dracula" do tema escuro (com o FR-031, o tema Dracula do grafo legado, GR-13, também fica de fora) | — |
| WS-07 | Ícones legados que a RCP exibe, com a arte redesenhada no upstream #3070: `time.png` no toggle de timeline da tabela, `down.png` na timeline e os 5 ícones da toolbar do viewer de imagem (`highlight-faces`, `rotate-left`, `rotate-right`, `zoom-in`, `zoom-out`) | `iped-app/src/main/resources/iped/app/ui/{time,down}.png`, `iped-viewers/iped-viewers-impl/src/main/resources/iped/viewers/res/` | pendente (2026-11-30: os ícones passam a ser lidos pelo SWT — toggle de timeline da tabela no T122, `down.png` da timeline no T141, toolbar do viewer de imagem no T132; 2026-12-01: o toggle de timeline da tabela é escalado sem AWT desde o T122, `35b7e86cd` — média de área do `SwtImageData`, `SwtImageDataTest` com o ícone a 100/150/200% —, falta a nitidez manual no Windows e no Linux; 2026-12-05: a arte da toolbar do viewer de imagem e da navegação do TIFF é lida de `/iped/viewers/res/` pelo `ViewerIcons` (âncora `iped.engine.Version`) e escalada pelo `SwtImageData` a 24 pt no T132, e o SWTBot `ImageViewerTest` confere que cada botão mostra a arte, não o texto de recurso ausente; também falta a nitidez manual dela) | manual (nitidez a 100/150/200%) + conferência dos recursos lidos (T146) |
| WS-08 | Nome curto "IPED <versão>" nos títulos das janelas principal e de progresso (upstream #3072/#3073, `Version.APP_NAME`) | `App.java:513`, `ProgressFrame.java:136` | **paridade** (2026-11-29, re-baseline T090) | herdado pela constante do engine: `WindowTitle.java:28-30` e `ProgressWindow.java:277` usam `Version.APP_NAME`; o diálogo About da RCP mantém o nome completo por constante local (`AboutDialog.java:36`, adaptação `fea23d972`, porque o `Version.APP_NAME_PREFIX` ficou privado) |
| WS-09 | Submenu "Layout e aparência" do menu de contexto: restaurar layout, salvar/carregar layout de painéis, mudar disposição, colunas da galeria, tema, zoom da UI e tamanho dos ícones | `MenuClass.java:219-263` | pendente (DV-22 — salvar/carregar layout de painéis e mudar disposição, proposta pendente de aprovação do usuário; colunas da galeria = GA-03; tema e zoom no menu View: DV-14; correção de extração 2026-11-30, G6; 2026-12-06, T153 `1c1656a72`: o submenu "Layout / Aparência" do menu de contexto da tabela e da galeria tem "Restaurar Layout Padrão" — `LayoutReset` (core): as parts voltam ao arranjo do `Application.e4xmi`, guardado como snippet do modelo, nas suas pilhas e na sua ordem, inclusive as soltas em janelas; as pilhas saem de maximizada e minimizada, os sashes voltam aos pesos, cada pilha mostra a sua aba padrão, a tabela fica ativa e a galeria volta ao primeiro tamanho de célula, como o legado volta às colunas padrão; as parts são movidas, não recriadas, e os viewers mantêm o que mostram: DV-58 — e "Tamanho dos Ícones" — o diálogo legado (`IconSizeDialog`: os rótulos `CategoryTreeModel.RootName`, `App.Gallery` e `MenuListener.TableAndOthers`, três spinners sem edição de texto, de 16 a 32, de 2 em 2, só o OK) aplica cada tamanho na hora — o das categorias na árvore de categorias, o das tabelas na de resultados e nas de itens relacionados — e o grava no `~/.iped/UiIconSize.txt` do legado, no formato dele (`common/IconSizes`): DV-59) | SWTBot (T153): `ContextMenuViewsTest.restoreLayoutPutsThePartsAndTheGalleryBack` — pelo menu da galeria, depois de arrastar as Ocorrências para a pilha da esquerda, mudar o peso dela, minimizar a da direita e aumentar o zoom da galeria: cada part de volta à sua pilha, o peso, a pilha da direita à vista, a tabela ativa e as células da galeria no primeiro tamanho; `iconSizeAppliesEachSizeAtOnceAndKeepsItInTheLegacyFile` — os rótulos, os valores iniciais, a faixa e o passo legados; os ícones da tabela e das categorias mudam na hora, e o arquivo tem os três tamanhos e o `LastSaved` (o arquivo dos testes, `-Diped.rcp.iconsize.file`, nunca o do usuário) + harness (T153): `IconSizesParityTest` — o `UiIconSize` legado numa JVM filha com o `user.home` numa pasta do teste (`LegacyUiIconSize`): arquivos completos, sem `LastSaved`, com um tamanho só, com valor inválido, com espaços e vazio, e a falta do arquivo, lidos com os mesmos tamanhos que o legado lê; o arquivo gravado por uma UI lido igual pela outra, com as linhas do gravador legado |

## 14. Progresso do processamento (FR-026 — contrato progress-ui-events)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| PG-01 | Progresso global (%, itens processados/total) | `ProgressFrame` | **paridade** (2026-06-12) | porte 1:1; smoke real T038 + inspeção visual no T058 (AN-04) |
| PG-02 | Progresso e status por evidência | `ProgressFrame` | **paridade** (2026-06-12) | porte 1:1; smoke real T038 (mensagem/decodingDir + tabela de workers) + manual T058 |
| PG-03 | Taxa (GB/h, itens/s) + gráfico de throughput | `ProgressFrame` | **paridade** (2026-06-12) | porte 1:1 + adições do contrato; GB/h média/atual = fórmulas verbatim; items/s e sparkline são ADIÇÕES do contrato (legado não tinha) |
| PG-04 | Tasks ativas por worker / fase corrente | `ProgressFrame` | **paridade** (2026-06-12) | porte 1:1; tabelas de tasks/parsers/workers com shading pct idêntico; manual T058 |
| PG-05 | Contadores (encontrados, processados, carved, subitens, erros) | `ProgressFrame` | **paridade** (2026-06-12) | porte 1:1; 18 linhas de stats + ambiente, mesmas fontes (`Statistics`/`BaseCarveTask`/`ExportFileTask`/`StandardParser`) |
| PG-06 | Erros/alertas não-fatais consultáveis sem interromper | `ProgressFrame` | **paridade** (2026-06-12) | porte 1:1; contadores ParsingErrors/ReadErrors/Timeouts + log (como hoje — o legado também não tem lista própria) |
| PG-07 | ETA | `ProgressFrame` | **paridade** (2026-06-12) | porte 1:1; mesma fórmula max(volume,itens); smoke real exibiu "Finish in" |
| PG-08 | Pausar/continuar; abortar com confirmação | `ProgressFrame` | **divergência justificada** — a aprovar no T058 (2026-06-12) | pause/continue = toggle legado verbatim; ABORTAR virou botão explícito com confirmação e FECHAR a janela deixou de abortar (exigência do contrato progress-ui-events; legado abortava no fechar) |
| PG-09 | Abrir análise (durante = quase-ao-vivo FR-029; ou ao final) | `ProgressFrame`/`AppMain` | pendente (2026-11-30: fecha de ponta a ponta no T056, item 5 — FR-030) | T040: botão lança o produto e4 como processo separado; T063: `CommitMonitor`+`reloadSources` com `NearLiveReloadTest` verde; validação ponta-a-ponta (produto aberto DURANTE processamento real) fica com T056/T057 |
| PG-10 | `--nogui` → saída de console idêntica | `ProgressConsole` | **paridade** (2026-06-12) | código intacto + smoke real no release (console legado, exit 0) + harness T037 |
| PG-11 | Fallback automático sem display | novo (contrato) | pendente (2026-11-30, achado G7: a perna real sem display nunca rodou — o CI roda sob `xvfb-run`; a perna real entra no T154; 2026-12-01: a detecção virou sonda SWT no T123, `0cc44684b`) | harness T037 (matriz do chooser + janela recusa headless); perna real sem display = CI Linux/Xvfb; T123 (2026-12-01): `HeadlessProgressTest.displayProbeReadsTheDisplayVariablesOnLinux` (no Linux sem `DISPLAY`/`WAYLAND_DISPLAY` a janela nem tenta o display) e `theAwtHeadlessFlagDoesNotKeepTheWindowClosed` (sem AWT na decisão) |
| PG-12 | Janela SWT empacotada no release (`ui/progress/`) e carregada sem variável de ambiente | novo (contrato) — no legado o `ProgressFrame` está sempre presente | pendente (T098: cópia para `ui/progress/` no pom do produto em `2f9449032`, layout conferido no build do reactor RCP no Windows; os smokes de PG-01..07 usaram a variável; 2026-12-05, smoke Windows no release da raiz sem a variável: a janela carrega do `ui/progress/` — log `SWT progress window loaded from …\ui\progress`, janela SWT, processamento com sucesso, `--nogui` só no console e `ui/progress/` copiado para o caso —, mas com o SWT win32 4.527 do `lib/`, porque o loader do `SwtProgressBridge` delega primeiro ao pai, e cada atualização com tempo de tarefa falha com `NoSuchMethodError`, o que no release regride em parte PG-01..PG-04 e PG-07 — defeito registrado no T098, que segue aberto; 2026-12-05 (onda 2): loader corrigido em `dc920cb46` (`ProgressWindowClassLoader` do `SwtProgressBridge`, que procura SWT e `iped.rcp.progress` primeiro no `ui/progress/` e o resto no classpath do `iped.jar`), coberto pelo `SwtProgressBridgeLoaderTest` do `iped-app`; faltam o smoke Windows de novo sobre um release da raiz, no T098, e a perna Linux, no T154; 2026-12-06 (integração da onda 2): smoke Windows de novo no release da raiz da integração (`rel-2`), sem a variável, verde — log `SWT progress window loaded from <release>\ui\progress` e `SWT progress window uses the SWT of …/ui/progress/org.eclipse.swt.win32.win32.x86_64-3.126.0.jar`, nenhum `Progress window update failed` nem erro de SWT, janela atualizando (mensagem, barra, tabelas de tarefas, parsers e itens correntes, botões e gráfico de vazão, com duas capturas), 17 itens com saída 0, `--nogui` só no console e `ui/progress/` copiado para o caso; falta a perna Linux, no T154) | smoke real no release (Windows e Linux) |
| PG-13 | Feedback de inicialização (FR-027): splash com versão, `customMessage` de `conf/SplashScreenConfig.txt` e progresso, ao abrir a UI de análise e ao iniciar o processamento | `SplashScreenManager`/`StartUpControl` (`Bootstrap.configLoaded`, `Bootstrap.java:233-234`; a UI de análise passa pelo mesmo `Bootstrap` via `BootstrapUI`) | pendente (lacuna T104 — a UI de análise sobe sem splash: `-nosplash` em `iped-ui.product:31-40`; no processamento, a janela SWT aberta cedo do T041) | manual (Windows e Linux) + inspeção AN-05 |
| PG-14 | Título da janela de progresso com a pasta de saída ("IPED <versão> - [<pasta>]"), pelo evento `output` que o `Manager` dispara antes do `openIndex`; esse evento não inicia o cronômetro das taxas (upstream #3072/#3073) | `ProgressFrame.java:258-262`, `Manager.java:274-275` | pendente (porte T118 feito em `c11c17156`, com o `HeadlessProgressTest` verde: a janela SWT põe a pasta no título e só inicia o `processingStart` no primeiro evento que não é `output`; 2026-12-05, perna Windows do smoke no release da raiz, com a janela em `ui/progress/` e sem `IPED_PROGRESS_UI_DIR`: título "IPED 4.4.0-snapshot - [<pasta de saída>]" no `MainWindowTitle` do `Get-Process` (processo `java` da JVM de processamento), depois de "IPED 4.4.0-snapshot" até o evento `output`; falta a perna Linux, no T154, que pedia antes a correção da carga do SWT do T098 — 2026-12-06 (integração da onda 2): a correção está no código, `dc920cb46`, e a perna Linux não espera mais por ela; a perna Windows, refeita no release `rel-2` com o SWT 3.126 do `ui/progress/`, mostra de novo "IPED 4.4.0-snapshot" e, depois do evento `output`, "IPED 4.4.0-snapshot - [<pasta de saída>]" no `MainWindowTitle` do processo `java` da JVM de processamento) | harness (`HeadlessProgressTest`) + smoke (T118) |
| PG-15 | Diálogos de erro localizados: falha ao abrir o caso no boot da UI, falha do inicializador do processamento e erro na espera quase-ao-vivo mostram texto dos catálogos, com a mensagem técnica só no log | novo (Princípio III; achado C1) — hoje: `LifeCycle.java:150-152,437-446` (linhas atualizadas na integração da onda 1b, 2026-12-05), `NearLiveOpenOffer.java:114`, `Main.java:409-418` | pendente (T147; **Andamento (2026-12-06)**: código e testes headless em `09fe8bfe6`; pernas manuais Windows feitas — boot com `-multicases` inexistente e `-nl en`/`-nl pt_BR`, processamento com `numThreads = abc` e `locale` pt-BR/en, também com `--nologfile` —; a perna com `-Diped-locale=en` sem `-nl`, que saía em português numa JVM pt_BR pelo fallback do `ResourceBundle` no `Messages` da RCP, passou depois da correção da revisão de 2026-12-06 (`3065d3fc2`; refeita no Windows, `-Diped-locale=en` sem `-nl` numa JVM pt_BR: "Error opening case" / "This case is not available: …"); a perna do processamento no release integrado passou em 2026-12-06 (release `rel-2`, `java -jar iped.jar` com `numThreads = abc` e `locale` pt-BR e en: o `Bootstrap` não falha antes do `Main`, o diálogo do inicializador na JVM filha mostra o texto dos catálogos com o caminho do log, o OK sai com 1 e a `NumberFormatException` fica no log), e o boot com `-Diped-locale=en` e `pt-BR` sem `-nl` foi refeito no mesmo release; faltam as pernas Linux; fora da linha: o `Error` no inicializador do processamento, sem diálogo, é a proposta T166, pendente de aprovação do usuário; a falha do próprio `Bootstrap` (JVM pai), só no console, é a proposta T178, também pendente de aprovação do usuário; e o caminho solto inexistente no boot é a CI-05, T177) | headless: `CaseOpenMessagesTest` (boot em pt-BR e en), `NearLiveMessagesTest`, `ErrorSummaryTest`, `ErrorDialogsCatalogTest` (chaves dos três diálogos nos 6 catálogos, desktop e engine), `MainStartupErrorMessageTest` (iped-app), `MessagesLocaleFallbackTest` (`iped-locale` sem catálogo próprio, `en` inclusive, cai no inglês com qualquer locale default da JVM) + manual (Windows, 2026-12-06, também no release integrado `rel-2`: título e texto lidos do diálogo nativo, exceção no log; Linux pendente) |
| PG-16 | Aviso de memória baixa durante o processamento (diálogo Swing na JVM de processamento) | `Statistics.java:414-415` | pendente (decisão do usuário PG-16: divergência — segue Swing até um porte — ou porte com toque no engine, FR-028; pela interpretação INT-7 — interpretação/proposta, pendente de confirmação —, o FR-031 não cobre JVMs lançadas pela UI; na opção (b) do INT-7 a linha vira porte) | manual |

> Conjunto de propriedades CONGELADO (publicadas via
> `UIPropertyListenerProvider`, consumidas por `ProgressWindow`,
> `ProgressFrame` e `ProgressConsole`): `discoverEnded`, `update`,
> `decodingDir`, `mensagem`, `workers` (payload `Worker[]`) e, desde o
> upstream #3072 (re-baseline proposto de 2026-11-29), `output` (pasta do
> caso, disparado pelo `Manager` antes do `openIndex`; o `ProgressFrame` o põe
> no título, e a janela SWT também, desde o T118 — PG-14). O fork não muda o
> publicador (FR-028); a janela SWT registra-se como listener NÃO-UI e faz o
> próprio marshaling via `Display.asyncExec`.

## 15. Interoperabilidade de bookmarks (SC-009 — T064)

| ID | Comportamento | Status | Evidência |
|---|---|---|---|
| IB-01 | Ida: gravado pela pilha RCP (contexto OSGi) → lido pelo engine plano | **paridade** (2026-06-11) | harness (T064 verde — JVM filha plana, dump canônico com CRC de pertencimento; perna OSGi-real coberta pelo passo de bookmark do T014) |
| IB-02 | Volta: gravado pelo engine plano/UI atual → lido pela pilha RCP | **paridade** (2026-06-11) | harness (T064 verde — nomes/cor/comentário/membros/checked idênticos após `loadState`) |
| IB-03 | Relatório HTML gerado a partir de bookmarks gravados pela nova UI | pendente (T152) | harness/manual |
| IB-04 | Acentuação/caracteres especiais em nomes e comentários | **paridade** (2026-11-30) | harness (T064 — nomes e comentários com acentos gravados pela RCP e lidos pelo engine plano, `BookmarkRoundTripTest.java:70,72,139`) |
| IB-05 | Bookmark ≥ 100 mil itens (`BitmapBookmarks`) | **paridade** (2026-11-30) | harness (T064 — bookmark de 100 mil itens `BitmapBookmarks` com a contagem preservada no round-trip, `BookmarkRoundTripTest.java:144-157`; tamanho registrado no T064 do tasks.md) |
| IB-06 | Multicase | **paridade** (2026-12-06, T158 `05a09d865`) | harness (`BookmarkRoundTripTest.multicaseRoundTrip` com `-Dcase.dir2`: bookmark com 150 itens de cada uma das duas cópias do caso gravado pela RCP e lido pelo engine plano numa JVM filha, com o mesmo CRC de pertencimento; 150 itens em cada caso aberto sozinho) |
| IB-07 | Escrita concorrente (disciplina de lock atual) | **paridade** (2026-11-30) | harness (T064 — 2 escritores concorrentes com flush final `saveState(true)`, `BookmarkRoundTripTest.java:188-214`) |
| IB-08 | Segunda instância no mesmo caso (mesmo usuário ou outro): as duas leem; bookmarks gravados por uma aparecem na outra depois de recarregar; escrita concorrente na disciplina de lock atual (novo: workspace e4 por caso, T043; várias UIs Swing abrem o mesmo caso) | pendente (T055 — decisão do usuário U1) | manual (Windows e Linux; cenários 7 e 8 do `quickstart.md`) |

## 16. Aparência nativa (SC-010 — inspeção por SO, screenshots no T058)

| ID | Tela | Status Win | Status Linux |
|---|---|---|---|
| AN-01 | Janela principal (chrome, menus, toolbars) | pendente | pendente |
| AN-02 | Diálogos de arquivo (abrir caso, exportar; salvar imagem, CSV, KML e links do grafo, do mapa e dos viewers) | pendente | pendente |
| AN-03 | Wizards (relatório) e diálogos — inclusive os abertos pelos viewers, pelo mapa, pelo grafo e pela timeline (achado I4) | pendente | pendente |
| AN-04 | Janela de progresso do processamento | pendente | pendente |
| AN-05 | Splash e diálogos do inicializador | pendente | pendente |
| AN-06 | Tema escuro seguindo o SO no chrome e no conteúdo gerado pela aplicação (HTML de metadados e de áudio, cabeçalhos de e-mail/MSG, Ajuda, elementos `.ipedtheme`, áreas de texto, hex, imagem, grafo e timeline, moldura do visualizador de PDF), com texto em contraste ≥ 4,5:1 (número proposto, A6); conteúdo de evidência mostrado como está (FR-018; achado G12). 2026-12-06 (integração da onda 2): Pré-visualização, Texto e Hex re-renderizam na troca de tema pelo coordenador do T126 (VW-30), o `StyledText` do Texto está no `css/dark.css` (T129) e a paleta do Hex sai das cores do widget (T130); Metadados com o T131, grafo e timeline com os T139/T141; a inspeção por SO, com o contraste, segue no T058 | pendente | pendente |
| AN-07 | Escala a 100%, 150% e 200% (FR-019; fatores propostos, A6); dois monitores de escalas diferentes: comportamento registrado — no SWT 4.32 a re-escala por monitor em runtime só existe atrás da property `swt.autoScale.updateOnRuntime`, e o tratamento é a proposta A6 | pendente | pendente |
| AN-08 | Toolkit (FR-031): nenhuma janela, diálogo ou thread AWT/Swing/JavaFX na UI de análise — varredura de bytecode estrita no build (T121/T145) e sonda de runtime no SWTBot depois de exercitar todas as parts e diálogos (T145) | pendente | pendente |

> Desde 2026-11-30, AN-01..AN-06 cobrem também os diálogos, menus pop-up e seletores
> de arquivo abertos pelos viewers, pelo mapa, pelo grafo e pela timeline (achado I4,
> resolvido pelo FR-031); a AN-07 dá números ao FR-019 e a AN-08 é a verificação
> automática do FR-031.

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
5. Linhas com oráculo independente (2026-11-30, achado G11): MP-07 (conjunto
   plotado conferido por cálculo direto no Lucene da cópia do caso) e TL-04
   (contagem por período conferida por força bruta) complementam — não
   substituem — a comparação com a UI Swing do passo 3.
6. Desde o T145, as pernas SWTBot rodam com `-Djava.awt.headless=true`; a
   captura do baseline na UI Swing não muda.

## 18. Divergências (uma linha por divergência — normalização de 2026-11-30, achado A3)

As divergências registradas nas próprias linhas (FI-07, WS-06, PG-08) seguem lá; as
demais, antes espalhadas pelas entradas do Log de atualizações e pelas notas do
`tasks.md`, estão aqui. Status `a aprovar` = divergência justificada pendente de
aprovação do usuário no T058. Divergências que dependem de decisão pendente
(DS-01..DS-12, T105, T111, T114, PG-16, U1, A6, INT-7..INT-9 — "Decisões pendentes
do usuário" do [tasks.md](tasks.md)) entram aqui quando o usuário decidir; já
listadas antes da decisão, com status próprio, só a DV-21 (condicional à opção (b)
do DS-10) e a DV-22 (proposta de divergência, pendente de aprovação do usuário).

| ID | Linha(s) | Divergência | Origem | Status |
|---|---|---|---|---|
| DV-01 | TB-01 | Ordem descendente = inverso exato da ascendente (determinística); o sorter legado por alternância podia divergir em empates; sem efeito em contagens e conjuntos | passada US1 (2026-06-11) | a aprovar |
| DV-02 | TB-04 | Colunas visíveis, ordem e largura persistem nas preferências do workspace e4 (`~/.iped/ui-workspaces/...`, research R5) em vez de `visibleCols.dat` | passada US1 | a aprovar |
| DV-03 | TA-01..TA-04 | Tabelas auxiliares exibem até 1000 linhas (o título mostra o total real); consultas idênticas às legadas | passada US1 | a aprovar |
| DV-04 | FI-01, GR-04 | Ordem fixa dos result-set filters (filtro do combo, T112 — primeiro, como no legado — → duplicatas → bookmarks → arestas do grafo, T099 → metadados → faces → re-score de imagens → árvore combinada; `FilterStateService.java:57-69`); no legado, a ordem de registro no `FilterManager` (combo, bookmarks, arestas, duplicatas, imagens similares, faces, timeline, cabeçalho da tabela, metadados — `FilterManager.java:213-220`, `App.java:847-854`). Muda o conjunto do filtro de duplicatas combinado (primeira ocorrência por hash sobre resultado já filtrado ou não) e, com duplicatas ligadas, as contagens da GR-04; contagens por filtro individual idênticas | passada US2 (2026-06-12) | a aprovar |
| DV-05 | AR-03, BM-04 | Bookmarks + "[Sem Marcadores]" selecionados juntos = união (semântica do caminho bitmap legado; o caminho não bitmap descartava os bookmarks, considerado bug). Correção de extração (2026-12-05, T110): os rótulos da árvore com contagem saíram desta linha, porque o legado também os mostra (`BookmarkTreeCellRenderer.java:44-47`) e a RCP segue a mesma regra | passada US2 | a aprovar |
| DV-06 | VW-09 | As parts de topo dos viewers (Pré-visualização, Texto, Metadados, Hex) não trazem à frente a do viewer compatível ao trocar de item; no legado, sem viewer fixado, o dock do melhor viewer vai à frente (`ViewerController.java:248-263`); alternativa: restabelecer a troca automática com o "fixar viewer" (VW-25) | T083 (2026-06-22) | a aprovar |
| DV-07 | BU-02 | Histórico de buscas, colunas e demais preferências das parts novas persistem nas preferências e4 do workspace (R5), não nos arquivos legados | passadas US1/US2 | a aprovar |
| DV-08 | PG-01 | Mensagem de progresso num `Label` acima da barra (o `ProgressBar` SWT não pinta texto sobreposto como o `JProgressBar`); mesmo conteúdo | passada US4 (2026-06-12) | a aprovar |
| DV-09 | PG-02 | `EmojiUtil.clean` não aplicado ao caminho do item na janela de progresso (era contorno de quebra de linha do `JLabel`, #2102; a `Table` SWT mostra unicode e emoji) | passada US4 | a aprovar |
| DV-10 | PG-01 | Barra de tarefas: `TaskItem` SWT INDETERMINATE durante a descoberta e NORMAL com percentual depois (o legado mapeava INDETERMINATE após a descoberta) | passada US4 | a aprovar |
| DV-11 | PG-09 | Quase-ao-vivo: os itens aparecem por consolidação (`commitIntervalSeconds`), sem visibilidade NRT de itens não consolidados | remediação I1 (2026-06-10) | aprovada pelo usuário em 2026-06-10 (opção A; [Log de re-baseline](#log-de-re-baseline)) |
| DV-12 | WS-02 | Layout e preferências de apresentação em `~/.iped/ui-workspaces/<case-id>/` (e4 `workbench.xmi` + `layout.version`), não dentro do caso (`PanelsLayout`) — research R5, mídia somente leitura, Princípio IV; reset automático de estado corrompido ou incompatível | passada US5 (2026-06-12) | a aprovar |
| DV-13 | KB-05 | Ctrl+C na tabela copia a linha (campos visíveis separados por tabulação), não a célula: `FULL_SELECTION` do SWT não tem foco de célula | passada US5 | a aprovar |
| DV-14 | WS-03, WS-04, WS-09 | Barra de menus com File, View (tema e escala) e Help; o legado não tinha barra de menus (o FR-018 exige o toggle manual) | passada US5 | a aprovar |
| DV-15 | WS-03 | Trocar o tema em runtime aplica o CSS e avisa que o chrome nativo só muda depois de reiniciar; o legado trocava tudo em runtime | T044 (passada US5) | a aprovar |
| DV-16 | TL-12, GR-14 | Textos fixos do legado (timeline: "Show", "Items", "Date (…)", "Adicionar" em português, memória insuficiente, título do diálogo de confirmação, rótulo do filtro; grafo: dica "Layout <nome>") passam a chaves dos 6 catálogos (Princípio III); em inglês o texto não muda | T139/T141 (2026-11-30) | a aprovar |
| DV-17 | TB-08 | Visão de timeline da tabela sem mover as colunas `timeStamp`/`timeEvent` para as posições 5 e 14 e sem entrada no painel de filtros (registrado no T081; a auto-ordenação e o "limpar tudo" são o DS-07(k)) | T081 | a aprovar |
| DV-18 | TL-05 | Cores das séries da timeline atribuídas de forma determinística por sessão (ordem dos eventos), com a mesma paleta; no legado, ordem da primeira ocorrência numa população paralela, num mapa estático por JVM (`IpedLegendItemCollection.java:22-23,80-107`) | T141 (2026-11-30) | a aprovar |
| DV-19 | GR-04 | Relação com UUID de evidência desconhecido é ignorada pelo filtro de arestas; o legado lança `NullPointerException` (`FilterSelectedEdges.java:156`) | T099 (2026-11-30) | a aprovar |
| DV-20 | VW-35 | CaffViewer lançado com o JRE embarcado da instalação, não com o `java` do PATH | T095 (2026-11-30) | a aprovar |
| DV-21 | VW-32 | Abas do visualizador de metadados fora da direita (o `CTabFolder` não põe abas à direita) — só se a DS-10 escolher a opção (b) com `CTabFolder` | T131 (2026-11-30) | condicional (DS-10) |
| DV-22 | WS-09 | "Salvar/carregar layout de painéis" e "mudar disposição" não são portados: o estado e4 persistido por caso (DV-12) substitui o `PanelsLayout` | T153 (2026-11-30) | proposta — pendente de aprovação do usuário |
| DV-23 | MP-10 | Página do mapa endurecida contra o defeito D-7: o rótulo de ordenação vai escapado para HTML antes do `innerHTML` e o `geo:featureString` vai como string JSON a `JSON.parse`, em vez de executados como código (legado: `main.html:189`, `MapCanvasOpenStreet.java:645`); com conteúdo benigno a exibição é a mesma, mas marcação HTML no rótulo aparece literal | T137 (2026-11-30) | a aprovar |
| DV-24 | TB-13 | A amostra das colunas gerenciadas automaticamente roda num Job sem diálogo de progresso; o legado abre, quando a amostra passa de 100 ms, um diálogo modal cancelável "Carregando colunas usadas..." (`ColumnsManagerUI.java:187-201`); na RCP um resultado novo descarta a amostra em curso | T162 (2026-12-01) | a aprovar |
| DV-25 | GA-04 | A galeria guarda no máximo 10.000 células selecionadas (`GalleryPart.MAX_SELECTED_CELLS`): uma seleção maior feita na tabela fica, na galeria, só com a célula líder (a tabela mantém a sua), e um intervalo com Shift maior que isso na galeria seleciona só a célula líder, também na tabela; as teclas de marcação da galeria (Espaço, Ctrl/Alt+R/P/F/D) agem sobre as células selecionadas nela. O legado não tem limite (a `GalleryTable`, um `JTable`, guarda a seleção num `BitSet`, `GalleryTable.java:21-80`); o Nebula Gallery cria cada célula selecionada e acumula a seleção num array, com custo quadrático no número de células | T106 (2026-12-05) | a aprovar |
| DV-26 | VW-23 | O indicador "Abrindo evidência" é um rótulo com barra indeterminada na linha de status, não modal: a janela segue usável durante o primeiro acesso à evidência, e os viewers mostram o item quando o acesso termina. O legado mostra um diálogo pequeno sem decoração, modal ao documento (`App.dialogBar`, `new JDialog(this, DOCUMENT_MODAL)`, `App.java:802-812`; `FileProcessor.java:224-246`), que bloqueia a janela enquanto a evidência abre | T127 (2026-12-05) | a aprovar |
| DV-27 | GA-04 | Na galeria, `Home`/`End` vão à primeira/última célula da galeria, com ou sem Ctrl (geometria do Nebula Gallery; com Shift estendem a partir da âncora). No legado valem as teclas padrão do `JTable` da `GalleryTable` (Nimbus): `Home`/`End` vão à primeira/última célula da linha e `Ctrl+Home`/`Ctrl+End` à primeira/última linha, na mesma coluna. Setas e Page Up/Down andam igual | T106 (2026-12-05) | a aprovar |
| DV-28 | KB-04 | Enter e Esc não podem ser dados a um bookmark no gerenciador da RCP: no diálogo JFace eles acionam o botão padrão (Fechar) e fecham o diálogo antes de chegar à lista; um bookmark que tenha uma delas, dada no Swing, a mantém até receber outra tecla. No legado a lista do `BookmarksManager` (um `JDialog` sem botão padrão nem ação de Esc, `BookmarksManager.java:101`) aceita as duas como qualquer outra tecla (`:608-677`) | T108 (2026-12-05) | a aprovar |
| DV-29 | KB-04 | Na lista do gerenciador, Ctrl+B, Ctrl+Q e Ctrl+W (com quaisquer outros modificadores) e as teclas dos bindings do modelo e4 (`BoundKeys`; hoje `M1+B` e `M1+Q`) avisam "tecla já usada por outra ação" (`BookmarksManager.KeyStrokeAlert4`), como Ctrl+C, Espaço e R/P/F/D. No legado o `KeyEventDispatcher` global consome Ctrl+B, Ctrl+Q e Ctrl+W, com qualquer modificador, antes da lista (`App.java:899-929`), sem aviso: o aviso do Ctrl+B do `BookmarksManager` (`:616-620`) nunca aparece. Em nenhuma das UIs essas teclas viram tecla de bookmark | T108 (2026-12-05) | a aprovar |
| DV-30 | TB-01 | A ordenação reaplicada a cada resultado novo (busca, filtro, recarregamento near-live) usa uma chave, a da última ordenação (campo e direção), e os empates ficam na ordem do engine (invertida na descendente, DV-01); o legado guarda até duas chaves (`ResultTableRowSorter.java:59`, `setMaxSortKeys(2)`: a coluna clicada e a anterior) e reaplica as duas (`UICaseSearchFilterListener.java:54`), então os empates da última seguem a anterior. No clique no cabeçalho a RCP ordena de forma estável as linhas listadas, e os empates seguem a ordem em que estavam (invertida na descendente); sem efeito em contagens e conjuntos | T164 (2026-12-05) | a aprovar |
| DV-31 | VW-03, VW-12, VW-27 | Os retângulos de faces (detectadas, por idade e de faces similares) são desenhados por cima da imagem pelo `GC` (`FaceOverlay`), escalados pelo zoom e acompanhando rotação e mosaico; o legado os queimava no bitmap (`ImageViewer.java:210,284,612-626`; `TiffViewer.java:223`). Por isso, na RCP, eles ficam nas suas cores também sobre a imagem cinza ou borrada, e ligar ou desligar o realce de faces ou uma idade só redesenha os retângulos e mantém zoom e posição (o `ImageViewer.update` legado, `ImageViewer.java:578-593`, refazia a imagem e a reajustava) | T132 (2026-12-05; Javadocs e `iped-rcp/CLAUDE.md` §8; registrada na integração da onda 2, 2026-12-06) | a aprovar |
| DV-32 | VW-03 | Girar uma imagem `TYPE_CUSTOM` ou indexada dá as cores certas na RCP; o legado a gira errado (`ImageUtil.rotate` no `ImageViewer.update`, `ImageViewer.java:584`), e o harness `ImageViewerParityTest` compara essas rotações pelas cores decodificadas, não pelos pixels do legado | T132 (2026-12-05; registrada na integração da onda 2, 2026-12-06) | a aprovar |
| DV-33 | VW-03, VW-27 | Arredondamento de pixels: a página TIFF não passa pelo tipo de tela do `getCompatibleImage` (`TiffViewer.java:212,252`; no Direct3D o legado arredonda de novo páginas translúcidas), e o cinza de tipos custom translúcidos (RGBA de 16 bits, cinza com alfa) fica a até 3 níveis do legado; só o valor de alguns pixels muda | T132 (2026-12-05; registrada na integração da onda 2, 2026-12-06) | a aprovar |
| DV-34 | VW-27 | Troca de página do TIFF: blur e cinza valem já ao carregar cada página (o legado mostrava a página sem eles até um filtro ser alternado) e a rotação escolhida se aplica uma vez depois da troca de página (o `TiffViewer` girava a página na leitura, `TiffViewer.java:217-218`); Javadoc do `TiffContentViewer` | T132 (2026-12-05; registrada na integração da onda 2, 2026-12-06) | a aprovar |
| DV-35 | VW-12, VW-27 | Faces no TIFF: os retângulos escalam pelo tamanho da página no arquivo, e os de faces similares saem sempre expandidos pelo traço, como no viewer de imagem; o `TiffViewer` passava a visibilidade da toolbar como o `expanded` do `drawRectangles` (`TiffViewer.java:223`) | T132 (2026-12-05, revisão da lane B; registrada na integração da onda 2, 2026-12-06) | a aprovar |
| DV-36 | VW-03 | A roda do mouse dá zoom por `1 - rotação/5`, como no legado, mas a RCP converte as linhas do evento SWT em entalhes supondo 3 linhas por entalhe e limita a rotação a ±4 por evento (`ImageCanvas.java:458-459`); com outra configuração de linhas por entalhe no SO, cada entalhe dá um zoom diferente do legado, que conta entalhes (`MouseWheelEvent.getWheelRotation`, `ImageViewPanel.java:151-156`) | T132 (achado da integração da onda 2, 2026-12-06) | a aprovar |
| DV-37 | SI-01, SI-02 | O "Item destacado" dos submenus "Encontrar imagens similares" e "Encontrar faces similares" se habilita com qualquer item selecionado na tabela (`ResultsTablePart.java:1115-1124`), e a busca não faz nada (log INFO) quando o item não tem as features; o legado o habilita só para item com as features (`MenuClass.java:300,314`), mas perguntar ao item leria o índice na UI thread | T107 (2026-12-05; `iped-rcp/CLAUDE.md` §4.3, diferença (b); registrada na integração da onda 2, 2026-12-06) | a aprovar |
| DV-38 | SI-02 | "Face externa..." fica habilitado no Windows sem a raiz da instalação (`iped.root`), onde o legado o desabilita (`SimilarFacesFilterActions.isExternalSearchEnabled`, `SimilarFacesFilterActions.java:295-304`; `MenuClass.java:58,319`), e a busca avisa, pelas chaves `RcpFaceSimilarity.*` dos catálogos, sempre que o reconhecimento facial não roda (sem `iped.root`/Python, JEP que não carrega ou o `FaceRecognitionTask.py` desligado por falta de módulos); no legado a falta de módulos aparecia como "nenhuma face encontrada" e a do JEP como um diálogo com a mensagem crua da exceção | T107 (2026-12-05; `iped-rcp/CLAUDE.md` §4.3, diferença (c); registrada na integração da onda 2, 2026-12-06) | a aprovar |
| DV-39 | BM-01, KB-04 | O gerenciador de bookmarks da RCP é um diálogo modal (`BookmarkManagerDialog`, um `Dialog` do JFace, desde o T021): enquanto ele está aberto, tabela, galeria e árvores não recebem cliques nem teclas, e mudar os itens destacados ou marcados pede fechá-lo. O legado é um `JDialog` não modal (`new JDialog(App.get())`, `BookmarksManager.java:101`), que fica aberto enquanto o usuário navega e age sobre os itens destacados ou marcados do momento | T108 (2026-12-05; registrada na integração da onda 2, 2026-12-06) | a aprovar |
| DV-40 | VW-02 | No Hex, o "ir para ocorrência" escreve "Hit 3 of 10" e o diálogo mostra "of 10", com espaço; o legado concatenava sem espaço ("Hit 3of10" e "of10", `HexViewerPlus.java:2107,2167`) | T130 (2026-12-05; registrada na integração da onda 2, 2026-12-06) | a aprovar |
| DV-41 | VW-02 | Os atalhos do Hex (Ctrl+A/C/F/G; Cmd no macOS) exigem `M1` sem Shift nem Alt; o legado aceitava modificadores a mais | T130 (2026-12-05; registrada na integração da onda 2, 2026-12-06) | a aprovar |
| DV-42 | VW-02 | O "copiar texto" do menu do Hex decodifica os bytes selecionados direto no charset; o legado copiava o código e o relia como hex (`HexViewerPlus.java:681-690`): o mesmo resultado no tipo de código hexadecimal, o padrão, e outro nos demais tipos de código | T130 (2026-12-05; registrada na integração da onda 2, 2026-12-06) | a aprovar |
| DV-43 | VW-02 | A largura dos números de linha do Hex fica completa também quando o tamanho do conteúdo é potência exata da base; o legado usava o `LineNumberType.AUTO` do DeltaHex (`HexViewerPlus.java:526`) | T130 (2026-12-05; registrada na integração da onda 2, 2026-12-06) | a aprovar |
| DV-44 | VW-02 | Os campos numéricos dos diálogos do Hex (ir para posição ou ocorrência, seleção de bloco, configurações) recusam caracteres inválidos ao digitar ou colar; o legado aceitava o texto e avisava no OK | T130 (2026-12-05; registrada na integração da onda 2, 2026-12-06) | a aprovar |
| DV-45 | VW-02 | O diálogo "ir para posição" do Hex tem os botões OK/Cancelar localizados; o legado tinha "OK" e "Cancel" fixos (`HexViewerPlus.java:2271-2272`) | T130 (2026-12-05; registrada na integração da onda 2, 2026-12-06) | a aprovar |
| DV-46 | MD-03, MD-05 | No painel de facetas da RCP o filtro dos valores escolhidos só se aplica pelo botão "Filtrar" (desde o T030; `MetadataPanelPart.java:206-210,414`), e o realce dos valores de faceta (MD-05) segue o filtro aplicado; no legado a própria seleção na lista filtra o resultado na hora (`MetadataPanel.valueChanged`, `MetadataPanel.java:375-386`), sem botão (o rótulo do botão, hoje a chave legada `MetadataPanel.FilterValues`, "Valores", que no legado é a dica do campo de filtro de valores, `MetadataPanel.java:95`, fica com a lacuna T176) | T030 (2026-06-12; achado da integração da onda 2, 2026-12-06, citado na linha MD-05 desde o T096) | a aprovar |
| DV-47 | TB-05, AR-03, BM-08 | O contorno do ícone de bookmark nas tabelas auxiliares, na árvore de bookmarks e, desde o T171, na lista do gerenciador de bookmarks usa a cor de frente do controle (`AuxTablesPart.java:402`, `BookmarkTreePart.java:231`, `BookmarkManagerDialog.refresh`, `BookmarkIcons`); o legado usa a cor de frente do componente que pinta o ícone, a de seleção nas linhas e nós selecionados (`BookmarkIcon.java:139-142`; na lista do gerenciador, `BookmarkListRenderer.java:48-50`). Na célula da galeria (GA-07) não há diferença: o rótulo do nome legado não muda de cor na seleção | T110 (2026-12-05, relatório da lane C; registrada na integração da onda 2, 2026-12-06; a BM-08 no T171, 2026-12-06) | a aprovar |
| DV-48 | VW-02 | Com mais de 2^30 linhas, a barra de rolagem do Hex anda em unidades de ⌈linhas/2^30⌉ linhas (`HexCanvas.ScrollMap`), e a última posição dela põe no topo o maior múltiplo da unidade abaixo do total de linhas: quando a unidade passa das linhas visíveis, até (unidade − visíveis) linhas finais só se alcançam pelo teclado. O legado (DeltaHex na rolagem por linha, o padrão, que o `HexViewerPlus` não muda) faz o mesmo acima de 2^31−1 linhas, com unidades da metade do tamanho (⌈linhas/(2^31−1)⌉, `CodeArea$LongScrollBar`), então em parte dos casos a barra do legado alcança o fim e a da RCP não (ex.: 2^36 linhas e 40 visíveis: a da RCP, em unidades de 64 linhas, para 24 linhas antes do fim; a do legado, em unidades de 33, mostra a última) | T130 (2026-12-05, revisão da lane D; conferida no DeltaHex na auditoria da integração da onda 2, 2026-12-06) | a aprovar |
| DV-49 | KB-08 | A busca por digitação da tabela de resultados não reage nas colunas de data — as quatro datas do arquivo, o `timeStamp` da visão de linha do tempo e os metadados do tipo `Date` (`TypeToFind.isDateField`) —, como pedem o Aceite do T169 e o Javadoc do legado ("so it will not work on numeric and date columns", `ResultTableListener.java:386-390`). O código legado reage nelas: as datas são indexadas como texto ISO 8601 em doc values de texto (`IndexItem.java:350,513,609-615`), que o `RowComparator.isStringComparator` (`RowComparator.java:229-231`) toma por coluna de texto. No `timeStamp` e nos metadados `Date` a célula mostra o texto ISO, e digitar o começo de uma data (ex.: `2019-03`) acha a linha seguinte com ela; nas quatro datas do arquivo a célula mostra a data formatada (`ResultTableModel.DateFormat`, `MM/dd/yyyy HH:mm:ss z` em inglês; `ResultTableModel.java:328-336`), fora da ordem ISO da coluna, e a busca binária acha linhas a esmo | T169 (2026-12-06) | a aprovar |
| DV-50 | GA-06, TB-09 | O botão direito num item não destacado — linha da tabela de resultados (tabela nativa do SWT, desde o T017) ou célula da galeria (Nebula Gallery, desde o T170) — destaca só esse item antes de abrir o menu de contexto, e o menu age sobre ele; sobre um item destacado, a seleção fica. No legado o botão direito não muda o destaque (o `JTable` da tabela e a `GalleryTable` só selecionam com o botão esquerdo), e o menu, aberto no ponto do clique, age sobre os itens destacados antes (`ResultTableListener.java:155-171,221-226`, `GalleryListener.java:87-92`) | T170 (2026-12-06) | a aprovar |
| DV-51 | GA-07 | Na célula da galeria, o ícone de bookmark e o nome ficam numa linha sob a miniatura, centrados (o nome cortado com "..."), e a caixa de marcação sobre o canto superior esquerdo (T106); a dica com a lista de bookmarks aparece com o ponteiro sobre essa linha; na célula destacada, a linha tem o fundo arredondado e o texto de seleção do Nebula Gallery (como antes do T171). No legado, a linha fica no topo da célula — caixa de marcação, ícone e nome, alinhados à esquerda —, sobre a miniatura (`GalleryCellRenderer.java:58-63`), a dica é a do rótulo do nome (`:107-109`) e a célula destacada inteira ganha o fundo `Gallery.cellSelected`, com o texto na cor normal (`:113-122`) | T171 (2026-12-06) | a aprovar |
| DV-52 | BM-08 | A grade de cores do diálogo de edição de bookmark é um só controle de foco: o Tab entra nela e sai dela, as setas trocam a cor escolhida (sem dar a volta nas bordas) e o retângulo de foco fica em volta da célula escolhida; um clique escolhe a cor. No legado cada cor é um `JButton` focável e sem pintura de foco (`BookmarkEditDialog.java:130-136`): o Tab passa por cada botão, o Espaço escolhe a cor do botão em foco, as setas não andam na grade e nada mostra qual botão tem o foco | T171 (2026-12-06) | a aprovar |
| DV-53 | BM-03 | O conjunto "itens marcados" do gerenciador de bookmarks e das teclas de bookmark lê a marcação do estado de bookmarks da sessão, o que as visões mostram; o legado lê a de cada fonte atômica (`IPEDSource.getBookmarks()`, `BookmarksManager.java:533-547`), que um "Carregar bookmarks" deixa para trás — o `MultiBitmapBookmarks.loadState(File)` troca o mapa da sessão pelos objetos lidos do arquivo —, então depois de uma carga o legado adiciona os itens marcados de antes dela. E o "adicionar duplicatas (hash)" de muitos itens (a passada pelos documentos) lê o hash dos itens em ordem de índice; o legado os lê na ordem da lista (a ordem do modelo da tabela, a do resultado da busca), e os doc values do Lucene só andam para frente, então com os itens fora da ordem do índice o legado pode perder hashes e adicionar menos duplicatas. Na ordem do índice — os itens marcados, ou um resultado nessa ordem — as duas UIs leem os mesmos hashes e adicionam as mesmas duplicatas | T153 (2026-12-06) | a aprovar |
| DV-54 | FI-02 | "Gerenciar Filtros" do menu de contexto da tabela e da galeria traz à frente o painel de filtros da RCP (`FiltersPanelPart`, T031), com o foco na lista dos filtros salvos, onde eles são criados, aplicados e apagados no formato atual; o legado abre o diálogo `FilterManager` (`MenuListener.java:386-388`) | T153 (2026-12-06) | a aprovar |
| DV-55 | BU-06 | "Importar lista de palavras-chave" pede a lista e as duas opções num diálogo JFace — o arquivo num campo, com o `FileDialog` do sistema no botão "...", que não aceita controles da aplicação —, e o legado as pede num `JFileChooser` com as duas caixas sob a lista (`MenuListener.java:334-341`); as mensagens do fim têm o título do item, e as do legado o título padrão do `JOptionPane` sem dono ("Mensagem"); as palavras com ocorrências vão ao histórico da barra de busca, nas preferências da área do caso (DV-07), e não às `typedWords` do caso, e o arquivo de bookmarks do caso só é gravado quando uma opção pediu marcadores — o `done` legado sempre grava o estado (`KeywordListImporter.java:106-127`) | T153 (2026-12-06) | a aprovar |
| DV-56 | BU-07 | "Limpar expressões pesquisadas" esvazia o histórico da barra de busca da RCP, nas preferências da área do caso (DV-07), e não limpa as `typedWords` do caso nem grava o arquivo de bookmarks, que o legado limpa e grava (`MenuListener.java:349-352`): as buscas que a UI Swing gravou no caso ficam lá | T153 (2026-12-06) | a aprovar |
| DV-57 | TB-11 | O layout de "Salvar Layout das Colunas" fica nas preferências da área do caso (como as colunas visíveis, DV-02), então "Carregar Último Layout Salvo" só acha o layout salvo no mesmo caso, e a tabela abre com as colunas da última sessão e as larguras do layout salvo; o legado grava o layout no `visibleCols.dat` da pasta do caso e no global do `~/.iped`, carrega o do caso ou, sem ele, o global — o último salvo em qualquer caso —, e abre a tabela com ele (`ColumnsManager.java:167-215`) | T153 (2026-12-06) | a aprovar |
| DV-58 | WS-09 | "Restaurar Layout Padrão" volta ao arranjo do `Application.e4xmi`, com a aba padrão de cada pilha (árvore de evidências, tabela de resultados, itens relacionados e metadados), e move as parts sem recriá-las: os viewers mantêm o que mostram; o legado refaz os docks na disposição do `adjustLayout`, escolhe as abas do último viewer, das categorias, dos bookmarks e da tabela e limpa os viewers (`App.java:1444-1527`, `viewerController.clear()`); a galeria volta ao primeiro tamanho de célula, e a legada ao número padrão de colunas (as colunas da galeria são o zoom, GA-03) | T153 (2026-12-06) | a aprovar |
| DV-59 | WS-09 | "Tamanho dos Ícones": o tamanho da galeria só é guardado no arquivo, porque a galeria da RCP não desenha o ícone de tipo dos itens sem miniatura, que ele dimensiona no legado; o das categorias muda a árvore de categorias, e o legado também a de filtros de IA; o das tabelas muda os ícones de item e a altura das linhas da tabela de resultados e das de itens relacionados (e a largura da coluna de bookmarks destas), e não os ícones de bookmark nem a árvore de bookmarks, que o `updateIconContainersUI` legado também muda (a árvore de evidências da RCP não tem ícones); e a RCP não grava o arquivo ao lê-lo — o `loadUserSetting` legado grava os padrões num arquivo ausente ou incompleto —, só quando um tamanho muda (`MenuListener.java:502-535`, `UiIconSize.java`) | T153 (2026-12-06) | a aprovar |
| DV-60 | VW-25 | "Copiar imagem do visualizador" do menu de contexto só fica ligado com a Pré-visualização à vista e com um viewer, e copia a imagem do viewer dela; o legado sempre o liga e copia o viewer corrente do `MultiViewer` (`MenuListener.java:360-362`), cujo dock fica sempre na janela | T153 (2026-12-06) | a aprovar |
| DV-61 | TA-06 | "Navegar para posição no chat pai" publica o chat como a seleção compartilhada da RCP, com a origem `iped.rcp.views.results.goToChat`: os viewers o mostram e a linha de status mostra o caminho dele, as tabelas de itens relacionados a ignoram (ficam com os da mensagem) e a tabela e a galeria mantêm as linhas e o destaque, mas as views especializadas bridgeadas a recebem como qualquer outra, e reativar a tabela ou a galeria depois de outra part devolve aos viewers o item destacado (a seleção da part, e4); o legado só carrega o chat nos viewers (`FileProcessor` sem `listRelated`, `MenuListener.java:476-491`) | T153 (2026-12-06) | a aprovar |

## 19. Abertura e integridade do caso (FR-001/FR-004 — achados I1, I11 e G9, 2026-11-30)

| ID | Comportamento | Referência UI atual | Status | Evidência |
|---|---|---|---|---|
| CI-01 | Contêiner de fonte de dados movido (UFDR, AD1…): ao carregar um item, o legado pergunta o novo caminho num diálogo Swing e grava o mapeamento no caso | `IndexItem.java:99,879,1035,1044` (`SelectImagePathWithDialog`) | pendente (T125 — decisão DS-11) | SWTBot ou manual (cópia de caso UFDR com o `.ufdr` movido) |
| CI-02 | Escritas da UI de análise no caso (FR-004): schema do `sleuth.db` 9.3 → 9.6 em casos processados com o TSK 4.12, migração de senhas de imagem de casos anteriores ao merge, store/lock/logs do Neo4j em `iped/neo4j` quando o grafo carrega; o `timecache` da timeline sai com o T140; tratamento conforme a decisão I1 | UI Swing: as mesmas escritas do TSK e do Neo4j + `timecache` (`CachePersistance.java:70-136`) | pendente (decisão do usuário I1; T057, T140) | harness (arquivos do caso alterados por uma sessão) + manual |
| CI-03 | A pasta temporária do engine (`iped-temp<n>`) criada pela sessão é apagada ao fechar a UI | `Bootstrap.java:45,211-216` (`cleanTempFolder` pela linha `SUB_PROCESS_TEMP_FOLDER`) | pendente (T156) | checagem de pasta depois de fechar (SWTBot ou manual) |
| CI-04 | Trocar de caso em runtime aplica a configuração do caso novo (busca, analisador, mapa, grafo, timeline) | novo (a UI Swing abre um caso por JVM; 005/FR-020, 005/FR-021; achado I11) | pendente (T120 — a opção (d), se escolhida, é aprovada no T058; **Nota (2026-12-06, revisão da lane D)**: inclui o mapeamento item → documento de um multicaso aberto depois de outra sessão, errado hoje (`IPEDMultiSource.baseDocCache`, achado 2 do T158; só as opções (a) e (b) do T120 o cobrem; reprodução: perna opt-in do `MulticaseLuceneIdTest`)) | SWTBot (`CaseSwitchTest` com dois casos de configurações diferentes) |
| CI-05 | Caminho de caso inexistente na linha de comando da UI avisa por diálogo localizado, em vez de abrir a UI sem caso | `AppMain.java:95-106,120-145,207-221` (o caso vem da pasta do jar; argumento que não é opção conhecida → "Unknown option" num diálogo de erro) | pendente (T177; correção de extração 2026-12-06, integração da onda 2: hoje o `LifeCycle` ignora o caminho com log DEBUG) | headless (parse dos argumentos) + manual (Windows; Linux no T154) |

## Log de re-baseline

| Data | Marco | Mudança incorporada | Aprovado por |
|---|---|---|---|
| 2026-06-10 | Congelamento inicial | — (baseline `514485a9d`) | — |
| 2026-06-10 | Remediação I1 (analyze) | PG-09 reescrito: modo interativo → quase-ao-vivo (FR-029); visibilidade NRT de itens não consolidados registrada como **divergência justificada** | usuário (opção A) |
| 2026-11-28 | Revisão de código (correção de extração) | Linhas VW-11, VW-12, VW-13, VW-14, MD-05, TB-07, PG-12, GR-03, GR-04 e TL-03 adicionadas como `pendente` (lacunas T092–T100 de [tasks.md](tasks.md); fonte: [iped-rcp/CLAUDE.md](../../iped-rcp/CLAUDE.md) §4.3 + GR-04, achado novo); VW-04/05/06/08 passam a citar o T095; GR-01 desbloqueado pelo T082. As divergências provisórias da passada US3 "Grafo 'mostrar evidência'" e "Timeline split por bookmark/categoria" viram as lacunas GR-03 (T099) e TL-03 (T100) e saem da lista a aprovar no T058. Na revisão das tarefas (mesma data): linhas MD-06, PG-13 e MP-02 adicionadas como `pendente` (T109, T104, T111) — a MD-06 substitui a divergência provisória "MetadataPanel" da passada US2 —, e GA-02, GA-04, SI-01/SI-02 (arquivo externo), KB-01, KB-03 (galeria), KB-04, TB-05 e AR-03 (cores) passam a citar as lacunas T105–T110. O re-baseline do merge upstream 2026-11 segue **pendente** (T090) | pendente (usuário) |
| 2026-11-29 | Merge do upstream (T090): `250918a74` (upstream `7af4f001a`, base `ff8a22d31`) | Triagem de 32 entradas por PR (12 `port`, 7 `herdada`, 2 `divergência justificada`, 11 `sem efeito visível`; tabela na entrada "2026-11-29 (2)" do Log de atualizações). Linhas adicionadas: FI-06, VW-18, VW-19, MP-03, MP-05, WS-07 e WS-08 (as 7 `herdada`) em `paridade`; TA-05, VW-16, FI-05, FI-08, VW-15, VW-17, VW-20, MP-04, GR-05, EX-05, EX-06 e PG-14 como `pendente` (T095, T112–T119); FI-07 e WS-06 como `divergência justificada` a aprovar. Correções de extração: FI-08 (`[Checked]`) e FI-07 (o arrastar e soltar já existia no baseline). §14: propriedade `output`. Referências `arquivo:linha` ao legado renumeradas para o tree mesclado, sem mudança de comportamento nem de status (TB-03, TB-07, VW-01, VW-14, BM-01, KB-01..KB-03, MP-02, GR-04, TL-03 e PG-13; na KB-01, também o `Application.e4xmi` da RCP). A aprovação cobre também as extensões das classes do T090 e a evidência só de código das `herdada` (mesma entrada do Log de atualizações). Proposta de baseline: UI Swing do fork em `250918a74` | pendente (proposta de 2026-11-29) |
| 2026-11-30 | Decisão SWT/JFace-only (spec FR-031) + remediação do `/speckit-analyze` de 2026-11-29 (correção de extração e normalização, A3) | Voltaram a `pendente` por depender do bridge: VW-01, VW-02, VW-09, VW-18, VW-19, MP-01, MP-03, MP-05, TL-02, WS-04 e WS-07; também WS-03 (G12), PG-09 e PG-11 (A3/G7), WS-05 (G8/G10) e KB-03 e KB-05 (A3: só referência de código). Correções de extração: VW-04 (sem player embutido), GR-03 ("mostrar evidência" inalcançável no legado), TL-03 (só por bookmark), BM-04 (união pela árvore), TB-03 (o Espaço é a KB-03), TB-09 (itens de topo marcar/desmarcar destacados), EX-01/EX-02 (variantes; EX-02 também pela árvore de evidências), EX-04 mesclada na KB-05, KB-03 dividida (galeria = KB-06), TL-01/TL-02/TL-04/TL-05/TL-06 (eixo Y, faixa de intervalo, geometria das barras, divisor da legenda, rótulo de data), MP-07/MP-08 (recarga pela faixa de status; seleção sem geo mantém o destaque); BM-05 com a evidência reduzida às linhas canônicas IB-04/05/07 (D1); VW-13 e VW-14 reescritas como comportamento. Linhas novas: BU-05..BU-07, TB-08..TB-11, TA-06, FI-09, VW-21..VW-38, MP-06..MP-13, GR-06..GR-18, TL-04..TL-13, BM-06, BM-07, EX-07..EX-10, WS-09, PG-15, PG-16, IB-08, KB-06, KB-07, AN-07, AN-08 e CI-01..CI-04 (§19). Normalização: status fora do vocabulário corrigidos (PG-01..PG-08, KB-03, KB-05, WS-02) e divergências reunidas no §18 (DV-01..DV-23; a DV-23 é o endurecimento do D-7 no mapa, T137). IB-04, IB-05 e IB-07 → `paridade` com a evidência do T064 | pendente (usuário; aprovação no T058, linha LOG das decisões pendentes) |
| 2026-12-01 | Revisão do T097 (correção de extração) | Linhas TB-12 (filtro por nome do diálogo de colunas) e TB-13 (colunas gerenciadas automaticamente) adicionadas como `pendente`, com a tarefa T162 do [tasks.md](tasks.md); a TB-07 não muda. Divergência DV-24 (amostra sem diálogo de progresso) no §18, a aprovar no T058 | pendente (usuário) |
| 2026-12-05 | T110 (correção de extração) | DV-05: os rótulos da árvore com contagem não são divergência — o legado também mostra a contagem depois do nome quando ela é maior que zero (`BookmarkTreeCellRenderer.java:44-47`, no agrupamento do `LocalizedFormat`), e a RCP segue a mesma regra desde o T110; a DV-05 fica só com a união de bookmarks + "[Sem Marcadores]", ainda a aprovar. A nota da passada US2 sobre a AR-03 ("legado mostrava só nomes na árvore") fica como registro histórico | pendente (usuário) |
| 2026-12-06 | Integração da onda 2 (correção de extração) | Linhas TB-14, TA-07, GA-06, GA-07, MD-07, MD-08, MD-09, MD-10, SI-04, SI-05, BM-08, KB-08 e CI-05 adicionadas como `pendente`, com as tarefas T168–T177 da subseção "Lacunas e defeitos achados na onda 2" do [tasks.md](tasks.md) (lacunas e defeitos que as lanes da onda 2 e as revisões deixaram "fora da linha" ou sem tarefa). Correções de extração: VW-01 (o Ctrl+Q/Ctrl+W é o desfoque e os tons de cinza da galeria, KB-01, não a navegação entre ocorrências) e KB-05 (a busca por digitação não é nativa no `Table` VIRTUAL do SWT; o porte é a KB-08). Divergências DV-31..DV-47 no §18, a aprovar no T058; também deste marco, as DV-25..DV-30 que as lanes registraram em 2026-12-05 (DV-25 e DV-27 do T106, DV-26 do T127, DV-28 e DV-29 do T108, DV-30 do T164). Auditoria da integração (mesma data): MD-07 reescrita por ação (correção de extração: o "Atualizar" desmarca os valores; outra propriedade restaura a seleção pelo `ord`; outra escala segue a última ação) e DV-48 (barra de rolagem do Hex acima de 2^30 linhas, T130) no §18, a aprovar no T058 | pendente (usuário) |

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
  `CaseSwitchTest` (tabela vazia, nenhum result set, árvore de evidências do
  caso reaberto e título) + `SearchServiceSessionTest` (headless: última
  consulta e modo timeline descartados com a sessão); o esvaziamento da
  galeria não tem checagem automatizada. Achado posterior (2026-11-29): o
  grafo e a timeline bridgeados não acompanham a troca e seguem com o primeiro
  caso (T120).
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
  o Neo4j sobre `iped/neo4j` (store, lock e logs), como na UI Swing. Desde o
  merge do upstream (entrada seguinte), a primeira abertura de um caso
  processado antes dele também grava no `sleuth.db`, em qualquer UI do release
  mesclado: o TSK 4.15 atualiza o schema no lugar (9.3 → 9.6 na cópia do caso
  de referência) e, se o caso tem `iped/data/PasswordPerImage.txt`, o
  `IPEDSource.migrateImagesPassword` grava no banco as senhas das imagens
  (`IPEDSource.java:232,260-299`). Considerar na verificação de imutabilidade
  do T057 e no gate T058.
- **Drop-ins (T048)**: as pernas opt-in rodaram verdes no harness SWTBot em
  `a903d1bc3`, em execuções separadas (só `-Dsample.jar`; só `-Ddropins.dir`;
  as duas, em que a perna de instalação é pulada por assumption desde
  `e308256b7`).
- **i18n (FR-020)**: as chaves `RcpAbout.*`, `RcpMenu.Exit/Help/About` e
  `RcpGallery.ZoomIn/ZoomOut` existem só em EN + pt_BR;
  de_DE/es_AR/fr_FR/it_IT caem no inglês.

### 2026-11-29 (2) — Merge do upstream e re-baseline proposto (T090/T091)

**Proposta — pendente de aprovação do usuário** (linha de 2026-11-29 do [Log
de re-baseline](#log-de-re-baseline)). Merge `250918a74` (upstream
`7af4f001a`, 745 commits desde a base `ff8a22d31`) e correções de integração
`04686702c`; estado e evidências no T090 e no T091 do [tasks.md](tasks.md).
Nenhum status de linha existente mudou; 21 linhas novas.

**Escopo**: `git diff ff8a22d31 7af4f001a` em
`iped-app/src/main/java/iped/app/{ui,graph,timelinegraph}` (32 arquivos Java:
5 novos — `MessageSelectorImpl`, `themes/DraculaTheme` e
`utils/{CCustomButton,CCustomCheckBox,TranslucentIcon}` — e 27 alterados), em
`iped-app/src/main/resources/iped/app/ui` (15 PNGs, todos do #3070) e em
`iped-viewers`/`iped-geo` (17 arquivos), mais o que toca a UI fora desses
caminhos (catálogos de `localization/`, `conf/DefaultFilters.txt`,
`conf/BFACConfig.txt`, `ProgressFrame`/`Version`/`Manager`, templates de chat
do `iped-parsers`). Ponto de partida: o relatório do merge de 2026-11-28 (25
entradas da UI Swing e 20 de impacto na RCP), com cada entrada rechecada no
tree mesclado: a RCP hospeda o código legado sem mudança (viewers, mapa, grafo
e timeline bridgeados → `herdada`) ou reimplementa a superfície em SWT (→
`port`). A conferência foi só no código: a GUI não foi exercitada nesta
triagem (a passada visual é do T058).

| # | Upstream (PR, commit) | Mudança | Arquivos | Classe | Linha / tarefa |
|---|---|---|---|---|---|
| 1 | #3018 (`e3212cb8d`; issue #3027) | Seleção de mensagens individuais no viewer de chat, gravada no estado de bookmarks (`chatsMsgs`) | `ui/MessageSelectorImpl.java` (novo), `ui/ViewerController.java`, `iped-viewers-api/.../MessageSelector.java` (novo), `HtmlLinkViewer.java` | `port` | VW-15 / T112 (o `HtmlLinkViewer` vem do T095) |
| 2 | #3018 | Entrada `[Chats with Selected Messages]` no combo de filtros | `ui/App.java`, `ui/FilterManager.java`; chave `App.ChatsWithSelectedMessages` | `port` | FI-05 / T112 |
| 3 | #3018 (`bbdc688f6`) | Os viewers esvaziam quando nenhum item fica selecionado na tabela | `ui/ResultTableListener.java` | `port` — já implementado na RCP (antes do merge), sem tarefa nova; o teste entra no T112 | VW-16 (`pendente`) / T112 |
| 4 | #3018 (`e3b7333e8`, `fd255e318`) | Reset ou troca de layout limpa os viewers; `getLastSelectedDoc` reaproveitado | `ui/App.java` | `sem efeito visível` (a RCP não tem reset nem troca de layout em runtime, nem dockables DockingFrames) | — |
| 5 | #3018 (#3001, #3002, #3003, #3010) e #3125 (`7af4f001a`) | HTML de chat unificado (`chat.css`/`chat.js`) para WhatsApp, Telegram, UFED, Threema e Discord; imagens de emoji 18.0 | `iped-parsers` (fora dos caminhos da triagem) | `port` — absorvido: a RCP ainda não exibe o preview de chats, e VW-05/VW-11 já exigem o mesmo HTML do Swing | VW-05, VW-11 / T095, T094 |
| 6 | #2836 (`d752eeb32`) | Cliente BFAC: item "Open BFAC Client" no menu de contexto (`enableBFACClient`, padrão `true`) e confirmação ao fechar com upload em andamento | `ui/App.java`, `ui/MenuClass.java`, `ui/MenuListener.java`; módulo `iped-bfac`, `conf/BFACConfig.txt`, `iped-bfac-messages*` | `port` — decisão do usuário (porte ou divergência; o cliente TLS não verifica o certificado do servidor) | EX-05 / T114 |
| 7 | #2836 (`81b7a7326`) e `7404523ca` | Brancos iniciais e finais tirados de valores dos catálogos: 16 no EN (15 finais e o inicial do `TextParserListener.hits`), 23 no pt_BR, 31 no es_AR, 18 no it_IT, 12 no fr_FR e 3 no de_DE | `iped-desktop-messages*.properties` | `sem efeito visível` na RCP: das chaves mudadas no EN ela só lê o `UISearcher.Error.Msg`, e o `fea23d972` põe o separador no código (`SearchBarPart.java:114`, `FiltersPanelPart.java:248`); em outros idiomas, o código da RCP e o bridgeado leem alguns valores mudados — `App.appliedFilters` (rótulo da part de filtros, `LifeCycle.java:180`) e `FilterValue.Similar{Image,Face,Document}` (`SimilarityActions.java:55,58,74,109`) no es_AR, `TimeLineGraph.{filter,select}{Before,After}` no pt_BR (`PlotPopupMenu.java:95-98`), `TimeLineGraph.checkEventItems` no de_DE (`LegendItemPopupMenu.java:65`) e `GraphAnalysis.GraphvizError` no pt_BR (`GraphVizIpedResolver.java:50`) —, mas os seguidos de texto já ganham um `" "` próprio no código (o espaço duplo vira simples), e os outros só perdem o branco final | — |
| 8 | #3070 (`b5714e958`) | Tema Dracula no menu de temas | `ui/themes/DraculaTheme.java` (novo), `ui/themes/ThemeManager.java`, `ui/MenuClass.java`; chave `Theme.Dracula` | `divergência justificada` (proposta) | WS-06 |
| 9 | #3070 | Ícones redesenhados que a RCP exibe: `time.png`, `down.png` e os 5 da toolbar do `ImageViewer` | `resources/iped/app/ui/{time,down}.png`, `iped-viewers-impl/.../res/{highlight-faces,rotate-left,rotate-right,zoom-in,zoom-out}.png` | `herdada` | WS-07 (`paridade`) |
| 10 | #3070 | Botões e checkboxes das toolbars DockingFrames repintados (desabilitado translúcido, fundo do selecionado), ícones do painel de metadados de 16 para 18 px, borda do painel superior, tema salvo só quando o usuário o escolhe, e os outros 13 PNGs (`clear`, `copy`, `face`, `find`, `minus`, `next`, `pin`, `plus`, `prev`, `refresh`, `search`, `up`, `video`) | `ui/utils/{CCustomButton,CCustomCheckBox,TranslucentIcon}.java` (novos), `ui/controls/CSelButton.java`, `ui/App.java`, `ui/MetadataPanel.java`, `ui/themes/ThemeManager.java`, 13 PNGs | `sem efeito visível` na RCP (só toolbars e painéis Swing; a RCP tem toolbars SWT próprias) | — |
| 11 | #2256 (`2524de55b`) | Árvore de filtros combinados: dica de arrastar e soltar quando vazia, seleção única, Ctrl+arrastar copia o nó | `ui/FiltersPanel.java`, `ui/filters/FilterTransferHandler.java`; chave `iped.app.ui.filterdecisiontree.CombinedFilterer.dragAndDropTooltip` | `divergência justificada` (proposta): a RCP monta a árvore por botões, sem arrastar e soltar (já no baseline) | FI-07 |
| 12 | #2256 | NPEs do arrastar e soltar, `clone` dos nós, mapa filtro → nós | `ui/CombinedFilterTreeModel.java`, `ui/filterdecisiontree/{CombinedFilterer,DecisionNode,FilterNode,OperandNode,OperandPopupMenu}.java`, `ui/filters/FilterTransferHandler.java`, `ui/FiltersPanel.java` | `sem efeito visível` na RCP (correções do caminho de arrastar e soltar; a árvore da RCP é o `FilterTreeNode` próprio) | — |
| 13 | #2935 (`db2b02ee6`; issue #2934) | Filtro padrão "Possibly Produced" (`modToInternalTimeDiff:[-60 TO 60]`, metadado do `RefineMetadataTask.js`); rótulo EN do filtro padrão "Possibly encrypted (entropy)" com inicial maiúscula, "Possibly Encrypted (entropy)" (`cbd8040a3`, `68e1e8c7a`) | `conf/DefaultFilters.txt`, `iped-filters*.properties` | `herdada` (configuração do caso e catálogo `iped-filters` lidos pelo `SavedFiltersStore`) | FI-06 (`paridade`) |
| 14 | #2935 | Os colchetes de `[No filter]`/`[Checked]` saem do catálogo e vão para o código | `ui/App.java`, `ui/FilterManager.java`; `App.NoFilter`/`App.Checked` | `sem efeito visível` (mesmo rótulo); achado: a RCP não tem o `[Checked]` | FI-08 (correção de extração) / T112 |
| 15 | #3053 (`25f1f4c7e`) | Sem NPE ao fechar a prévia do processamento antes de os docks iniciarem | `ui/App.java`, `ui/columns/ColumnsManager.java` | `sem efeito visível` (a RCP não tem prévia em processo) | — |
| 16 | #2958/#2960 (`7346f541b`; o mesmo hunk está no `53befde25` do #3053) | Coluna de bookmarks no grupo "All" do gerenciador de colunas | `ui/columns/ColumnsManager.java` | `port` — absorvido pelo T097 (a RCP ainda não tem grupos) | TB-07 / T097 |
| 17 | #3054 (`31c59f414`) | Aba de grafo durante o processamento: status `GraphAnalysis.AwaitingProcessing` no lugar da carga do banco | `graph/LoadGraphDatabaseWorker.java` | `port` | GR-05 / T113 |
| 18 | #3086 (`ca2447d6f`; issue #2941) | `HashTask` inicializado na subida da UI, para o `WhatsAppParser` sob demanda não logar erro | `ui/App.java` | `sem efeito visível` (só log); portado em `04686702c` (`CaseSessionService.initializeHashTask`, coberto pelo `CaseSessionHeadlessTest.openingACaseInitializesTikaAndTheHashFlags`) | — |
| 19 | #3065 (`f10fe54ed`; issue #3064) | Exportação de arquivos e da árvore mais rápida (`IOUtil.copyInputStreamToPath`) | `ui/CopyFiles.java`, `ui/ExportFileTree.java` | `port` | EX-06 / T115 |
| 20 | #3076 (`1281ed2c1`; issue #2424) | `known.met` com o tipo próprio `application/x-emule-known-met` e o ícone do eMule; as tabelas de referência aceitam o tipo novo e o legado | `ui/IconManager.java`, `ui/ReferencingTableModel.java`, `ui/ReferencedByTableModel.java`, `ReferencedFileViewer.java` | `port` — a consulta das referências já foi portada em `fea23d972` (`RelatedItemsQueries.java:108`), sem teste; a rolagem do "referenciado por" até a entrada do `known.met` (`ReferencedByTableModel`) vai para o T095, com o `HtmlLinkViewer`; o ícone e o `ReferencedFileViewer` ficam com as tarefas que os portam | TA-05 (`pendente`) / T095; TB-05 / T110; VW-08 / T095 |
| 21 | #2550 (`f593f46ed`; issue #2543) | Tika inicializado num ponto central (`TikaInitializer`); parsers e viewers falham sem ele | `ui/UICaseDataLoader.java` | `sem efeito visível` (adaptação interna `fea23d972`: o `CaseSessionService` chama o `TikaInitializer.init`; mais a correção do `PythonParser` em `04686702c`) | — |
| 22 | #3101 (`4fedfe425`; issue #2561) | Parsing sob demanda da UI sempre no processo, sem processo externo | `ui/UICaseDataLoader.java` | `port` | VW-17 / T116 |
| 23 | #3111 (`75f7e0e35`) e `7404523ca` | Espaços da nota de progresso "Found N hits" do `TextParser` (e o título "Nhits" da aba Hits, regressão do upstream) | `ui/TextParserListener.java` | `sem efeito visível` na RCP (o `RcpTextViewer` e o `HitsViewerPart` não usam essas chaves) | — |
| 24 | #3079 (`32b59cdac`) | Nome do logger da galeria (no PR do log4j 2.26.1) | `ui/GalleryListener.java` | `sem efeito visível` (o log4j 2.26.1 pediu o `_bundleannotations` do `04686702c`) | — |
| 25 | #2916 (`06cb2ff31`; issue #2908) | Acentuação de e-mails com UTF-8 mal rotulado | `EmailViewer.java` | `herdada` | VW-18 (`paridade`) |
| 26 | #3099 (`ae9ee23d5`; issue #3088) | Imagem inválida não deixa a anterior na tela | `ImageViewer.java` | `herdada` | VW-19 (`paridade`) |
| 27 | #3096 (`05640f2f2`; issues #3040/#3041) | Leaflet 1.9.4 com a correção do `mix-blend-mode` dos tiles; GoogleMutant fixado em 0.15.0 | `main.html`, `MapCanvasOpenStreet.java` | `herdada` | MP-03 (`paridade`) |
| 28 | #3096 | Tiles do Google (roadmap, terrain, hybrid) pelo esquema `ipedgoogletile:`, com WebP → PNG | `GoogleTileURLConnection.java` (novo), `GoogleTileURLStreamHandlerProvider.java` (novo), `META-INF/services/java.net.spi.URLStreamHandlerProvider` (novo), `MapCanvasOpenStreet.java`, `iped-geo/pom.xml` (dependência `imageio-webp`) | `port` | MP-04 / T117 |
| 29 | #3096 | Teste do conversor; `maven-surefire-plugin` local removido do `iped-geo/pom.xml` | `GoogleTileURLConnectionTest.java` (novo), `iped-geo/pom.xml` | `sem efeito visível` (build; o teste exigiu os `--add-exports` do `af60eaa10`) | — |
| 30 | #2970 (`42a268476`; issue #2237) | Contagem de itens mapeados atualizada quando nada tem geolocalização; rótulo EN "Mapped Itens" → "Mapped Items" (`cad73edc6`) | `MapCanvasOpenStreet.java`, `iped-geo-messages.properties` | `herdada` | MP-05 (`paridade`) |
| 31 | #3073 (`c35f94822`; issue #3072) | Nome curto "IPED <versão>" nos títulos | `Version.java` (`iped-engine`), `ProgressFrame.java` (fora dos caminhos da triagem) | `herdada` (constante do engine) | WS-08 (`paridade`) |
| 32 | #3073 | Título da janela de progresso com a pasta de saída (evento `output`) | `ProgressFrame.java`, `Manager.java` (fora dos caminhos da triagem) | `port` | PG-14 / T118 |

**Contagem**: 32 entradas — 12 `port` (8 com tarefa nova: as entradas 1 e 2 no
T112, 17 no T113, 6 no T114, 19 no T115, 22 no T116, 28 no T117 e 32 no T118;
2 já implementadas na RCP, 3 e 20, com as linhas `pendente` até o teste, que
entra no T112 e no T095 — o T095 leva também a rolagem da entrada 20; 2
absorvidas por tarefas existentes, 5 e 16), 7 `herdada`, 2
`divergência justificada` (propostas; a aprovação vem com a desta entrada) e
11 `sem efeito visível`. Todos os 64 arquivos do diff aparecem em pelo menos
uma entrada.

**Linhas novas** (21): em `paridade`, as 7 `herdada` — FI-06, VW-18, VW-19,
MP-03, MP-05, WS-07 e WS-08; `pendente`, TA-05, VW-16, FI-05, FI-08, VW-15,
VW-17, VW-20, MP-04, GR-05, EX-05, EX-06 e PG-14; `divergência justificada`
pendente de aprovação, FI-07 e WS-06. O conjunto congelado de propriedades da
§14 ganhou o `output` (#3072).

**Extensões das classes do T090 e evidência** (propostas; a aprovação desta
entrada as cobre): (1) `herdada` também quando o efeito chega à RCP por
configuração do caso, catálogo, recurso ou constante do engine que o código
RCP nativo lê, e não pelo código bridgeado — FI-06 (`SavedFiltersStore`),
WS-08 (`WindowTitle`, `ProgressWindow`) e o `time.png` da WS-07
(`ResultsTablePart`); (2) `port` já implementado na RCP (entradas 3 e 20):
linha `pendente` até o teste, que entra numa tarefa existente (VW-16 no T112,
TA-05 no T095) em vez de tarefa nova; `port` absorvido (entradas 5 e 16): sem
linha nova, coberto pelas linhas VW-05/VW-11 e TB-07 e pelas tarefas T094/T095
e T097; (3) as 7 `herdada` vão a `paridade` com a evidência que o T090 define
para a classe ("herdado pelo código bridgeado", ou pela configuração,
catálogo, recurso ou constante), depois de conferência pontual só no código: o
T090 pede a conferência "na RCP", a GUI não foi exercitada, e as Regras do
inventário só aceitam SWTBot, harness e manual. Recusada a exceção (3), essas
7 linhas voltam a `pendente` até a conferência na RCP, na passada visual do
T058.

**Referências revalidadas** (só números de linha; sem mudança de comportamento
nem de status): as referências `arquivo:linha` ao legado foram conferidas em
2026-11-29 contra o tree mesclado (`04686702c`; o código legado é o mesmo do
`250918a74`). No `2960f1997` foram conferidas as das linhas da revisão de
2026-11-28 e renumeradas as da TB-07 (`ColumnsManager.java:53-64,274-380`), da
VW-14 (`App.java:654`), da MP-02 (`App.java:1061-1076,1265-1272`), da GR-04
(`App.java:848`), da TL-03 (`App.java:1690-1703`) e da PG-13
(`Bootstrap.java:233-234`). Na correção dos achados da verificação foram
renumeradas as das linhas do baseline que citam linhas do `App.java`, que o
merge deslocou sem mudar o código citado: TB-03 e KB-03 (`VK_SPACE`, `1717` →
`1748`), VW-01 e KB-01 (`VK_Q`/`VK_W`, `891/898` → `905/912`), BM-01 e KB-02
(`VK_B`, `905` → `919`); e a referência RCP da KB-01 e do
[keybindings-map.md](keybindings-map.md), `Application.e4xmi:91` → `:99`,
deslocada pelo submenu File ▸ Recent Cases da 005 (`e823e0a5e`).

**Correções de extração** (achados da triagem, registrados com este
re-baseline): FI-08 — o `[Checked]` do combo de filtros já existia no baseline
`514485a9d` (`FilterManager.CheckedFilter`) e não tinha linha; FI-07 — o
arrastar e soltar da árvore de filtros combinados também já existia no
baseline (`FiltersPanel` com `FilterTransferHandler`), e a RCP o trocou por
botões sem registrar divergência (a FI-01 cobre só a semântica da combinação).

**Regressões do upstream não reproduzidas** (para relatar ao upstream): sem os
brancos dos catálogos (entrada 7), a UI Swing mostra "Copying12 of100",
"Exported12 of…", "Query syntax error:<msg>" e o título "Nhits" da aba Hits
(`TextParser.java:166`, `TextParserListener.java:65`); no
`iped-desktop-messages_fr_FR.properties` o `KeywordListImporter.Msg.2` termina
em barra invertida e engole o `KeywordListImporter.SyntaxError`. A RCP não usa
essas chaves, salvo o `UISearcher.Error.Msg`, que ela formata no código.

**Correções de integração** ligadas ao inventário: `fea23d972` —
`Version.APP_NAME_PREFIX` privado → `AboutDialog`/`InstallationDetailsDialog`
com constante local (WS-08); `KnownMetParser.isKnownMetMimeType` no
`RelatedItemsQueries` (TA-05); `TikaInitializer.init` no `CaseSessionService`
(entrada 21); separador do `UISearcher.Error.Msg` (entrada 7). `64251e21e` — a
RCP reabre o repositório de preview quando o `previews.mv.db` aparece (desde o
#3071 um banco ausente vira repositório vazio). `04686702c` —
`_bundleannotations` no `iped.rcp.libs` (entrada 24),
`PythonParser.isImportFailure` (sem ela, a RCP ficava sem texto nem preview em
casos pré-merge até a segunda abertura de caso),
`CaseSessionService.initializeHashTask` (entrada 18), `RcpReactorLockstepTest`
(guarda do lockstep (a)) e docs.

**Evidências pós-merge** (2026-11-29): build raiz e reactor RCP verdes
(números no T090); harness de paridade com 129 testes (0 falhas, 4 skips de
ambiente) e SWTBot com 29 (0 falhas, 2 skips opt-in), na cópia descartável
`F:\test_yara_java21_uitest`. O caso de referência não foi aberto, porque o
engine mesclado atualiza no lugar o schema do `sleuth.db` de um caso pré-merge
(9.3 → 9.6 na cópia). Seguem válidas, sem mudança de status: IB-01/IB-02
(`BookmarkRoundTripTest` verde com o formato de estado que ganhou o
`chatsMsgs` no #3027; o round-trip do `chatsMsgs` em si entra no T112), BU-01
(`SearchParityTest`), FI-01, FI-03, FI-04, MD-01..MD-03 e SI-03
(`FilterParityTest`), PG-10/PG-11 (`HeadlessProgressTest`) e a equivalência
wizard × CLI da 005 (`CaseCreationEquivalenceTest`). T091 concluído: Sleuthkit
4.15 no `iped.rcp.sleuthkit`; a árvore de evidências navegável no produto vem
do SWTBot `CaseSwitchTest`, evidência parcial do AR-01, que segue `pendente`
pelo filtro por subárvore. No log de runtime da UI restam o ERROR esperado do
`PythonParserJabber.py` desligado no caso pré-merge e as mensagens de plugin
do DBX e do JPEG 2000 (VW-20/T119).

**Lacunas novas**: VW-20/T119 (plugins do engine fora do class space da RCP) e
T120 (a configuração do primeiro caso e o conteúdo dos parts bridgeados valem
para o processo inteiro depois de uma troca de caso; sem linha, decisão do
usuário). A checagem de versão do `--append` do #3072 ainda roda o
`<caso>/iped/lib/iped-search-app.jar` e já está no item (2) do T059.

### 2026-11-30 — Decisão SWT/JFace-only (FR-031) e remediação da análise de 2026-11-29

Decisão do usuário (Clarifications 2026-11-30 do [spec](spec.md)): a RCP usa só
SWT/JFace. O bridge `SWT_AWT` (research R4 original) sai: viewers, mapa, grafo e
timeline são reescritos em `iped-rcp/` (tarefas T121–T146 do [tasks.md](tasks.md)),
sem tocar `iped-viewers`, `iped-geo` nem as UIs do `iped-app` (FR-028). Nenhum
código mudou nesta entrada: só o inventário.

- **Status**: as linhas cuja evidência era o código bridgeado voltaram a `pendente`
  (lista na linha de 2026-11-30 do Log de re-baseline). "Herdado pelo código
  bridgeado" deixa de ser evidência; a passada de re-evidência é o T146.
- **Correções de extração** (leitura do legado em 2026-11-30): VW-04 (o legado não
  tem player embutido: cartão de transcrição + abrir externamente), GR-03 (o item
  "mostrar evidência" está desabilitado desde 2020), TL-03 (a divisão por categoria
  é inalcançável), BM-04 (a união é pela árvore), EX-01/EX-02 (variantes de
  exportação; a árvore também pela árvore de evidências), TB-03 e KB-03/KB-06
  (Espaço), TB-09 (itens de topo de marcação), EX-04 → KB-05, TL-01/02/04/05/06 e
  MP-07/08 (detalhes do legado que faltavam); linhas novas para os comportamentos
  sem linha (achados G5, G6 e G11; VW-38 — realce nos viewers da família HTML; KB-07
  — atalhos com o foco num viewer web; catálogos dos relatórios de viewers, mapa,
  grafo e timeline citados nas linhas).
- **Normalização (A3)**: qualificadores fora do vocabulário ("parcial", "plumbing",
  "porte 1:1", "superset", "com divergência justificada") saíram do Status; cada
  divergência registrada nas passadas US1–US5 e nas notas do T081/T083 virou uma
  linha do §18. Não viraram linha: "diálogos legados com owner no frame invisível
  do `App`", "`casesPathFile` aproximado no multicaso" e a "costura
  `IpedChartsPanel.GUIHost`" (superadas pelo FR-031 — o destino das costuras do
  fork é o DS-07(h)); "filtro de intervalo da timeline como slot" (composição
  idêntica, não é divergência); "items/s, sparkline e Abort" (adições permitidas
  pelo contrato progress-ui-events).
- **Regras**: linha `paridade` com evidência manual só de Windows conta como
  `pendente` no T058 (as pernas Linux das linhas nessa situação — PG-01..PG-07,
  WS-01, KB-02 — estão no T154; a WS-04, que voltou a `pendente`, também tem a perna
  Linux no T154); linhas mescladas não contam.
- **Seção nova §19** (abertura e integridade do caso): CI-01 (contêiner movido,
  T125), CI-02 (escritas no caso, decisão I1), CI-03 (pasta temporária, T156),
  CI-04 (configuração na troca de caso, T120).
- **IB-04, IB-05 e IB-07** → `paridade`: a evidência já estava no T064 (acentos,
  bookmark de 100 mil itens e escrita concorrente, `BookmarkRoundTripTest.java`).

Pendente de aprovação do usuário (no T058): as linhas de 2026-11-28 e de 2026-11-30
do Log de re-baseline (a de 2026-11-29 é a do T090), as linhas `a aprovar` do §18 e
as decisões listadas em "Decisões pendentes do usuário" do [tasks.md](tasks.md).

### 2026-12-06 — Integração da onda 2 (branch `w2/int`)

As cinco lanes da onda 2 (2026-12-05) foram mescladas e conferidas na integração
(merges `bd5366066`, `734071f6f`, `f34a043e6`, `2ae890c6b` e `f8a894b26`; correções
de integração `be229fef5`, `5406da812`, `98c6f443c`, `c77494633` e `5e43ab015`).
Nesta entrada só o inventário e o [tasks.md](tasks.md) mudam.

- **Fechadas na onda 2**: T096, T106, T108, T109, T158 e T164 (o T106 e o T158
  reabertos na auditoria da integração, entrada seguinte); as demais tarefas das
  lanes seguem abertas, com o andamento nas próprias tarefas e linhas.
- **Divergências**: DV-31..DV-47 no §18, a aprovar no T058 (DV-31..DV-36 do T132,
  DV-37 e DV-38 do T107, DV-39 do T108, DV-40..DV-45 do T130, DV-46 do T030 e DV-47
  do T110). As DV-25..DV-30, que as lanes registraram em 2026-12-05 (DV-25 e DV-27
  do T106, DV-26 do T127, DV-28 e DV-29 do T108, DV-30 do T164), também são deste
  marco; entraram neste log na auditoria da integração (entrada seguinte).
- **Correções de extração**: VW-01 (o Ctrl+Q/Ctrl+W é da galeria, KB-01) e KB-05 (a
  busca por digitação não é nativa no `Table` VIRTUAL do SWT; o porte é a KB-08).
- **Linhas novas** (`pendente`): TB-14 (T168), TA-07 (T172), GA-06 (T170), GA-07 e
  BM-08 (T171), MD-07 (T175), MD-08..MD-10 (T176), SI-04 (T173), SI-05 (T174), KB-08
  (T169) e CI-05 (T177) — lacunas e defeitos que as lanes e as revisões deixaram
  "fora da linha" ou sem tarefa, conferidos no código legado e no da RCP.
- **Propostas** (fora do gate enquanto pendentes): T166 (diálogo do inicializador do
  processamento também para `Error`; PG-15) e T167 (tecla de bookmark no id -1 em
  multicaso; KB-04); as duas tocam módulos upstream (`iped-app`, `iped-engine`;
  FR-028).

Pendente de aprovação do usuário (no T058): as linhas de 2026-11-28, 2026-11-30,
2026-12-01, 2026-12-05 e 2026-12-06 do Log de re-baseline (a de 2026-11-29 é a do
T090), as linhas `a aprovar` do §18 e as decisões listadas em "Decisões pendentes do
usuário" do [tasks.md](tasks.md), com as propostas T165–T167.

### 2026-12-06 (2) — Auditoria da integração da onda 2

A auditoria independente da integração (branch `w2/int`) pediu estas correções;
nesta entrada só o inventário, o [tasks.md](tasks.md) e o
[keybindings-map.md](keybindings-map.md) mudam.

- **Reabertas**: T106 (a perna manual do Teste, os atalhos da galeria por SO, não
  rodou e o Aceite não a delega) e T158 (o cenário 9 num release integrado com a
  correção e a perna Linux). GA-04, KB-06 e BU-05 seguem em `paridade`, com as
  pernas que faltam apontadas para as tarefas reabertas e para o T154, que recebe
  também a perna Linux do T177 (CI-05).
- **Inspeção do T058**: o T058 passa a listar as pernas manuais por SO deixadas para
  a inspeção dele (os atalhos do mapa, com a KB-02 e a KB-04, item (d) do T108;
  VW-23 e VW-24, do T127).
- **Correção de extração**: MD-07 reescrita por ação (o "Atualizar" desmarca os
  valores; outra propriedade marca os `ValueCount` iguais aos escolhidos, que se
  comparam só pelo `ord`; outra escala segue a última ação), com o T175.
- **Divergência nova**: DV-48 (VW-02: com mais de 2^30 linhas a barra de rolagem do
  Hex pode parar antes do fim; o DeltaHex do legado tem o mesmo limite, com unidades
  da metade do tamanho), a aprovar no T058.
- **Registro**: as DV-25..DV-30 das lanes entraram na linha de 2026-12-06 do Log de
  re-baseline e na entrada anterior.
- **Consolidação**: VW-25 com o que falta no início do status (T131 e T153) e a
  evidência do Hex do T130; no mapa de atalhos, os atalhos Ctrl+A/C/F/G do Hex
  passam a `remapeado` (DV-41).

A aprovação segue a da entrada anterior: a linha de 2026-12-06 do Log de re-baseline
e as linhas `a aprovar` do §18, no T058.

### 2026-12-06 (3) — Smokes Windows do release da integração da onda 2

Smokes manuais no Windows sobre o release `rel-2` (build `-P rcp` da raiz no branch
`w2/int`, em `4de9726c3`); nesta entrada mudam o inventário, o [tasks.md](tasks.md)
e as notas de estado do `iped-rcp/CLAUDE.md` e do `iped-app/CLAUDE.md`.

- **PG-12** (T098): a janela SWT carrega do `ui/progress/` com o SWT 3.126 de lá e
  atualiza sem `Progress window update failed`; `--nogui` só no console. Segue
  `pendente` até a perna Linux (T154).
- **PG-14** (T118): título "IPED <versão> - [<pasta de saída>]" de novo no release
  integrado. Segue `pendente` até a perna Linux (T154).
- **PG-15** (T147): a perna do processamento pelo `iped.jar` do release passou (o
  `Bootstrap` não falha antes do `Main`), e o boot com `-Diped-locale` sem `-nl` foi
  refeito no release. Segue `pendente` até as pernas Linux (T154).
- **BU-05** (T158): o cenário 9 passou no release integrado. Segue `paridade`
  (conta como `pendente` no T058 até a perna Linux, T154); o T158 fica aberto só
  por ela.

Nenhuma linha muda de status e não há divergência nova.

### 2026-12-06 (4) — Proposta T178 (falha do `Bootstrap` só no console)

Depois dos smokes, a observação do T147 sobre o `Bootstrap` (JVM pai) virou a
proposta T178; nesta entrada mudam o inventário, o [tasks.md](tasks.md) e as notas
de estado do `CLAUDE.md` raiz e do `iped-rcp/CLAUDE.md`.

- **PG-15**: nota da proposta T178. Uma falha no `loadConfigurables` do próprio
  `Bootstrap` (`Bootstrap.java:133`, `catch` em `:204-209`) só aparece no console do
  pai, sem o diálogo do inicializador; o legado se comporta igual. Fica fora do gate
  enquanto pendente e toca o `iped-app` (FR-028).

Nenhuma linha muda de status e não há divergência nova. A T178 é pendente de
aprovação do usuário, com linha própria em "Decisões pendentes do usuário" do
[tasks.md](tasks.md).
