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
shell e estruturas já nativos; viewers de conteúdo, mapa e timeline reescritos em
`iped-rcp/` — o bridge `SWT_AWT` usado até aqui é removido (research R4) —, com o
widget `Browser` do SWT para o conteúdo web e a lógica sem toolkit do upstream
reaproveitada por chamada, sem modificar os módulos do upstream (FR-028); o grafo sai
deste release (decisão do usuário DS-08, 2026-12-08) e volta como plugin opcional da
RCP. Decisões completas em [research.md](research.md).

## Technical Context

**Language/Version**: Java 21 LTS (Liberica Full 21 — JDK de build em
`H:\java\LibericaJDK-21-Full`; o JavaFX do JDK Full segue necessário ao build
raiz — também depois do cut-over, porque `iped-viewers-impl` e `iped-geo` o importam
e ficam intocados (FR-028) — e à UI Swing legada até o cut-over T059; a UI RCP não
usa JavaFX depois da migração SWT/JFace-only, FR-031)

**Primary Dependencies**: Eclipse Platform ≥ 4.32 (e4/SWT/JFace/OSGi, EPL-2.0),
Eclipse Tycho 4.x (build), Nebula Gallery (+ NatTable como fallback), widget `Browser`
do SWT (Edge/WebView2 no Windows, WebKitGTK 4.1 no Linux — pré-requisitos do sistema,
não redistribuídos, DS-03 (a)) para o conteúdo web, pdf.js 6.5.438 *legacy build*
(Apache-2.0; DS-01 (a)), Leaflet 1.9.4 e Leaflet.GridLayer.GoogleMutant 0.15.0
embutidos na página do mapa (DS-06(a)) e o runtime UNO do LibreOffice (jars 7.2.2 do
engine) para embutir a janela do LibreOffice na pré-visualização Office, sem o NOA
(DS-02 (a)) — decisões do usuário de 2026-12-08; stack atual do engine inalterada
(`iped-engine`, Lucene 9.2, Tika 2.4). DockingFrames, Kharon, JFreeChart, jcalendar, o
viewer do IcePDF e o DeltaHex Swing ficam só na UI Swing legada até o cut-over e saem
do produto RCP (T144), junto com o jar `classes` do `iped-app` (PRJ-2 (a)), o servidor
Neo4j e o cliente Bolt (DS-08; o `neo4j-graphdb-api` fica dormente enquanto o engine
instanciar o `GraphTask` na abertura do caso e sai com a feature 010 — alcance da
DS-08, variante A; a A+ da linha "DS-08 (jar da API)" do
[tasks.md](tasks.md), o engine pular a task que não carrega, não foi adotada pelo
usuário em 2026-12-08); as classes Swing/JavaFX dos módulos de que o engine depende
ficam embutidas e dormentes (INT-9 (a)); o Draw2D 3.16 (PRJ-1 (b)) fica para o plugin
opcional do grafo, fora da 004

**Storage**: Pasta do caso (índice Lucene + storages SQLite + bookmarks) — **somente
leitura** para evidência; artefatos do usuário nos formatos atuais (FR-004/005).
Layout de workspace em `~/.iped/ui-workspaces/<case-id>/`, por caso e, quando o mesmo
caso abre duas vezes, por instância (R5; DV-12 e U1 (i), decisão do usuário de
2026-12-22; T203); dados e cache do widget `Browser` (tiles do mapa e recursos do
Google; nenhum conteúdo de evidência) em `~/.iped/webview/`, fora do caso, com limpeza
opcional (DS-06(d), T208; no Linux, nas pastas XDG padrão do WebKitGTK, decisão do
usuário de 2026-12-08) — escritas que a UI atual também faz no caso, nomeadas no FR-004
(I1 e C5, decisão do usuário de 2026-12-22): o schema do `sleuth.db` e as senhas de
imagem de casos pré-merge e os caminhos de imagem que o engine reencontra sozinho
(engine do upstream), e o log da UI na pasta do caso (T149); o store do Neo4j sai com o
grafo da RCP (T206) e o `timecache` com a timeline SWT (T140, sem cache persistido —
DS-07(g)); escritas aprovadas pelo usuário (DS-11 (b) e CI-09 (a), 2026-12-08), como no
legado: o mapeamento de contêiner movido em `iped/data/newDataSourceLocations.txt`
(T125) e os caminhos novos da imagem do Sleuthkit movida no `sleuth.db` de um caso
gravável (T209)

**Testing**: JUnit 5 + Tycho-surefire (bundles); SWTBot (fluxos de UI; roda local
no Windows; no CI `.github/workflows/rcp.yml` roda só a variante sem caso, desde o T145 (2026-12-20), e o resto fica pulado — pernas
Linux/GTK no T154, numa fase Linux depois do lado Windows do porte e antes do gate T058, num host Linux real —
decisão do usuário de 2026-12-13); harness de paridade headless sobre a API do engine
(contagens de referência pelo caminho do engine, sem CSV capturado na UI Swing: I2,
decisão do usuário de 2026-12-22); varredura de bytecode de toolkit em todo build do
reactor (T121) e sonda de runtime no SWTBot com a JVM headless (T145) — FR-031;
inventário de paridade versionado (`parity-inventory.md`)

**Target Platform**: Windows x64 (`win32.win32.x86_64`, JRE embarcada) e Linux
x64 (`gtk.linux.x86_64`, Java do sistema) — macOS aarch64 é materializado como alvo de
build sem meta de paridade (I9, decisão do usuário de 2026-12-22); runtimes do
`Browser`: WebView2 Evergreen (Windows) e WebKitGTK 4.1 (Linux), pré-requisitos do
sistema que o release não redistribui (DS-03 (a)); LibreOffice para a pré-visualização
Office (Windows: o do `tools/libreoffice.zip` do release; Linux: o do sistema, em X11 ou
XWayland — DS-02 (a))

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

**Scale/Scope**: ~250 classes Swing em `iped-app/ui` + `timelinegraph/` (o `graph/`
não é portado: grafo fora deste release, DS-08) e os viewers de `iped-viewers` a
substituir por SWT/JFace (sem bridge); 31 requisitos funcionais (FR-001..FR-031); 6
user stories; 2 SOs (+ alvo de build macOS, I9); caso grande do SC-003 com ≥ 1 M itens,
a cópia descartável do caso criado em 2026-12-12 pelo File ▸ New Case do `rel-4` (A1,
decisão do usuário de 2026-12-22)

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Princípio | Avaliação | Resultado |
|---|---|---|
| **I. Estabilidade da API Pública** | Chaves Lucene (`BasicProps`/`IndexItem`), `AppAnalyzer` e formatos de bookmarks intocados (FR-004/005). `iped-api` recebeu só um acréscimo compatível — a constante `iped.localization.Messages.LOCALIZATION_DIR_PROP` (T065, justificada no PR; sem remoção nem renomeação). A API de extensão é **provisória** por decisão registrada (Clarifications) — só entra no regime do Princípio I quando declarada estável. **Ressalvas**: o tratamento do `conf/ResultSetViewersConf.xml` (contrato de plugins) segue a opção (a′) do T111 (decisão do usuário de 2026-12-22): o XML vira chave das parts nativas do mapa e da linha do tempo, e uma classe desconhecida ou de terceiro vai ao log (WARN), com o aviso no `ReleaseNotes.txt`; a (b), deixar de ler, não foi escolhida; com a decisão SWT/JFace-only a RCP não hospeda mais `ResultSetViewer` Swing, e o `setDockableContainer` só seria tocado se o usuário optar por divergir do upstream no DockingFrames (T103; proposta: não divergir) — ver Complexity Tracking. | ✅ PASS (com ressalvas) |
| **II. Extensão Modular** | A feature vive em módulos novos (`iped-rcp/*`), inclusive a reescrita SWT/JFace dos viewers e das views especializadas (FR-031), que reaproveita por chamada a lógica sem toolkit do upstream sem modificar `iped-viewers`, `iped-geo` nem as UIs de `iped-app` (FR-028). Toques fora da camada de apresentação, cada um justificado na própria tarefa e no PR: `Manager.prepareOutputFolder` (T053); aposentadoria de `BootstrapUI`/`AppMain` (T059); costura `IpedChartsPanel.GUIHost` no legado da timeline (T036, Phase 5; desfeita no T143 — DS-07(h)); hook `iped.neo4j.lib.dir` no `Neo4jChildLauncher` e no `LoadGraphDatabaseWorker` (T082; a metade do `LoadGraphDatabaseWorker`, arquivo do upstream, saiu no T206 com a `GraphPart`, decisão do usuário de 2026-12-08, e o override do `Neo4jChildLauncher`, arquivo do fork, fica, sem quem o defina na produção, como gancho dos testes do T210 e de IDE, decisão do usuário de 2026-12-13); `PythonParser.isImportFailure` (T090 — muda o processamento: script de `scripts/parsers` com `ImportError` é desligado em vez de abortar o `TikaConfig`); diálogo de erro do inicializador do processamento com chave de catálogo no lugar do `e.toString()` (`iped-app/src/main/java/iped/app/processing/Main.java:372-378`, T147); constante do T065 em `iped-api`. Aprovados pelo usuário em 2026-12-09 como exceções ao FR-028 (correções do processamento achadas no teste de bancada da UI RCP de 2026-12-08): o completamento das linhas curtas dos CSV do grafo no `GraphImportRunner` (T210), os arquivos vivos do cache do Chromium no `CacheIndexParser` (T211) e a limpeza dos digests da `HashTask` (T212), portados da feature 010, e a pasta temporária do processamento no Java 21 (`Bootstrap`, `LocalConfig` e as JVMs que o processamento lança, T213). Aprovado pelo usuário em 2026-12-13 como exceção ao FR-028 (defeito achado na etapa L1 das pernas Linux do T154): o `phone-region "auto"` num `locale` da JVM sem país, no `GraphConfiguration.decodePhoneRegion` do `iped-engine` (e no `LocaleConfig`, se o país do `locale` configurado sair de lá), T242. Aprovado pelo usuário em 2026-12-14 como exceção ao FR-028 e ao alcance da DS-08 (achado no precedente do upstream, o PR #3036): o envio de estatísticas de uso do Neo4j desligado no `iped-graph-server` — o `GraphDatabaseSettings.udc_enabled` em `false` no `GraphServer` e no `GraphPostImport` e o `org.neo4j:neo4j-udc` excluído do `org.neo4j:neo4j` no `pom.xml` do módulo —, T247. Aprovados pelo usuário em 2026-12-22 como exceções ao FR-028 (bloco B das decisões dessa data), sem mudar o formato dos casos: o padrão da conversão de PDF em imagem do OCR no `conf/OCRConfig.txt` (T205); no `iped-engine`, a espera do `SleuthkitClient` (T165), o cache das expressões regulares (T238), os bookmarks e o `Util.readObject` (T167, T179, T180, T181, T276 e T285), o primeiro documento de cada caso de um multicaso (T284), a expansão da visão de timeline (T249), o fuso da lista em CSV do relatório (T217) e os segmentos de uma imagem que mudou de lugar (T275); no `iped-app`, a janela de erro da partida do processamento (T166 e T178); e as linhas erradas dos catálogos do upstream (T182, T218, T251, T273 e T286). Nenhum toque opcional resta: o T120 ficou com a opção (a), que relança a UI sem mudar o engine (a (b), um reset no `Configuration`, não foi escolhida), e a T114, com a (a′) em 2026-12-12, que reaproveita o cliente do `iped-bfac` sem mudá-lo. A retirada do grafo não acrescenta toque no engine (alcance da DS-08, variante A, decidido pelo usuário em 2026-12-08: o `neo4j-graphdb-api` fica dormente no `iped.rcp.libs` até a feature 010; a A+ da linha "DS-08 (jar da API)", o `TaskInstallerConfig` pulando uma task que não carrega, não foi adotada na mesma data), e o DS-11, decidido pela opção (b), também não, nem o T209 (CI-09 (a)), que só chama APIs públicas do engine e do datamodel do Sleuthkit. Item "novo visualizador → novo `AbstractViewer` em `iped-viewers-impl`" do Princípio II: os viewers SWT da RCP (SPI interno `ContentViewer`, T126) portam os viewers existentes e não são visualizadores novos; como o `AbstractViewer` é um `JPanel`, que a RCP não hospeda (FR-031), um formato novo depois do cut-over precisa de viewer na RCP — desvio justificado, a registrar no PR do T126; emendar esse item da constituição é proposta, pendente de aprovação do usuário. Os de núcleo (Princípio II) estão no Complexity Tracking. | ✅ PASS (com justificativas) |
| **III. Configuração antes de Código** | Configuração por `conf/` e profiles (`AnalysisConfig`, `LocalConfig`, Configurables); escala e tema da UI são arquivos de preferência por usuário em `~/.iped` (`UiScale.txt`, o mesmo da UI Swing; `UiTheme.txt`, `hexviewer.properties` e `UiBrowserData.txt`, próprios da RCP — a UI Swing usa `theme.dat` e `iped.hvp`, este não lido, DS-09 (a); a pasta de dados do `Browser`, `~/.iped/webview/`, DS-06(d)), como no legado — não são `LocalConfig` (data-model §WorkspaceState); strings em `localization/` (R7; etapas do splash do T104 só com chaves nos 6 catálogos — C13); limites do legado preservados como constantes (ex.: 10.000 ocorrências no Texto, T129 — os cortes de 2M caracteres e 5.000 ocorrências da implementação bridgeada saem, C9; 10 MB do HTML no T133; páginas de 4 KiB no hex do T130) — desvio do item "thresholds em configuração" do Princípio III mantido por paridade e registrado no PR de cada tarefa; profiles intactos. Fronteira *estado de workspace* × *configuração* em [data-model.md](data-model.md) §WorkspaceState — citar nos PRs que persistirem preferências. | ✅ PASS (com desvio justificado) |
| **IV. Integridade Forense e Determinismo** | Layout persiste fora do caso (R5 — melhora o status quo em mídia somente leitura); charsets explícitos; exportações determinísticas (FR-015; comparação RCP × Swing no T152); conteúdo de evidência no `Browser` sem acesso à rede originado pela página (CSP por cabeçalho + veto de navegação apertado, T128 — o `SecurityManager` do legado não alcança motores nativos —, e, desde a decisão do usuário de 2026-12-14, um proxy morto nos `EdgeArgs` fixos do WebView2, porque o veto para a navegação, mas não a requisição dela: opção (c) da linha "T128 (rede do WebView2)", research R15.11; desde a decisão do usuário de 2026-12-16, com os hosts da Maps JavaScript API e dos tiles dela fora dele, na lista de desvio, para o modo Google do mapa — opção (b) da linha "T137 (rede do modo Google)", no código desde o passo "T137 (b)" (2026-12-18; `BrowserDataFolder.GOOGLE_MAPS_HOSTS`) —, e o resíduo de toda página alcançar esses hosts aceito pelo usuário como exceção datada do FR-011), entregue por servidor de loopback em `127.0.0.1`, com token e caminhos opacos, `no-store` e leitura só pelas APIs do engine (DS-04 (a)); o menu padrão e o DevTools mantidos nos viewers de evidência (DS-05 (b)) são ações explícitas do usuário, registradas no §18 do inventário (DV-86/DV-87; frente a elas, o critério do FR-011 vale para o que a página origina, com o DevTools fechado — opção (i) da linha "DS-05 (rede)", decidida pelo usuário em 2026-12-08, com a parte (2) da DV-87 aprovada); o mapeamento de contêiner movido do DS-11 (b) e os caminhos novos da imagem do Sleuthkit movida da CI-09 (a), no `sleuth.db`, são escritas do legado aprovadas pelo usuário em 2026-12-08 (T125, T209). As escritas no caso que a UI atual também faz estão nomeadas no FR-004 pela decisão do usuário de 2026-12-22 (I1): o schema do `sleuth.db` e as senhas de imagem de casos pré-merge, a relocalização automática dos caminhos da imagem no `sleuth.db`, a cada abertura em que um caminho gravado não existe, e o log da UI na pasta do caso (C5); o store do Neo4j saiu com o grafo da RCP (T206). **Pendências**: log da UI sem configuração (T149) e `printStackTrace` no `EarlyStartup` (C4 → T148). | ⚠️ PASS condicionado (T148 e T149) |
| **V. Concorrência e Isolamento** | Modelo de workers do engine intocado. Launcher equinox é o processo isolado da UI (R9). Disciplina de thread única SWT (`Display.asyncExec`) substitui a regra da EDT; sem EDT nem JavaFX na UI depois da migração (FR-031; `-Djava.awt.headless=true`, T145); jobs longos via Jobs API do e4 fora da UI thread; o `Browser` (WebView2/WebKitGTK) roda o motor web em processos próprios do SO. **Isolamento reduzido registrado** (C11): o parsing sob demanda roda no processo da UI mesmo com `enableExternalParsing = true` (T116, como o Swing mesclado — `UICaseDataLoader.java:120-124`); aceitável porque a UI de análise é ela própria um processo isolado (uma falha de parser encerra a sessão, não o processamento) e o padrão não usa fork. | ✅ PASS |
| **Build/Distribuição** | Java 21 mantido; CI dedicado `.github/workflows/rcp.yml` (R13; ganha o WebKitGTK no T128 — regra "dependência nativa nova no mesmo PR"); versão única `4.4.0-SNAPSHOT` **espelhada** no reactor (o `iped-rcp/pom.xml` não tem `<parent>`; o `RcpReactorLockstepTest` falha o build se a versão, o `sleuthkit.version` ou o `mvn-repo` divergirem do `pom.xml` raiz — ver Complexity Tracking); **checagem de licenças**: toda dependência redistribuída (`lib/`, `plugins/`, `ui/plugins` e o `Bundle-ClassPath` do `iped.rcp.libs`) registrada em `ThirdParty.txt` com texto em `licenses/` (constituição §Build/Distribuição) — entradas do merge e do produto aplicadas em 2026-11-30 (C2/C3), textos que faltam no T159 (pré-requisito do T058) e guarda automática no T161 (pré-requisito do T059); as lacunas anteriores ao merge ficam fora (DS-12 (b)): linha de base do T161 que só encolhe e lista no `ReleaseNotes.txt` (T060(a)), que cita também o ícone de telefone do grafo legado enquanto o código Swing do grafo viajar no release e as DLLs do GraphViz até o cut-over, que tira o `tools/graphviz` do release (aprovações do usuário de 2026-12-08); o produto RCP sai sem o servidor e o cliente do Neo4j e sem o Kharon (T144; o `neo4j-graphdb-api` fica dormente até a feature 010 — alcance da DS-08, variante A), com guarda própria (`RcpGraphFreeProductTest`, T206); dependência nova da reescrita só com entrada no mesmo PR (pdf.js, DS-01 (a), e Leaflet 1.9.4 e GoogleMutant 0.15.0, DS-06(a), decididos em 2026-12-08 — recursos embutidos em bundle, sob `vendor/`, conferidos pela guarda do T161 como `asset:` —; `bined-swt` descartado pelo spike S5; nenhum binário da Microsoft, DS-03 (a)). | ⚠️ PASS condicionado (textos de licença no T159, guarda no T161) |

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

**Re-check 2026-12-08** (decisões do usuário de 2026-12-08): nenhuma cria violação. A
retirada do grafo (DS-08) tira código e dependências da RCP. A costura do T082 no
`LoadGraphDatabaseWorker` (upstream) sai no T206, aprovada pelo usuário na mesma data,
e as costuras do fork no `timelinegraph` que só servem ao bridge saem no
T143 (DS-07(h)): as duas encolhem a divergência do FR-028. INT-9 (a) e PRJ-2 (a) não
mudam a linha II: o upstream fica intocado, e os ícones legados viram cópias na RCP,
no livro-razão da R4. O DS-11 (b) não toca o engine e aprova uma escrita do legado no
caso; a linha IV segue condicionada ao I1 nas demais. O DS-12 (b) mantém a linha Build
condicionada à guarda do T161, que passa a cobrir só dependência nova e os recursos
`vendor/`. O DS-02 (a) embute a janela de outro processo, sem classe AWT na UI
(FR-031). O alcance da DS-08 ficou na variante A: o processamento e o Neo4j que o
release distribui para ele não mudam na 004 (ficam com a feature 010), e o
`neo4j-graphdb-api` fica dormente no `iped.rcp.libs`; a A+ da linha
"DS-08 (jar da API)" do [tasks.md](tasks.md), que tocaria o `TaskInstallerConfig` do
engine, não foi adotada pelo usuário. As seis propostas que o registro dessas decisões
deixava pendentes, aprovadas pelo usuário na mesma data, também não criam violação: a
volta da costura do T082 encolhe a divergência do FR-028 (acima), o `tools/graphviz`
sai do release no cut-over por não ter consumidor, e o ícone de telefone do grafo
legado entra na lista das lacunas de licença do `ReleaseNotes.txt` (linha Build). As
cinco pendências que o usuário respondeu depois, na mesma data, também não criam
violação: o padrão da linha "DS-08 (jar da API)" não toca o engine; a opção (i) da
"DS-05 (rede)" delimita o critério do FR-011 (linha IV); a aprovação da DV-109 e da
DV-110 não muda linha; a opção (a) da "CI-09", que o T209 implementa estendendo o
T125 à imagem do Sleuthkit só com APIs públicas do engine, aprova mais uma escrita do
legado no caso, os caminhos da imagem no `sleuth.db` (linha IV, condicionada ao I1
nas demais); e a opção (a) da "DS-02 (Wayland)" muda só o `IPED-SearchApp.sh` do
caso, código do fork.

**Re-check 2026-12-09** (aprovação do usuário das correções do processamento achadas no
teste de bancada da UI RCP de 2026-12-08): as quatro ações aprovadas não criam violação.
As correções T210–T213 tocam o processamento fora da camada de apresentação — o
`GraphImportRunner` e a `HashTask` do `iped-engine`, o `CacheIndexParser` do
`iped-parsers` e o `Bootstrap` do `iped-app`, com o `LocalConfig` do engine e as JVMs
que o processamento lança —, como exceções ao FR-028 aprovadas pelo usuário (linha II,
com a justificativa no PR de cada tarefa); três são portes da feature 010, que leva o
completamento dos CSV ao plugin dela na mescla, e a pasta temporária vai depois também
para a 010. Pela linha I, nenhuma muda a API pública, as chaves do índice nem o formato
do caso. A `HashTask` deixa de dar hashes errados ao item que segue uma leitura que
falha, e os temporários do processamento voltam ao `indexTemp`, apagado no fim, como na
4.3.1 (linha IV); a espera dos jobs da `HashTask` e o estado de interrupção mantido
seguem o modelo de workers (linha V). O T214, sem código, confere tudo no release contra
a 4.3.1. São pré-requisitos do cut-over T059, não do gate T058.

**Re-check 2026-12-12** (decisões do usuário de 2026-12-12): nenhuma cria violação. A
opção (a′) do T114 porta o cliente BFAC para SWT/JFace dentro de `iped-rcp/` e
reaproveita por chamada, sem mudar, a camada de cliente do `iped-bfac` (linha II;
FR-028), com as classes Swing do módulo dormentes no `iped.rcp.libs` (FR-031,
INT-9 (a)); a (b′), que tocaria o `iped-bfac`, saiu dos toques opcionais da linha II. A
autorização de instalar no WSL o JDK 21, o WebKitGTK 4.1 e o LibreOffice para as pernas
Linux muda só o ambiente da verificação (T154), não o produto nem o que o release
redistribui (linha Build).

**Re-check 2026-12-13** (decisões do usuário de 2026-12-13): nenhuma cria violação. A
aprovação do T242 é uma exceção ao FR-028 no `iped-engine` (linha II, com a
justificativa no PR): o `GraphConfiguration.decodePhoneRegion` (e o `LocaleConfig`, se
o país do `locale` configurado sair de lá) passa a aceitar um `locale` da JVM sem país
— o país do `locale` do IPED e, sem ele, a região desconhecida `ZZ` com um aviso no log
—, sem mudar a API pública, as chaves do índice nem o formato do caso (linha I), e o
processamento e a abertura de caso nas duas UIs deixam de falhar num `locale` como o
`C.UTF-8` do WSL; é pré-requisito do gate T058, como os demais defeitos da etapa L1 das
pernas Linux. A opção (a) do item (5) do T206 encolhe a divergência menos do que a
aprovação de 2026-12-08 previa, sem violação: o `LoadGraphDatabaseWorker`, do upstream,
voltou ao texto do `master`, e o override `iped.neo4j.lib.dir` fica no
`Neo4jChildLauncher`, arquivo do fork (feature 003), sem quem o defina na produção,
como gancho dos testes do T210, que não mudam.

**Re-check 2026-12-13 (2)** (decisão do usuário, mais tarde na mesma data, sobre as
pernas Linux): nenhuma violação. As pernas Linux ficam para uma fase Linux, depois do
lado Windows do porte e antes do gate T058, num host Linux real que o usuário indica no
início dela, e não no WSL da máquina de desenvolvimento: muda só o momento e o ambiente
da verificação (T154), não o produto nem o que o release redistribui (linha Build). Os
defeitos que a etapa L2a achou no GTK antes da decisão (T244–T246) mudam só a tabela de
resultados da RCP e os testes, sem tocar módulo do upstream (linha II).

**Re-check 2026-12-14** (decisões do usuário de 2026-12-14): nenhuma cria violação. A
opção (c) da linha "T128 (rede do WebView2)" põe um proxy morto nos `EdgeArgs` fixos do
WebView2, no `BrowserDataFolder` do `iped.rcp.core`, sem tocar módulo do upstream (linha
II), e reforça a linha IV: o processo do navegador perde a rede, e as requisições que o
veto não segura (a de um `meta refresh`, a do `location` de um script da página, as
conexões especulativas e a do "Abrir link em nova janela" do menu) deixam de chegar a
ela, com a entrega por loopback direta; o mapa do T137 ganha a rede por uma exceção que
ele desenha e confere, e o FR-011 não muda. A aprovação do T247 é uma exceção ao FR-028
e ao alcance da DS-08 (linha II, com a justificativa no PR): o `GraphServer` e o
`GraphPostImport` do `iped-graph-server` desligam o envio de estatísticas de uso do
Neo4j, e o `pom.xml` do módulo exclui o `neo4j-udc`, sem mudar a API pública, as chaves
do índice nem o formato do caso (linha I); como as T210–T214, é pré-requisito do
cut-over T059, não do gate T058.

**Re-check 2026-12-16** (decisão do usuário de 2026-12-16, registrada em 2026-12-18):
não cria violação. A opção (b) da linha "T137 (rede do modo Google)" põe os hosts da
Maps JavaScript API e dos tiles dela na lista de desvio dos `EdgeArgs` fixos do
WebView2, no `BrowserDataFolder` do `iped.rcp.core`, sem tocar módulo do upstream (linha
II) nem acrescentar dependência ao release (linha Build). Na linha IV, o proxy morto
fica para todo o resto, sem PAC (o desvio implícito do loopback e do link-local segue
desligado), e o resíduo — toda página do `Browser`, a de evidência inclusive, alcança
esses hosts por navegação e por conexões especulativas, o tempo todo — foi aceito pelo
usuário como exceção datada do FR-011, sem divergência no inventário. A implementação é
o passo "T137 (b)" da onda 5 (plano do orquestrador, não decisão do usuário).

**Re-check 2026-12-22** (decisões do usuário de 2026-12-22, blocos A, B e C do pacote de
decisões): nenhuma cria violação. As correções do bloco B tocam o `iped-engine`, o
`iped-app` e os catálogos do upstream como exceções ao FR-028 (linha II, com a
justificativa no PR de cada tarefa), sem mudar a API pública, as chaves do índice, o
`AppAnalyzer` nem o formato dos casos e dos bookmarks (linha I). O bloco A fica em
`iped-rcp/`: o T120 relança a UI no caso novo em vez de mexer no `Configuration` do
engine, o que mantém uma sessão por processo (linha V); a área de workspace por caso e
por instância fica no `~/.iped`, fora do caso (linha IV); a regra da G10 e os fragmentos
de idioma do Eclipse Babel (T155) completam a R7 (linha III), e os fragmentos são
dependência nova, com entrada no `ThirdParty.txt` no mesmo PR (linha Build). O FR-004
nomeia as escritas que a UI atual também faz no caso, e a linha IV deixa de depender da
decisão I1. A INT-7 (a) delimita o FR-031 ao processo da UI de análise. As propostas
recusadas (T219, T236, T237, T248 e T250) fecharam sem código. A T205 e a T238 são
pré-requisitos do cut-over T059, e as demais aprovadas, do gate T058.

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
│   │                                      #   sem jars só-Swing nem o jar classes do iped-app depois do T144 (PRJ-2 (a));
│   │                                      #   dormentes: classes Swing/JavaFX dos módulos do engine (INT-9 (a))
│   │                                      #   e o neo4j-graphdb-api, até a feature 010 (DS-08)
│   ├── iped.rcp.sleuthkit/                # host do org.sleuthkit.datamodel (T091; R3)
│   ├── iped.rcp.api/                      # API de extensão PROVISÓRIA (serviços, tópicos)
│   ├── iped.rcp.core/                     # sessão de caso, serviços OSGi (Declarative Services), i18n; núcleos sem
│   │                                      #   toolkit de mapa e timeline; fronteira
│   │                                      #   headless iped.rcp.core.awt (FR-031)
│   ├── iped.rcp.app/                      # Application.e4xmi, lifecycle, temas, escala,
│   │                                      #   drop-ins, produto
│   ├── iped.rcp.views/                    # parts SWT: resultados, galeria, árvores,
│   │                                      #   metadados, filtros, busca, bookmarks
│   ├── iped.rcp.casecreation/             # feature 005: File ▸ New/Open/Recent Cases,
│   │                                      #   wizard, editor de perfis
│   ├── iped.rcp.viewers/                  # viewers de conteúdo SWT/JFace + infra do Browser
│   │                                      #   (os hosts SWT_AWT saíram no T143)
│   ├── iped.rcp.specialized/              # mapa (Browser) e timeline (Canvas SWT próprio, R16);
│   │                                      #   grafo fora deste release (DS-08): plugin opcional
│   │                                      #   futuro com Draw2D (PRJ-1 (b))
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
costura `IpedChartsPanel.GUIHost` (T036, Phase 5), que o T143 desfez em 2026-12-22 com as demais
costuras e correções do fork que só existem para o bridge (DS-07(h), decisão do
usuário de 2026-12-08: ficam no `timelinegraph` só a espera guardada e a população
síncrona dos nomes de evento, T076/T077, e as mudanças da migração Java 21); a Phase 9
(merge do upstream, lacunas, UI somente SWT/JFace, cut-over e pós-cut-over) toca
outros arquivos, listados em cada tarefa de [tasks.md](tasks.md) §Phase 9 — entre eles
o `pom.xml` raiz, `CmdLineArgsImpl`, `ProgressUiChooser` e `HeadlessProgressTest`
(T059) e, pós-cut-over, a poda de `iped-app/{ui,graph,timelinegraph,metadata}`
(T101/T103). A reescrita SWT/JFace (T121–T146) cria pacotes novos nos bundles
`iped.rcp.*` e não modifica os módulos do upstream (FR-028/FR-031). `iped-app/ui`,
`graph/` e `timelinegraph/` permanecem no repositório até o cut-over (referência do
inventário de paridade e fonte das lógicas a portar). Proposta (decisões do usuário
pendentes): no release de cut-over saem `BootstrapUI`/`AppMain`/`iped-search-app.jar`
(T059); com a decisão SWT/JFace-only nenhum código da RCP usa
`iped-app/{ui,graph,timelinegraph,metadata}`, então a poda (T101 no release de
cut-over, ou T103 depois) deixa só o fecho do processamento; o DockingFrames segue
dependência de `iped-viewers-api`/`iped-geo` do upstream (proposta: sem divergência,
T103) — ver Complexity Tracking. Decidido pelo usuário em 2026-12-08: o `tools/graphviz`
(execution `unpack-graphviz` do `iped-app/pom.xml`), que só o grafo da UI Swing usa, sai
do release no cut-over (T059).

## Complexity Tracking

> Toques em componentes núcleo exigidos pela constituição (Princípio II) — não
> são violações, mas modificações que demandam justificativa explícita em PR.

| Violation | Why Needed | Simpler Alternative Rejected Because |
|-----------|------------|-------------------------------------|
| `Manager.prepareOutputFolder` (engine, núcleo) passa a copiar `ui/` (produto RCP) para `<caso>/iped/` | Manter o modelo de caso autocontido (caso carrega a UI com que foi processado — Clarifications 003/004) | Copiar a UI por script externo pós-processamento quebraria a atomicidade do empacotamento do caso e o contrato do launcher na raiz do caso (`b8b15735a`) |
| Cut-over de distribuição (T059): `BootstrapUI`/`AppMain`/`lib/iped-search-app.jar`, `ProgressFrame` e splash Swing aposentados, `-P rcp` vira o build default e os consumidores não-UI do jar (`Bootstrap` no modo relatório, checagem do `--append` em `CmdLineArgsImpl`) passam a outro portador de classpath; poda de `iped-app/{ui,graph,timelinegraph,metadata}` ao fecho do processamento no release de cut-over (T101) ou depois (T103). **Proposta** — decisões do usuário pendentes: semântica do FR-023 (Clarification), nome do jar portador, fallback do progresso sem a janela SWT, poda no T101 ou no T103, destino do DockingFrames | FR-023 exige que a UI antiga deixe de ser distribuída e mantida no release de cut-over; até a reescrita SWT/JFace (T121–T146) as views bridgeadas dependem do singleton `App`, e depois dela o código Swing só serve à UI legada distribuída até o T059 | Manter as duas UIs indefinidamente dobraria o custo de manutenção e contraria a decisão de cut-over total registrada nas Clarifications; apagar a UI Swing antes do T059 quebraria a UI distribuída até o cut-over (FR-023) |
| Contrato público `ResultSetViewer` (`iped-viewers-api`, Princípio I): na RCP, o `conf/ResultSetViewersConf.xml` vira só chave das parts nativas do mapa e da linha do tempo (T111, opção (a′), decisão do usuário de 2026-12-22); `setDockableContainer(DefaultSingleCDockable)` só muda se o usuário optar por divergir do upstream no DockingFrames (T103; proposta: não divergir) | `ResultSetViewer` é ponto de extensão de plugins (classes carregadas por nome do XML), e o contrato é Swing (`JPanel`, `JTable`, DockingFrames): sob o FR-031 a RCP não pode hospedar nenhuma classe configurada | Parar de ler o XML ou mudar a assinatura sem aviso violaria o Princípio I → o T111 lê o arquivo, com WARN para a classe que a RCP não carrega e o aviso no `ReleaseNotes.txt` (T060(a)); se o DockingFrames divergir, `setDockableContainer` fica `@Deprecated` por ≥ 1 release antes de sair |
| Reescrita SWT/JFace dos viewers e das views especializadas (FR-031; decisão do usuário de 2026-11-30): ~35–50 pessoas-semana nos viewers + mapa e timeline (~47–70 pessoas-semana no total, research R4; o grafo, ~40–55 pessoas-dia, saiu deste release pela DS-08) | O usuário vetou AWT/Swing/JavaFX na RCP; os componentes legados são Swing/JavaFX por construção (`AbstractViewer` é um `JPanel`; o JFreeChart desenha em Java2D; o mapa é um `WebView` JavaFX) e não podem ser hospedados | Hospedar via `SWT_AWT` (R4 original) — vetado; `FXCanvas` — JavaFX vetado; extrair a lógica sem toolkit para o engine/upstream — exigiria PRs no upstream (FR-028); custo aceito: porte manual das melhorias do upstream a cada re-baseline (livro-razão da research R4) |
| Reactor `iped-rcp` sem `<parent>`: versão do projeto, `sleuthkit.version` e URL do `mvn-repo` copiadas do `pom.xml` raiz (`iped-rcp/pom.xml:16-18,34,50-51`) | O reactor Tycho/p2 é buildável standalone e consome o resto do projeto como binário (R2); herdar do `iped-parent` arrastaria o build Maven inteiro para o reactor | Herdar por `<parent>`/`${revision}` — adiado até o T059 pôr o reactor no build default; controle: o `RcpReactorLockstepTest` falha o build em qualquer divergência dos três valores |
