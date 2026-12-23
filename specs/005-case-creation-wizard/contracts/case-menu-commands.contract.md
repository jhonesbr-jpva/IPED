# Contract — Comandos e itens de menu de criação/abertura de caso

**Feature**: `005-case-creation-wizard` | Status: design (Phase 1)
**Consumidores**: `iped.rcp.app` (Application.e4xmi), `iped.rcp.casecreation` (handlers)

Define os IDs **estáveis** de comando/menu/handler adicionados ao modelo e4 da 004
([Application.e4xmi](../../../iped-rcp/bundles/iped.rcp.app/Application.e4xmi)). Segue o
padrão já usado para "Manage Bookmarks" (comando + handler em bundle de UI, item de
menu no `iped.rcp.app`).

## Menu

Novo `menu:Menu` **"File"** como **primeiro** filho do `mainMenu` (antes de "View"):

| elementId | Label (i18n key) | Comando |
|---|---|---|
| `iped.rcp.app.menu.file` | `Menu.File` | — |
| `iped.rcp.app.menuitem.newcase` | `Menu.NewCase` | `iped.rcp.command.newcase` |
| `iped.rcp.app.menuitem.opencase` | `Menu.OpenCase` | `iped.rcp.command.opencase` |
| `iped.rcp.app.menu.recentcases` | `Menu.RecentCases` | (submenu dinâmico) |
| `iped.rcp.app.menuitem.manageprofiles` | `Menu.ManageProfiles` | `iped.rcp.command.manageprofiles` |

Separadores entre New/Open, Recent e Manage Profiles. Labels localizadas em runtime
pelo `LifeCycle` (catálogos centrais, R-004.R7), como os itens de View já são.

## Comandos / Handlers

| Command id | Handler (contributionURI) | Ação |
|---|---|---|
| `iped.rcp.command.newcase` | `bundleclass://iped.rcp.casecreation/iped.rcp.casecreation.handlers.NewCaseHandler` | abre o `NewCaseWizard` |
| `iped.rcp.command.opencase` | `…handlers.OpenCaseHandler` | `DirectoryDialog` → `CaseOpener`: `ICaseSessionManager.resolveCaseFolders(...)`, depois `close()` + `open(...)` |
| `iped.rcp.command.manageprofiles` | `…handlers.ManageProfilesHandler` | abre o `ProfileManagerDialog` |

O submenu **Recent Cases** é populado dinamicamente a partir do `RecentCasesStore`
(itens diretos chamando `OpenRecentHandler` com o caminho; "Clear Recent Cases" chama
`ClearRecentCasesHandler`):
- Itens só para as entradas cujo caminho existe; entradas com caminho inexistente ficam
  ocultas, mas continuam guardadas.
- Sem item visível, um placeholder desabilitado distingue lista vazia de lista sem caso
  disponível no momento. "Clear Recent Cases" aparece sempre que houver entradas guardadas,
  mesmo ocultas.
- Ao escolher uma entrada, o destino é validado antes de fechar o caso aberto. Caminho
  inexistente → mensagem "indisponível", entrada mantida. Caminho que existe mas não
  contém caso → mensagem que pergunta se a entrada deve ser removida (Remover/Manter,
  padrão Manter); só é removida se o usuário confirmar. Em ambos os casos o caso aberto
  continua aberto.

## Keybindings (opcional, FR-021/paridade)

`M1+N` → newcase, `M1+O` → opencase (window-scoped, na `bindingTables` existente).
Documentar no mapa de keybindings da 004 se adicionados.

## Invariantes

- IDs acima são **aditivos** ao modelo da 004; não renomeiam âncoras existentes
  (`ModelAnchors`) nem quebram layouts persistidos.
- Itens habilitados conforme estado: "Open/New/Manage Profiles" sempre; "Recent" só com
  entradas válidas. Com um caso aberto, "Open/New" fecham/trocam a sessão (R6). Open Case
  e Recent Cases só fecham a sessão depois que o destino resolve para pelo menos um caso
  (`resolveCaseFolders`); um destino inexistente ou sem caso mantém o caso aberto. Pela
  decisão do usuário de 2026-12-22 (T120 da 004, opção (a)), a troca deixa de ser
  `close()` + `open(...)` no mesmo processo: com uma sessão já usada nele, o destino
  resolvido abre num processo novo da UI, e o primeiro caso de uma UI que subiu sem caso
  também, porque a área de workspace, o log e o idioma do caso são fixados quando o
  processo começa — consequência de engenharia, e não outra decisão do usuário — (a
  implementar no T120; até lá vale o texto acima).
- Erros de abertura são mostrados no idioma da UI, por tipo de falha
  (`CaseOpenException.Reason` → `CaseOpenMessages`); falha desconhecida mostra um texto
  genérico localizado com a causa técnica anexada. Imagem de evidência que o engine não
  encontra (inclusive a falha "Image not found" do construtor do `IPEDSource`, a usual com
  a unidade da evidência desconectada) é `EVIDENCE_NOT_FOUND` e mostra
  `OpenCase.error.evidenceNotFound` com o rótulo localizado do engine e o caminho da
  imagem.
