# Feature Specification: Migração da GUI do IPED para Eclipse RCP

**Feature Branch**: `004-rcp-gui-migration`

**Created**: 2026-06-10

**Status**: Draft

**Input**: User description: "Vamos migrar a GUI do IPED para Eclipse RCP."

## Visão geral

A interface de análise do IPED (SearchApp) é hoje uma aplicação desktop monolítica
construída sobre um toolkit de UI legado e um framework de docking de terceiros sem
evolução ativa. Esta feature migra a GUI de análise para a plataforma **Eclipse RCP**,
trocando a base de apresentação por um workbench maduro com gestão nativa de views
dockáveis, perspectivas e um modelo de componentes de primeira classe.

A migração é **preservadora de comportamento**: o objetivo é que o perito reencontre
na nova UI todas as funções de análise que usa hoje — busca, tabela de resultados,
galeria, árvores, facetas de metadados, viewers, mapa, timeline, bookmarks, filtros,
exportação e relatório — sem alteração de resultado forense; a análise de vínculos
(grafo) fica fora deste release por decisão do usuário e volta depois como plugin
opcional (Clarifications 2026-12-08). Nenhuma funcionalidade nova de análise faz
parte do escopo; o ganho está na plataforma (extensibilidade, manutenibilidade,
ergonomia de janelas).

A motivação é dupla (ver Clarifications): (1) **experiência nativa** — eliminar a
aparência "de aplicação Java" e adotar os widgets nativos do sistema operacional
hospedeiro, com janelas, menus, diálogos e controles com a cara do SO em cada
plataforma suportada; (2) **plataforma madura e modular** — apoiar a UI num
framework de bancada mantido ativamente, com modelo de partes, serviços de seleção
e comandos, assistentes (wizards) e modularidade com extensibilidade por plugins de
primeira classe. O pano de fundo é manutenibilidade de longo prazo: o IPED é um
software grande, cuja UI vem ficando difícil de manter sem um framework maduro como
base.

## Clarifications

### Session 2026-06-10

- Q: Qual a motivação primária da migração? → A: Experiência nativa do SO
  hospedeiro (widgets nativos, sair da "cara de Java") **e** aproveitamento pleno do
  framework da plataforma-alvo (modelo de partes, serviço de seleção, comandos,
  wizards, modularidade e extensibilidade via plugins/serviços declarativos), com
  manutenibilidade de longo prazo como pano de fundo. A extensibilidade por
  terceiros é importante, mas não o único driver.
- Q: Qual estratégia de entrega? → A: **Cut-over total** — a nova UI substitui a
  atual em um único release; paridade funcional completa é gate de liberação; a
  partir desse release a UI atual deixa de ser distribuída (precedente da migração
  Java 21). Casos antigos continuam abríveis pela UI embarcada neles (modelo de
  caso autocontido).
- Q: Quais superfícies gráficas entram no escopo? → A: **Todas** — UI de análise
  (SearchApp), janela de progresso do processamento, tela de abertura (splash) e
  diálogos do inicializador.
- Q: Contra qual estado da UI atual a paridade (SC-001) é medida no cut-over? → A:
  **Snapshot + re-baseline controlado** — inventário congelado no início da feature;
  em marcos definidos (ex.: a cada release do fork), mudanças relevantes da UI atual
  são triadas e incorporadas ao inventário de forma controlada.
- Q: Qual o status de estabilidade da API de extensão (FR-022) no cut-over? → A:
  **Provisória** — publicada como experimental (pode mudar sem ciclo de
  depreciação); declarada estável (e então sujeita ao Princípio I da constituição)
  apenas 1–2 releases após o cut-over, quando validada por extensões reais.
- Q: A migração é objetivo do fork ou contribuição ao upstream? → A: **Fork-only
  com divergência contida** — a nova UI é deste fork; mudanças fora da camada de
  apresentação (engine, parsers, lógica de viewers) devem ser minimizadas para
  manter viáveis os merges futuros do upstream nessas camadas. Contribuição
  upstream fica como possibilidade futura, sem ser requisito.
- Q: Como tratar o acesso concorrente de múltiplos peritos ao mesmo caso? → A:
  **Paridade com o comportamento atual** — múltiplas instâncias podem abrir o mesmo
  caso simultaneamente, com as mesmas semânticas e limitações de hoje (leitura
  concorrente; escrita de bookmarks com a mesma disciplina de lock). Sem garantias
  novas de colaboração.
- Q: O mecanismo de atualização/provisionamento de componentes da plataforma entra
  no escopo? → A: **Fora do escopo** — modelo de distribuição atual mantido
  (release = instalação nova; casos autocontidos imutáveis). Plugins de terceiros
  (US6) são instalados por drop-in manual. Auto-update pode virar feature futura.
- Q: Como fica o modo interativo (UI de análise aberta durante o processamento),
  dado que a nova arquitetura separa a UI de análise e o processamento em
  processos distintos? → A: **Modo quase-ao-vivo (cross-process)** — a UI de
  análise abre o caso em processamento em modo somente leitura sobre os dados já
  consolidados e se atualiza automaticamente a cada consolidação do processamento.
  **Divergência registrada** (re-baseline): itens ainda não consolidados deixam de
  ser visíveis em tempo real (na UI atual eram, por compartilharem o mesmo
  processo). A leitura concorrente não pode bloquear nem atrasar o processamento
  (FR-030); uma investigação técnica (spike) valida a contenção de I/O antes da
  implementação.

### Session 2026-11-30

- Q: A UI RCP pode continuar dependendo de AWT/Swing/JavaFX (bridge `SWT_AWT` da research R4 para os viewers de
  conteúdo, o mapa, o grafo e a timeline)? → A (decisão do usuário, literal): "Pode resolver aquilo que não precisa de
  decisão minha. Quero remover toda dependência de AWT / Swing do IPED RCP. Vamos utilizar somente SWT / JFace".
  Registrado como **FR-031**; ajustados FR-011, FR-012, FR-018, FR-025, FR-028 e SC-010. A research R4 ("os viewers não
  são reescritos nesta feature") fica superada e é reescrita; tarefas T121–T146 do [tasks.md](tasks.md).
- Interpretação aplicada (o usuário pode corrigir qualquer item): (1) proibido e permitido como no FR-031; (2) classes
  headless de valor/imagem (`java.awt.image`, `java.awt.geom`, `java.awt.Color`, `javax.imageio`, `javax.swing.KeyStroke`
  como valor de bookmark) só num pacote-fronteira documentado (`iped.rcp.core.awt`), com a meta de encolhê-lo, e a JVM da
  UI com `-Djava.awt.headless=true`; (3) verificação por varredura de bytecode dos bundles `iped.rcp.*` em todo build do
  reactor RCP e por sonda de runtime no SWTBot; (4) os módulos do upstream (`iped-viewers`, `iped-geo`, UIs de
  `iped-app`) não são modificados (FR-028): a lógica sem toolkit é reaproveitada por chamada e a presa a classes Swing é
  portada para `iped-rcp/`, com porte manual a cada re-baseline (livro-razão na research R4); (5) a migração é
  pré-requisito do gate T058 — o produto aprovado no gate já é o SWT/JFace-only; (6) a UI Swing legada (`BootstrapUI`)
  fica fora desta decisão e segue distribuída até o cut-over T059 (FR-023); o processamento por CLI não muda; (7) janelas
  AWT/Swing de JVMs que a UI de análise lança (processamento, relatório, CaffViewer) ficam fora do FR-031 — as do
  processamento seguem o FR-024 e o T059 (splash e `ProgressFrame`), e o aviso de memória baixa do processamento fica na
  linha PG-16 do inventário (**confirmada pelo usuário em 2026-12-22 — INT-7 (a); Session 2026-12-22**); (8) o
  conteúdo renderizado no widget `Browser` (páginas de evidência, página do mapa, visualizador de PDF) é conteúdo, não
  chrome: o FR-025 vale para janelas, menus, diálogos, seletores de arquivo e barras das parts (**confirmado pelo
  usuário em 2026-12-08 — INT-8 (a); Session 2026-12-08**); (9) o wrapper `iped.rcp.libs` continua embutindo as
  classes Swing/JavaFX dos módulos de que o engine depende (`iped-viewers-api`/`-impl`, `iped-engine/pom.xml:89,94`;
  `iped-utils`, `iped-geo`, `iped-bfac`), que a UI não carrega — garantido pela varredura e pela JVM headless —,
  porque tirá-las mudaria dependências do upstream (FR-028) (**confirmada pelo usuário em 2026-12-08 — INT-9 (a)**;
  Session 2026-12-08).
- Resolvido por esta decisão — achado I4 do `/speckit-analyze` de 2026-11-29 (FR-025/SC-010 × diálogos, menus e seletor
  de arquivos Swing abertos pelo grafo e pela timeline bridgeados): o FR-025 e o SC-010 cobrem também os diálogos, menus
  pop-up e seletores de arquivo abertos a partir dos viewers e das views especializadas; com o FR-031 todos passam a
  SWT/JFace, sem exceção para conteúdo hospedado.
- Superado por esta decisão — achado G12 (tema escuro do conteúdo bridgeado): o tema claro/escuro vale para o chrome dos
  viewers e para o conteúdo gerado pela aplicação, em SWT ou no `Browser` (HTML de metadados e de áudio, cabeçalhos de
  e-mail/MSG, páginas de Ajuda, elementos `.ipedtheme`, áreas de texto, hex, imagem, grafo e timeline, moldura do
  visualizador de PDF e a do mapa — escuro no tema escuro, DS-06(c), decidido pelo usuário em 2026-12-08); o conteúdo de
  evidência é renderizado como está, como na UI atual, que só tematiza os elementos `.ipedtheme` (`UiUtil.java:42-64`,
  `HtmlViewer.java:149`) — critério de aceite das tarefas de reescrita (linha AN-06 do inventário).
- Critérios objetivos (achado A6): o SC-008 recebe os limites que já estavam no T057 e o FR-003 é qualificado por SO; os
  números novos — amostra mínima de 20 reinícios no SC-005, contraste ≥ 4,5:1 no FR-018/US5-2 (só nas superfícies do
  FR-018) e fatores 100/150/200% no FR-019/US5-4 — eram propostas ajustáveis e foram **aprovados pelo usuário em
  2026-12-22** (linha A6; Session 2026-12-22). Dois monitores de escalas diferentes não viram MUST: no SWT 4.32 a
  re-escala por monitor em runtime só existe atrás da property `swt.autoScale.updateOnRuntime`, desligada por padrão;
  o comportamento é registrado na inspeção AN-07 e comparado com o da UI Swing: só um comportamento pior que o dela
  vira divergência no §18 do inventário (linha A6, decidida pelo usuário em 2026-12-22).

### Session 2026-12-08

- Q: Como fica o PDF na UI só SWT/JFace (linha DS-01 de "Decisões pendentes do usuário" do [tasks.md](tasks.md))? → A
  (decisão do usuário, literal: `DS-01 - vamos de "a"`): pdf.js (*legacy build*, Apache-2.0) no `Browser`, servido pela
  entrega local, com o raster PDFBox da primeira página como modo degradado (sem `Browser`, ou quando o pdf.js não
  carrega no motor). FR-031 ajustado; research R15.8; T136; diferenças para o IcePDF na DV-82 do §18 do
  [inventário](parity-inventory.md), aprovada pelo usuário em 2026-12-22.
- Q: Como fica a pré-visualização Office sem o `NativeView` AWT do NOA (DS-02)? → A (literal: `DS-02 - vamos de "a"`): a
  janela do LibreOffice é embutida num `Composite` SWT pelo UNO (`createSystemChild`; Win32 e X11), sem NOA nem
  officebean; a conversão headless, proposta anterior, sai do plano. Numa sessão Wayland nativa a pré-visualização
  Office degrada (DV-83), e o processo do LibreOffice passa a ser gerido pela UI (DV-84), as duas aprovadas pelo
  usuário em 2026-12-22; exportar `GDK_BACKEND=x11` no shim Linux numa sessão Wayland com XWayland foi decidido pelo
  usuário em 2026-12-08 (opção (a) da linha "DS-02 (Wayland)", último item desta sessão). FR-031 e Assumptions
  ajustados; research R15.9; T095 e T144.
- Q: O release redistribui os runtimes do `Browser` (DS-03)? → A (literal: `DS-03 - vamos de opção "a"`): não. O
  WebView2 Evergreen (Windows) e o WebKitGTK 4.1 (Linux) são pré-requisitos documentados, e o release não traz binário
  da Microsoft além do `WebView2Loader.dll` do SWT. Sem eles, as superfícies web mostram o viewer degradado (texto,
  "abrir externamente" e um aviso localizado), e o PDF, o raster da primeira página (Assumptions, Out of Scope; DV-85,
  aprovada por esta decisão; T128).
- Q: Como o conteúdo local chega ao `Browser` (DS-04)? → A (literal: `DS-04 - vamos de opção "a"`): por um servidor HTTP
  de loopback no processo da UI (`127.0.0.1`, porta aleatória, token aleatório de 128 bits no caminho, só GET/HEAD,
  `Range`/206), com a CSP por cabeçalho (research R15.2; T128, T133–T136).
- Q: O menu de contexto padrão e o DevTools do Edge ficam nos viewers de evidência (DS-05)? → A (literal:
  `DS-05 - vamos de "b"`): ficam (Voltar/Avançar/Recarregar/Salvar como/Imprimir/Inspecionar e F12). O veto de navegação
  aceita só a URL que a aplicação definiu e os fragmentos do mesmo documento, para Voltar/Avançar não mostrarem a página
  de outro item fora da seleção. A página do mapa, que não é viewer de evidência, mantém a supressão (research R15.7 e
  R15.10; DV-86, aprovada por esta decisão; a parte (1) da DV-87 e a DV-99, aprovadas pelo usuário em 2026-12-22). As
  ações do menu que saem da CSP da página, frente ao FR-011, ficaram como limitação conhecida pela opção (i) da linha
  "DS-05 (rede)", decidida pelo usuário em 2026-12-08 (parte (2) da DV-87, aprovada; último item desta sessão).
- Q: Mapa (DS-06, T137)? → A (literal: `Mapa (137) - implementar suas propostas.`): (a) Leaflet 1.9.4 e GoogleMutant
  0.15.0 embutidos no produto RCP — o mapa abre sem rede, só sem os tiles; a Maps JavaScript API do Google segue no
  `maps.googleapis.com`; (b) scripts do Google só com uma fonte do Google; (c) mapa escuro no tema escuro (FR-018); (d)
  dados e cache do `Browser` em `~/.iped/webview/`, fora do caso, com limpeza opcional (T208); (e) os defeitos D-1..D-5,
  D-8 e D-9 do mapa legado corrigidos, não reproduzidos. O D-6 vai ao log, e o D-7 segue como endurecimento (DV-23,
  aprovada pelo usuário em 2026-12-22). Divergências DV-88..DV-98, aprovadas por esta decisão. Os dois detalhes que
  ficaram (imagens de satélite no tema escuro e pasta do `Browser` no Linux) foram aprovados pelo usuário em
  2026-12-08 (item da aprovação das propostas, no fim desta sessão).
- Q: Timeline (DS-07)? → A (literal: `DS-07 - pode implementas as suas propostas`): ficam corrigidos os defeitos de
  tempo, com `java.time` no fuso do gráfico (a); o "filtrar/destacar antes" deixa de cortar em 1970, e o rótulo passa ao
  ano civil (b); sai o bug de 12 h do diálogo (f); não há cache persistido, só em memória, e um cache fora do caso só
  entra se a medição do T056 mostrar lentidão (g; o limite, 110% do tempo da UI Swing, foi aprovado pelo usuário na
  mesma data — item da aprovação das propostas, no fim desta sessão) — DV-100..DV-103, aprovadas por esta decisão. (c)
  faixa visível, (d) janela de 1 dia, (e) alternância do marcar, (i) menus também no clique esquerdo, (j) legenda e (k)
  resíduo do T081 ficam como no Swing. (h) as costuras e correções do fork no `iped-app/timelinegraph` que só servem ao
  bridge saem com ele no T143. US3-AS3 qualificado; T140, T141, T143, T153 e T056.
- Q: Grafo (DS-08)? → A (literal:
  `DS-08 - quero retirar o suporte a grafo desse release, devido a incompatibilidade de licença do componente. Depois ele vai virar um plugin opcional RCP.`):
  a análise de vínculos (aba "Vínculos"/"Links") sai deste release e volta como plugin opcional da RCP, fora da 004,
  alinhada à feature 010. O FR-012 deixa o grafo de fora, e a UI de análise não tem a view, as ações, os diálogos nem o
  filtro de arestas (T206; T099, T113, T138 e T139 superados). As linhas GR-01..GR-18 ficam com a DV-104, aprovada por
  esta decisão; o US3-AS2 sai; as sub-decisões DS-08(a)–(h) passam ao plugin. O alcance da retirada está no item
  "Até onde vai a retirada do grafo" desta sessão.
- Q: Onde o Hex guarda as configurações (DS-09)? → A (literal: `DS-09 - "a"`): num arquivo novo, próprio da RCP,
  `~/.iped/hexviewer.properties`; o `iped.hvp` do legado não é importado (DV-105, aprovada por esta decisão; as cores do
  Hex que seguem o tema, DV-106, aprovada pelo usuário em 2026-12-22; T130).
- Q: Como é o visualizador de metadados do item (DS-10)? → A (literal: `DS-10 - "b"`): um `TableViewer` JFace por aba
  (Básicas, Avançadas, Metadados), não o `Browser` com o HTML legado. Critério de aceite: os mesmos campos, valores e
  formatação por aba do legado, com as abas à direita (a DV-21 fica sem objeto); o valor inteiro aparece num painel de
  detalhe e a cópia é por linha (DV-107 e DV-108, aprovadas pelo usuário em 2026-12-22; T131).
- Q: Contêiner de fonte de dados movido (DS-11)? → A (literal: `DS-11 - "b"`): ao abrir o caso, a UI confere as fontes,
  pergunta em SWT pelas ausentes e grava o mapeamento do engine no caso, como a UI atual
  (`iped/data/newDataSourceLocations.txt`). Essa escrita fica aprovada (FR-004), e o I1, decidido pelo usuário em
  2026-12-22 (Session 2026-12-22), trata das demais. Sem nova localização, o caso não abre (DV-109; o seletor em dois
  passos, DV-110; as duas aprovadas pelo usuário na mesma data, no último item desta sessão; T125). A imagem TSK
  movida, linha CI-09, ficou com a opção (a), decidida no mesmo item: a mesma pergunta, com os caminhos novos gravados
  no `sleuth.db` (T209).
- Q: Lacunas de licença anteriores ao merge (DS-12)? → A (literal: `DS-12 - "b"`): ficam fora desta feature — mplayer,
  python-jep-dlib, RegRipper, libfqlite, Bouncy Castle, Stanford CoreNLP, jars de `lib/` sem entrada e as DLLs de
  terceiros do GraphViz 2.38. A guarda do T161 pega só dependência nova, com linha de base que só encolhe, e o
  `ReleaseNotes.txt` cita as lacunas (T060(a); Out of Scope).
- Q: O conteúdo do `Browser` é conteúdo ou chrome no FR-025 (INT-8)? → A (literal: `INT-8 - vamos de "a"`): é conteúdo.
  As barras do pdf.js e do mapa ficam com a aparência da página, e os diálogos SWT/JFace abertos a partir delas seguem o
  FR-025 (item (8) da Session 2026-11-30 confirmado; FR-025; nota do §16 do inventário).
- Q: As classes Swing/JavaFX dos módulos de que o engine depende seguem no `iped.rcp.libs` (INT-9)? → A (literal:
  `INT-9 (T144) - "a"`): seguem, embutidas e dormentes — no máximo carregadas, nunca inicializadas nem instanciadas pela
  UI. A garantia é a varredura de bytecode (T121/T145) e a JVM headless (T145) (item (9) da Session 2026-11-30 e FR-031
  confirmados).
- Q: Com que biblioteca o grafo é desenhado (PRJ-1)? → A (literal: `PRJ1 - "b"`): com o Draw2D 3.16 (GEF Classic,
  EPL-2.0), que, pela DS-08, fica para o plugin opcional; a timeline segue em `Canvas` SWT próprio.
- Q: O `iped-app:classes` sai do `iped.rcp.libs` (PRJ-2)? → A (literal: `PRJ-2  (T144) - "a"`): sai no T144. Os ícones
  legados que a RCP lê são copiados para o `iped.rcp.core` (T207) e recopiados a cada redesenho do upstream (livro-razão
  da research R4).
- Q: Até onde vai a retirada do grafo (alcance da DS-08)? Só a UI RCP (A); a UI e mais um ajuste no engine, que tira da
  UI o jar da API do Neo4j (A+); ou o release inteiro sem o Neo4j, com a feature 010 (Neo4j como plugin opcional)
  trazida para a 004 antes do cut-over (C)? → A (decisão do usuário, literal:
  `Sim, pode tirar o grafo só do RCP e deixar o processamento como está na feature 010.`): variante A. Só a UI RCP perde
  o grafo — a aba Vínculos/Links e todas as ações dele (menus, menu de contexto, toolbar, atalhos e o filtro de arestas)
  — no T206. O processamento (`GraphTask`, `lib/neo4j/`, `iped-graph-server`) e os jars do Neo4j que o release distribui
  para ele ficam como estão; a feature 010 cuida deles. O cliente Bolt (`neo4j-java-driver`) e o Kharon saem do
  `iped.rcp.libs` na poda do T144. O `neo4j-graphdb-api` fica dormente no `iped.rcp.libs` enquanto o engine instanciar o
  `GraphTask` ao abrir o caso (`Configuration.java:216-220` instancia todas as tasks do `TaskInstaller.xml`, também na
  UI; o `GraphTask` passa um `DynLabel`, que implementa `org.neo4j.graphdb.Label`, a `NodeValues(Label, …)`, e o
  verificador de bytecode resolve o `Label` ao ligar o `GraphTask`), e sai com a 010. A variante C ficou fora pela
  resposta do usuário, e por ela não se emendam o FR-028 nem o item do Out of Scope das mudanças no pipeline de
  processamento; pela variante A, o Out of Scope ganha só o item da análise de vínculos. A variante A+ (o engine pular,
  com aviso no log, uma task que não carrega, para tirar o jar dormente já na 004) era a linha "DS-08 (jar da API)" do
  [tasks.md](tasks.md); o usuário ficou com o padrão na mesma data (último item desta sessão): o jar fica dormente até
  a 010, sem mudança no engine. Ressalva de 2026-12-14: o envio de estatísticas de uso do Neo4j no `iped-graph-server`
  é desligado na 004 (T247; Session 2026-12-14).
- Q: O registro destas decisões deixou pendentes seis propostas, perguntadas juntas
  ("Aprova as propostas (a) a (f) do item 6?"): (a) mapa escuro sem inverter as imagens de satélite; (b) no Linux,
  dados e cache do `Browser` nas pastas XDG padrão; (c) 110% do tempo da UI Swing como limite da primeira abertura da
  timeline sem cache persistido; (d) desfazer no T206 a costura do T082; (e) o ícone de telefone do grafo como as
  lacunas de licença anteriores ao merge; (f) o `tools/graphviz` fora do release no cut-over. → A (decisão do usuário,
  literal: `Sim, aprovo todas as propostas.`): (a) no tema escuro, as fontes de imagem de satélite, reconhecidas pela
  URL, ficam sem o filtro de inversão, com toolbar e fundo escuros (FR-018; T137; DV-90); (b) no Linux, dados e cache
  do `Browser` ficam nas pastas XDG padrão do WebKitGTK do programa (`$XDG_DATA_HOME/<programa>` e
  `$XDG_CACHE_HOME/<programa>`), que o SWT 3.126 não deixa trocar, documentadas e cobertas pela limpeza do T208 (T128;
  DV-91); (c) o limite do gate T056 para a primeira abertura da timeline sem cache persistido é 110% do tempo da UI
  Swing na primeira sessão dela, sem `timecache` (a regra do SC-003; item (7) do T056; DV-103); (d) o T206 desfaz o
  ajuste que o T082 fez só para a RCP achar o `lib/neo4j` — a propriedade `iped.neo4j.lib.dir` do `Neo4jChildLauncher`
  (engine) e o `ensureNeo4jLibDir` do `LoadGraphDatabaseWorker` (`iped-app`) —, com as linhas do `iped-app/CLAUDE.md`,
  do `iped-engine/CLAUDE.md` e do `iped-graph-server/CLAUDE.md` no mesmo PR; (e) o ícone de telefone do grafo legado
  (`PhoneNodeRenderer`, licença não conferida) fica como as lacunas de licença anteriores ao merge do DS-12 (b) —
  citado na lista do `ReleaseNotes.txt` (T060(a)), sem registro e fora da linha de base do T161, que só vê jars e BSNs
  do produto RCP — enquanto o código Swing do grafo (`iped/app/graph/**`) seguir no release (T159, T101); (f) o
  `tools/graphviz` sai do release no cut-over, porque só a UI Swing do grafo o usa (`GraphVizIpedResolver`,
  `GraphVizLayoutUniqueEdges`, `GraphToolBar` e `AppGraphAnalytics`): a execution `unpack-graphviz` e a entrada do
  Graphviz no `ThirdParty.txt` saem no PR do T059. As linhas "DS-06 (detalhes)" e "T159 (ícone)" saíram de
  "Decisões pendentes do usuário" do [tasks.md](tasks.md), e as linhas A6 e T059 ficaram só com o que segue pendente.
  A resposta não tratou da linha "DS-08 (jar da API)", das linhas "DS-05 (rede)", "DS-02 (Wayland)" e "CI-09" nem da
  recusa do DS-11 (DV-109 e DV-110), que o usuário respondeu no item seguinte. A proposta (d) foi **reduzida pelo
  usuário em 2026-12-13**: a propriedade `iped.neo4j.lib.dir` fica no `Neo4jChildLauncher`, como gancho dos testes do
  T210, e o T206 desfaz só o `ensureNeo4jLibDir` (Session 2026-12-13).
- Q: As cinco pendências que restavam — as linhas "DS-08 (jar da API)", "DS-05 (rede)", "CI-09" e "DS-02 (Wayland)"
  de "Decisões pendentes do usuário" do [tasks.md](tasks.md) e a recusa do DS-11 (DV-109 e DV-110) —, explicadas com
  uma recomendação cada: (1) o padrão da "DS-08 (jar da API)", (2) a opção (i) da "DS-05 (rede)", (3) aprovar a DV-109
  e a DV-110, (4) a opção (a) da "CI-09" e (5) a opção (a) da "DS-02 (Wayland)"? → A (decisão do usuário, literal:
  `Concordo com todas as suas recomendações.`): (1) o `neo4j-graphdb-api` fica dormente no `iped.rcp.libs` até a
  feature 010, porque o engine instancia o `GraphTask` ao abrir o caso; a A+ (o engine pular a task que não carrega)
  não foi adotada, e a 004 não muda o engine pelo grafo (FR-028; T144, T206). (2) O critério de zero requisições do
  FR-011 vale para o que a página do item origina, com o DevTools fechado; o "Salvar como" da página completa, os
  downloads do menu sobre link ou imagem de rede e o DevTools aberto (mapas de fonte) podem ir à rede, como limitação
  conhecida — parte (2) da DV-87, aprovada; a parte (1), o veto de navegação, foi aprovada pelo usuário em 2026-12-22,
  e a opção (ii), esconder o menu sobre link ou mídia de fora da origem própria, não foi adotada (FR-011; T128). (3) A
  DV-109 (sem nova localização do contêiner movido, o caso não abre) e a DV-110 (escolha em dois passos) ficam
  aprovadas (T125). (4) O T209 estende a conferência do T125 à imagem do Sleuthkit (E01, DD…): na falha "Image not
  found" da abertura, pergunta pelo resolvedor SWT do T125 e grava os caminhos novos no `sleuth.db` de um caso
  gravável, como a UI atual — mais uma escrita aprovada (FR-004) —; cancelada a pergunta, a recusa de hoje
  (`EVIDENCE_NOT_FOUND`); o comportamento em mídia somente leitura se decide no T209. (5) O `IPED-SearchApp.sh` do
  caso exporta `GDK_BACKEND=x11` quando há `WAYLAND_DISPLAY` e `DISPLAY` e o `GDK_BACKEND` não está definido: a UI
  roda no XWayland, como a UI Swing, e embute o LibreOffice; com escala fracionária o XWayland pode borrar a UI, e o
  `ui/iped-ui` aberto direto não passa pelo shim; a DV-83 (Wayland nativo) foi aprovada pelo usuário em 2026-12-22
  (T095). As quatro linhas saíram de "Decisões pendentes do usuário" do [tasks.md](tasks.md).

### Session 2026-12-09

- Q: O teste de bancada da UI RCP de 2026-12-08 — um caso da imagem de referência criado pelo File ▸ New Case de uma
  instalação limpa do release `rel-3` e comparado com a linha de base 4.3.1 (relatório em
  `F:\agent-generated-iped-case-for-bench\test_iped_rcp_rel3_20261208-2059\bench-comparison\RELATORIO.md`) — foi
  reprovado: o `neo4j-admin` 5.26 recusou as linhas de CSV do grafo mais curtas que o cabeçalho, que o Neo4j 4.4
  aceitava, e o caso ficou sem o banco do grafo; faltam no 004 duas correções do processamento da feature 010 (o cache
  do Chromium e os digests da `HashTask`); e, no Java 21, os temporários do processamento vão para o `%TEMP%`, e não
  para o `indexTemp`: lá, o Windows Defender bloqueou 113 deles, e 82 anexos perderam tamanho e hashes. A pergunta:
  "Aprova as quatro ações: trazer para o 004 as três correções do branch 010 (linhas do grafo, T088 e T093), corrigir
  no 004 a pasta temporária do Java 21, rodar depois um teste de bancada de controle e apagar a pasta parcial
  F:\agent-generated-iped-case-for-bench\test_iped_rcp_rel3_20261208-1956?" → A (decisão do usuário, literal, uma
  linha por ação: `1 - sim,` `2 - sim,` `3 - sim,` `4 - sim.`): (1) as três correções do branch
  `010-neo4j-optional-plugin` vêm para o 004 — o completamento das linhas curtas dos CSV antes da importação do grafo
  no `GraphImportRunner` (`841f52128` e `0f0afd1d9`; T210), os arquivos vivos do cache do Chromium antes dos homônimos
  apagados (`a5c724030`, o T088 do 010; T211) e os digests da `HashTask` zerados depois de uma leitura que falha ou é
  interrompida (`3cce9520c`, o T093 do 010; T212); (2) a JVM de processamento sobe com a pasta temporária da execução
  no `indexTemp` já definida pelo `Bootstrap` (T213; research R18); (3) um teste de bancada de controle roda depois
  deles, sobre o release da integração da onda 4, com a máquina ociosa (T214); (4) a pasta parcial, da primeira
  tentativa, foi apagada. As mudanças no `iped-engine`, no `iped-parsers` e no `iped-app` são exceções ao FR-028
  (emendado), e o item do Out of Scope das mudanças no pipeline de processamento passa a ressalvá-las; não têm linha
  no inventário: mudam o processamento, não a UI de análise. As tarefas T210–T214 são pré-requisitos do cut-over T059,
  não do gate T058. A correção da pasta temporária vai depois também para a feature 010 (explicação que acompanhou a
  pergunta: "depois vai para o 010"), e, na mescla da 010, o completamento das linhas do plugin dela prevalece sobre o
  porte do T210.

### Session 2026-12-12

- Q: Duas perguntas feitas juntas: "Você autoriza instalar no WSL o JDK 21, o WebKitGTK 4.1 e o LibreOffice para rodar
  as pernas Linux? E aprova portar o cliente BFAC para a RCP em SWT, reusando o cliente do iped-bfac?" → A (decisão do
  usuário, literal: `Sim, autorizo.`): (1) as pernas Linux da verificação (T154 e as que as tarefas mandaram para ele)
  rodam no WSL da máquina de desenvolvimento (WSL 2.7.14, WSLg 1.0.73, distribuição Ubuntu-26.04), com o JDK 21, o
  WebKitGTK 4.1 e o LibreOffice instalados nele — os pré-requisitos Linux das Assumptions —, depois de um passo de
  preparação do ambiente; a autorização cobre só esses três pacotes, e outro pacote pede nova autorização do usuário
  (desde a decisão do usuário da Session 2026-12-13, abaixo, as pernas Linux rodam num host Linux real, e não nesse WSL);
  (2) a linha "T114" de "Decisões pendentes do usuário" do [tasks.md](tasks.md) (cliente BFAC, reformulada em
  2026-11-30) fica com a opção (a′): o diálogo do cliente BFAC (EX-05 do [inventário](parity-inventory.md)) é portado
  para SWT/JFace, reaproveitando sem mudança a camada de cliente do `iped-bfac` (`BfacApiClient` e DTOs, `BfacConfig`,
  `FileUploadTask`, `FileUploadResult`, `Messages`), com o envio num Job no lugar do `SubmissionWorker` e a
  confirmação de saída com upload em andamento; saem a (b′) (TLS verificado no fork) e a (c) (não oferecer o cliente,
  com divergência). O `iped-bfac` não muda (FR-028) e fica no wrapper `iped.rcp.libs`, com as classes Swing dele
  embutidas e dormentes (FR-031, INT-9 (a)); como na UI Swing, o cliente aceita qualquer certificado TLS e, carregado,
  faz todo `java.net.http.HttpClient` da JVM da UI deixar de conferir o nome do servidor (achado U2 do T114). Sem
  divergência nova: a EX-05 segue `pendente` até o porte.
- Q: segunda pergunta das pernas Linux, mais tarde na mesma data (o resto da preparação do WSL) → A (decisão do
  usuário, literal: `Sim, autorizo.`): além dos três pacotes da pergunta anterior, as pernas Linux do T154 usam no WSL
  o Liberica Full JDK 21 (tarball, sem apt), o Sleuthkit 4.15.0 do IPED compilado do fonte com as ferramentas de build
  e o jar dele no Maven do WSL só para os testes, os pacotes xvfb, metacity, x11-apps, xdotool, wmctrl, imagemagick,
  fonts-liberation2, fonts-crosextra-carlito, fonts-crosextra-caladea, sqlite3, unzip e zip, e cerca de 40 GB do disco
  do WSL, com duas cópias Linux dos casos de teste e a imagem E01 deles ligada ao `E:` por atalho, sem cópia; outro
  pacote ou mudança no sistema do WSL segue pedindo autorização do usuário (nota **Andamento (2026-12-12/13)** no T154
  do [tasks.md](tasks.md)); desde a decisão do usuário da Session 2026-12-13, abaixo, nenhuma perna Linux roda nesse
  ambiente, que fica como está até o usuário decidir.

### Session 2026-12-13

- Q: Duas perguntas feitas juntas, no fim de uma mensagem de andamento: "1. F1 (proposta T242): quando o idioma da JVM
  não tem país, como no padrão do WSL (`C.UTF-8`), nenhum processamento roda e o primeiro caso aberto em cada processo
  da UI dá erro. Aprova a correção no `iped-engine`, como exceção ao FR-028? Pela correção, o `phone-region "auto"`
  passa a usar o país do idioma do IPED e, sem ele, `ZZ` com um aviso no log." e "2. Item (5) do T206: prefere (a)
  manter a propriedade `NEO4J_LIB_DIR_PROPERTY` como gancho dos testes do T210 e ajustar o aceite do T206, que é a
  minha recomendação; ou (b) autorizar mudar os testes `GraphImportRunnerTest` e `GraphImportRunnerIntegrationTest` no
  `iped-engine` e depois remover a propriedade?" → A (decisão do usuário, literal, uma linha por decisão, nesta ordem:
  `Sobre o o item (5) do T206, fico com sua recomendação:` e
  `Sobre o F1 (proposta T242), também aprovo sua recomendação.`): (1) a linha "T242" de "Decisões pendentes do
  usuário" do [tasks.md](tasks.md) fica com a opção (a), a proposta: com um `locale` da JVM sem país de duas letras, o
  `phone-region "auto"` do `conf/GraphConfig.json` usa o país do `locale` do IPED (o do `LocalConfig.txt`; o `pt-BR`
  dá `BR`) e, quando esse `locale` também não tem país (o `en` do release), registra um aviso no log e segue com a
  região desconhecida `ZZ` da libphonenumber, sem lançar; um país de duas letras na JVM segue como hoje. É uma exceção
  ao FR-028 (emendado) no `iped-engine`: mudam só o `GraphConfiguration.decodePhoneRegion`, o `LocaleConfig`, se o
  país do `locale` configurado sair de lá, e um teste unitário novo do módulo. O processamento pelo `iped.jar` e a
  abertura de caso nas duas UIs deixam de falhar num `locale` sem país, como o `C.UTF-8` do WSL; o formato do caso e o
  índice não mudam, e a correção não tem linha no [inventário](parity-inventory.md). O T242 passa a pré-requisito do
  gate T058, como os demais defeitos da etapa L1 das pernas Linux (T154). A opção previa também o PR ao upstream:
  mandá-lo fica a critério do usuário. (2) o item (5) do T206 fica com a opção (a), a recomendada: o
  `Neo4jChildLauncher` mantém a propriedade `NEO4J_LIB_DIR_PROPERTY` (`iped.neo4j.lib.dir`, do T082), que nenhum
  código de produção define, como gancho dos testes do T210 (`GraphImportRunnerTest` e
  `GraphImportRunnerIntegrationTest`, que não mudam) e de execuções no IDE; a opção (b), mudar esses dois testes e
  depois tirar a propriedade, ficou de fora. A proposta (d) da Session 2026-12-08 fica reduzida à volta do
  `LoadGraphDatabaseWorker` ao texto do `master`, já feita, e o aceite do T206 muda junto.
- Q: nenhuma pergunta foi feita — mais tarde na mesma data, enquanto a lane B da onda 5 rodava no Windows e a etapa
  L2a das pernas Linux do T154 (a descoberta do SWTBot no GTK) rodava no WSL da máquina de desenvolvimento, o usuário
  escreveu sobre a plataforma Linux das evidências (a linha "Plataforma Linux (T154)" de "Decisões pendentes do
  usuário" do [tasks.md](tasks.md)) e o momento das pernas Linux → A (decisão do usuário, literal, um parágrafo):
  `As  pernas do SWT no Linux estão demorando muito e consumindo muitos tokens. Vamos deixar a parte do Linux para depois e focar no Windows. Quando a portabilidade terminar no Windows passamos para o Linux (até porque a proposta do SWT seria não ter tanto atrito quando mudássemos de Sistema Operacional). Podemos continuar os workflows que estão rodando relacionados a perna Linux. Só não vamos abrir mais um relacionado ao Linux agora. Também estou preocupado com esse ambiente de teste de Linux q estamos utilizando (baseado em WSL). Acho q o melhor seria utilizar um host Linux real para isso.`
  (1) toda perna Linux — as do T154 e as que as tarefas mandam para ele, a metade Linux do T055 e do T061 e as pernas
  Linux da inspeção do T058 — espera uma fase Linux, que começa quando termina o lado Windows do porte (o resto da UI
  somente SWT/JFace, FR-031, e das lacunas de paridade no Windows, com as integrações das ondas dele) e vem antes do
  gate T058; até lá nenhuma etapa Linux roda, e as tarefas que só esperam a perna Linux ficam abertas ou parciais como
  estão; (2) a etapa L2a, lançada antes da decisão, pôde terminar ("Podemos continuar os workflows que estão rodando")
  e fica registrada como descoberta preliminar; nada mais roda no Linux agora; (3) a linha "Plataforma Linux (T154)"
  fica decidida sem as opções (a) e (b) dela: todas as pernas Linux (do T154, do T058, do T055 e do T061, inclusive a
  aparência nativa AN-01..AN-08, a escala WS-04 e os dois monitores AN-07 do [inventário](parity-inventory.md)) rodam
  num host Linux real, que o usuário indica quando a fase Linux começar, e não no WSL da máquina de desenvolvimento; o
  host, a distribuição dele e o acesso a ele ainda não estão decididos. Esse host é a plataforma Linux das evidências
  do SC-010 e da verificação. O plano do orquestrador para as pernas Linux já feitas no WSL (ficam registradas, e a
  fase Linux as reconfirma; não é decisão do usuário) está na nota de mesma data no T154 do [tasks.md](tasks.md).

### Session 2026-12-14

- Q: O spike S1 do T128 (lane B da onda 5, 2026-12-13/14) achou que, no WebView2, o veto de navegação para a
  navegação, mas não a requisição dela, e que o motor abre conexões especulativas: seguem saindo a requisição de um
  `meta refresh` (em todo viewer), a do `location`/`history` de um script da página (nos viewers com scripts de
  página), as conexões especulativas e a do "Abrir link em nova janela" do menu do motor — a linha "T128 (rede do
  WebView2)" de "Decisões pendentes do usuário" do [tasks.md](tasks.md), com as opções (a)–(d) e a (c) como proposta.
  A pergunta: "Aprova a opção (c) para o T128, cortando toda a rede do navegador embutido com um proxy morto e
  deixando para o T137 a exceção de rede do mapa?" → A (decisão do usuário, literal:
  `Sim, aprovo a opção c "proxy morto".`): (1) opção (c): um proxy morto nos `EdgeArgs` fixos do WebView2
  (`BrowserDataFolder.EDGE_ARGS`), com a entrega local por loopback (`127.0.0.1`) direta; o processo do navegador
  perde a rede, e essas requisições deixam de chegar a ela; (2) o mapa do T137 ganha a rede por uma exceção que o T137
  desenha e confere — um PAC fixo que só deixa passar os hosts do mapa, ou os tiles pela entrega local —, e o T137
  volta ao usuário se nenhuma das duas mantiver o mapa em paridade; (3) o FR-011 não é emendado, e nenhuma divergência
  entra no §18 do [inventário](parity-inventory.md): a opção (d), limitação conhecida com emenda do FR-011, não foi
  escolhida, nem a (a), o `sandbox` na CSP dos viewers sem script de página, nem a (b), o filtro
  `WebResourceRequested` do WebView2; a DS-05 (b) e a opção (i) da linha "DS-05 (rede)" (Session 2026-12-08) ficam
  como decididas, e onde o proxy morto mudar os fatos por trás delas o passo que o implementa confere e anota. A linha
  saiu de "Decisões pendentes do usuário"; a implementação, num passo próprio do T128, e a metade Linux (o WebKitGTK
  ignora os `EdgeArgs`) seguem o plano do orquestrador registrado no T128 do [tasks.md](tasks.md), que não é decisão
  do usuário.
- Q: mais tarde na mesma data, o usuário perguntou se o orquestrador tinha visto como o upstream bloqueou a rede do
  navegador embutido depois da migração para o Java 25, para reaproveitar a ideia; a resposta trouxe o precedente do
  PR #3036 do upstream (research R15.11) e, do mesmo PR, o envio de estatísticas de uso do Neo4j, que o upstream
  desligou e o `iped-graph-server` deste fork deixa ligado (o `neo4j-udc` 5.26.0 no `lib/neo4j/` e o
  `dbms.usage_report.enabled` no padrão, `true`; lido no código e nos jars, sem o tráfego observado), com a proposta
  de uma tarefa nova. A pergunta: "Aprova fazer a T247 na própria 004, desligando o envio de estatísticas de uso do
  Neo4j no `iped-graph-server` como exceção (na integração da onda 5, se aprovada antes dela; senão, na onda 6)? Ou
  prefere deixar para a feature 010?" → A (decisão do usuário, literal: `Sim, aprovo.`): (1) a correção é feita na 004
  (T247 do [tasks.md](tasks.md)), como exceção ao FR-028 (emendado) e ao alcance da DS-08 — pela variante A, o
  processamento (`GraphTask`, `lib/neo4j/`, `iped-graph-server`) e os jars do Neo4j que o release distribui para ele
  ficam como estão, com a feature 010 —, como as exceções T210–T214 da Session 2026-12-09: o `GraphServer` e o
  `GraphPostImport` desligam o `GraphDatabaseSettings.udc_enabled`, e o `pom.xml` do `iped-graph-server` exclui o
  `org.neo4j:neo4j-udc`; (2) aprovada antes da integração da onda 5, a T247 é feita nela (release `rel-5`), e não na
  onda 6; (3) a outra opção, deixar a correção para a feature 010, não foi escolhida, e a DS-08 fica, no resto, como
  decidida: o grafo ainda sai da RCP no T206, e nada mais do Neo4j do processamento muda na 004. O item do Out of
  Scope da análise de vínculos e o das mudanças no pipeline de processamento ganham a ressalva; a T247 é pré-requisito
  do cut-over T059, não do gate T058, e não tem linha no [inventário](parity-inventory.md): não muda a UI de análise.

### Session 2026-12-16

- Q: O passo T137 (2/2) da lane E da onda 5 (2026-12-15) deu a rede às fontes de modelo de URL do mapa SWT pela
  entrega local `MapTileServer` (a segunda das exceções da Session 2026-12-14) e devolveu ao usuário a rede do modo
  Google, porque nenhuma das duas exceções daquela decisão o mantém em paridade sem enfraquecer o proxy morto; a
  primeira parte da integração da onda 5 a registrou como a linha "T137 (rede do modo Google)" de "Decisões pendentes
  do usuário" do [tasks.md](tasks.md), com as opções (a) (a proposta: o modo Google sem rede, com um aviso na faixa de
  status do mapa e uma divergência aprovada pela decisão), (b) e (c) (um PAC fixo, não recomendada). A pergunta:
  "Aprova a opção (a) para o modo Google do mapa na RCP, sem rede e com um aviso na faixa do mapa? Ou prefere a (b),
  liberando os servidores do Google Maps para o navegador embutido?" → A (decisão do usuário, literal:
  `Vamos de opção b.`): (1) os hosts da Maps JavaScript API e dos tiles dela — a lista do upstream: `maps` e `fonts`
  de `googleapis.com` e `gstatic.com`; `khm`, `khms`, `mt` e `mts`, com dígitos opcionais, de `google.com` e
  `googleapis.com` — entram na lista de desvio (`--proxy-bypass-list`) dos `EdgeArgs` fixos
  (`BrowserDataFolder.EDGE_ARGS`), mantidos nela o `<-loopback>` e o `127.0.0.1`, e sem PAC, para o desvio implícito
  do loopback e do link-local seguir desligado; o proxy morto (`--proxy-server=http://127.0.0.1:0`) fica para todo o
  resto, e o modo Google do mapa (a Maps JavaScript API e o GoogleMutant embutido, com a CSP que a API documenta)
  ganha a rede; (2) o resíduo, aceito pelo usuário com essa escolha: toda página mostrada no `Browser`, a de evidência
  inclusive, pode alcançar esses hosts do Google por navegação e por conexões especulativas (a CSP não as cobre), o
  tempo todo — os `EdgeArgs` são os mesmos para toda UI e toda página, com o modo Google em uso ou não —, e uma página
  de evidência maliciosa poderia, por exemplo, sinalizar a um terceiro que foi aberta; e trocar de novo o `EDGE_ARGS`
  faz falhar a UI de um build anterior que divide a pasta de dados (o aviso enganoso dessa falha é o T262). As fontes
  de modelo de URL seguem pelo `MapTileServer`, e toda outra requisição de toda página segue para o proxy morto; (3)
  as opções (a) e (c) não foram escolhidas: nenhum aviso de modo Google sem rede nem divergência por ele no §18 do
  [inventário](parity-inventory.md), e nenhum PAC. O FR-011 ganha a exceção datada desse resíduo; a DS-05 (b) e a
  opção (i) da linha "DS-05 (rede)" (Session 2026-12-08) e a opção (c) da linha "T128 (rede do WebView2)" (Session
  2026-12-14) ficam como decididas. A linha saiu de "Decisões pendentes do usuário"; a implementação, num passo
  próprio, "T137 (b)", as conferências dele e a metade Linux (o WebKitGTK ignora os `EdgeArgs`) seguem o plano do
  orquestrador registrado no T137 do [tasks.md](tasks.md), que não é decisão do usuário.

### Session 2026-12-22

- Q: O orquestrador preparou, com a onda 6, um pacote com as decisões pendentes, cada uma com o que acontece hoje e a
  recomendação dele, em cinco blocos (A a E). A pergunta: "Posso seguir todas as minhas recomendações dos blocos A
  (comportamento da interface nova), B (correções no processamento, no engine e nos textos, em módulos que vêm do
  upstream) e C (critérios da validação final, que incluem criar em F: duas cópias descartáveis de caso, uma delas com
  cerca de 76 GB)?" → A (decisão do usuário, literal: `Sim, pode seguir todas as suas recomendações`): aprovadas todas
  as recomendações dos blocos A, B e C, listadas abaixo com a numeração do pacote; o texto de cada uma está no bloco
  de mesma data de "Decisões pendentes do usuário" do [tasks.md](tasks.md) e na linha da tarefa. A resposta não decide
  o bloco D (as linhas "T101/T103" e "T059", que podem esperar o T058), nem o bloco E (o que só o usuário fornece;
  entre outras, a linha "Faces (T173/T174)"), nem as demais divergências do §18 do [inventário](parity-inventory.md),
  que a tabela da (C4) levou ao usuário mais tarde, na mesma data (abaixo).
- Bloco A, o comportamento da UI de análise: (A1) com uma sessão já usada no processo, abrir outro caso relança a UI
  num processo novo, no caso novo, ao custo de alguns segundos (T120, opção (a)); (A2) a área de workspace, com o
  layout dos painéis, é por caso e, quando o mesmo caso abre duas vezes, por instância, e duas janelas, do mesmo caso
  ou de casos diferentes, abrem lado a lado (U1, opção (i), e DV-12; T055 e T203; FR-017); (A3) o Ctrl+C da tabela
  copia as linhas destacadas, e não uma célula só, sem travar a janela (DV-13; T184); (A4) "salvar/carregar layout de
  painéis" e "mudar disposição" não são portados, e o modo de triagem fica sem o leiaute vertical (DV-22; T153 e
  T191); (A5) a UI de análise sobe com um splash SWT, com a versão, a mensagem configurável e o andamento (T104;
  FR-027); (A6) o Ctrl+Q desfoca as imagens e o Ctrl+W as deixa em cinza, como na UI Swing, e o File ▸ Exit perde o
  Ctrl+Q (T105; FR-021); (A7) o `conf/ResultSetViewersConf.xml` mostra ou esconde as parts nativas do mapa e da
  timeline, e uma classe desconhecida vai ao log (T111, opção (a′); FR-012); (A8) o log da UI de análise fica na pasta
  do caso e, com o caso somente leitura, na pasta temporária (C5; T149; FR-004); (A9) os rótulos do JFace e do e4 vêm
  dos fragmentos de idioma do Eclipse Babel (G8, opção (a); T155; FR-020); (A10) uma chave nova só pode ficar em
  inglês num idioma em que a UI Swing também não tem o texto (G10; T157; FR-020); (A11) a UI abre no idioma do caso,
  como a UI Swing, e, com a (A1), um caso de outro idioma abre num processo novo, no idioma dele (T215, opção (a);
  FR-020); (A12) o que uma página de evidência pode chamar na UI só age durante um clique ou uma tecla de quem usa a
  página (T252, opção (a); FR-011); (A13) um documento Office com uma imagem num endereço de rede não carrega sozinho:
  a UI avisa antes e oferece o botão "abrir assim mesmo" (T274, opção (a); FR-011); (A14) as três esquisitices do menu
  de filtro por valor de uma célula são corrigidas na RCP, cada uma com a sua divergência, aprovada por esta decisão
  (T216, opção (a)); (A15) as janelas AWT/Swing das JVMs que a UI de análise lança ficam fora do FR-031, e o aviso de
  memória baixa do processamento é divergência justificada (INT-7, opção (a), e PG-16); (A16) a DV-118 fica aprovada
  (T204), a DV-101 fica como está (linha "T140 (depois de uma data)", opção (a)), e as JVMs filhas das UIs de análise
  seguem com a pasta temporária da JVM da UI (linha "T213 (alcance na UI)", opção (a); FR-028).
- Bloco B, as correções em módulos do upstream, exceções ao FR-028 (emendado) que não mudam o formato do caso nem o
  índice: (B1) o PDFBox passa a ser a biblioteca padrão da conversão de PDF em imagem para o OCR, e o IcePDF fica como
  opção, sem cópia corrigida nem troca de versão dele, com o viewer de PDF da UI Swing como está até o cut-over (T205,
  por uma recomendação nova, no lugar da opção (a) da linha); (B2) a espera pelo `SleuthkitServer` para quando o
  processo dele morre, com o erro no log e um limite de tentativas (T165, adiada pelo usuário em 2026-12-05); (B3) o
  cache das expressões regulares guarda só o autômato que a busca usa (T238); (B4) a janela de erro da partida do
  processamento vale também para um `Error` e para uma falha do `Bootstrap` (T166 e T178); (B5) depois de carregar um
  arquivo de bookmarks, as gravações vão sempre ao caso aberto (T179); (B6) três outros defeitos de bookmarks (T167,
  T180 e T181); (B7) o score e a memória da visão de timeline da tabela (T249); (B8) uma forma só de escrever o fuso
  na lista em CSV do relatório (T217); (B9) os textos errados dos catálogos (T182, T218, T251 e T273); (B10) só a
  lista completa dos segmentos de uma imagem que mudou de lugar é gravada (T275); (B11) o cache das uniões de
  bookmarks do `MultiBitmapBookmarks` ganha proteção contra a leitura por duas tarefas (T276). Recusadas pelo usuário,
  fecham sem código: (B12) a T219, a T237 e a T250 e (B13) a T236, que só afetam a UI Swing, que sai no cut-over; e
  (B14) a T248, cujo problema termina com a (A1).
- Bloco C, os critérios da validação final: (C1) o caso grande do SC-003 é uma cópia descartável do caso criado em
  2026-12-12 pelo File ▸ New Case do `rel-4`, e o original não é aberto (A1; T056); (C2) o soak e as medições rodam
  numa cópia descartável do caso de referência (T057); (C3) as contagens de baseline seguem pelo caminho do engine,
  sem a captura manual de um CSV na UI Swing (I2; T097; §17 do inventário e research R11); (C4) o usuário aprova cada
  divergência do §18 no T058, nenhuma dispensa um MUST sem emenda desta spec, e antes o orquestrador prepara uma
  tabela em linguagem simples, por tema, em que o usuário marca só o que recusa (aprovada na mesma data, abaixo; A2;
  SC-001); (C5) o FR-004 nomeia as escritas que a UI Swing também faz ao abrir um caso (I1; T125 e T209); (C6) valem
  os números da A6 — pelo menos 20 reinícios no SC-005, contraste de pelo menos 4,5:1 nas superfícies do FR-018 e
  escalas de 100%, 150% e 200% no FR-019 —, e o comportamento com dois monitores de escalas diferentes é registrado e
  comparado com o da UI Swing; (C7) ficam aprovados o re-baseline de 2026-11-29 (T090) e as linhas do Log de
  re-baseline de 2026-11-28 a 2026-12-16, e o merge do T090 é o último re-baseline antes do cut-over (LOG e I7;
  SC-001); (C8) o macOS aarch64 fica como alvo de build, sem meta de paridade (I9; T002); (C9) a imagem raw dividida
  do harness basta como evidência da imagem em vários segmentos, sem amostra E01 (T209).
- Q: Os desenhos da onda 7 acharam três defeitos fora do que o bloco B cobria, conferidos no código pelo orquestrador.
  A pergunta: "Posso incluir na onda 7 estas três correções em módulos do upstream: o item trocado com vários casos
  abertos, o comentário e a marca de relatório no bookmark errado, e as dez linhas de texto dos catálogos?" → A
  (decisão do usuário, literal: `Sim, pode incluir essas correções na onda 7.`): aprovadas as três, exceções ao FR-028
  como as do bloco B, sem mudar o formato do caso nem o índice: (B15) com vários casos abertos, o item de um caso é
  sempre lido no documento dele, também depois de uma atualização quase-ao-vivo de um caso anterior na lista (T284);
  (B16) o comentário e a marca de relatório de um bookmark que só existe em um dos casos não aparecem em outros
  bookmarks (T285); (B17) dez linhas quebradas dos catálogos de_DE e de categorias (T286).
- Q: Os smokes do release `rel-6` e a comparação dos catálogos acharam mais dois defeitos em módulos do upstream. A
  pergunta: "Posso incluir na onda 7 estas duas mudanças em módulos do projeto original: (1) corrigir em `iped-api` e
  `iped-utils` a leitura de pastas com espaço ou colchetes no nome, e fazer a mesma correção em outro módulo se o teste
  mostrar o mesmo erro; e (2) traduzir os seis textos acima?" → A (decisão do usuário, literal: `Sim, pode incluir.`):
  aprovadas as duas, exceções ao FR-028 como as do bloco B, sem mudar o formato do caso nem o índice: (B18) a UI nova
  abre casos também quando a pasta dela tem espaço, colchete ou outro caractere que não vale numa URI (T318); (B19) seis
  textos dos catálogos pt-BR que estavam em inglês (T319).
- Q: A tabela que a (C4) prometia, entregue pelo orquestrador mais tarde na mesma data: 113 divergências em linguagem
  simples (112 linhas do §18 do [inventário](parity-inventory.md) e a PG-08), em três partes: 16 que valem uma leitura
  com calma, 74 que ele recomenda aprovar e 23 que ele vai corrigir, porque a UI nova ficou pior. O pedido de
  resposta: "Uma frase basta, com os números do que você recusa. Por exemplo: "Aprovo todas, menos: 46, 50"" e "Se
  preferir que eu não corrija alguma da parte 3, escreva "Deixe como está: 58"." → A (decisão do usuário, literal:
  `Aprovo todas, pode seguir suas recomendações`): as 90 das duas primeiras partes ficam aprovadas como a tabela as
  descreve, e as 23 da terceira, na forma corrigida, que a onda 7 faz antes do gate T058; por isso o FR-007, o FR-008
  e o FR-016 não mudam. A DV-131 muda o cenário de aceite 3 da US3, e a DV-141, o caso de borda "Caso em mídia somente
  leitura". Seguem a aprovar, num complemento da tabela, as DV-28, DV-29, DV-53, DV-57, DV-80, DV-133, DV-134, DV-137
  e DV-138, o que a tabela não mostrou da DV-59, as linhas da onda 7 que nenhuma decisão aprovou e as já aprovadas
  cujo texto mudar; a inspeção do produto no T058 não muda (as linhas e as tarefas estão no bloco de mesma data de
  "Decisões pendentes do usuário" do [tasks.md](tasks.md)).
- Emendados por esta sessão: a US3, a US5, os casos de borda, o FR-004, o FR-011, o FR-012, o FR-017, o FR-018, o
  FR-019, o FR-020, o FR-028, o FR-031, o SC-001, o SC-003, o SC-005, o SC-008, a entidade "Layout de workspace", as
  Assumptions (plataformas e caso de referência) e o Out of Scope. As ações do orquestrador que seguem da resposta (a
  ordem das tarefas, as lanes e um commit próprio para cada correção num módulo do upstream) são plano dele, no
  [tasks.md](tasks.md), e não decisão do usuário.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Triage essencial em caso processado (Priority: P1)

Um perito abre um caso processado na nova UI de análise e executa o fluxo central de
triage: pesquisa por palavras-chave, ordena e percorre a tabela de resultados,
examina o conteúdo dos itens nos viewers, marca itens com bookmarks e exporta os
itens selecionados.

**Why this priority**: É o fluxo de trabalho diário e indispensável do perito. Sem
ele não existe UI de análise viável — é o MVP que prova a migração de ponta a ponta
(abrir caso → buscar → visualizar → marcar → exportar).

**Independent Test**: Abrir um caso de referência na nova UI e completar o fluxo
busca → ordenação → visualização → bookmark → exportação, comparando os resultados
(itens retornados, conteúdo exibido, arquivos exportados) com a UI atual sobre o
mesmo caso.

**Acceptance Scenarios**:

1. **Given** um caso processado pelo release corrente, **When** o perito o abre na
   nova UI, **Then** o caso carrega sem conversão nem reprocessamento e exibe a mesma
   contagem de itens da UI atual.
2. **Given** o caso aberto, **When** o perito executa uma pesquisa com a mesma
   sintaxe de consulta usada hoje, **Then** o conjunto de itens retornado é idêntico
   ao da UI atual para a mesma consulta.
3. **Given** um item selecionado na tabela de resultados, **When** o perito abre a
   aba de visualização, **Then** o conteúdo é renderizado nos mesmos formatos
   suportados hoje (texto, hex, imagem, áudio/vídeo, HTML, e-mail, documentos de
   escritório).
4. **Given** itens marcados com um bookmark criado na nova UI, **When** o caso é
   reaberto, **Then** o bookmark persiste com os mesmos itens e permanece legível
   pelas ferramentas atuais que consomem bookmarks do caso.
5. **Given** uma seleção de itens, **When** o perito aciona a exportação, **Then**
   os arquivos exportados são idênticos (conteúdo e estrutura) aos exportados pela
   UI atual.

---

### User Story 2 - Galeria, facetas e filtros avançados (Priority: P2)

O perito alterna para a galeria de imagens/vídeos, refina o conjunto de resultados
combinando filtros (categorias, bookmarks, valores de metadados, filtros salvos,
operadores E/OU/NÃO) e usa buscas por similaridade (imagens parecidas, faces,
documentos, duplicatas).

**Why this priority**: É o segundo pilar do trabalho de análise, decisivo em casos
com material visual massivo; depende do P1 mas multiplica a produtividade do perito.

**Independent Test**: Sobre o caso de referência, aplicar uma sequência definida de
filtros e similaridades na nova UI e na atual, comparando as contagens de itens
resultantes em cada passo.

**Acceptance Scenarios**:

1. **Given** o caso aberto, **When** o perito ativa a galeria, **Then** miniaturas de
   imagens e vídeos são exibidas e a navegação acompanha a rolagem sem travar a
   interface.
2. **Given** árvores de categorias e bookmarks visíveis, **When** o perito seleciona
   nós e combina com filtros de valores de metadados, **Then** a contagem de itens
   filtrados é igual à obtida na UI atual com a mesma combinação.
3. **Given** um item de imagem selecionado, **When** o perito aciona a busca por
   imagens similares (ou faces similares), **Then** o conjunto retornado é o mesmo da
   UI atual para o mesmo item e parâmetros.
4. **Given** um conjunto de filtros configurado, **When** o perito salva o filtro e
   reabre o caso, **Then** o filtro salvo está disponível e reproduz o mesmo
   resultado.

---

### User Story 3 - Views especializadas: mapa e timeline (Priority: P3)

O perito usa as views especializadas para análise contextual: itens
georreferenciados no mapa e linha do tempo de eventos. O grafo de comunicações entre
entidades saiu deste release (Clarifications 2026-12-08).

**Why this priority**: São diferenciais de análise importantes, porém usados em um
subconjunto dos casos; dependem do núcleo (P1/P2) estar estável.

**Independent Test**: Abrir o caso de referência (que contém itens com coordenadas e
eventos datados) e validar que cada view exibe os mesmos dados da UI atual.

**Acceptance Scenarios**:

1. **Given** itens com coordenadas geográficas, **When** o perito abre a view de
   mapa, **Then** os mesmos itens georreferenciados da UI atual são plotados e a
   seleção no mapa sincroniza com a tabela de resultados.
2. *(Retirado em 2026-12-08 — decisão do usuário DS-08: o grafo sai deste release e
   volta como plugin opcional da RCP; a numeração dos cenários fica, porque o
   inventário cita US3-AS1 e US3-AS3.)*
3. **Given** itens com eventos datados, **When** o perito abre a timeline, **Then**
   a distribuição temporal exibida corresponde à da UI atual num fuso de offset fixo
   (nos demais, à de um oráculo `java.time`, com as correções de tempo aprovadas
   pelo usuário em 2026-12-08, DS-07(a)), contando só os itens da tabela, com o texto da
   busca incluído, e com as datas antes de 1900 no ano verdadeiro (DV-131, aprovada pelo
   usuário em 2026-12-22), e o zoom/seleção de intervalo filtra a tabela de resultados.

---

### User Story 4 - Acompanhar o processamento de um caso (Priority: P4)

Um perito dispara o processamento de evidências e acompanha o andamento em janela
gráfica: progresso global e por evidência, contadores de itens processados e
encontrados, taxa de processamento, fase corrente, erros e alertas — com a mesma
informação disponível hoje.

**Why this priority**: Com o cut-over total e o escopo de todas as superfícies
gráficas, a janela de progresso também migra; é parte do fluxo diário de quem
processa casos e condição para aposentar a UI atual.

**Independent Test**: Processar uma evidência de referência acompanhando a nova
janela de progresso e comparar as informações exibidas (fases, contadores, taxa,
alertas) com a janela atual no mesmo processamento.

**Acceptance Scenarios**:

1. **Given** um processamento iniciado, **When** a janela de progresso abre,
   **Then** exibe progresso global, progresso por evidência e contadores
   equivalentes aos atuais (itens processados, encontrados, taxa, fase corrente).
2. **Given** erros não-fatais durante o processamento, **When** ocorrem, **Then**
   são apresentados na janela como hoje, sem interromper o processamento.
3. **Given** o modo sem interface gráfica, **When** o processamento roda, **Then**
   o progresso continua disponível em modo texto, como hoje.

---

### User Story 5 - Workspace pessoal: layout, temas, idioma e escala (Priority: P5)

O perito reorganiza as views da bancada de trabalho (arrastar, encaixar, maximizar,
fechar/reabrir), escolhe tema claro ou escuro, trabalha no seu idioma e em monitores
de alta resolução; ao reabrir a aplicação, encontra tudo como deixou.

**Why this priority**: Ergonomia e produtividade contínuas; não bloqueia a análise
em si, mas a persistência de layout e i18n são expectativas consolidadas dos
usuários atuais.

**Independent Test**: Reorganizar o layout, trocar tema e idioma, fechar e reabrir a
aplicação verificando a restauração fiel do estado.

**Acceptance Scenarios**:

1. **Given** um layout personalizado de views, **When** a aplicação é fechada e reaberta
   no mesmo caso, **Then** o layout é restaurado exatamente como deixado (o layout é de
   cada caso: FR-017).
2. **Given** o tema escuro selecionado, **When** o perito percorre todas as views,
   **Then** todos os componentes respeitam o tema com contraste legível (texto do chrome
   e do conteúdo gerado pela aplicação com contraste ≥ 4,5:1, WCAG 2.1 AA — A6, aprovado
   pelo usuário em 2026-12-22; o conteúdo de evidência é mostrado como está, FR-018).
3. **Given** um caso processado num dos idiomas suportados hoje (sem um caso, o sistema
   num deles), **When** a aplicação abre, **Then** todos os textos visíveis aparecem no
   idioma correspondente, com fallback para inglês onde faltar tradução.
4. **Given** um monitor de alta densidade (HiDPI), **When** a aplicação abre,
   **Then** textos, ícones e miniaturas escalam de forma legível conforme a
   configuração de escala (100%, 150% e 200% — A6, aprovado pelo usuário em 2026-12-22;
   dois monitores de escalas diferentes: registrado na inspeção AN-07 e comparado com a
   UI atual).

---

### User Story 6 - Extensão por terceiros sem fork (Priority: P6)

Uma equipe forense desenvolve uma view de análise adicional (por exemplo, um painel
específico da sua operação) como componente independente, instala-a sobre o produto
e a utiliza integrada à bancada — sem modificar nem recompilar o produto base.

**Why this priority**: É o benefício estratégico da plataforma-alvo; valida que a
migração entrega extensibilidade real, mas só faz sentido após o núcleo (P1–P3)
estar consolidado.

**Independent Test**: Desenvolver uma view de exemplo como componente separado,
instalá-la em uma distribuição limpa e verificar que ela aparece e funciona na
bancada sem alteração no produto base.

**Acceptance Scenarios**:

1. **Given** um componente de view de exemplo empacotado separadamente, **When** ele
   é instalado em uma distribuição do produto, **Then** a nova view fica disponível
   na bancada, com acesso aos itens do caso e à seleção corrente.
2. **Given** o componente removido, **When** a aplicação reabre, **Then** o produto
   volta ao estado original sem erros.

---

### Edge Cases

- Caso com dezenas de milhões de itens: a UI deve permanecer responsiva na abertura,
  rolagem da tabela e galeria (carregamento incremental), sem esgotar memória.
- Análise multi-caso (vários casos abertos como fonte única): contagens, filtros e
  bookmarks devem se comportar como na UI atual.
- Abertura de outro caso, pelo menu ou quase-ao-vivo, com uma sessão já usada no
  processo: a UI se relança no caso novo, num processo novo, ao custo de alguns
  segundos, e nada do primeiro caso (configuração, idioma, bancos) vale para o segundo
  (decisão do usuário de 2026-12-22, T120 (a); Clarifications 2026-12-22). O primeiro
  caso de uma UI que subiu sem caso também abre num processo novo, porque a área de
  workspace, o log e o idioma do caso são fixados quando o processo começa —
  consequência de engenharia das decisões A2, A8 e A11 da mesma data, e não outra
  decisão do usuário (T120).
- Duas janelas da UI ao mesmo tempo, do mesmo caso ou de casos diferentes: abrem lado a
  lado, cada uma com a sua área de workspace (decisão do usuário de 2026-12-22, U1 (i);
  FR-017).
- Caso em mídia somente leitura (DVD/pendrive protegido): a UI deve abrir o caso e
  degradar graciosamente as operações de escrita (bookmarks/layout), informando o
  usuário, salvo quando uma evidência do caso mudou de lugar: aí o caso não abre, e a
  mensagem pede uma cópia em pasta gravável ou a evidência no local original (DV-109 e
  DV-141, aprovadas pelo usuário em 2026-12-08 e em 2026-12-22).
- Estado de layout corrompido ou ausente: a aplicação deve abrir com o layout padrão
  em vez de falhar.
- Ferramentas externas de visualização indisponíveis na máquina: o viewer
  correspondente deve degradar graciosamente (mensagem clara), sem derrubar a
  aplicação.
- Estação sem acesso à internet (rede isolada, comum em laboratório forense): o mapa
  abre com os marcadores, a toolbar, a seleção e a exportação KML, só sem os tiles
  (Leaflet embutido, DS-06(a)); com uma fonte que não é do Google, a página do mapa
  não faz requisição ao Google nem a CDNs (DS-06(b)).
- Idioma do caso (sem um caso, do sistema) sem tradução disponível: fallback para
  inglês, sem chaves de mensagem cruas na tela.
- Abertura da UI durante um processamento em andamento (modo interativo,
  quase-ao-vivo): a UI de análise abre o caso em processamento e exibe os dados
  consolidados até o momento, atualizando-se a cada nova consolidação; itens ainda
  não consolidados aparecem na consolidação seguinte (divergência registrada — ver
  Clarifications). A leitura nunca bloqueia ou atrasa o processamento.
- Mesmo caso aberto simultaneamente por múltiplos peritos (compartilhamento de
  rede): manter as semânticas e limitações atuais — leitura concorrente funciona;
  escrita de bookmarks segue a mesma disciplina de lock de hoje, sem garantias
  novas de colaboração.
- Sessões longas (um dia inteiro de análise): sem degradação progressiva de memória
  ou desempenho perceptível.

## Requirements *(mandatory)*

### Functional Requirements

**Abertura e compatibilidade de caso**

- **FR-001**: A nova UI MUST abrir um caso processado pelo mesmo release sem
  qualquer conversão, migração ou reprocessamento, exibindo o mesmo universo de
  itens da UI atual.
- **FR-002**: A nova UI MUST suportar análise multi-caso (abrir um conjunto de casos
  como fonte única), com paridade de contagens e filtros.
- **FR-003**: O mecanismo de abertura do caso portátil (duplo clique no launcher na
  raiz do caso) MUST abrir a nova UI usando as bibliotecas embarcadas no próprio caso
  (modelo de caso autocontido vigente) — no Windows, com o runtime (JRE) embarcado no
  caso; no Linux, com o Java 21 do sistema, como no modelo de distribuição atual.
- **FR-004**: A nova UI MUST NOT modificar os dados de evidência do caso (índice,
  dados extraídos); apenas artefatos do usuário (bookmarks, filtros salvos,
  preferências de layout) podem ser gravados, nas áreas designadas atuais. Exceções
  aprovadas pelo usuário (Clarifications 2026-12-08, DS-11 (b) e CI-09 (a)): o
  mapeamento de contêiner de fonte movido, gravado como na UI atual em
  `iped/data/newDataSourceLocations.txt`, e os caminhos novos da imagem do Sleuthkit
  movida, quando o usuário a relocaliza na abertura, gravados como na UI atual no
  `sleuth.db` de um caso gravável. Exceções aprovadas pelo usuário em 2026-12-22
  (Clarifications 2026-12-22, I1 e C5), escritas que a UI atual também faz ao abrir um
  caso gravável: a atualização do schema do `sleuth.db` de um caso de release anterior
  (9.3 → 9.6, do Sleuthkit 4.15); as senhas de imagem do
  `iped/data/PasswordPerImage.txt`, gravadas no `sleuth.db`; os caminhos de uma imagem
  do Sleuthkit que mudou de lugar e que o engine reencontra sozinho, gravados no
  `sleuth.db`; e o log da UI de análise, na pasta do caso (com o caso somente leitura,
  na pasta temporária). Nenhuma delas muda o índice nem os dados extraídos, e toda outra
  escrita na pasta do caso, fora da `iped/ui/configuration`, segue proibida por este
  requisito. Nessa pasta o Equinox grava o cache e o estado dele quando a UI sobe pelo
  lançador de um caso gravável; a UI atual não faz essa escrita, e aceitá-la ou tirá-la
  do caso espera a decisão do usuário (linha "FR-004 (configuração do Equinox)" de
  "Decisões pendentes do usuário" do `tasks.md`).
- **FR-005**: Bookmarks e filtros salvos gravados pela nova UI MUST permanecer no
  formato atual do caso, legíveis por qualquer ferramenta que hoje os consome (e
  vice-versa).

**Paridade funcional de análise**

- **FR-006**: O perito MUST poder pesquisar com a mesma sintaxe de consulta aceita
  hoje, com histórico de consultas, obtendo conjuntos de resultados idênticos aos da
  UI atual para a mesma consulta sobre o mesmo caso.
- **FR-007**: A tabela de resultados MUST oferecer ordenação por coluna, seleção
  múltipla, marcação (checkbox), e configuração de colunas visíveis equivalentes às
  atuais, incluindo as tabelas auxiliares (subitens, item pai, duplicatas,
  referências).
- **FR-008**: A galeria MUST exibir miniaturas de imagens e vídeos com carregamento
  incremental e seleção sincronizada com a tabela de resultados.
- **FR-009**: As árvores de navegação atuais MUST estar disponíveis: evidências/
  sistema de arquivos, categorias, bookmarks e filtros de IA, com seleção
  combinável aos demais filtros.
- **FR-010**: O painel de metadados MUST exibir agregações por campo (contagens,
  faixas) e permitir filtrar por valores, com resultados iguais aos da UI atual, salvo
  os filtros que a UI atual muda sozinha (DV-64, DV-65 (b) e (c) e DV-75, aprovadas pelo
  usuário em 2026-12-22).
- **FR-011**: A visualização de conteúdo de item MUST cobrir todos os formatos
  renderizados hoje (texto extraído com realce de ocorrências, hexadecimal, imagens,
  áudio/vídeo, HTML/e-mail, documentos de escritório, CAD e demais viewers
  existentes), preservando a navegação entre ocorrências, com implementações
  SWT/JFace (FR-031). Conteúdo de evidência exibido no widget `Browser` MUST NOT
  originar acesso à rede (paridade com o bloqueio de rede dos viewers HTML atuais).
  O critério vale para o que a página origina, com o DevTools fechado: o menu padrão
  do motor e o DevTools, mantidos nos viewers de evidência pela decisão DS-05 (b),
  são ações explícitas do usuário, e o "Salvar como" da página completa, os
  downloads do menu e as buscas do DevTools aberto, que podem ir à rede, são
  limitação conhecida aprovada pelo usuário (parte (2) da DV-87 do §18 do
  inventário; Clarifications 2026-12-08).
  Exceção aprovada pelo usuário em 2026-12-16 (Clarifications 2026-12-16): para o
  modo Google do mapa, os hosts da Maps JavaScript API e dos tiles dela (`maps` e
  `fonts` de `googleapis.com` e `gstatic.com`; `khm`, `khms`, `mt` e `mts`, com
  dígitos opcionais, de `google.com` e `googleapis.com`) ficam fora do proxy morto
  que tira da rede o processo do navegador do `Browser` (Clarifications 2026-12-14),
  pela opção (b) da linha "T137 (rede do modo Google)", e todo conteúdo exibido
  no `Browser`, o de evidência inclusive, pode originar acesso a esses hosts por
  navegação e por conexões especulativas, o tempo todo, com o modo Google em uso
  ou não; no resto, o critério fica como está. Decisões do usuário de 2026-12-22
  (Clarifications 2026-12-22), que se afastam da UI atual por divergência aprovada: o
  que a página de um item pode chamar na UI (abrir um anexo, marcar itens ou mensagens)
  MUST agir só durante um clique ou uma tecla de quem usa a página, e uma chamada sem
  esse gesto vai ao log e não faz nada (T252); e um documento Office em que a procura da
  T274 acha uma imagem ligada a um endereço de rede (caminho UNC, ou `file:` com o nome
  de um host) MUST NOT ser carregado antes de um aviso com esse endereço e do clique no
  botão "abrir assim mesmo"; as formas que a procura não alcança (documento com senha,
  objeto aninhado, codificação incomum) ficam fora desta obrigação e carregam como na UI
  atual, resíduo registrado na DV-155, a mostrar ao usuário no complemento da tabela das
  divergências (T058).
- **FR-012**: As views especializadas MUST ser providas com paridade, em SWT/JFace
  (FR-031): mapa (georreferenciamento com seleção sincronizada) e timeline (zoom,
  seleção de intervalo, filtro). O grafo de comunicações (expansão, caminhos,
  exportação) fica fora deste release por decisão do usuário (Clarifications
  2026-12-08): a UI de análise não oferece a view, as ações, os diálogos nem o filtro
  de arestas do grafo, e ele volta depois como plugin opcional da RCP. O
  `conf/ResultSetViewersConf.xml` mostra ou esconde as duas views: a classe
  `iped.geo.impl.MapViewer` liga o mapa, a `iped.app.timelinegraph.IpedChartsPanel` liga
  a timeline, e uma classe desconhecida vai ao log (decisão do usuário de 2026-12-22,
  T111 (a′); Clarifications 2026-12-22).
- **FR-013**: As buscas por similaridade atuais MUST estar disponíveis: imagens
  similares, faces similares, documentos similares e duplicatas.
- **FR-014**: A gestão de bookmarks MUST permitir criar, renomear, colorir,
  comentar, unir e excluir bookmarks, com persistência no caso.
- **FR-015**: A exportação de itens (cópia de arquivos, com propriedades) e a
  geração de relatório MUST produzir saídas idênticas às da UI atual para a mesma
  seleção e configuração, salvo o nome do ZIP no modo de triagem (DV-117) e os itens
  marcados depois de uma carga de bookmarks (DV-63 (d)), aprovadas pelo usuário em
  2026-12-22.
- **FR-016**: A combinação de filtros com operadores lógicos (E/OU/NÃO) e o
  salvamento/reuso de filtros MUST ter paridade com a UI atual.

**Bancada de trabalho (workspace)**

- **FR-017**: Todas as views MUST ser dockáveis e reorganizáveis (arrastar, encaixar,
  empilhar, maximizar, fechar/reabrir), com o layout persistido por usuário e por caso —
  e, quando o mesmo caso abre em duas janelas, por janela — e restaurado entre sessões,
  salvo o de uma área temporária, que só serve de reserva quando nenhuma outra pode ser
  usada (T203); duas janelas da UI, do mesmo caso ou de casos diferentes, MUST abrir
  lado a lado (decisão do usuário de 2026-12-22, U1 (i) e DV-12; Clarifications
  2026-12-22).
- **FR-018**: A aplicação MUST oferecer temas claro e escuro (próprios ou seguindo
  o tema do sistema operacional hospedeiro), aplicados de forma consistente a todas as
  views (numa troca com a UI aberta, parte da janela só muda depois de reiniciar: DV-15,
  aprovada pelo usuário em 2026-12-22) — inclusive o chrome dos viewers e o conteúdo
  gerado pela aplicação (tabelas de metadados do item, HTML de áudio, cabeçalhos de
  e-mail/MSG, páginas de Ajuda, elementos `.ipedtheme`, áreas de texto, hex, imagem e
  timeline, a moldura do visualizador de PDF e o mapa, escuro no tema escuro, com as
  imagens de satélite sem inversão — decisões DS-06(c) e DS-10 (b) e aprovação do
  usuário de 2026-12-08) —, sem conflitar com a aparência nativa (FR-025). O conteúdo de
  evidência (HTML, corpos de e-mail, páginas de PDF, imagens) é renderizado como está,
  como na UI atual. No tema escuro, o texto dessas superfícies mantém contraste mínimo
  de 4,5:1 (WCAG 2.1 AA; número aprovado pelo usuário em 2026-12-22, A6), verificado na
  inspeção AN-06.
- **FR-019**: A aplicação MUST escalar corretamente em monitores de alta densidade,
  respeitando a configuração de escala do usuário — verificado a 100%, 150% e 200%
  (fatores aprovados pelo usuário em 2026-12-22, A6; inspeção AN-07). Com dois monitores
  de escalas diferentes, o comportamento é registrado na AN-07 e comparado com o da UI
  atual, e só um comportamento pior que o dela vira divergência no §18 do inventário.
- **FR-020**: Todos os textos visíveis ao usuário MUST ser localizados nos idiomas
  hoje suportados (português do Brasil, inglês, espanhol, alemão, francês, italiano),
  com fallback para inglês. Decisões do usuário de 2026-12-22 (Clarifications
  2026-12-22): a UI abre no idioma do caso, como a UI atual (T215 (a)); os rótulos do
  JFace e do e4 (OK, Cancel, Back, Next…) vêm dos fragmentos de idioma do Eclipse Babel
  (G8 (a), T155); e uma chave nova MUST NOT ficar em inglês num idioma em que a UI atual
  tem o texto traduzido (G10, T157).
- **FR-021**: Os atalhos de teclado do fluxo de triage atual MUST ser preservados ou
  mapeados de forma documentada.

**Extensibilidade**

- **FR-022**: A nova UI MUST permitir que uma view de análise adicional seja
  desenvolvida, empacotada e instalada como componente independente, sem modificação
  ou recompilação do produto base, com acesso ao caso aberto e à seleção corrente.
  No release de cut-over, a API de extensão é publicada como **provisória**
  (sujeita a mudanças sem ciclo de depreciação, com aviso explícito na
  documentação); a declaração de estabilidade ocorre em release posterior, quando
  então passa a valer o Princípio I da constituição.

**Transição**

- **FR-023**: A entrega MUST ser por **cut-over total**: a nova UI substitui a
  atual em um único release; a paridade funcional completa (inventário do SC-001) é
  gate de liberação; a partir desse release, a UI atual deixa de ser distribuída e
  mantida. Casos processados por releases anteriores continuam sendo analisados pela
  UI embarcada neles (modelo de caso autocontido).
- **FR-024**: O escopo da migração MUST abranger **todas as superfícies gráficas**
  do produto: a UI de análise (SearchApp), a janela de progresso do processamento, a
  tela de abertura (splash) e os diálogos do inicializador.

- **FR-028**: A migração MUST conter a divergência em relação ao upstream
  (`sepinf-inc/IPED`) fora da camada de apresentação: mudanças em engine, parsers e
  lógica de viewers devem se limitar ao mínimo necessário para acoplar a nova UI,
  preservando a viabilidade de merges futuros do upstream nessas camadas. As
  implementações SWT/JFace dos viewers e das views especializadas (FR-031) vivem em
  `iped-rcp/` e não modificam `iped-viewers`, `iped-geo` nem as UIs de `iped-app`:
  reaproveitam por chamada a lógica sem toolkit e portam a lógica presa a classes
  Swing, com o custo registrado de porte manual das melhorias do upstream a cada
  re-baseline. Exceções aprovadas pelo usuário em 2026-12-09 (Clarifications
  2026-12-09), cada uma justificada no PR: as correções do processamento achadas no
  teste de bancada da UI RCP de 2026-12-08 — o porte de três correções da feature
  010 (o completamento das linhas curtas dos CSV antes da importação do grafo, no
  `GraphImportRunner` do `iped-engine`, T210; os arquivos vivos do cache do Chromium
  antes dos homônimos apagados, no `iped-parsers`, T211; a limpeza dos digests da
  `HashTask` depois de uma leitura que falha, no `iped-engine`, T212) e a pasta
  temporária do processamento no Java 21 (o `Bootstrap` do `iped-app`, o
  `LocalConfig` do `iped-engine` e as JVMs que o processamento lança, entre elas a
  de conversão de PDF do `iped-parsers`, T213).
  Exceção aprovada pelo usuário em 2026-12-13 (Clarifications 2026-12-13),
  justificada no PR: o `phone-region "auto"` do `GraphConfig.json` num `locale` da
  JVM sem país — o país do `locale` do IPED e, sem ele, a região desconhecida `ZZ`
  com um aviso no log —, no `GraphConfiguration.decodePhoneRegion` do `iped-engine`
  (e no `LocaleConfig`, se o país do `locale` configurado sair de lá), T242.
  Exceção aprovada pelo usuário em 2026-12-14 (Clarifications 2026-12-14), justificada
  no PR: o envio de estatísticas de uso do Neo4j desligado no `iped-graph-server` — o
  `GraphDatabaseSettings.udc_enabled` em `false` no `GraphServer` e no
  `GraphPostImport` e o `org.neo4j:neo4j-udc` excluído do `org.neo4j:neo4j` no
  `pom.xml` do módulo —, T247, também exceção ao alcance da DS-08 (variante A,
  Clarifications 2026-12-08).
  Exceções aprovadas pelo usuário em 2026-12-22 (Clarifications 2026-12-22), cada uma
  justificada no PR, que não mudam o formato do caso nem o índice: no `iped-engine`, a
  espera do `SleuthkitClient` por um `SleuthkitServer` que morreu (T165), a tecla de
  bookmark num multicaso no `MultiBitmapBookmarks` e no `MultiBookmarks` (T167), a carga
  de um arquivo de bookmarks no `MultiBitmapBookmarks` e no `BitmapBookmarks` (T179), o
  arquivo que o `Util.readObject` deixa aberto (T180), o `filterBookmarksOrNoBookmarks`
  do `BitmapBookmarks` (T181), o fuso das datas do `ExportCSVTask` (T217), o cache das
  expressões regulares do `RegexTask` (T238), o score e a memória do `TimelineResults`
  (T249), a lista de segmentos que o `IPEDSource.fixImagePathsToLocalEnvironment` grava
  (T275), os dois caches das uniões do `MultiBitmapBookmarks` (T276), o primeiro
  documento de cada caso no `IPEDMultiSource` (T284) e o comentário e a marca de
  relatório de um bookmark num multicaso no `MultiBitmapBookmarks` e no `MultiBookmarks`
  (T285); no `iped-app`, a janela de erro da partida do processamento, no `Main`, no
  `Bootstrap` e no `SplashScreenManager`, que fecha a tela de abertura antes dela (T166
  e T178), o PDFBox como padrão do `pdfToImgLib` no `conf/OCRConfig.txt` (T205) e
  valores dos catálogos do upstream (T182, T218, T251, T273, T286 e T319, este nos seis
  textos do pt-BR que estavam em inglês); e, no `iped-api` e no `iped-utils`, o endereço
  de um jar numa pasta com espaço, colchete ou outro caractere que não vale numa URI, no
  `URLUtil` e no `EmojiUtil`, com a mesma correção em outro módulo em que um teste
  mostre o mesmo erro (T318). **Nota (2026-12-12, auditoria da integração da onda 4)**:
  dois lançadores que o T213 mudou são compartilhados com as UIs de análise — o
  `Neo4jChildLauncher.baseCommand` passa o `java.io.tmpdir` da JVM que o chama às
  JVMs filhas do Neo4j, e o `SleuthkitClient.createServerTempDir` cria a
  `tsk-server-<n>` de todo `SleuthkitServer` —: as filhas que as UIs sobem (o
  servidor Bolt e a importação multicaso do grafo, na UI Swing e, até o T206, na RCP;
  os `SleuthkitServer` delas) passam a usar a pasta temporária da JVM da UI, e não a
  do sistema. A aprovação de 2026-12-09 cita só as JVMs do processamento; esse alcance
  foi aprovado pelo usuário em 2026-12-22 (linha "T213 (alcance na UI)", opção (a);
  Clarifications 2026-12-22), e a alternativa, o encaminhamento só com a system property
  `iped.runTempDir`, que só a JVM de processamento recebe, não foi escolhida.

**Aparência nativa e superfícies adicionais**

- **FR-025**: A nova UI MUST apresentar aparência e comportamento nativos do
  sistema operacional hospedeiro — janelas, menus, diálogos (inclusive os abertos
  pelos viewers, pelo mapa e pela timeline), diálogos de arquivo, controles e fontes
  do sistema — em cada plataforma suportada, em vez de aparência emulada. O conteúdo
  renderizado no widget `Browser` (páginas de evidência, página do mapa, visualizador
  de PDF) é conteúdo, não chrome (confirmado pelo usuário em 2026-12-08 — INT-8 (a);
  Clarifications 2026-12-08): as barras do visualizador de PDF e do mapa ficam com a
  aparência da página, e os diálogos SWT/JFace abertos a partir delas (salvar cópia do
  PDF, fontes de tiles, exportar KML) seguem este requisito.
- **FR-026**: A janela de progresso do processamento MUST exibir, com paridade, as
  informações atuais: progresso global e por evidência, contadores de itens, taxa de
  processamento, fase corrente e erros/alertas; o modo texto (sem interface gráfica)
  permanece disponível.
- **FR-027**: A tela de abertura (splash) e os diálogos do inicializador MUST ser
  providos na nova plataforma, preservando o feedback de inicialização atual
  (estágios de carregamento e mensagens de erro de configuração).

**Modo interativo (quase-ao-vivo)**

- **FR-029**: Durante um processamento com interface gráfica, o usuário MUST poder
  abrir a UI de análise sobre o caso em processamento; a UI exibe os dados
  consolidados até o último ponto de consolidação e se atualiza automaticamente a
  cada nova consolidação, sem ação manual. Divergência registrada (Clarifications
  2026-06-10): itens ainda não consolidados não são visíveis até a consolidação
  seguinte.
- **FR-030**: A leitura concorrente da UI de análise MUST NOT bloquear nem atrasar
  o processamento: o tempo total de processamento do caso de referência com a UI
  de análise aberta em modo quase-ao-vivo não pode exceder em mais de 5% o tempo
  sem ela, e nenhuma consolidação pode ficar bloqueada aguardando a UI.

**Toolkit da UI (decisão do usuário, Clarifications 2026-11-30)**

- **FR-031**: A UI de análise (produto RCP `iped-ui` e todo o código dos bundles
  `iped.rcp.*`) MUST usar exclusivamente SWT/JFace e o workbench e4 como toolkit de
  interface. **Proibido** no produto e no código `iped.rcp.*`: qualquer uso de toolkit
  AWT/Swing/JavaFX — `java.awt.Component` e subclasses (`Frame`, `Panel`, `Canvas`,
  `Window`, `Dialog`, `FileDialog`…), `java.awt.Toolkit`, `EventQueue`, `Desktop`,
  `Robot`, `java.awt.event`/`dnd`/`datatransfer`, `javax.swing.*`, `javafx.*`
  (`JFXPanel`, `FXCanvas`, `WebView`, `MediaPlayer`), `org.eclipse.swt.awt.SWT_AWT` —
  e os componentes Swing legados (implementações de `iped.viewers.*` — o
  `AbstractViewer` é um `JPanel` —, `iped.app.ui.*`, `iped.app.graph.*`,
  `iped.app.timelinegraph.*`, a UI de `iped.geo.impl.*`, DockingFrames, Kharon,
  JFreeChart, o viewer do IcePDF e a área de código Swing do DeltaHex/BinEd).
  **Permitido**: SWT, JFace, workbench e4, bibliotecas de widgets baseadas em SWT
  (Nebula, NatTable, GEF Classic Draw2D/Zest, Eclipse SWTChart) e o widget `Browser`
  do SWT (Edge/WebView2 no Windows, WebKitGTK no Linux) para conteúdo inerentemente
  web (pré-visualizações HTML/e-mail/chat, mapa Leaflet e visualizador de PDF —
  pdf.js, decisão DS-01 (a) de 2026-12-08). A pré-visualização Office embute a janela
  nativa do LibreOffice, outro processo, num `Composite` SWT pelo UNO (DS-02 (a);
  Win32 e X11), sem classe AWT do lado da UI. Classes **headless** de valor/imagem
  (`java.awt.image`, `java.awt.geom`, `java.awt.Color`, `javax.imageio` e
  `javax.swing.KeyStroke` só como valor persistido de bookmarks) MUST ficar confinadas
  a um único pacote-fronteira documentado (conversão de `BufferedImage`/`Color` do
  engine para `ImageData`/RGB do SWT), com a meta de encolhê-lo; a JVM da UI roda com
  `-Djava.awt.headless=true`, de modo que qualquer uso de toolkit falha de imediato.
  **Verificação**: (1) de build — varredura do bytecode dos bundles `iped.rcp.*` em
  todo build do reactor RCP (mesma fase do `RcpReactorLockstepTest`), com lista de
  exceções que só pode encolher; (2) de runtime — no SWTBot, `java.awt.headless=true`
  e nenhuma thread `AWT-EventQueue` ou JavaFX depois de exercitar todas as parts e
  diálogos. JVMs que a UI de análise lança (processamento, relatório, CaffViewer)
  ficam fora desta regra, que vale para o processo da UI (decisão do usuário de
  2026-12-22, INT-7 (a); Clarifications 2026-12-22). As classes Swing/JavaFX dos módulos
  de que o engine depende (`iped-viewers-api`/`-impl`, `iped-utils`, `iped-geo`,
  `iped-bfac`) seguem embutidas e dormentes no wrapper `iped.rcp.libs` — no máximo
  carregadas, nunca inicializadas nem instanciadas pela UI, o que as duas verificações
  garantem — (decisão do usuário de 2026-12-08, INT-9 (a); Clarifications 2026-12-08).

### Key Entities

- **Caso**: saída do processamento (índice, dados extraídos, configurações e
  artefatos do usuário); autocontido — carrega o runtime e a UI com que foi gerado.
- **Item**: unidade de análise (arquivo, mensagem, registro), com metadados,
  conteúdo renderizável e vínculos (pai, subitens, duplicatas, referências).
- **Bookmark/Tag**: marcador criado pelo perito sobre conjuntos de itens; persiste
  no caso em formato compatível com as ferramentas atuais.
- **Filtro**: predicado combinável (categoria, metadado, consulta, similaridade)
  com operadores lógicos; pode ser salvo e reutilizado.
- **View de análise**: superfície funcional da bancada (tabela, galeria, viewer, mapa,
  timeline, metadados, árvores); unidade de extensão por terceiros — é por ela que o
  grafo volta, como plugin opcional (Clarifications 2026-12-08).
- **Layout de workspace**: disposição persistida das views, por usuário e por caso
  (decisão do usuário de 2026-12-22, DV-12).
- **Bundle de localização**: conjunto de textos da UI por idioma.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: 100% dos itens do inventário de paridade funcional verificados como
  presentes e equivalentes na nova UI. O inventário é derivado da UI atual e
  congelado no início da feature, com re-baseline controlado em marcos definidos
  (mudanças relevantes da UI atual são triadas e incorporadas; ver Clarifications); o
  merge do T090 é o último re-baseline antes do cut-over, e os merges posteriores do
  upstream são triados depois dele (decisão do usuário de 2026-12-22, I7). Uma
  divergência justificada só conta com a aprovação do usuário, e nenhuma dispensa um
  requisito MUST sem emenda desta spec (decisão do usuário de 2026-12-22, A2).
- **SC-002**: Um perito completa o fluxo padrão de triage (abrir caso → buscar →
  filtrar → visualizar → marcar → exportar) na nova UI sem erros, em tempo no máximo
  10% superior ao da UI atual no mesmo caso e hardware.
- **SC-003**: Abertura do caso grande de referência (≥ 1 milhão de itens: uma cópia
  descartável do caso criado em 2026-12-12 pelo File ▸ New Case do `rel-4`, decisão do
  usuário de 2026-12-22, A1) e resposta de busca na nova UI em tempo no máximo 10%
  superior ao da UI atual.
- **SC-004**: Navegação na galeria com ≥ 100 mil imagens permanece responsiva, sem
  congelamento perceptível da interface (> 1 segundo).
- **SC-005**: O layout personalizado é restaurado corretamente em 100% dos
  reinícios durante o período de validação (amostra mínima de 20 reinícios, número
  aprovado pelo usuário em 2026-12-22, A6, somando as execuções do T042 e do soak do
  T057).
- **SC-006**: 100% das mensagens visíveis localizadas em português e inglês; demais
  idiomas sem chaves cruas na tela (fallback funcionando).
- **SC-007**: Uma view de exemplo desenvolvida como componente independente é
  instalada e utilizada sobre uma distribuição limpa sem qualquer modificação no
  produto base.
- **SC-008**: Sessão contínua de análise de 8 horas sobre uma cópia descartável do caso
  de referência (decisão do usuário de 2026-12-22, T057) sem travamento, crash ou
  degradação perceptível de desempenho: heap pós-GC e tempo de resposta de busca na 8ª
  hora ≤ 110% dos da 1ª hora.
- **SC-009**: Bookmarks criados na nova UI são lidos corretamente pelas ferramentas
  atuais que consomem bookmarks do caso (e vice-versa) em 100% dos testes de
  ida-e-volta.
- **SC-010**: Em cada plataforma suportada, 100% das telas do inventário de
  superfícies (bancada de análise, viewers e views especializadas, progresso, splash
  e diálogos — inclusive os abertos pelos viewers, pelo mapa e pela timeline) usam
  janelas, menus e diálogos de arquivo nativos do sistema operacional, verificado por
  inspeção visual documentada; e nenhuma superfície da UI de análise usa
  AWT/Swing/JavaFX (FR-031, verificação automática).

## Assumptions

- **Escopo de superfícies**: todas as superfícies gráficas do produto (UI de
  análise, progresso do processamento, splash, diálogos do inicializador), conforme
  Clarifications 2026-06-10. O processamento em si continua dirigido por CLI; a
  janela de progresso é o acompanhamento gráfico desse fluxo.
- **Sem coexistência**: nenhum release distribui as duas UIs em paralelo (cut-over
  total, FR-023). Até o release de cut-over, a UI atual segue sendo a distribuída.
- **Migração preservadora de comportamento**: nenhuma funcionalidade nova de análise;
  paridade com a UI atual é o critério. Melhorias de UX inerentes à nova bancada
  (gestão de janelas, perspectivas) são aceitáveis, mas não requisito.
- **Modelo de caso autocontido mantido** (decisão da feature 003): cada caso carrega
  o runtime e a UI com que foi processado. Casos antigos continuam sendo analisados
  pela UI embarcada neles — **não** há requisito de a nova UI abrir casos de
  releases anteriores.
- **Formatos de artefatos do usuário inalterados**: bookmarks, multibookmarks e
  filtros salvos mantêm o formato atual (Princípio I da constituição).
- **Plataformas**: Windows (com runtime embarcado) e Linux, como hoje. A aparência
  nativa (FR-025) aplica-se a cada SO suportado; suporte a macOS **não** entra no
  escopo desta feature (fica como benefício potencial futuro da plataforma-alvo). O
  build materializa também o produto macOS aarch64, só como alvo de build, **sem meta de
  paridade** ([iped-rcp/CLAUDE.md](../../iped-rcp/CLAUDE.md) §13; decisão do usuário de
  2026-12-22, I9).
- **Runtimes do `Browser`** (FR-031): no Windows, o runtime Microsoft Edge WebView2
  (Evergreen; parte do Windows 11 e presente na maioria das instalações de Windows 10);
  no Linux, o WebKitGTK 4.1 do sistema (`libwebkit2gtk-4.1-0`), como o Java 21 do
  sistema. O release não redistribui nenhum dos dois (decisão do usuário DS-03 (a),
  Clarifications 2026-12-08): são pré-requisitos documentados nas notas de release, no
  quickstart e no contrato de empacotamento — no Windows 10 e em estações isoladas, o
  administrador instala o Evergreen (bootstrapper ou instalador standalone da
  Microsoft). Sem eles, as superfícies web (pré-visualização HTML/e-mail/chat, mapa,
  PDF) degradam com mensagem localizada — o PDF, para o raster da primeira página — e
  o resto da UI funciona; o visualizador de PDF exige um motor que rode o pdf.js
  (versão mínima fixada no spike S2 da research R15.11), e abaixo dela também cai no
  raster.
- **LibreOffice** (pré-visualização Office, FR-011; DS-02 (a), Clarifications
  2026-12-08): no Windows, o LibreOffice do `tools/libreoffice.zip` do release,
  extraído uma vez em `~/.iped/libreoffice6`, como no legado; no Linux, o LibreOffice
  do sistema, numa sessão X11 ou XWayland (numa sessão Wayland com XWayland, o
  `IPED-SearchApp.sh` do caso exporta `GDK_BACKEND=x11`, decisão do usuário de
  2026-12-08; com escala fracionária, o XWayland pode borrar a UI, e o
  `ui/iped-ui` aberto direto não passa pelo shim). A janela dele é embutida na
  Pré-visualização. Numa sessão Wayland nativa, ou sem LibreOffice, a pré-visualização
  Office degrada com mensagem localizada, o Texto segue mostrando o conteúdo e o resto
  da UI funciona.
- **JavaFX**: a UI RCP deixa de depender do JavaFX (FR-031); o JDK Full com JavaFX
  segue necessário ao build raiz — também depois do cut-over, porque `iped-viewers-impl`
  e `iped-geo` compilam contra o JavaFX do JDK e não são modificados (FR-028) — e, até o
  cut-over (T059), à UI Swing legada.
- **Baseline de desempenho**: a UI atual, no mesmo hardware e caso de referência.
- **Idiomas**: o conjunto atual de locales é mantido; nenhum idioma novo.
- **Caso de referência** (decisões do usuário de 2026-12-22, A1 e T057): as comparações
  de paridade, o soak e as medições rodam em cópias descartáveis do caso de referência
  das suítes, e a abertura e a busca do SC-003, numa cópia descartável do caso grande (≥
  1 milhão de itens), criado em 2026-12-12 pelo File ▸ New Case do `rel-4` a partir da
  imagem de referência (T214); nenhum original é aberto. O perfil do material
  (georreferenciado, comunicações, eventos datados) é o do §17 do
  [inventário](parity-inventory.md).

## Out of Scope

- Novas funcionalidades de análise (qualquer recurso que não exista na UI atual).
- Suporte a macOS (a aparência nativa aplica-se às plataformas já suportadas:
  Windows e Linux). O macOS aarch64 é só alvo de build, sem meta de paridade (decisão do
  usuário de 2026-12-22, I9).
- Mudanças no pipeline de processamento, no formato do caso ou no índice, salvo as
  correções do processamento aprovadas pelo usuário em 2026-12-09 (FR-028; T210–T213),
  a da carga da configuração do engine num `locale` da JVM sem país, aprovada em
  2026-12-13 (FR-028; T242), a do envio de estatísticas de uso do Neo4j no
  `iped-graph-server`, aprovada em 2026-12-14 (FR-028; T247), e as dos módulos do
  upstream aprovadas em 2026-12-22 (FR-028; T165–T167, T178–T182, T205, T217, T218,
  T238, T249, T251, T273, T275, T276, T284–T286, T318 e T319), que não mudam o formato do
  caso nem o índice.
- Interface Web ou remota (a Web API existente não é afetada).
- Tradução para novos idiomas.
- Importação de layouts de workspace salvos pela UI atual (o usuário recomeça do
  layout padrão na nova UI).
- "Salvar/carregar layout de painéis" e "mudar disposição" da UI atual, e o leiaute
  vertical do modo de triagem dela: o layout se salva sozinho, e há "Restaurar leiaute
  padrão" (decisão do usuário de 2026-12-22, DV-22).
- Mecanismo de atualização/provisionamento automático de componentes (auto-update):
  o modelo de distribuição atual é mantido (release = instalação nova; casos
  autocontidos imutáveis); plugins de terceiros são instalados por drop-in manual.
- Modificar os módulos do upstream (`iped-viewers`, `iped-geo`, UIs de `iped-app`) para
  a reescrita SWT/JFace (FR-028/FR-031).
- Completar o registro de licenças das dependências redistribuídas antes do merge do
  upstream (mplayer, python-jep-dlib, RegRipper, libfqlite, Bouncy Castle, Stanford
  CoreNLP, jars de `lib/` sem entrada, DLLs de terceiros do GraphViz 2.38) e do ícone de
  telefone do grafo legado (`PhoneNodeRenderer`, licença não conferida): o
  `ReleaseNotes.txt` cita todas essas lacunas, e a linha de base do T161, que só
  encolhe, lista só as que a guarda enxerga — jars e BSNs do produto RCP, como
  libfqlite, Bouncy Castle e os jars de `lib/` sem entrada que o wrapper embute
  (DS-12 (b), Clarifications 2026-12-08). O ícone fica citado enquanto o código Swing do
  grafo seguir no release, e as DLLs do GraphViz, até o cut-over, que tira o
  `tools/graphviz` do release (aprovação do usuário de 2026-12-08).
- Análise de vínculos (grafo de comunicações, aba "Vínculos"/"Links") neste release
  (decisão do usuário de 2026-12-08, DS-08: incompatibilidade de licença do Neo4j): a
  UI de análise sai sem ela, que volta depois como plugin opcional da RCP, numa
  feature própria alinhada à feature 010 (Neo4j como plugin opcional). O processamento
  (`GraphTask`, `lib/neo4j/`, `iped-graph-server`) e os jars do Neo4j que o release
  distribui para ele ficam como estão, com a feature 010; na UI, só o
  `neo4j-graphdb-api` fica, dormente, no `iped.rcp.libs` até a 010 (alcance da DS-08,
  variante A; Clarifications 2026-12-08).
  Exceção aprovada pelo usuário em 2026-12-14 (Clarifications 2026-12-14): o envio de
  estatísticas de uso do Neo4j é desligado no `iped-graph-server` na própria 004, com
  o `neo4j-udc` fora do `lib/neo4j/` (T247).
- Funcionalidades novas nos viewers e views reescritos (ex.: player de áudio/vídeo
  embutido, filtro por área no mapa, exportação de imagem da timeline).
- Janelas AWT/Swing de JVMs lançadas pela UI de análise (processamento, relatório,
  CaffViewer): fora do FR-031 (decisão do usuário de 2026-12-22, INT-7 (a)); as
  superfícies do processamento seguem o FR-024 e o cut-over T059.
- Atualizar a plataforma-alvo (Eclipse > 4.32) para obter o Edge como `Browser` padrão:
  a UI força o Edge por estilo/propriedade.
- Redistribuir no release os runtimes do `Browser` (WebView2 Fixed Version ou
  instalador do Evergreen no Windows; WebKitGTK no Linux): são pré-requisitos do
  sistema (DS-03 (a), Clarifications 2026-12-08).
