# Implementation Plan: Migração da GUI do IPED para Eclipse RCP

**Branch**: `004-rcp-gui-migration` | **Date**: 2026-06-10 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/004-rcp-gui-migration/spec.md`

**Note**: This template is filled in by the `/speckit-plan` command. See `.specify/templates/plan-template.md` for the execution workflow.

## Summary

Substituir, por **cut-over total**, todas as superfícies gráficas do IPED (UI de
análise, janela de progresso, splash, diálogos do inicializador) por uma
aplicação **Eclipse 4 (e4) pura** sobre SWT/JFace, com widgets nativos do SO
(FR-025), paridade funcional completa contra inventário congelado/re-baselinado
(SC-001) e API de extensão provisória (FR-022). Abordagem técnica: reactor
Tycho dedicado (`iped-rcp/`), engine encapsulado em bundle wrapper único e toda a UI
em SWT/JFace nativo, sem AWT/Swing/JavaFX (FR-031, decisão do usuário de 2026-11-30):
shell e estruturas já nativos; viewers de conteúdo, mapa, grafo e timeline reescritos
em `iped-rcp/` — o bridge `SWT_AWT` usado até aqui é removido (research R4) —, com o
widget `Browser` do SWT para o conteúdo web e a lógica sem toolkit do upstream
reaproveitada por chamada, sem modificar os módulos do upstream (FR-028).
Decisões completas em [research.md](research.md).

## Technical Context

**Language/Version**: Java 21 LTS (Liberica Full 21 — JDK de build em
`H:\java\LibericaJDK-21-Full`; o JavaFX do JDK Full segue necessário ao build
raiz — também depois do cut-over, porque `iped-viewers-impl` e `iped-geo` o importam
e ficam intocados (FR-028) — e à UI Swing legada até o cut-over T059; a UI RCP não
usa JavaFX depois da migração SWT/JFace-only, FR-031)

**Primary Dependencies**: Eclipse Platform ≥ 4.32 (e4/SWT/JFace/OSGi,
EPL-2.0), Eclipse Tycho 4.x (build), Nebula Gallery (+ NatTable como
fallback), widget `Browser` do SWT (Edge/WebView2 no Windows, WebKitGTK 4.1 no
Linux) para o conteúdo web, pdf.js se o DS-01(a) for aprovado; stack atual do
engine inalterada (`iped-engine`, Lucene 9.2, Tika 2.4). DockingFrames, Kharon,
JFreeChart, jcalendar, o viewer do IcePDF e o DeltaHex Swing ficam só na UI Swing
legada até o cut-over e saem do produto RCP (T144)

**Storage**: Pasta do caso (índice Lucene + storages SQLite + bookmarks) —
**somente leitura** para evidência; artefatos do usuário nos formatos atuais
(FR-004/005). Layout de workspace em `~/.iped/ui-workspaces/<case-id>/` (R5) — exceções conhecidas, pendentes de decisão (I1): schema do `sleuth.db` e senhas de
imagem de casos pré-merge (engine do upstream) e store do Neo4j (grafo); o `timecache`
sai com a timeline SWT (T140)

**Testing**: JUnit 5 + Tycho-surefire (bundles); SWTBot (fluxos de UI; roda local
no Windows; no CI `.github/workflows/rcp.yml` fica pulado por falta de caso (a variante sem caso entra no CI no T145) — pernas
Linux/GTK no T154); harness de paridade headless sobre a API do engine (método do
baseline: decisão I2); varredura de bytecode de toolkit em todo build do reactor
(T121) e sonda de runtime no SWTBot com a JVM headless (T145) — FR-031; inventário de
paridade versionado (`parity-inventory.md`)

**Target Platform**: Windows x64 (`win32.win32.x86_64`, JRE embarcada) e Linux
x64 (`gtk.linux.x86_64`, Java do sistema) — macOS aarch64 é materializado como alvo de build sem meta de paridade (proposta
pendente de aprovação do usuário, I9); runtimes do `Browser`: WebView2 (Windows) e
WebKitGTK 4.1 (Linux)

**Project Type**: Aplicação desktop (produto RCP/p2) dentro do build Maven
multi-módulo existente; produto integrado ao release atual e copiado para o
caso (autocontido)

**Performance Goals**: Abertura de caso e busca ≤ 110% da UI atual no caso de
referência ≥ 1 M itens (SC-003); fluxo de triage ≤ 110% (SC-002); galeria com
100 mil imagens sem congelamento > 1 s (SC-004); sessão de 8 h estável (SC-008)

**Constraints**: Cut-over total (FR-023); todas as superfícies gráficas
(FR-024); aparência nativa (FR-025); UI somente SWT/JFace (FR-031); divergência contida fora da camada de
apresentação (FR-028); API de extensão provisória no cut-over; sem auto-update;
casos autocontidos imutáveis; i18n nos 6 locales atuais

**Scale/Scope**: ~250 classes Swing em `iped-app/ui` + `graph/` + `timelinegraph/`
e os viewers de `iped-viewers` a substituir por SWT/JFace (sem bridge); 31 requisitos
funcionais (FR-001..FR-031); 6 user stories; 2 SOs (+ alvo de build macOS, I9); caso
de referência ≥ 1 M itens (decisão A1)

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Princípio | Avaliação | Resultado |
|---|---|---|
| **I. Estabilidade da API Pública** | Chaves Lucene (`BasicProps`/`IndexItem`), `AppAnalyzer` e formatos de bookmarks intocados (FR-004/005). `iped-api` recebeu só um acréscimo compatível — a constante `iped.localization.Messages.LOCALIZATION_DIR_PROP` (T065, justificada no PR; sem remoção nem renomeação). A API de extensão é **provisória** por decisão registrada (Clarifications) — só entra no regime do Princípio I quando declarada estável. **Ressalvas**: o tratamento do `conf/ResultSetViewersConf.xml` (contrato de plugins) depende da decisão do T111 — (a′) o XML vira chave das parts nativas; (b) deixa de ser lido, e o nível exigido em (b), ciclo de deprecação ou aviso no `ReleaseNotes.txt` + WARN em runtime, faz parte da mesma decisão; com a decisão SWT/JFace-only a RCP não hospeda mais `ResultSetViewer` Swing, e o `setDockableContainer` só seria tocado se o usuário optar por divergir do upstream no DockingFrames (T103; proposta: não divergir) — ver Complexity Tracking. | ✅ PASS (com ressalvas) |
| **II. Extensão Modular** | A feature vive em módulos novos (`iped-rcp/*`), inclusive a reescrita SWT/JFace dos viewers e das views especializadas (FR-031), que reaproveita por chamada a lógica sem toolkit do upstream sem modificar `iped-viewers`, `iped-geo` nem as UIs de `iped-app` (FR-028). Toques fora da camada de apresentação, cada um justificado na própria tarefa e no PR: `Manager.prepareOutputFolder` (T053); aposentadoria de `BootstrapUI`/`AppMain` (T059); costura `IpedChartsPanel.GUIHost` no legado da timeline (T036, Phase 5); hook `iped.neo4j.lib.dir` no `Neo4jChildLauncher` e no `LoadGraphDatabaseWorker` (T082); `PythonParser.isImportFailure` (T090 — muda o processamento: script de `scripts/parsers` com `ImportError` é desligado em vez de abortar o `TikaConfig`); diálogo de erro do inicializador do processamento com chave de catálogo no lugar do `e.toString()` (`iped-app/src/main/java/iped/app/processing/Main.java:372-378`, T147); constante do T065 em `iped-api`. Opcionais, conforme decisão: T114 (b′) no `iped-bfac`, T120 (b) no `Configuration`, DS-11 (a) no `IndexItem`. Item "novo visualizador → novo `AbstractViewer` em `iped-viewers-impl`" do Princípio II: os viewers SWT da RCP (SPI interno `ContentViewer`, T126) portam os viewers existentes e não são visualizadores novos; como o `AbstractViewer` é um `JPanel`, que a RCP não hospeda (FR-031), um formato novo depois do cut-over precisa de viewer na RCP — desvio justificado, a registrar no PR do T126; emendar esse item da constituição é proposta, pendente de aprovação do usuário. Os de núcleo (Princípio II) estão no Complexity Tracking. | ✅ PASS (com justificativas) |
| **III. Configuração antes de Código** | Configuração por `conf/` e profiles (`AnalysisConfig`, `LocalConfig`, Configurables); escala e tema da UI são arquivos de preferência por usuário em `~/.iped` (`UiScale.txt`, o mesmo da UI Swing; `UiTheme.txt`, próprio da RCP — a UI Swing usa `theme.dat`), como no legado — não são `LocalConfig` (data-model §WorkspaceState); strings em `localization/` (R7; etapas do splash do T104 só com chaves nos 6 catálogos — C13); limites do legado preservados como constantes (ex.: 10.000 ocorrências no Texto, T129 — os cortes de 2M caracteres e 5.000 ocorrências da implementação bridgeada saem, C9; 10 MB do HTML no T133; páginas de 4 KiB no hex do T130) — desvio do item "thresholds em configuração" do Princípio III mantido por paridade e registrado no PR de cada tarefa; profiles intactos. Fronteira *estado de workspace* × *configuração* em [data-model.md](data-model.md) §WorkspaceState — citar nos PRs que persistirem preferências. | ✅ PASS (com desvio justificado) |
| **IV. Integridade Forense e Determinismo** | Layout persiste fora do caso (R5 — melhora o status quo em mídia somente leitura); charsets explícitos; exportações determinísticas (FR-015; comparação RCP × Swing no T152); conteúdo de evidência no `Browser` sem acesso à rede (CSP + veto de navegação, T128 — o `SecurityManager` do legado não alcança motores nativos). **Pendências**: escritas no caso (decisão I1 — schema do `sleuth.db` e senhas de imagem de casos pré-merge, store do Neo4j); log da UI sem configuração (C5 → T149) e `printStackTrace` no `EarlyStartup` (C4 → T148). | ⚠️ PASS condicionado (T148, T149 e decisão I1) |
| **V. Concorrência e Isolamento** | Modelo de workers do engine intocado. Launcher equinox é o processo isolado da UI (R9). Disciplina de thread única SWT (`Display.asyncExec`) substitui a regra da EDT; sem EDT nem JavaFX na UI depois da migração (FR-031; `-Djava.awt.headless=true`, T145); jobs longos via Jobs API do e4 fora da UI thread; o `Browser` (WebView2/WebKitGTK) roda o motor web em processos próprios do SO. **Isolamento reduzido registrado** (C11): o parsing sob demanda roda no processo da UI mesmo com `enableExternalParsing = true` (T116, como o Swing mesclado — `UICaseDataLoader.java:120-124`); aceitável porque a UI de análise é ela própria um processo isolado (uma falha de parser encerra a sessão, não o processamento) e o padrão não usa fork. | ✅ PASS |
| **Build/Distribuição** | Java 21 mantido; CI dedicado `.github/workflows/rcp.yml` (R13; ganha o WebKitGTK no T128 — regra "dependência nativa nova no mesmo PR"); versão única `4.4.0-SNAPSHOT` **espelhada** no reactor (o `iped-rcp/pom.xml` não tem `<parent>`; o `RcpReactorLockstepTest` falha o build se a versão, o `sleuthkit.version` ou o `mvn-repo` divergirem do `pom.xml` raiz — ver Complexity Tracking); **checagem de licenças**: toda dependência redistribuída (`lib/`, `plugins/`, `ui/plugins` e o `Bundle-ClassPath` do `iped.rcp.libs`) registrada em `ThirdParty.txt` com texto em `licenses/` (constituição §Build/Distribuição) — entradas do merge e do produto aplicadas em 2026-11-30 (C2/C3), textos que faltam no T159 (pré-requisito do T058) e guarda automática no T161 (pré-requisito do T059); dependência nova da reescrita só com entrada no mesmo PR (pdf.js no DS-01(a), Leaflet no DS-06(a), `bined-swt` se o spike S5 o escolher; binários da Microsoft nas opções (b)/(c) do DS-03). | ⚠️ PASS condicionado (textos de licença no T159, guarda no T161) |

**Re-check pós-Phase 1**: nenhuma decisão de design introduziu violação nova.
Os dois toques em núcleo permanecem os únicos e estão na tabela de
complexidade. ✅

**Re-check 2026-11-30** (decisão SWT/JFace-only + análise de 2026-11-29): a reescrita
vive em `iped-rcp/` (linha II, com o desvio do item "novo visualizador" registrado); os
limites do legado ficam como constantes (desvio registrado na linha III); o reactor
espelha a versão em vez de herdar (linha Build, Complexity Tracking), e a linha Build
fica condicionada aos textos de licença do T159 e à guarda do T161; o Princípio IV
fica condicionado a T148, T149 e à decisão I1; o isolamento reduzido do T116 está
registrado na linha V.

## Project Structure

### Documentation (this feature)

```text
specs/004-rcp-gui-migration/
├── plan.md              # Este arquivo
├── research.md          # Phase 0 (R1–R17)
├── data-model.md        # Phase 1 — entidades da camada de UI
├── quickstart.md        # Phase 1 — build, execução e validação
├── contracts/           # Phase 1 — contratos de interface
│   ├── ui-extension-api.contract.md
│   ├── case-launcher-packaging.contract.md
│   └── progress-ui-events.contract.md
├── parity-inventory.md  # Inventário SC-001 (criado no 1º milestone, congelado)
└── tasks.md             # Phase 2 (/speckit-tasks — não criado aqui)
```

### Source Code (repository root)

```text
iped-rcp/                                  # NOVO — reactor Tycho (perfil -P rcp)
├── pom.xml                                # parent Tycho; versão espelhada do raiz (RcpReactorLockstepTest; achado C6)
├── target-platform/
│   └── iped-rcp.target                    # Eclipse Platform + Nebula (p2, versionado)
├── bundles/
│   ├── iped.rcp.libs/                     # wrapper: iped-engine + deps (Bundle-ClassPath);
│   │                                      #   sem jars só-Swing depois do T144
│   ├── iped.rcp.sleuthkit/                # host do org.sleuthkit.datamodel (T091; R3)
│   ├── iped.rcp.api/                      # API de extensão PROVISÓRIA (serviços, tópicos)
│   ├── iped.rcp.core/                     # sessão de caso, serviços OSGi (Declarative Services), i18n; núcleos sem
│   │                                      #   toolkit de mapa/grafo/timeline; fronteira
│   │                                      #   headless iped.rcp.core.awt (FR-031)
│   ├── iped.rcp.app/                      # Application.e4xmi, lifecycle, temas, escala,
│   │                                      #   drop-ins, produto
│   ├── iped.rcp.views/                    # parts SWT: resultados, galeria, árvores,
│   │                                      #   metadados, filtros, busca, bookmarks
│   ├── iped.rcp.casecreation/             # feature 005: File ▸ New/Open/Recent Cases,
│   │                                      #   wizard, editor de perfis
│   ├── iped.rcp.viewers/                  # viewers de conteúdo SWT/JFace + infra do Browser
│   │                                      #   (hoje: hosts SWT_AWT, removidos no T143)
│   ├── iped.rcp.specialized/              # mapa (Browser), grafo e timeline (Canvas SWT, PRJ-1)
│   │                                      #   (hoje: parts bridgeadas)
│   └── iped.rcp.progress/                 # janela de progresso SWT standalone (R10; jar plano)
├── features/
│   └── iped.rcp.feature/
├── products/
│   └── iped.rcp.product/                  # .product + p2-director (win64 + linux64; macOS aarch64 = alvo de build, I9)
├── samples/
│   └── iped.rcp.sample.view/              # extensão de exemplo (US6/SC-007)
└── tests/
    ├── iped.rcp.tests.swtbot/             # fluxos P1/P2
    └── iped.rcp.tests.parity/             # harness headless de paridade

# Módulos existentes tocados (mínimo necessário — FR-028):
iped-engine/src/main/java/iped/engine/core/Manager.java   # prepareOutputFolder: copiar ui/
iped-app/src/main/java/iped/app/processing/Main.java      # progresso SWT no lugar do
                                           #   ProgressFrame + lançamento da análise
                                           #   (R10/R14); --nogui inalterado
iped-app/src/main/java/iped/app/bootstrap/Bootstrap.java   # diálogos de erro do
                                           #   inicializador em SWT; splash/StartUpControl
                                           #   aposentados no cut-over (T041/FR-027)
iped-app/pom.xml                           # integração do produto no release; remoção
                                           #   de iped-search-app.jar no cut-over;
                                           #   config launch4j do shim IPED-SearchApp.exe
                                           #   → exec do launcher equinox (T054)
# Spike T062 = GO sem mudança no engine (research R14); WAL segue só como plano B
iped-app/resources/localization/*.properties              # chaves novas da UI (R7)
.github/workflows/rcp.yml                  # CI dedicado do reactor RCP (T004; WebKitGTK no T128)
ThirdParty.txt, licenses/                  # Platform/Nebula + bundles não-EPL do produto e deps do merge (C2/C3; textos no T159, guarda no T161)
```

**Structure Decision**: módulo novo `iped-rcp/` isolado por perfil Maven,
consumindo o restante do projeto como binário. Até a Phase 8, os arquivos
existentes modificados são os listados acima e o legado da timeline tocado pela
costura `IpedChartsPanel.GUIHost` (T036, Phase 5); a Phase 9 (merge do upstream,
lacunas, UI somente SWT/JFace, cut-over e pós-cut-over) toca outros arquivos,
listados em cada tarefa de [tasks.md](tasks.md) §Phase 9 — entre eles o `pom.xml`
raiz, `CmdLineArgsImpl`, `ProgressUiChooser` e `HeadlessProgressTest` (T059) e,
pós-cut-over, a poda de `iped-app/{ui,graph,timelinegraph,metadata}` (T101/T103). A
reescrita SWT/JFace (T121–T146) cria pacotes novos nos bundles `iped.rcp.*` e não
modifica os módulos do upstream (FR-028/FR-031). `iped-app/ui`, `graph/` e
`timelinegraph/` permanecem no repositório até o cut-over (referência do inventário
de paridade e fonte das lógicas a portar). Proposta (decisões do usuário pendentes):
no release de cut-over saem `BootstrapUI`/`AppMain`/`iped-search-app.jar` (T059); com
a decisão SWT/JFace-only nenhum código da RCP usa `iped-app/{ui,graph,timelinegraph,metadata}`,
então a poda (T101 no release de cut-over, ou T103 depois) deixa só o fecho do
processamento; o DockingFrames segue dependência de `iped-viewers-api`/`iped-geo` do
upstream (proposta: sem divergência, T103) — ver Complexity Tracking.

## Complexity Tracking

> Toques em componentes núcleo exigidos pela constituição (Princípio II) — não
> são violações, mas modificações que demandam justificativa explícita em PR.

| Violation | Why Needed | Simpler Alternative Rejected Because |
|-----------|------------|-------------------------------------|
| `Manager.prepareOutputFolder` (engine, núcleo) passa a copiar `ui/` (produto RCP) para `<caso>/iped/` | Manter o modelo de caso autocontido (caso carrega a UI com que foi processado — Clarifications 003/004) | Copiar a UI por script externo pós-processamento quebraria a atomicidade do empacotamento do caso e o contrato do launcher na raiz do caso (`b8b15735a`) |
| Cut-over de distribuição (T059): `BootstrapUI`/`AppMain`/`lib/iped-search-app.jar`, `ProgressFrame` e splash Swing aposentados, `-P rcp` vira o build default e os consumidores não-UI do jar (`Bootstrap` no modo relatório, checagem do `--append` em `CmdLineArgsImpl`) passam a outro portador de classpath; poda de `iped-app/{ui,graph,timelinegraph,metadata}` ao fecho do processamento no release de cut-over (T101) ou depois (T103). **Proposta** — decisões do usuário pendentes: semântica do FR-023 (Clarification), nome do jar portador, fallback do progresso sem a janela SWT, poda no T101 ou no T103, destino do DockingFrames | FR-023 exige que a UI antiga deixe de ser distribuída e mantida no release de cut-over; até a reescrita SWT/JFace (T121–T146) as views bridgeadas dependem do singleton `App`, e depois dela o código Swing só serve à UI legada distribuída até o T059 | Manter as duas UIs indefinidamente dobraria o custo de manutenção e contraria a decisão de cut-over total registrada nas Clarifications; apagar a UI Swing antes do T059 quebraria a UI distribuída até o cut-over (FR-023) |
| Contrato público `ResultSetViewer` (`iped-viewers-api`, Princípio I): no cut-over, `conf/ResultSetViewersConf.xml` pode deixar de ser lido ou virar só chave das parts nativas (T111, decisão pendente); `setDockableContainer(DefaultSingleCDockable)` só muda se o usuário optar por divergir do upstream no DockingFrames (T103; proposta: não divergir) | `ResultSetViewer` é ponto de extensão de plugins (classes carregadas por nome do XML), e o contrato é Swing (`JPanel`, `JTable`, DockingFrames): sob o FR-031 a RCP não pode hospedar nenhuma classe configurada | Parar de ler o XML ou mudar a assinatura sem aviso violaria o Princípio I → o T111 decide entre (a′) e (b), com o nível de aviso de (b) na mesma decisão (ciclo de deprecação ou `ReleaseNotes.txt` + WARN, T060(a)); se o DockingFrames divergir, `setDockableContainer` fica `@Deprecated` por ≥ 1 release antes de sair |
| Reescrita SWT/JFace dos viewers e das views especializadas (FR-031; decisão do usuário de 2026-11-30): ~35–50 pessoas-semana nos viewers + mapa, grafo e timeline (~55–80 pessoas-semana no total, research R4) | O usuário vetou AWT/Swing/JavaFX na RCP; os componentes legados são Swing/JavaFX por construção (`AbstractViewer` é um `JPanel`; Kharon e JFreeChart desenham em Java2D; o mapa é um `WebView` JavaFX) e não podem ser hospedados | Hospedar via `SWT_AWT` (R4 original) — vetado; `FXCanvas` — JavaFX vetado; extrair a lógica sem toolkit para o engine/upstream — exigiria PRs no upstream (FR-028); custo aceito: porte manual das melhorias do upstream a cada re-baseline (livro-razão da research R4) |
| Reactor `iped-rcp` sem `<parent>`: versão do projeto, `sleuthkit.version` e URL do `mvn-repo` copiadas do `pom.xml` raiz (`iped-rcp/pom.xml:16-18,34,50-51`) | O reactor Tycho/p2 é buildável standalone e consome o resto do projeto como binário (R2); herdar do `iped-parent` arrastaria o build Maven inteiro para o reactor | Herdar por `<parent>`/`${revision}` — adiado até o T059 pôr o reactor no build default; controle: o `RcpReactorLockstepTest` falha o build em qualquer divergência dos três valores |
