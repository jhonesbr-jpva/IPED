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
  - **Ler**: a part injeta `@Named(UiEventTopics.SELECTION_KEY) @Optional
    SelectionContext`; um método com `@Inject` é chamado de novo a cada
    seleção, seja qual for a part ativa, e recebe `null` enquanto não há
    nenhuma (antes da primeira e depois que o caso fecha). A part ignora a
    seleção que ela mesma publicou (`originPartId`).
  - **Publicar**: `setSelection(new SelectionContext(...))` no
    `ESelectionService` injetado na part, na UI thread, e nada mais: o produto
    leva o objeto à chave e, por ela, aos viewers e às outras parts — na hora,
    se a part é a ativa; se não é, quando ela for ativada (a última que ela
    publicou). Cada seleção é um objeto novo: o e4 ignora o que a part já
    publicou, e uma seleção que já foi a compartilhada não volta com a ativação
    da part. Para esvaziar os viewers, publique uma `SelectionContext` sem item;
    `null` e objetos de outro tipo não mudam a seleção compartilhada. O
    fechamento do caso a esvazia, e nenhuma seleção de um caso fechado volta.
- Tópicos `IEventBroker` públicos (prefixo `iped/rcp/`), assinados pelo
  `IEventBroker`, nunca por `@UIEventTopic` (ver "Contribuição de parts"):
  - `iped/rcp/case/OPENED`, `iped/rcp/case/CLOSED` (payload: lista dos caminhos do caso, `String`)
  - `iped/rcp/case/RELOADED` (payload: lista dos caminhos do caso; recarregamento quase-ao-vivo do source — FR-029; quem guarda estado derivado do source o recalcula)
  - `iped/rcp/results/CHANGED` (novo `MultiSearchResult` ativo; payload: token opaco de geração, `Long`)
  - `iped/rcp/bookmarks/CHANGED` (payload: nome do bookmark, ou null em operações em lote)
- Tópicos fora do prefixo público são internos.

> Correção de 2026-12-21 (T253): esta seção só nomeava a chave, e o que uma part
> publicava só pelo `ESelectionService` não chegava a ela: o ouvinte do produto
> era registrado antes de a janela ter contexto, e nunca era chamado. O produto
> passou a cumprir o que a seção indica, e o texto diz como ler e publicar. A
> extensão de exemplo só lê a seleção e segue o contrato sem mudança.

## Contribuição de parts (views de terceiros)

- Mecanismo: **model fragment** (`fragment.e4xmi`) contribuindo `MPart` /
  `MPartDescriptor` em pontos de extensão do modelo do produto
  (`iped.rcp.app`), + classes DI (`@Inject`, `@PostConstruct`, `@PreDestroy`).
- A part contribuída recebe os serviços acima por injeção.
- **Eventos**: a part assina os tópicos públicos `iped/rcp/*` pelo
  `IEventBroker` injetado — `subscribe(tópico, handler)` no `@PostConstruct`,
  depois de criar os widgets e antes de ler o estado do momento (um evento
  postado antes da assinatura não chega), e `unsubscribe(handler)` no
  `@PreDestroy`, as duas chamadas na UI thread (o broker guarda os registros
  sem sincronização). O handler roda na UI thread (o broker entrega cada evento
  por `UISynchronize.syncExec`), com o payload na propriedade
  `IEventBroker.DATA` do evento, e pode receber um evento que já ia para a UI
  thread quando a part saiu: confira que os widgets dela não foram descartados
  antes de tocá-los.
- **Nunca `@UIEventTopic` (nem `@EventTopic`) para os tópicos `iped/rcp/*`**:
  no e4 da plataforma 4.32 o supplier dessas anotações (`EventObjectSupplier`)
  guarda o evento em entrega num mapa único da aplicação, que a thread da
  entrega escreve e o injetor que cria um objeto com um método anotado lê sem
  lock; os tópicos do RCP são postados de modo assíncrono e entregues fora da
  UI thread, então uma part criada enquanto um tópico dela era entregue a outro
  assinante pode não nascer (`NullPointerException` em
  `EventObjectSupplier.java:168`; a linha de status do produto sumiu assim). Os
  objetos do produto assinam pelo broker desde o T195, e o `UiEventTopicGuardTest`
  do build recusa as duas anotações nas classes do RCP — salvo o tópico de tema
  da plataforma, que não é `iped/rcp/*` e chega síncrono na UI thread, num só
  objeto interno — e na extensão de exemplo.
- IDs de elementos do modelo do produto que são pontos de encaixe estáveis
  (área central, área inferior, área lateral) são listados em
  `iped.rcp.api/ModelAnchors.java` — somente esses IDs são contrato; demais
  IDs do modelo podem mudar.
- **Toolkit** (FR-031): parts contribuídas usam só SWT/JFace. A extensão de
  exemplo é coberta pela varredura de bytecode do build (T121); bundles de
  `plugins-ext/` não são varridos, mas a JVM da UI roda com
  `-Djava.awt.headless=true` (T145), e abrir janela ou componente AWT/Swing
  falha em runtime (`HeadlessException`).

> Correção de 2026-12-12 (T231): esta seção indicava `@UIEventTopic` nas
> classes DI das parts de terceiros. A API é provisória (cabeçalho), e a troca
> pela assinatura do `IEventBroker` não pede ciclo de depreciação. A extensão
> de exemplo não assina tópicos (recebe só a seleção por injeção) e segue o
> contrato sem mudança.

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
