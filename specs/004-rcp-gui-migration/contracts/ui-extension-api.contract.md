# Contract — API de Extensão da UI (PROVISÓRIA)

**Feature**: `004-rcp-gui-migration` | **Bundle**: `iped.rcp.api`
**Status**: **PROVISÓRIA** no release de cut-over (Clarifications 2026-06-10):
pode mudar sem ciclo de depreciação até declaração formal de estabilidade
(1–2 releases após o cut-over). A partir da estabilização, passa a valer o
Princípio I da constituição. Todo Javadoc da API carrega o aviso
`@apiNote Provisional API — subject to change without deprecation cycle`.

## Escopo

Define o que um bundle de terceiros pode consumir/contribuir (FR-022, US6,
SC-007). Tudo fora deste bundle é interno (`x-internal` nos exports) e não tem
garantia alguma.

## Serviços expostos (OSGi Declarative Services)

| Serviço | Operações (resumo) | Garantias |
|---|---|---|
| `ICaseSessionService` | `isOpen()`, `getCasePaths()` (um caminho por caso; vários no multicaso), `isInteractive()` (caso ainda em processamento, quase-ao-vivo — FR-029), `addSessionListener(Consumer<Boolean>)` (devolve o `Runnable` que remove o listener; chamado fora da UI thread) | Sessão somente leitura sobre a evidência. |
| `IItemAccessService` | `getName(ItemId)`, `getMetadata(ItemId)` (snapshot imutável), `openContent(ItemId)` (stream do conteúdo bruto; o chamador fecha), `getSize(ItemId)` | I/O fora da UI thread é responsabilidade do chamador; charsets explícitos internamente. |
| `ISearchService` | `count(String)`, `search(String, int offset, int limit)` (uma página de `ItemId` na ordem do índice) | Mesma sintaxe de consulta da UI (FR-006); erro de sintaxe = `IllegalArgumentException` com mensagem localizada. Não aplica os filtros da UI nem expõe `IResultSetFilter`. |
| `IBookmarkService` | `getBookmarkNames`, `createBookmark`, `renameBookmark`, `deleteBookmark`, `addToBookmark`, `removeFromBookmark`, `getBookmarkItems`, `getComment`/`setComment`, `getColor`/`setColor` (RGB `int`) | Única via de escrita permitida a extensões; formato atual (FR-005). |

> Correção de 2026-11-30 (achado I8): a tabela listava operações que a API não
> tem (`getActiveSession()`, aplicação de `IResultSetFilter`); as operações
> acima são as das interfaces em `iped-rcp/bundles/iped.rcp.api/src/main/java/iped/rcp/api/`.

## Seleção e eventos

- Seleção corrente via `ESelectionService` do e4 — chave publicada:
  `iped.rcp.selection` (payload: `SelectionContext`, ver
  [data-model.md](../data-model.md)).
- Tópicos `IEventBroker` públicos (prefixo `iped/rcp/`):
  - `iped/rcp/case/OPENED`, `iped/rcp/case/CLOSED` (payload: lista dos caminhos do caso, `String`)
  - `iped/rcp/case/RELOADED` (payload: lista dos caminhos do caso; recarregamento quase-ao-vivo do source — FR-029; quem guarda estado derivado do source o recalcula)
  - `iped/rcp/results/CHANGED` (novo `MultiSearchResult` ativo; payload: token opaco de geração, `Long`)
  - `iped/rcp/bookmarks/CHANGED` (payload: nome do bookmark, ou null em operações em lote)
- Tópicos fora do prefixo público são internos.

## Contribuição de parts (views de terceiros)

- Mecanismo: **model fragment** (`fragment.e4xmi`) contribuindo `MPart` /
  `MPartDescriptor` em pontos de extensão do modelo do produto
  (`iped.rcp.app`), + classes DI (`@Inject`, `@UIEventTopic`).
- A part contribuída recebe os serviços acima por injeção.
- IDs de elementos do modelo do produto que são pontos de encaixe estáveis
  (área central, área inferior, área lateral) são listados em
  `iped.rcp.api/ModelAnchors.java` — somente esses IDs são contrato; demais
  IDs do modelo podem mudar.
- **Toolkit** (FR-031): parts contribuídas usam só SWT/JFace. A extensão de
  exemplo é coberta pela varredura de bytecode do build (T121); bundles de
  `plugins-ext/` não são varridos, mas a JVM da UI roda com
  `-Djava.awt.headless=true` (T145), e abrir janela ou componente AWT/Swing
  falha em runtime (`HeadlessException`).

## Instalação drop-in (US6)

- Diretório `plugins-ext/` na raiz da instalação (e do `<caso>/iped/ui/`):
  bundles `.jar` ali são adicionados ao runtime no boot (sem p2/auto-update —
  fora de escopo por Clarifications).
- Falha ao carregar um bundle externo: log + aviso não-bloqueante; o produto
  abre normalmente (US6 cenário 2: remoção restaura estado original).

## Compatibilidade e validação

- A extensão de exemplo `iped.rcp.sample.view` (no repositório) é o teste vivo
  do contrato (SC-007): builda contra `iped.rcp.api` apenas, instala por
  drop-in e exibe itens da seleção corrente.
- Mudanças neste contrato durante o período provisório DEVEM atualizar a
  extensão de exemplo no mesmo PR.
