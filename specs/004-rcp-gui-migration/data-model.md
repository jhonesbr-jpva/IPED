# Data Model — Migração da GUI do IPED para Eclipse RCP

**Feature**: `004-rcp-gui-migration` | **Date**: 2026-06-10
**Input**: [spec.md](spec.md) §Key Entities | [research.md](research.md)

A feature é uma camada de apresentação: os dados forenses (caso, itens,
índice) são **entradas imutáveis** providas pelo engine e não mudam de
formato. Este modelo descreve as entidades próprias da camada de UI e como
elas referenciam o modelo do engine.

## Entidades do engine (referenciadas, NÃO modificadas)

| Entidade | Origem | Uso pela nova UI |
|---|---|---|
| `IPEDSource`/`IPEDMultiSource` | iped-engine | Sessão de caso aberta (single/multicase). Somente leitura. |
| `IItem`/`ItemId` | iped-api/engine | Item de análise; identidade = (sourceId, id). |
| `MultiSearchResult` | iped-engine | Conjunto de resultados paginável/ordenável; backing da tabela virtual (R12). |
| `IMultiBookmarks` | iped-api/engine | Bookmarks/tags — formato atual preservado (FR-005); única via de escrita. |
| `IResultSetFilter(er)` | iped-engine | Filtros combináveis (FR-016). |
| Eventos de processamento | `UIPropertyListenerProvider` | Consumidos pela janela de progresso (contrato `progress-ui-events`). |

**Regra de validação global**: nenhuma escrita fora de `IMultiBookmarks`,
filtros salvos e preferências de UI (FR-004). Escritas no caso que hoje fogem a
essa regra — schema do `sleuth.db` 9.3 → 9.6 em casos do TSK 4.12, migração de
senhas de imagem de casos anteriores ao merge, store/lock/logs do Neo4j em
`iped/neo4j` quando o grafo carrega; o `timecache` da timeline sai com o T140 —
estão na linha CI-02 do inventário (decisão do usuário I1 pendente); a relocação
de contêiner movido (CI-01) depende da decisão DS-11.

## Entidades próprias da camada RCP

### CaseSession (`iped.rcp.core`)

Sessão de análise sobre um caso (ou multicase) aberto.

| Campo | Tipo | Regras |
|---|---|---|
| `casePaths` | lista de paths | ≥ 1; validados antes de abrir (existência de índice). |
| `source` | `IPEDMultiSource` | Criado na abertura; fechado no dispose da sessão. |
| `readOnlyMedia` | boolean | Detectado na abertura; quando true, desabilita escrita de bookmarks com aviso (edge case). |
| `interactive` | boolean | True quando o caso aberto ainda está em processamento (detectado pelo estado do caso em disco); habilita o `CommitMonitor`. |
| `commitMonitor` | serviço interno | Modo quase-ao-vivo (FR-029, research R14): observa a geração do índice do caso e, a cada consolidação detectada, recarrega o leitor somente leitura e publica `results/CHANGED`. NUNCA adquire locks de escrita nem segura locks que bloqueiem o processamento (FR-030). Desligado quando o processamento termina. |

Estados: `OPENING → READY → CLOSING → CLOSED`; falha em `OPENING` → diálogo de
erro e encerramento limpo (sem caso meio-aberto). Em modo interativo, `READY`
admite ciclos de recarga disparados pelo `CommitMonitor` (a UI permanece
responsiva durante a recarga; a troca do resultado é atômica — ver
`ResultSetModel`).

Consumidores do recarregamento quase-ao-vivo (feature 005, revisão de
2026-11-29, `18b97f33b` + `f87a1f946`): as árvores de evidências, categorias e
filtros de IA, a galeria e o painel de metadados se reconstroem no
`case/RELOADED` sobre o source novo. As árvores mantêm expansão e seleção por
chaves estáveis (UUID da evidência + id, nome da categoria, caminho do nó de
filtro) e abrem expandidas as raízes de topo que o usuário não recolheu. Loads
em Job capturam um `SourceSnapshot` (sessão + source) e só instalam o modelo
enquanto ele vale. O source substituído só fecha no recarregamento seguinte ou
ao fechar a sessão.

> Nota de migração: a UI atual recebia o `Manager` vivo no mesmo processo
> (leitura em tempo real via `IndexWriter` + handshake `setSearchAppOpen`/
> `deleteTempDir`). Esses mecanismos in-process deixam de existir: cada processo
> gerencia seu próprio temp e ciclo de vida (Clarifications 2026-06-10).

### SelectionContext (publicado via `ESelectionService`)

Seleção corrente compartilhada entre parts (tabela → viewers/metadados/mapa…).

| Campo | Tipo | Regras |
|---|---|---|
| `activeItem` | `ItemId` ou null | Item em foco (alimenta viewers). |
| `selectedItems` | lista ordenada de `ItemId` | Pode ser grande (operações em lote usam iteração preguiçosa). |
| `originPartId` | string | Evita eco de seleção (part que originou ignora o próprio evento). |

### ResultSetModel (`iped.rcp.views`)

Estado da tabela de resultados e da galeria (mesmo backing, duas projeções).

| Campo | Tipo | Regras |
|---|---|---|
| `result` | `MultiSearchResult` | Substituído atomicamente a cada busca/filtro (nunca mutado in-place na UI thread). |
| `sortKey` | coluna + direção | Ordenação executada fora da UI thread (engine/parallelsorter). Pertence à sessão (T164): a da última ordenação instalada é reaplicada, antes da instalação, a todo resultado novo de consulta (busca, listagem, filtro, timeline, recarregamento near-live), abaixo de `1 << 24` linhas, como o legado; o indicador do cabeçalho segue o resultado instalado, e o fechamento do caso descarta as chaves. |
| `visibleColumns` | lista ordenada | Persistida em preferências do usuário (paridade `ColumnsManager`). |
| `checkedItems` | conjunto de `ItemId` | Estado de marcação (checkbox) — semântica atual. |
| `highlighted` | linhas destacadas + linha líder | Lidas pelo índice contra o result set que a view lista, nunca pelos dados das linhas da tabela virtual nem pelo resultado ativo (T168); as ações sobre os destacados (teclas, menu, gerenciador de bookmarks, exportações, similares) agem sobre todas elas, pintadas ou não. Num resultado novo, pela linhagem do `ResultSet` (`listing`/`lastSort`): outra consulta (busca, filtro, `refresh`) limpa o destaque e esvazia os viewers, como o legado; a ordenação destaca de novo só o item líder, na linha nova; o refresh near-live mantém os itens destacados pelo id, sem recarregar os viewers. |

> **Ciclo de vida (feature 005, revisão de 2026-11-29, `52ac0faea`)**: o
> resultado ativo pertence à `CaseSession` em que foi calculado, porque os ids
> de item recomeçam em 0 a cada caso. Ao fechar a sessão (Open Case, Recent
> Cases e a abertura near-live após o New Case fecham o caso aberto antes de
> abrir outro), o `SearchService` descarta o resultado, a última consulta
> (termos de realce), as chaves de ordenação (T164) e o modo timeline antes de `case/CLOSED`; tabela e galeria
> esvaziam e **o próximo caso abre listando todos os itens, sem busca do perito** (T150, `6b7a8095b`, linha BU-04: no `case/OPENED` a barra de busca roda a busca vazia num Job pelo `SearchService.runInitialListing`, que cede a vez a uma busca, um refresh de filtro ou uma ordenação instalados antes na mesma sessão; a linha de status mostra a contagem).
> `getCurrent()` nunca devolve o resultado de outra sessão, e uma busca ou
> ordenação que termina depois de a sessão fechar ou ser trocada não instala
> nada (`SessionClosedException`). A barra de busca, o `SearchJobs` e os jobs
> de ordenação e de modo timeline da tabela tratam essa exceção como
> cancelamento; as `SimilarityActions` ainda a logam como ERROR (T156); o
> `TimelinePart` bridgeado sai com a timeline SWT (T141). Recarregamentos
> near-live mantêm a sessão e o resultado (ids estáveis) e reexecutam a última
> consulta.

### FilterState (`iped.rcp.core`)

Composição corrente de filtros (FR-016) — árvore AND/OR/NOT de
`IResultSetFilter` + consulta de busca corrente + histórico.

Regras: aplicar = nova consulta ao engine (nunca filtragem na UI thread);
filtros salvos serializados no formato atual (FR-005).

### ViewerInput (`iped.rcp.viewers.spi` — interno, T126)

Entrada imutável de uma carga de viewer (FR-011, FR-031).

| Campo | Tipo | Regras |
|---|---|---|
| `itemId` | `ItemId` | Item selecionado; nulo para conteúdo que não é item da busca (a Ajuda do T127) e na entrada vazia. |
| `item` / `viewItem` | `IItem` | Item resolvido (Texto, Hex, Metadados) e item de visualização (arquivo de visualização ou preview do processamento, T094; igual ao item até lá). |
| `stream`, `mediaType`, `viewType` | fluxo + tipos | O que a Pré-visualização renderiza, o tipo do item e o da visualização; resolvidos em Job, fora da UI thread (`ViewerResolveJob`). |
| `highlightTerms`, `highlightQuery` | termos + `Query` | Da busca (a query do searcher do resultado ativo) e, no T096, das facetas. |
| `scrollTarget` | string opcional | Alvo de rolagem (chats, `known.met`). |
| `originPartId`, `name` | strings opcionais | Part que fez a seleção (guarda de eco) e nome exibido. |
| `stamp` | estampa de carga | Uma carga nova cancela a anterior; resultado de estampa velha é descartado (`ViewerLoadCoordinator`). |

Sem item nem fluxo, a entrada é **vazia**: as parts não mostram nada (seleção
esvaziada ou caso fechado, VW-16). O `SwtMultiViewer` elege o **último** viewer
compatível na ordem legada (`ViewerController.java:105-137`), subindo pelos tipos
pai.

### ArgbImage (`iped.rcp.core.image`, T122)

Record `(int width, int height, int[] argb)`: a única forma de pixel que cruza a
fronteira headless. Produzido só por `iped.rcp.core.awt` (decodificação e filtros
sobre as APIs headless do engine) e convertido para `ImageData` do SWT em
`iped.rcp.views.common.SwtImageData`. `iped.rcp.core` segue sem SWT.

### GeoIndex (`iped.rcp.core.geo`, T137)

Índice por sessão dos itens georreferenciados: `(ItemId, localização, lat, lon)`
de `common:geo:locations`, na ordem da tabela ("tour"). Montado em Job sem os
filtros da UI (como a primeira carga do legado), acrescido só dos itens novos no
`case/RELOADED` e descartado no `case/CLOSED`. Nunca persistido.

### GraphDocument e GraphAnalysisService (`iped.rcp.core.graph`, T138)

- `GraphDocument`: nós, arestas, pares agregados (contagem e direção) e seleção da
  vista; histórico (`GraphHistory`) de 50 ações. Mutado só na UI thread.
- `GraphAnalysisService` (componente OSGi Declarative Services, por sessão): estados `DISABLED`,
  `AWAITING_PROCESSING`, `LOADING`, `READY`, `UNAVAILABLE`; executor de thread
  única para `start`/`stop`/consultas; `stop()` antes de `start()` quando o banco
  muda; `iped.neo4j.lib.dir` reapontado a cada sessão; resultados com a geração
  da sessão (obsoletos descartados).

### TimelineState (`iped.rcp.core.timeline`, T140)

Por sessão, nunca persistido: unidade (Ano…Segundo), fuso do gráfico, faixa
visível, intervalos definidos, eventos excluídos e ocultos, divisão por bookmark.
Os intervalos e eventos excluídos viram o slot `iped.rcp.specialized.timeline` do
`FilterState`. A agregação lê doc values do resultado-base (o corrente, ou a
busca excluindo esse slot) e **não grava nada no caso**.

### WorkspaceState (e4 persisted state — R5)

| Campo | Regras |
|---|---|
| Modelo e4 persistido (`workbench.xmi`) | Em `~/.iped/ui-workspaces/<case-id>/`; `case-id` = hash do path canônico do caso. |
| Versão de layout | Incompatível ou corrompido → reset silencioso para o modelo padrão + log. |
| Preferências | Escopo usuário (não viajam com o caso): colunas e histórico de buscas nas preferências e4 do workspace; escala em `~/.iped/UiScale.txt`, o mesmo arquivo e formato da UI Swing (WS-04; o T124 porta o leitor), e tema em `~/.iped/UiTheme.txt`, arquivo próprio da RCP no estilo do `UiScale.txt` (a UI Swing guarda o tema em `~/.iped/theme.dat`, `iped-app/src/main/java/iped/app/ui/themes/ThemeManager.java:129-130`; WS-03). |

**Fronteira com o Princípio III (Configuração antes de Código)** — regra para
PRs: é **estado de workspace** (este escopo, perfil do usuário) o que só afeta
apresentação e não altera resultado de análise/processamento — layout,
geometria de janelas, tema claro/escuro, colunas visíveis/ordem, histórico de
consultas. Permanece **Configurable** (em `conf/`/profiles) o que é política
ajustável pelo perito com efeito sobre comportamento — threads
(`LocalConfig`), `AnalysisConfig`, filtros default, categorias. Tema e escala
não são `Configurable`: são arquivos por usuário em `~/.iped` (correção de
2026-11-30, achado C10). Divergências de
local de persistência vs UI atual (ex.: colunas hoje persistidas pelo
`ColumnsManager`) são registradas no inventário de paridade como justificadas.

### ExtensionContribution (`iped.rcp.api` — PROVISÓRIA)

Contribuição de terceiros (US6): bundle OSGi com `fragment.e4xmi` (parts) e/ou
serviços DS consumindo a API provisória. Identidade = Bundle-SymbolicName.
Regras: ausência do bundle não pode impedir o boot (tolerância a remoção —
US6 cenário 2); acesso ao caso somente via serviços de `iped.rcp.api`
(detalhe no contrato `ui-extension-api`).

### ParityInventoryItem (artefato de validação — SC-001)

Linha do inventário `parity-inventory.md`: `id`, `área` (busca, tabela,
galeria…), `descrição do comportamento`, `referência na UI atual`
(classe/menu), `status` (pendente/paridade/divergência justificada),
`evidência` (teste SWTBot, harness ou checklist manual). Congelado no início;
alterações apenas por re-baseline registrado (Clarifications).

## Relações (visão)

```text
CaseSession 1—1 IPEDMultiSource
CaseSession 1—* ResultSetModel (tabela, galeria, tabelas auxiliares)
ResultSetModel *—1 FilterState (resultado corrente deriva da composição)
SelectionContext —→ ItemId* (referencia itens da CaseSession)
WorkspaceState —(por usuário+caso)— CaseSession
ExtensionContribution —consome→ iped.rcp.api (CaseSession/Selection somente leitura)
CaseSession 1—1 GeoIndex | GraphAnalysisService | TimelineState (descartados no case/CLOSED)
SelectionContext —→ ViewerInput (uma carga por estampa) —→ ArgbImage (imagens)
TimelineState —→ FilterState (slot iped.rcp.specialized.timeline)
```
