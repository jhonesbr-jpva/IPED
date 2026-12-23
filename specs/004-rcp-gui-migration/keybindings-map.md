# Mapa de atalhos de teclado — UI atual (Swing) → UI RCP (T046, FR-021)

> Inventário derivado do código da UI atual (`App.setupKeyboardShortcuts`,
> `ResultTableListener.keyPressed`, `App.SpaceKeyListener`, aceleradores de
> `MenuClass`, `BookmarksManager`, `MetadataPanel`) e mapeamento na nova UI e4. Status:
> `preservado` (mesma tecla, mesma semântica), `remapeado` (documentado),
> `pendente` (depende de feature ainda não portada — rastreada no inventário
> de paridade).

## Atalhos globais (janela)

| Atalho | UI atual | UI RCP | Status |
|---|---|---|---|
| `Ctrl+B` | Abre o gerenciador de bookmarks (`KeyEventDispatcher` global) | Comando e4 `iped.rcp.command.managebookmarks` + binding `M1+B` no contexto de janela → mesmo diálogo do menu de contexto, seleção corrente da chave compartilhada | preservado |
| `Ctrl+Q` | Alterna o blur global: galeria **e** viewer de imagem (`App.java:932-938`) | `M1+Q` alterna o desfoque, como na UI atual (decisão do usuário de 2026-12-22; T105); até o T105 ele é o File ▸ Exit (`Application.e4xmi:117`, commit `a4c7386b5`) e fecha a aplicação; depois, sair fica no menu e no `Alt+F4` | pendente (lacuna T105 — galeria; o viewer de imagem SWT do T132 recebe o mesmo estado) |
| `Ctrl+W` | Alterna o cinza global: galeria **e** viewer de imagem (`App.java:940-946`) | `M1+W` alterna o cinza, como na UI atual (decisão do usuário de 2026-12-22; T105) | pendente (lacuna T105, com o viewer de imagem do T132) |

## Barra de busca (foco no campo de busca)

| Atalho | UI atual (`App.queryComboBox`, `AppListener`) | UI RCP (`SearchBarPart`) | Status |
|---|---|---|---|
| `Enter` no campo | Busca a consulta do campo (`comboBoxChanged`, `AppListener.java:122-153`); com o texto do separador do histórico, esvazia o campo e lista o caso com a consulta vazia | Busca a consulta do campo (`SWT.DefaultSelection`, T151); com o texto do separador, esvazia o campo e não busca (T200); uma palavra-chave do caso não entra no histórico, como no legado | preservado (SWTBot `SearchBarTest.enterInTheFieldRunsTheQuery` e, com a palavra-chave, `choosingAKeywordSearchesForItAndKeepsItOutOfTheHistory`; o separador: divergência DV-116 no §18 do inventário, `theSeparatorSearchesForNothingAndTheKeysOnlyShowTheEntries`) |
| Setas, `Page Up`/`Page Down` e roda do mouse no combo | A primeira seta abre a lista; com ela aberta, cada entrada que as setas escolhem é buscada (`BasicComboBoxUI.selectNextPossibleValue` → `comboBoxChanged`) | Só mostram a entrada no campo (no Windows, com a lista fechada, o combo nativo troca a entrada sem abrir a lista); a busca fica para o Enter (T200) | remapeado (divergência DV-116 no §18 do inventário; SWTBot `SearchBarTest.theSeparatorSearchesForNothingAndTheKeysOnlyShowTheEntries`) |
| `Enter` na lista aberta | Escolhe a entrada destacada e a busca | Fecha a lista (no Windows sem `SWT.DefaultSelection`) e busca a entrada mostrada (T200) | preservado (SWTBot `SearchBarTest.theSeparatorSearchesForNothingAndTheKeysOnlyShowTheEntries`, quando a plataforma abre a lista no teste) |

## Tabela de resultados (foco na tabela)

| Atalho | UI atual (`ResultTableListener`) | UI RCP (`ResultsTablePart.onKeyDown`) | Status |
|---|---|---|---|
| `Espaço` | Alterna o check das linhas destacadas (valor-alvo = inverso da PRIMEIRA linha destacada) | Idêntico (`CheckActions.toggleChecked`); o space-check nativo de linha única do SWT é suprimido para manter a semântica legada; os itens de topo do menu de contexto "marcar destacados"/"desmarcar destacados" mostram o Espaço, como o acelerador dos itens legados (`MenuClass.java:69-77`), e põem o estado em vez de alterná-lo, também como no legado (`CheckActions.setChecked`; T170, o mesmo menu na galeria) | preservado (SWTBot `ResultsTableTest.spaceSetsTheHighlightedRowsToTheOppositeOfTheFirstOne`, T151) |
| `Ctrl+R` / `Alt+R` | Marca/desmarca destacados + subitens (também pelos itens do submenu "marcar avançado" do menu de contexto, que mostram as teclas, `MenuClass.java:79-126`) | Idêntico (`CheckActions.checkWithRelated(SUBITEMS)`, queries do `RelatedItemsQueries` = porte 1:1 dos models auxiliares); o submenu "marcar avançado" do `ResultMenu` (tabela e galeria) chama a mesma ação e mostra a tecla depois do texto como o Swing (`Ctrl+R`, `Alt+R`; `Strg` no alemão; ⌘/⌥ no macOS), T153 | preservado (SWTBot `ResultsTableTest.theCheckKeysActOnTheItemsOfTheLegacyQueries`, T151) |
| `Ctrl+P` / `Alt+P` | Marca/desmarca destacados + item pai | Idêntico (`PARENT`; também no submenu "marcar avançado", T153) | preservado (SWTBot `ResultsTableTest.theCheckKeysActOnTheItemsOfTheLegacyQueries`, T151) |
| `Ctrl+F` / `Alt+F` | Marca/desmarca destacados + itens referenciados | Idêntico (`REFERENCING`; também no submenu "marcar avançado", T153) | preservado (SWTBot `ResultsTableTest.theCheckKeysActOnTheItemsOfTheLegacyQueries` e, com referências, `AuxTablesTest.theReferenceQueriesAreTheLegacyOnesForEveryKindOfReference`, T151) |
| `Ctrl+D` / `Alt+D` | Marca/desmarca destacados + itens que referenciam | Idêntico (`REFERENCED_BY`; também no submenu "marcar avançado", T153) | preservado (SWTBot `ResultsTableTest.theCheckKeysActOnTheItemsOfTheLegacyQueries` e, com referências, `AuxTablesTest.theReferenceQueriesAreTheLegacyOnesForEveryKindOfReference`, T151) |
| `Ctrl+C` | Copia a CÉLULA selecionada | Copia as LINHAS destacadas (campos visíveis separados por tab) — `FULL_SELECTION` do SWT não tem foco de célula | remapeado (divergência DV-13 no §18 do inventário, aprovada pelo usuário em 2026-12-22; SWTBot `ResultsTableTest.ctrlCCopiesTheHighlightedRows`, T151; com muitas linhas destacadas, a leitura delas na UI thread trava a UI: o defeito T184, 2026-12-07) |
| `Ctrl+A` | Seleciona todas as linhas (ação `selectAll` do `JTable`) | `ResultsTablePart.onKeyDown` → `selectAll` e a publicação de todas as linhas, também as nunca pintadas da tabela virtual (T168; só `M1`, sem Shift nem Alt, como a tecla do `JTable`): a list view do `Table` do SWT no Windows não tem Ctrl+A nativo (sonda de 2026-12-06); com todas as linhas já destacadas nada muda, como no `JTable` (nenhum evento de seleção) | preservado (SWTBot `ResultsSelectionTest`: Ctrl+A num resultado de ≥ 100 mil linhas + Adicionar no gerenciador de bookmarks, e o recarregamento near-live depois do Ctrl+A, que mantém todas destacadas sem segurar a UI thread) |
| digitar texto | Busca incremental na tabela (código próprio do `ResultTableListener.keyTyped`, `:386-465`: com a tabela ordenada por uma coluna de comparador de texto, cada caractere digitado sem Ctrl, Alt ou Shift — fora Espaço, Tab, Esc, Backspace e Delete — se soma ao texto quando vem a menos de 500 ms do anterior, a mesma letra repetida sozinha passa à linha seguinte que começa com ela, e a busca binária pelo collator destaca a primeira linha depois da destacada cujo valor começa com o texto, dando a volta; desligada quando algum bookmark tem tecla única sem modificador, `hasSingleKeyShortcut`, `:410`) | `ResultsTablePart.findTyped` → `TypeToFind` (T169): as mesmas regras sobre o result set listado e a ordenação da sessão (T164) e sobre o texto que as células mostram (desde o T186, o do `getValueAt` legado: `TypeToFind.Cells` com o `CellText`), cada busca num Job (a UI thread não trava), uma de cada vez na ordem das teclas, e a linha achada destacada e publicada como num clique (a galeria segue); nada na ordem do engine, sem coluna visível do campo ordenado, em coluna de número ou de data ou com bookmark de tecla única. O `Table` VIRTUAL do SWT não tem busca por digitação nativa (no Windows responde -1 ao `LVN_ODFINDITEM`; correção de 2026-12-05, T108) | preservado, salvo as colunas de data, onde o código legado reage (divergência DV-49 no §18 do inventário; SWTBot `ResultsTypeToFindTest` + unitário `TypeToFindTest`) |
| `Ctrl`+botão direito numa célula | Abre, no lugar do menu de contexto, o menu do valor da célula (`FieldValuePopupMenu`): o valor com um botão de copiar e os filtros pelo valor — igual a; menor e maior que (números) ou antes e depois de (datas); começa com, contém e não contém; vazio e não vazio —, um submenu por valor num campo de vários valores (`ResultTableListener.java:186-201`) | `CellValueMenu` (T187, passo 1): o `MouseDown` do botão direito com `M1` e o `MenuDetect` no mesmo ponto põem como menu da tabela o menu de valores da célula (`FieldValueMenu`), cujas entradas põem o filtro no slot `columns` (`ColumnFilters`) e listam de novo; fora de uma célula de campo (número da linha, score, bookmarks, área vazia), nenhum menu; o menu da tabela volta quando o de valores some | remapeado (divergência DV-80 no §18 do inventário; harness `ColumnFilterParityTest`; SWTBot `ResultsTableTest.ctrlAndTheRightButtonOnACellOpenTheMenuOfItsValue` e `theValueMenuOfANumberADateAndAFieldOfSeveralValues`; a TB-17 fechou com o passo 2 do T187, 2026-12-08) |
| Botão direito no cabeçalho de uma coluna | Abre a lista de valores da coluna (`MetadataValueSearchList`): "Vazios" e "Não vazios", o campo de busca, os valores com a contagem e caixas de marcação, "Filtrar" e "Limpar" (`FilterTableHeaderRenderer.java:137-142`); também um clique no ícone de filtro, desenhado no cabeçalho de toda coluna filtrável (`:143-160`) | `ColumnHeaderFilters` (T187, passo 2): o `MenuDetect` num ponto do cabeçalho de uma coluna de campo abre a lista (`ColumnValueListPopup`), e o cabeçalho nunca abre o menu da tabela; nas colunas do número, de score e de bookmarks e na área vazia do cabeçalho, nada; o ícone de filtro só no cabeçalho das colunas filtradas, sem clique próprio (o clique esquerdo no cabeçalho segue ordenando) | remapeado (divergência DV-81 no §18 do inventário; harness `ColumnFilterParityTest`; SWTBot `ResultsTableTest.theListOfAHeaderFiltersByTheValuesCheckedAndTheIconMarksTheColumn` e `emptyNonEmptyAndClearOfTheListOfAHeader`) |
| Tecla digitada no campo de busca da lista de valores do cabeçalho | Mostra, a cada tecla solta, as linhas cujo texto (o valor e a contagem) contém o texto, diferenciando maiúsculas, numa thread própria (`IPEDSearchList.java:105-150,195-210`) | Idêntico: `SWT.Modify` do campo → `ColumnValueList.matching` numa Job, só a última busca mostrada (T187) | preservado (harness `ColumnFilterParityTest`: 16 textos por idioma) |
| `Espaço` na lista de valores do cabeçalho | Alterna a marcação de cada linha destacada, cada uma para o oposto do próprio estado (`IPEDSearchList.java:180-191`) | Idêntico (`ColumnValueListPopup`; a alternância nativa da linha em foco é suprimida, T187) | preservado |
| `Ctrl+A` na lista de valores do cabeçalho | Destaca todas as linhas (o `JTable` legado) | Idêntico (`SelectAllKey`; a lista nativa do Windows não tem a tecla, T187) | preservado |
| `Esc` na lista de valores do cabeçalho | Fecha a lista (o `JPopupMenu` legado) | Fecha a lista (a travessia de escape do shell filho, T187); também um clique fora dela e outra janela da aplicação ativa | preservado |

## Galeria

| Atalho | UI atual | UI RCP | Status |
|---|---|---|---|
| Setas / `Shift+Setas` | Navegação/extensão de seleção a partir da âncora (`GalleryTable`: esquerda/direita passam de uma linha à outra, `GalleryTable.java:27-34,164-190`) | Filtro do `Display` na `GalleryPart` (T106), antes do widget: a célula vizinha pela geometria do Nebula Gallery a partir da célula líder, sozinha (vira a âncora) ou, com Shift, o intervalo âncora→célula; o Shift+clique também estende a partir da âncora | preservado |
| `Page Up`/`Page Down`, `Home`/`End` (com Shift estendem) | Teclas padrão do `JTable` (Nimbus): página acima/abaixo; `Home`/`End` = primeira/última célula da linha, `Ctrl+Home`/`Ctrl+End` = primeira/última linha | Mesmo filtro, com a geometria do Nebula: página acima/abaixo; `Home`/`End` = primeira/última célula da galeria, com ou sem Ctrl | remapeado (`Home`/`End`: divergência DV-27 no §18 do inventário) |
| `Espaço` | Alterna o check dos destacados (a galeria repassa as teclas aos listeners da tabela, `GalleryListener.java:95-99`) | Idêntico à tabela (`ResultKeyActions` → `CheckActions.toggleChecked`, T106); o botão direito abre o menu da tabela, com o Espaço nos itens de topo (T170); acima de 10.000 células, sobre todas as linhas da seleção que a célula líder representa (T183, DV-25) | preservado |
| `Ctrl+R/P/F/D` / `Alt+R/P/F/D` | Marca/desmarca destacados + relacionados (repassadas à tabela, idem) | Idêntico à tabela (`ResultKeyActions` → `CheckActions.checkWithRelated`, T106); acima de 10.000 células, sobre todas as linhas da seleção que a célula líder representa (T183) | preservado |
| `Ctrl+A` | Seleciona todas as células do resultado (`GalleryTable.selectAll`, `GalleryTable.java:128-132`), e a tabela segue (`GalleryListener.java:38-58`) | `GalleryPart.onKeyDown` → `selectEveryCell` (T183, 2026-12-09; só `M1`, sem Shift nem Alt, `SelectAllKey`, como o da tabela do T168; o Nebula Gallery não tem a tecla): destaca e publica todas as linhas do result set listado, e a tabela segue pelo `ResultSelectionLink`, com o `selectAll` e o complemento do T168; acima de 10.000 células a galeria fica só com a célula líder, que representa a seleção inteira, e o menu e as teclas dela agem sobre todas as linhas (DV-25); a líder e a âncora ficam, e sem líder a líder é a primeira célula; com todas as linhas já destacadas nada muda | preservado (SWTBot `FiltersGalleryTest`: na cópia do caso, 502.283 itens, sem segurar a UI thread mais de 1 s, e num resultado de até 10.000 células; linha GA-09 do inventário) |

## Gerenciador de bookmarks

| Atalho | UI atual (`BookmarksManager`) | UI RCP | Status |
|---|---|---|---|
| Tecla digitada na lista do gerenciador | Vira a tecla do bookmark selecionado, mostrada depois do nome; digitada de novo, sai; avisa com mais de um bookmark selecionado, com Alt, com a tecla de outro bookmark e com tecla de outra ação (`BookmarksManager.java:608-677`) | As mesmas regras no `BookmarkManagerDialog` (`BookmarkKeys`, T108), exceto: Enter e Esc ficam com o diálogo; Ctrl+B/Q/W e os bindings e4 avisam | remapeado (divergências DV-28 e DV-29 no §18 do inventário) |
| Tecla rápida por bookmark (qualquer tecla ou combinação, definida pelo usuário no gerenciador) | Adiciona ao bookmark da tecla, na tabela e na galeria, o conjunto escolhido no gerenciador — os destacados ou os itens marcados, com as duplicatas (hash) quando pedidas —, e sem itens marcados avisa (`BookmarksManager.java:530-583,679-686`; a galeria repassa as teclas à tabela; sem linha destacada a tecla não age, `ResultTableListener.java:237-238`) | Idêntico: o `ResultKeyActions` da tabela e da galeria procura a tecla pelo `BookmarkService.getBookmarkOfKey` (o mapa `keystrokeToBookmark` legado, pela fronteira `AwtBookmarkValues`, T108) e aplica o conjunto do gerenciador num Job (`BookmarkDataset.apply`, T153) | preservado |
| `Alt+tecla` | Remove do bookmark da tecla o mesmo conjunto (`getRemoveKey`, `:711-713`) | Idêntico (mesmo caminho, `BookmarkDataset.apply` com remoção, T153) | preservado |
| `Esc` no diálogo "Editar" | Nada: o `BookmarkEditDialog` legado (`JDialog`) não trata a tecla (`BookmarkEditDialog.java:27`) | Fecha o diálogo como o Cancelar (convenção do JFace), sem mudar o bookmark (T171) | remapeado (divergência DV-77 no §18 do inventário; 2026-12-07) |
| `Ctrl+A` na lista do gerenciador | Seleciona todos os bookmarks (o `JList` legado; o gerenciador deixa a tecla para a lista, `BookmarksManager.java:116,622-626`) | Idêntico: o `BookmarkManagerDialog` toma a tecla, seleciona todas as linhas (`SelectAllKey`) e mostra nas caixas o primeiro bookmark, como numa seleção pelo usuário; a lista nativa do Windows não tem a tecla (auditoria da integração da onda 3, 2026-12-07) | preservado |

## Diálogo de opções das faces similares

| Atalho | UI atual (`SimilarFacesOptionsDialog`) | UI RCP (`SimilarFacesOptionsDialog`, T174) | Status |
|---|---|---|---|
| `Esc` | Nada: o `JDialog` legado não trata a tecla, só tem o OK como botão padrão (`SimilarFacesOptionsDialog.java:60,108`) | Fecha o diálogo como o Cancelar (convenção do JFace), sem buscar nem mudar o filtro (T174) | remapeado (divergência DV-77 no §18 do inventário; 2026-12-07) |

## Painel de metadados (facetas)

| Atalho | UI atual (`MetadataPanel`) | UI RCP (`MetadataPanelPart`) | Status |
|---|---|---|---|
| Tecla digitada no campo "[Propriedades] ↑" | Lista de novo, a cada mudança do texto, as propriedades do grupo que contêm o texto, sem diferenciar maiúsculas, sem contar (`DocumentListener` com o foco no campo → `updateProps`, `MetadataPanel.java:164-178,202-220`) | Idêntico: `SWT.Modify` do campo → `Group.facetLabels(texto)` (T176) | preservado |
| `Enter` no campo "[Valores] ↓" | Filtra os valores contados aos que contêm o texto, sem diferenciar maiúsculas, sem contar de novo (`ActionListener` → `filterResults`, `MetadataPanel.java:191,222-254,364-365`) | Idêntico: `SWT.DefaultSelection` do campo → `FacetValues.filterOf` numa Job (T176) | preservado |
| `Ctrl+A` na lista de valores | Escolhe todos os valores (o `JList` legado, `MetadataPanel.java:87`) | Escolhe todos os valores (`SelectAllKey`; a lista nativa do Windows não tem a tecla), que filtram no "Filtrar" como toda escolha da RCP (DV-46) (auditoria da integração da onda 3, 2026-12-07) | preservado |

## Viewers de conteúdo (foco no viewer)

| Atalho | UI atual | UI RCP | Status |
|---|---|---|---|
| `Ctrl+C` (Texto) | Copia as linhas inteiras selecionadas do texto extraído, cada uma com os caracteres da quebra de linha como espaços (`ATextViewer.java:235`), separadas por CRLF (`ATextViewer.java:256-275`) | `SwtTextViewer.copySelectedLines` (T129), também `Ctrl+Insert`: o binding de cópia do `StyledText` é desligado e as linhas inteiras da seleção (sem seleção, a do cursor) vão ao clipboard pelo `TextDocument.copyLines` — cada uma com os caracteres da quebra de linha do texto como espaços (a quebra que o documento acrescenta não copia nada) e os demais como estão, mais CRLF (2026-12-08) | remapeado (divergência DV-79 no §18 do inventário: sem a decodificação dupla de `&lt;`/`&gt;` do legado; SWTBot `TextHitsViewerTest.ctrlCCopiesTheWholeLinesOfTheSelection` e harness `TextHitsParityTest`, a cópia das linhas contra o texto legado; perna manual Windows de 2026-12-08; VW-01) |
| `Ctrl+C` (Hex) | Copia a seleção: como código na área hex, como texto na área de texto (`HexViewerPlus.java:276-283`) | `HexViewer.shortcut`, no `HexCanvas` (T130): os códigos separados por espaço na área de código (`copyAsCode`), os bytes como texto UTF-8 na de texto (`copy` do DeltaHex); `M1` sem Shift nem Alt (o legado aceitava modificadores a mais) | remapeado (divergência DV-41 no §18 do inventário; SWTBot `HexViewerTest`; VW-02) |
| `Ctrl+F` (Hex) | Abre a busca hex/texto (`HexViewerPlus.java:285-288`) | `HexViewer.shortcut` → `HexSearchDialog` (T130) | remapeado (divergência DV-41 no §18 do inventário: só `M1` sem Shift nem Alt; SWTBot `HexViewerTest`) |
| `Ctrl+G` (Hex) | Abre "ir para posição" (`HexViewerPlus.java:289-292`) | `HexViewer.shortcut` → `HexGoToDialog` (T130) | remapeado (divergência DV-41 no §18 do inventário: só `M1` sem Shift nem Alt; SWTBot `HexViewerTest`) |
| `Ctrl+A`, setas, `PgUp`/`PgDn`, `Home`/`End`, `Ctrl+Home`/`Ctrl+End`, `Shift`+movimento e `Tab` (Hex) | Selecionar tudo, navegação, seleção e troca entre as áreas de código e de texto, do próprio `CodeArea` do DeltaHex (`setHandleClipboard(true)`) | `HexViewer.shortcut` (Ctrl+A) e `HexCanvas.keyDown`/`traverse` (T130) | `Ctrl+A` remapeado (divergência DV-41 no §18 do inventário: só `M1` sem Shift nem Alt); as demais preservadas (SWTBot `HexViewerTest`: Ctrl+A, Ctrl+End, PgUp e Ctrl+Home) |
| `Ctrl+C` (Metadados) | Copia o trecho selecionado da página HTML de metadados (seleção livre do `WebView`, inclusive de várias linhas) | Na tabela, as linhas selecionadas, com nome e valor separados por tabulação e CRLF entre as linhas (`MetadataContentViewer.copyRows`, pelo `KeyDown` de cada tabela, só `M1` sem Shift nem Alt; o valor inteiro, também o de mais de 10.000 caracteres que o painel de detalhe corta); no painel de detalhe (`StyledText` só leitura), o trecho selecionado do valor, pelo binding de cópia do próprio `StyledText` (T131, 2026-12-14) | remapeado (divergência DV-108 no §18 do inventário; SWTBot `MetadataViewerTest.c_theDetailPanelShowsTheWholeValueAndCtrlCCopiesTheRowsOrTheText` e `f_`; a perna Linux é do T154) |

> Com o foco num `Browser` (pré-visualização HTML/e-mail/chat, mapa, PDF), as
> teclas vão primeiro para o motor web, e o Edge não entrega eventos de teclado ao
> SWT: os atalhos de janela (`M1+B`, `M1+Q` e `M1+W` — com o T105, o desfoque e o cinza — e os demais
> bindings de janela) passam por um shim de teclado (`keydown` → `BrowserFunction`
> → comando e4; T128, linha KB-07 do inventário), como os atalhos globais do legado
> (`App.java:899-929`).
> No código desde o T128 (2026-12-13): o `BrowserKeyForwarder` lê os bindings de uma tecla da tabela
> `iped.rcp.app.bindingtable.window` do modelo, e o `ipedkeys.js` da página os pega no `keydown` em captura e
> roda o comando e4 (Edge; SWTBot `WebContentSafetyTest`); no WebKitGTK as teclas do web view chegam ao SWT e o
> despachante de bindings as roda, sem o shim (a conferir no T154).
>
> Com a DS-05 (b) (2026-12-08), as teclas do motor seguem valendo nos viewers de
> evidência: F12/Ctrl+Shift+I abrem o DevTools, F5/Ctrl+R recarregam o mesmo item,
> Ctrl+P imprime e Ctrl+S salva a página (no pdf.js, Ctrl+S é o salvar cópia em
> Java); Alt+←/→ caem no veto de navegação do T128 e não trocam o item; na página do
> mapa, as teclas de recarga ficam suprimidas (research R15.7).
> No código desde o T137 passo 2/2 (2026-12-15): o shim da página do mapa (`ipedmap.js`) barra
> F5, Ctrl+F5, Ctrl+R e Ctrl+Shift+R (e o menu de contexto do motor), deixa o F12 abrir o DevTools,
> e os atalhos de janela passam pelo mesmo `BrowserKeyForwarder` dos viewers (DV-99, aprovada em
> 2026-12-22; no smoke do `rel-5` as teclas foram só por mensagens de janela: a perna com o teclado de
> verdade fica para a inspeção do T058).

> Com o foco na janela do LibreOffice embutida (pré-visualização Office, T095 —
> DS-02 (a)), as teclas vão para o LibreOffice, que é outro processo. Os atalhos de
> janela só agem depois de o foco voltar à UI (clique fora da janela), como no
> legado, em que o `KeyEventDispatcher` do AWT (`App.java:899-929`) não via a janela
> nativa do NOA.

## Linha do tempo (gráfico e legenda)

| Atalho | UI atual | UI RCP | Status |
|---|---|---|---|
| Roda do mouse no gráfico (sem modificador, `Shift`, `Ctrl`) | Zoom na posição do mouse: sem modificador as datas e a contagem, Shift as datas, Ctrl a contagem; 10% por entalhe, até ×4 com entalhes a menos de 1 s, e um entalhe a menos de 25 ms do anterior descartado (`IpedTimelineMouseWheelHandler.java:67-136`) | `TimelineCanvas.wheel` (T141): as mesmas regras; uma roda horizontal (o Shift+roda do GTK) vale como Shift | preservado (SWTBot `TimelinePartTest.g_`) |
| `Shift` + arrastar no gráfico | Define um intervalo encaixado nos períodos, com o cursor de redimensionar; começar dentro de um intervalo o estende (`IpedChartPanel.java:313-477`) | `TimelineCanvas.startInterval`/`finishInterval` (T141): o mesmo; o modo do gesto é o do botão pressionado | preservado (SWTBot `TimelinePartTest.b_`) |
| `Ctrl` + arrastar no gráfico | Desloca as datas (o pan do JFreeChart, `panMask`) | `TimelineCanvas.pan` (T141), a largura mantida | preservado (SWTBot `TimelinePartTest.g_`) |
| Arrastar no gráfico (sem modificador) | Zoom nas datas arrastadas e na contagem da base até o mouse; para a esquerda nada | `TimelineCanvas.finishZoom` (T141) | preservado (SWTBot `TimelinePartTest.g_`) |
| Clique sem arrasto no gráfico (qualquer botão) | Abre o menu do que está sob o mouse: barra, intervalo, plano ou eixo de datas (`IpedChartPanel.java:223-281`) | `TimelineCanvas.openMenuAt` (T141; DS-07(i)) | preservado (SWTBot `TimelinePartTest.c_`) |
| Setas, `Home`/`End`, `Shift`+setas, `Ctrl+A`, `Ctrl`+clique e `Shift`+clique na legenda | As teclas e os cliques padrão da `JList` em `HORIZONTAL_WRAP` de seleção múltipla (`IpedChartsPanel.java:291-298`) | `LegendStrip` (T141): os mesmos, sobre a grade de itens, mais Espaço e Ctrl+Espaço | preservado (SWTBot `TimelinePartTest.f_`, os cliques) |
| `Shift`+clique no divisor do gráfico e da legenda | Alterna a legenda entre embaixo e ao lado (`IpedSplitPane.java:16-44`) | `TimelinePart.toggleLegend` (T141) | preservado (SWTBot `TimelinePartTest.f_`) |

## Novos na UI RCP (sem equivalente legado)

| Atalho/menu | Função | Observação |
|---|---|---|
| Tecla de menu (`Shift+F10`) no gráfico e na legenda da timeline | No gráfico, o menu do plano no ponto do mouse; na legenda, o menu dela sobre o item líder (T141) | O legado abre esses menus só pelo mouse (DV-132 (j)) |
| `Espaço` e tecla de menu (`Shift+F10`) na lista dos filtros aplicados do painel de filtros | Espaço: tira os filtros do filterer destacado, como o clique na caixa dele; a tecla de menu abre o menu do nó destacado (T235) | A árvore legada dos filtros aplicados não tem seleção nem teclas (`FiltersPanel.java:103`, `setSelectionModel(null)`): só o mouse age nela (DV-130) |
| `Espaço` e `Ctrl+Espaço` na tabela de bookmarks do wizard de relatório | Espaço: alterna a caixa "ThumbsOnly" da linha destacada, como o clique nela; Ctrl+Espaço: alterna a marcação no relatório da linha destacada e a grava no caso, como o clique na caixa dela (T259); a alternância nativa da caixa da linha pelo Espaço fica suprimida | No `JTable` legado do `ReportDialog` o Espaço destaca a linha (`addToSelection`), e as caixas se alternam pelo teclado com F2 e depois Espaço na célula líder (DV-148) |
| Menu `View → Theme` | Tema claro/escuro/sistema (FR-018, T044) | A UI atual não tem menu bar; divergência DV-14 no §18 do inventário |
| Menu `View → UI Scale...` | Diálogo de escala (paridade do item do menu Options legado, mesma `~/.iped/UiScale.txt`) | Aplica no próximo start (igual ao legado) |
| Menu `View → Clear browser data on exit` ("Limpar dados do navegador ao sair") | Item checável: ligado, a saída da UI entrega os dados e o cache do `Browser` (cookies, tiles do mapa) a um processo auxiliar que os apaga depois que o processo termina, se nenhuma outra UI os usa; o que sobra sai na próxima subida (T208, decisão DS-06(d)) | Sem atalho; escolha por usuário em `~/.iped/UiBrowserData.txt`, desligada por padrão; DV-91 do inventário |
| `F12` / `Ctrl+Shift+I` (foco num viewer de evidência com `Browser`) | DevTools do motor (WebView2; no WebKitGTK, "Inspecionar elemento" do menu) | DS-05 (b), 2026-12-08; DV-86 do inventário |
| `Ctrl+P` / `Ctrl+S` / `F5` (idem) | Imprimir, salvar a página e recarregar o mesmo item, do motor (no pdf.js, Ctrl+S salva a cópia do PDF em Java) | DS-05 (b); sem equivalente nos viewers HTML legados |
| `Ctrl+F` / `Ctrl+O` (foco no viewer de PDF, T136) | Ctrl+F abre a barra de busca do pdf.js, ao lado do realce dos termos da consulta; Ctrl+O e um arquivo solto na página não fazem nada (o viewer mostra só o item; o "Abrir arquivo" do pdf.js fica oculto). Ctrl+S é o salvar cópia em Java (`__ipedSavePdf` e o `FileDialog` SWT) e Ctrl+P o `window.print` do pdf.js | DS-01 (a), 2026-12-08; o IcePDF legado tinha a barra de busca oculta (`IcePDFViewer.java:133`); DV-82 do inventário |

## Notas de implementação

- Bindings e4 vivem em `Application.e4xmi` (`bindingTables` no contexto
  `org.eclipse.ui.contexts.window`); atalhos locais da tabela vivem no
  `SWT.KeyDown` da part (semântica dependente de seleção/foco, como no
  legado, onde eram `KeyListener` do `JTable`).
- `M1` = `Ctrl` no Windows/Linux (plataformas suportadas).
- Validação manual dos atalhos por SO entra na passada de inspeção do gate
  T058 (SC-001/SC-010), salvo a dos atalhos da galeria (GA-04, KB-06), que é a
  perna manual do T106 (Windows no release `rel-3` em 2026-12-07, com as teclas entregues como mensagens de janela; Linux no T154). Os status deste mapa descrevem o mapeamento implementado; a evidência que conta no gate é a do inventário (KB-03 e KB-05 em `paridade` com o SWTBot do T151, 2026-12-07; perna Linux da KB-02 no T154; KB-07 — atalhos com o foco num `Browser` — no T128).
