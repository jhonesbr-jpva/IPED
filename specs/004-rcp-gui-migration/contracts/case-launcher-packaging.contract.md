# Contract — Empacotamento, Caso Autocontido e Launcher

**Feature**: `004-rcp-gui-migration` | Decisão de base: [research.md](../research.md) R9
Preserva o modelo autocontido (Clarifications 003/004) e o contrato do
launcher na raiz do caso (fix `b8b15735a`).

## Layout do release (`target/release/iped-<ver>/`)

```text
iped-<ver>/
├── iped.jar                # processamento CLI (Bootstrap) — interface CLI e contrato
│                           #   de invocação INALTERADOS (conteúdo muda: splash e
│                           #   diálogos do inicializador migram para SWT — FR-027)
├── iped.exe                # launcher de processamento — INALTERADO
├── jre/                    # JRE embarcada (Windows) — INALTERADA
├── lib/                    # deps do processamento; sem jar de UI Swing no cut-over
│                           #   (proposta: sem iped-search-app.jar — o nome do jar
│                           #   portador de classpath é decisão pendente, T059)
├── ui/                     # NOVO — produto RCP materializado por SO
│   ├── iped-ui[.exe]       # launcher equinox nativo
│   ├── iped-ui.ini         # -vm ../jre/bin (Windows); args fixos
│   ├── plugins/            # bundles do produto (incl. iped.rcp.libs)
│   ├── configuration/
│   └── plugins-ext/        # drop-in de extensões de terceiros (vazio)
├── conf/, profiles/, scripts/, tools/, models/, localization/, plugins/  # INALTERADOS
└── ...
```

- O produto Linux é materializado em build multi-plataforma (mesma pasta `ui/`
  por release de SO; release Windows carrega só o produto win32).
- `lib/iped-webapi.jar` e `lib/iped-hashdb.jar` permanecem (fora do escopo).

## Layout do caso autocontido (`<caso>/`)

```text
<caso>/
├── IPED-SearchApp.exe       # shim na RAIZ do caso (hábito do usuário mantido)
├── iped/
│   ├── ui/                  # cópia do produto RCP do release que processou
│   ├── jre/                 # JRE copiada (Windows)
│   ├── lib/                 # libs do processamento (sem jar de UI Swing; proposta:
│   │                        #   sem iped-search-app.jar — decisão pendente, T059)
│   └── conf/, ...
└── indexador/ ...           # dados do caso (INALTERADOS)
```

- `Manager.prepareOutputFolder` copia `ui/` junto com `jre/` e `lib/`
  (toque em núcleo justificado — ver plan.md Complexity Tracking).
- Casos de releases anteriores não são afetados (abrem com a UI embarcada
  neles — modelo autocontido; sem requisito retroativo).

## Comportamento do launcher

| Cenário | Comportamento contratado |
|---|---|
| Duplo clique em `<caso>/IPED-SearchApp.exe` (Windows) | Exec de `<caso>/iped/ui/iped-ui.exe` com `-vm <caso>/iped/jre/bin` e o path do caso como argumento de aplicação. |
| `<caso>/iped/ui/iped-ui` (Linux) | Mesmo comportamento com Java 21 Full do sistema (modelo atual de distribuição Linux). |
| Instalação standalone (`release/ui/iped-ui`) | Abre seletor de caso (diálogo nativo) ou recebe `-multicases arquivo.txt` / path de caso como argumento. |
| Workspace e4 (`-data`) | SEMPRE em `~/.iped/ui-workspaces/<case-id>/` — nunca dentro do caso (suporta mídia somente leitura; caso imutável). |
| Caso em mídia somente leitura | Produto abre; escrita de bookmarks desabilitada com aviso claro (edge case da spec). |
| `--nogui` no processamento | Sem UI alguma; `ProgressConsole` em modo texto (FR-026). |

## Aposentadorias no cut-over (FR-023)

> **Proposta — pendente de aprovação do usuário** (revisão de 2026-11-28).
> Depois de aprovada, registrar a semântica abaixo como Clarification na
> [spec.md](../spec.md) (`/speckit-clarify`) e trocar este parágrafo por uma
> citação dela. Até lá, as linhas marcadas "proposta" na tabela também são
> decisões pendentes.

Semântica do FR-023 (proposta): a partir do release de cut-over a UI antiga
**deixa de ser distribuída** (nenhum entry point Swing/AWT no release nem no
caso) e **deixa de ser mantida como UI** (sem features nem correções de UI). O
código de `iped-app/src/main/java/iped/app/{ui,graph,timelinegraph}` que os
bridges do mapa, do grafo e da timeline ainda usam sobrevive **apenas como
biblioteca interna dos bridges**, sem classe de entrada Swing (`AppMain`,
`BootstrapUI` e o splash são apagados no T059), até as tarefas pós-cut-over.
Esse código viaja no `iped.rcp.libs` (jar `classes`) e também no `iped.jar` e no
jar portador, a menos que essas executions excluam
`iped/app/{ui,graph,timelinegraph,metadata}/**` (exceto
`iped/app/ui/utils/UiScale*`, a única classe desses pacotes que o processamento
usa depois do T059) — exclusão proposta no T059, item (2). Etapas em
[tasks.md](../tasks.md): cut-over de distribuição (T059), poda no mesmo release
(T101) e pós-cut-over (T102 → T103).

| Artefato | Etapa | Destino |
|---|---|---|
| `lib/iped-search-app.jar` (`BootstrapUI`/`AppMain`, execution `create-search-jar`) | Cut-over de distribuição (T059) | Jar de UI removido do release, do caso e do `pom.xml`; `BootstrapUI.java` e `AppMain.java` apagados. Os consumidores não-UI do jar (relatório gerado pela UI — `Bootstrap` com `-Diped.ui.report`; checagem de versão do `--append`; `ReportWizard` da RCP) passam a um jar portador de classpath sem UI, com fallback para `iped-search-app.jar` em casos de releases anteriores (**proposta — decisão do usuário pendente**: jar novo, ex. `lib/iped-cli.jar`, ou manter o nome `iped-search-app.jar` para o portador, sem `Main-Class` de UI). |
| Perfil `-P rcp` (reactor `iped-rcp`, cópia do produto para `ui/`, shim `IPED-SearchApp`) | Cut-over de distribuição (T059) | Vira parte do build default: o release só contém a GUI RCP (`-P rcp` vira alias vazio ou sai — decisão do usuário pendente). |
| `ProgressFrame` (fallback Swing da janela de progresso) | Cut-over de distribuição (T059) | Apagado. Sem a janela SWT implantada em `ui/progress/` (empacotada no T098), o processamento usa o console com aviso (**proposta — decisão do usuário pendente**; alternativa: falhar com erro claro). |
| Splash/`StartUpControl` (JVM pai↔filha; `SplashScreen-Image` do `iped.jar`; `ui/splash/**`) | Cut-over de distribuição (T059) | Apagado. No processamento, o feedback de início passa a ser a janela SWT aberta cedo (T041). Na UI de análise **não há splash hoje**: o produto sobe com `-nosplash` (`iped-rcp/products/iped.rcp.product/iped-ui.product:31-40`), porque o splash nativo do equinox trava em ~1 de 3 subidas; o T104 dá à `iped-ui` um splash que não trava (FR-027, PG-13/AN-05) ou registra a falta como divergência justificada a aprovar no T058. |
| `conf/ResultSetViewersConf.xml` (viewers de result set configuráveis; contrato `ResultSetViewer` carregado por nome, inclusive de terceiros) | Cut-over (T059) | Sem leitor na RCP (`MapPart`/`TimelinePart` fixos). T111: portar o carregador para o `iped.rcp.specialized` ou registrar divergência justificada (substituído pela API de extensão `iped.rcp.api`, FR-022), com aviso no `ReleaseNotes.txt` (T060(a); Princípio I). |
| `iped-app/src/main/java/iped/app/{ui,graph,timelinegraph}/**` fora do fecho transitivo do que os bridges e o processamento usam | Poda (T101, mesmo release — **proposta**; alternativa: incorporar ao T103, decisão do usuário pendente) | Removido do repositório; listas medidas com `jdeps` e registradas. |
| O restante desses pacotes (o fecho — hoje quase tudo, porque o `App` é raiz direta da RCP e cita a maior parte de `iped.app.ui`, além das chamadas `App.get()` do código bridgeado) + `iped-app/src/main/java/iped/app/metadata/**` | Pós-cut-over (T102 → T103) | Biblioteca interna dos bridges até as views bridgeadas serem desacopladas do singleton `App` (costuras no estilo `IpedChartsPanel.GUIHost`, T102); depois, removido (T103). |
| DockingFrames | Pós-cut-over (T103), **condicional** à decisão do T102(c) | Se a decisão for divergir do upstream: removido das dependências depois que `ResultSetViewer.setDockableContainer` (`iped-viewers-api`), `MapViewer` (`iped-geo`) e `IpedChartsPanel` deixarem de exigir `DefaultSingleCDockable` (T102; toque fora da camada de apresentação, com justificativa FR-028) e de pelo menos um release com `setDockableContainer` `@Deprecated` e anunciado no `ReleaseNotes.txt` (Princípio I — `ResultSetViewer` é contrato de plugins). Se a decisão for manter: permanece como dependência de runtime de `iped-viewers-api`, `iped-geo` e `iped.rcp.libs`. |
| Kharon, jfreechartextensions, jcalendar | Enquanto o grafo e a timeline forem bridgeados | Permanecem (o jcalendar é usado pelo `IntervalDefinitionDialog` da timeline bridgeada). Remoção só com reescrita nativa das views (research R4). |

## Critérios de aceitação do contrato

1. `mvn -P rcp clean verify` produz `ui/` funcional para win64 e linux64.
2. Caso processado pelo release novo abre por duplo clique na raiz do caso em
   máquina Windows **sem Java instalado** (JRE embarcada via `-vm`).
3. O mesmo caso em compartilhamento de rede somente leitura abre e exibe
   aviso ao tentar gravar bookmark.
4. Remoção de `plugins-ext/*.jar` não impede o boot (US6 cenário 2).
