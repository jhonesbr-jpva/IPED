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
│   ├── plugins/            # bundles do produto (incl. iped.rcp.libs); o iped.rcp.libs e o
│   │                       #   iped.rcp.sleuthkit em pasta (T204): jars aninhados lidos no
│   │                       #   lugar, sem extração na configuration/
│   ├── configuration/
│   ├── plugins-ext/        # drop-in de extensões de terceiros (vazio)
│   └── progress/           # janela de progresso SWT do processamento (T098, FR-026): só
│                           #   iped.rcp.progress-<ver>.jar + o jar SWT da plataforma
│                           #   (org.eclipse.swt.<ws>.<os>.x86_64-<versão>.jar); só nos
│                           #   releases win32 e linux; fora do produto p2 (jar plano,
│                           #   carregado pelo SwtProgressBridge da JVM de processamento)
├── conf/, profiles/, scripts/, tools/, models/, localization/, plugins/  # INALTERADOS
└── ...
```

- O produto Linux é materializado em build multi-plataforma (mesma pasta `ui/`
  por release de SO; release Windows carrega só o produto win32).
- `ui/progress/` (T098): o processamento procura a janela de progresso SWT em
  `<raiz da instalação>/ui/progress` depois do classpath e de
  `-Diped.progress.ui.dir`/`IPED_PROGRESS_UI_DIR`
  (`iped-app/src/main/java/iped/app/processing/ui/SwtProgressBridge.java`), e
  sem ela cai no `ProgressFrame` Swing (até o cut-over T059). A janela e o SWT
  vêm dos jars da pasta, não do classpath do `iped.jar`, que traz o
  `lib/swt-4.527.jar` do NOA (loader filho-primeiro para `org.eclipse.swt.` e
  `iped.rcp.progress.`, `ProgressWindowClassLoader`, T098). O build do produto
  limpa a pasta, copia os 2 jars (perfis `rcp-product-windows`/`rcp-product-linux`
  de `iped-rcp/products/iped.rcp.product/pom.xml`) e falha se ela não tiver
  exatamente os 2. No macOS não há cópia: a janela de progresso fica fora do
  alvo de produto (`iped-rcp/CLAUDE.md` §13).
- `lib/iped-webapi.jar` e `lib/iped-hashdb.jar` permanecem (fora do escopo).

## Layout do caso autocontido (`<caso>/`)

```text
<caso>/
├── IPED-SearchApp.exe       # shim na RAIZ do caso (hábito do usuário mantido)
├── IPED-SearchApp.sh        # shim Linux (release -P rcp), com bit de execução (T240)
├── iped/
│   ├── ui/                  # cópia do produto RCP do release que processou (com
│   │                        #   ui/progress/, T098)
│   ├── jre/                 # JRE copiada (Windows)
│   ├── lib/                 # libs do processamento (sem jar de UI Swing; proposta:
│   │                        #   sem iped-search-app.jar — decisão pendente, T059)
│   └── conf/, ...
└── indexador/ ...           # dados do caso (INALTERADOS)
```

- `Manager.prepareOutputFolder` copia `ui/` junto com `jre/` e `lib/`
  (toque em núcleo justificado — ver plan.md Complexity Tracking).
- Fora do Windows, o `Manager.prepareOutputFolder` dá o bit de execução ao
  `<caso>/iped/ui/iped-ui` e ao `<caso>/IPED-SearchApp.sh` (a cópia por fluxo o
  perdia), e o "Abrir análise" da janela de progresso pula, com aviso no log,
  um lançador sem o bit — caso processado antes da correção — e usa o `ui/` da
  instalação (T240, inventário CI-14).
- Casos de releases anteriores não são afetados (abrem com a UI embarcada
  neles — modelo autocontido; sem requisito retroativo).

## Comportamento do launcher

| Cenário | Comportamento contratado |
|---|---|
| Duplo clique em `<caso>/IPED-SearchApp.exe` (Windows) | Exec de `<caso>/iped/ui/iped-ui.exe` com `-vm <caso>/iped/jre/bin` e o path do caso como argumento de aplicação. |
| `<caso>/IPED-SearchApp.exe` com argumentos (Windows; o `<caso>/IPED-SearchApp.sh` no Linux) | Os argumentos do usuário vão depois do path do caso; com `-multicases <pasta ou lista .txt>` entre eles vão só os argumentos do usuário, sem o path do caso, e abre o multicaso que o `-multicases` nomeia no lugar do caso da pasta, como o `AppMain` legado (T198, inventário CI-07). As system properties dadas ao shim — os `-D` da JVM do `IPED-SearchApp.exe` (as linhas do `IPED-SearchApp.l4j.ini` ao lado dele; as opções do launch4j) e, no `.sh`, os `-D…` antes dos outros argumentos — vão no fim, depois de `--launcher.appendVmargs -vmargs` (ou depois do `-vmargs` do próprio usuário, sem um segundo), como o `BootstrapUI` legado repassava as do lançador à UI Swing; nunca uma chave que uma linha `-D` do `<caso>/iped/ui/iped-ui.ini` define (o shim nunca sobrepõe uma property do produto), nem uma que os vmargs do usuário definem, nem `java.class.path`/`java.library.path`; as opções de memória não vão; sem `iped-ui.ini` legível, nenhum desses `-D` vai para a JVM da UI (no `.sh`, ficam entre os argumentos, como antes do T228), e a pasta da execução da linha seguinte vai mesmo assim. O `iped-ui.ini` tem `--launcher.appendVmargs`: um `-vmargs` na linha soma-se aos vmargs dele, e na JVM da UI vale o último valor de uma chave — os do `iped-ui.ini`, depois os do `-vmargs` do usuário, depois os repassados pelo shim (T228, inventário CI-11). No Linux, numa sessão Wayland com XWayland (`WAYLAND_DISPLAY` e `DISPLAY` definidos e `GDK_BACKEND` não definido), o `.sh` exporta antes `GDK_BACKEND=x11`, e a UI roda no XWayland, com a janela do LibreOffice embutida (T095; opção (a) da linha "DS-02 (Wayland)", decisão do usuário de 2026-12-08); no código desde o passo 4/4 do T095 (2026-12-20): um `GDK_BACKEND` vazio conta como não definido, um definido pelo usuário fica, e sem XWayland (sem `DISPLAY`) nada é exportado (`SearchAppLauncherTest`). |
| Pasta temporária da JVM da UI (`IPED-SearchApp.exe`, `IPED-SearchApp.sh` e o "Abrir análise" da janela de progresso) | O lançador cria a pasta da execução, `iped-temp<n>` sob o `indexTemp` do `<caso>/iped/LocalConfig.txt` (sob a pasta temporária de base quando ele é `default` ou não pode ser usado), e a passa no fim da linha do `iped-ui`, depois de `--launcher.appendVmargs -vmargs` (ou do `-vmargs` do usuário), como `-Djava.io.tmpdir=<pasta>`, `-Djava.io.basetmpdir=<pasta de base>` e `-Diped.runTempDir` (`indexTemp` ou `base`), as opções que o `Bootstrap` dá à JVM de processamento (T213): no Java 21 só assim os temporários do JDK e das bibliotecas da UI ficam no `indexTemp`. A sessão da UI adota a pasta e a entrega, já no boot, ao auxiliar que a apaga quando o processo termina (T156). Sem `LocalConfig.txt` no caso, ou com uma dessas chaves nos vmargs do usuário ou no `iped-ui.ini`, não há pasta (a linha de antes); um lançador que não sobe apaga a pasta. O `ui/iped-ui` aberto direto não tem a pasta: os temporários da própria RCP vão para a pasta da sessão, os do Tika e do engine para o temp do sistema (DV-138, a aprovar) (T229, inventário CI-12). |
| `<caso>/iped/ui/iped-ui` (Linux) | Mesmo comportamento com Java 21 Full do sistema (modelo atual de distribuição Linux), sem o `GDK_BACKEND=x11` do shim: aberto direto numa sessão Wayland, a pré-visualização Office degrada (DV-83). O "Abrir análise" da janela de progresso, que sobe esse lançador, também não exporta o `GDK_BACKEND` e degrada do mesmo jeito (nota de 2026-12-22, auditoria da integração da onda 6; estender a ele a regra do shim é decisão do usuário). |
| Instalação standalone (`release/ui/iped-ui`) | Abre seletor de caso (diálogo nativo) ou recebe `-multicases arquivo.txt` / path de caso como argumento. |
| Workspace e4 (`-data`) | SEMPRE em `~/.iped/ui-workspaces/<case-id>/` — nunca dentro do caso (suporta mídia somente leitura; caso imutável). **Nota (2026-12-12, auditoria da integração da onda 4)**: desde o T202 (2026-12-08) a área por caso está desligada (`WorkspaceLocationResolver.PER_CASE_AREA = false`) até o T203 (a DV-12, que ele esperava, foi aprovada pelo usuário em 2026-12-22: a área é por caso e, com o mesmo caso aberto duas vezes, por instância): uma subida com caso, sem `-data`, valida e usa a área default (`~/.iped/ui-workspaces/default`, o `osgi.instance.area.default` do `iped-ui.ini`), como uma subida sem caso, e nenhuma pasta por caso é criada; nunca dentro do caso, como antes. |
| Caso em mídia somente leitura | Produto abre; escrita de bookmarks desabilitada com aviso claro; quando uma evidência do caso mudou de lugar, o caso não abre, e a mensagem pede uma cópia em pasta gravável ou a evidência no local original (DV-109 e DV-141; edge case da spec). |
| `--nogui` no processamento | Sem UI alguma; `ProgressConsole` em modo texto (FR-026). |
| Runtimes do `Browser` (pré-visualização HTML/e-mail/chat, mapa, PDF) | Windows: Microsoft Edge WebView2 (Evergreen; parte do Windows 11); Linux: WebKitGTK 4.1 do sistema (`libwebkit2gtk-4.1-0`). Ausente → as parts web mostram mensagem localizada e o resto da UI funciona (VW-10). O release não redistribui o runtime (DS-03 (a), 2026-12-08): pré-requisito documentado; sem ele, o PDF mostra o raster da primeira página. |
| Porta local da UI de análise | Enquanto houver conteúdo web aberto, a UI escuta só em `127.0.0.1`, numa porta aleatória, com token aleatório de 128 bits no caminho (servidor de loopback do DS-04 (a), T128); nenhuma porta em outra interface; para no fim do workbench. |
| Pasta do caso, ou da instalação, com `#` ou `%` no nome | Lacuna (T283, 2026-12-22): o lançador do Equinox não acha a própria instalação nela e mostra o diálogo dele, em inglês, e a UI não abre; num nome que termina em `!`, a UI também não abre, e o diálogo sai com uma mensagem sem tradução. `&` e acentos não atrapalham; com espaço ou colchetes na pasta da UI, nenhum caso abre até a correção do T318; e um apóstrofo impede a abertura quando há Python na máquina (proposta T329). |
| LibreOffice (pré-visualização Office) | Windows: o do `tools/libreoffice.zip` do release, extraído uma vez em `~/.iped/libreoffice6`, quando essa pasta já existe, senão em `~/AppData/Local/iped/libreoffice6` (como no legado); Linux: o do sistema, numa sessão X11 ou XWayland (`GDK_BACKEND=x11`, que o `IPED-SearchApp.sh` do caso exporta numa sessão Wayland com XWayland — opção (a) da linha "DS-02 (Wayland)", decisão do usuário de 2026-12-08, T095 —; com escala fracionária, o XWayland pode borrar a UI). Ausente ou numa sessão Wayland nativa → a pré-visualização Office mostra mensagem localizada e o resto da UI funciona (VW-10; DS-02 (a)). |
| Dados e cache do `Browser` | `~/.iped/webview/` no Windows (`org.eclipse.swt.browser.EdgeDataDir`); no Linux, as pastas XDG padrão do WebKitGTK do programa (`$XDG_DATA_HOME/<programa>` e `$XDG_CACHE_HOME/<programa>`), que o SWT 3.126 não deixa trocar (decisão do usuário de 2026-12-08) — nunca dentro do caso; sem conteúdo de evidência (entrega local com `Cache-Control: no-store`); limpeza opcional (DS-06(d), T208). |
| Log da UI de análise | Um arquivo por sessão na pasta do caso, como o `IPED-SearchApp.log` da UI Swing, e na pasta temporária quando o caso é somente leitura (C5, decisão do usuário de 2026-12-22; a implementar no T149); numa UI que subiu sem caso, também na pasta temporária, a de base, e não a da execução. |

## Aposentadorias no cut-over (FR-023)

> **Proposta — pendente de aprovação do usuário** (revisão de 2026-11-28).
> Depois de aprovada, registrar a semântica abaixo como Clarification na
> [spec.md](../spec.md) (`/speckit-clarify`) e trocar este parágrafo por uma
> citação dela. Até lá, as linhas marcadas "proposta" na tabela também são
> decisões pendentes.

Semântica do FR-023 (proposta): a partir do release de cut-over a UI antiga
**deixa de ser distribuída** (nenhum entry point Swing/AWT no release nem no
caso) e **deixa de ser mantida como UI** (sem features nem correções de UI).
Com a decisão SWT/JFace-only (FR-031, Clarifications 2026-11-30), a RCP deixou de
usar o código de `iped-app/src/main/java/iped/app/{ui,graph,timelinegraph}`: o
uso do `UiScale` saiu no T124, a aba do grafo no T206 (DS-08), o bridge no T143 e,
pela decisão PRJ-2 (a) do usuário (2026-12-08), o `iped.rcp.libs` deixou de embutir o
jar `classes` do `iped-app` no T144 (2026-12-20), com cópias próprias dos ícones legados no
`iped.rcp.core` (T207). Depois do T059 (`AppMain`, `BootstrapUI` e o splash
apagados), esse código só viaja no `iped.jar` e no jar portador até a poda, a menos
que essas executions excluam `iped/app/{ui,graph,timelinegraph,metadata}/**` (exceto
`iped/app/ui/utils/UiScale*`, a única classe desses pacotes que o processamento usa
depois do T059) — exclusão proposta no T059, item (2). Etapas em
[tasks.md](../tasks.md): cut-over de distribuição (T059) e poda (T101 no mesmo
release ou T103 pós-cut-over, decisão do usuário pendente); o T102 foi superado.

| Artefato | Etapa | Destino |
|---|---|---|
| `lib/iped-search-app.jar` (`BootstrapUI`/`AppMain`, execution `create-search-jar`) | Cut-over de distribuição (T059) | Jar de UI removido do release, do caso e do `pom.xml`; `BootstrapUI.java` e `AppMain.java` apagados. Os consumidores não-UI do jar (relatório gerado pela UI — `Bootstrap` com `-Diped.ui.report`; checagem de versão do `--append`; `ReportWizard` da RCP) passam a um jar portador de classpath sem UI, com fallback para `iped-search-app.jar` em casos de releases anteriores (**proposta — decisão do usuário pendente**: jar novo, ex. `lib/iped-cli.jar`, ou manter o nome `iped-search-app.jar` para o portador, sem `Main-Class` de UI). |
| Perfil `-P rcp` (reactor `iped-rcp`, cópia do produto para `ui/`, shim `IPED-SearchApp`) | Cut-over de distribuição (T059) | Vira parte do build default: o release só contém a GUI RCP (`-P rcp` vira alias vazio ou sai — decisão do usuário pendente). |
| `ProgressFrame` (fallback Swing da janela de progresso) | Cut-over de distribuição (T059) | Apagado. Sem a janela SWT implantada em `ui/progress/` (empacotada no T098), o processamento usa o console com aviso (**proposta — decisão do usuário pendente**; alternativa: falhar com erro claro). |
| Splash/`StartUpControl` (JVM pai↔filha; `SplashScreen-Image` do `iped.jar`; `ui/splash/**`) | Cut-over de distribuição (T059) | Apagado. No processamento, o feedback de início passa a ser a janela SWT aberta cedo (T041). Na UI de análise **não há splash hoje**: o produto sobe com `-nosplash` (`iped-rcp/products/iped.rcp.product/iped-ui.product:31-40`), porque o splash nativo do equinox trava em ~1 de 3 subidas; o T104 dá à `iped-ui` um splash SWT, que não trava, com a versão, a mensagem configurável e o andamento (FR-027, PG-13/AN-05; decisão do usuário de 2026-12-22). |
| `conf/ResultSetViewersConf.xml` (viewers de result set configuráveis; contrato `ResultSetViewer` carregado por nome, inclusive de terceiros) | Cut-over (T059) | Sem leitor na RCP. Com o FR-031 a RCP não carrega classes `ResultSetViewer` (contrato Swing: `JPanel getPanel()`, `init(JTable,…)`). T111, opção (a′) (decisão do usuário de 2026-12-22): ler o XML só como chave das parts nativas (Mapa, Linha do tempo), com WARN para classes desconhecidas — a API de extensão `iped.rcp.api` (FR-022) é o substituto delas — e com aviso no `ReleaseNotes.txt` (T060(a); Princípio I). |
| `iped-app/src/main/java/iped/app/{ui,graph,timelinegraph,metadata}/**` fora do fecho transitivo do que o processamento usa (a RCP deixa de ser raiz com o T143/T144) | Poda (T101, mesmo release — **proposta**; alternativa: T103 pós-cut-over, decisão do usuário pendente) | Removido do repositório, com os recursos Swing sem uso e as dependências só-Swing do `iped-app/pom.xml`; listas medidas com `jdeps` e registradas em `prune-report.md`. |
| O fecho do processamento nesses pacotes (esperado: `ui/utils/UiScale` e o que ele puxa) | Mantido | O T102 (desacoplar as views bridgeadas do singleton `App`) foi superado pela decisão SWT/JFace-only: sem views bridgeadas, não há o que desacoplar. |
| DockingFrames | Antes do gate (T144) no `iped.rcp.libs`; nos poms do upstream, pós-cut-over (T103) e **condicional** à decisão do usuário sobre o DockingFrames (linha T101/T103 de "Decisões pendentes do usuário" do [tasks.md](../tasks.md); proposta: não divergir; o T102 foi superado) | Sai do `iped.rcp.libs` no T144 (a RCP não o carrega). Segue dependência de `iped-viewers-api` (`ResultSetViewer.setDockableContainer`, contrato de plugins) e de `iped-geo` (`MapViewer`) do upstream — **proposta pendente de confirmação do usuário**: não divergir. Se o usuário preferir divergir, vale o ciclo de deprecação (`@Deprecated` + `ReleaseNotes.txt` por ≥ 1 release, Princípio I) antes de tirá-lo dos poms (T103). **Estado (2026-12-20)**: fora do `iped.rcp.libs` desde o T144 (`<exclusions>` no `iped-engine` e no `iped-geo` do `pom.xml` do wrapper; `WrapperPruneProductTest`); nos poms do upstream, como está, à espera da linha T101/T103. |
| Kharon, JFreeChart (+ jfreechartextensions), jcalendar, viewer do IcePDF, `deltahex-swing` | Antes do gate (T144) no `iped.rcp.libs`; poda (T101/T103) no `iped-app/pom.xml` | Saem do wrapper da RCP com a timeline e os viewers SWT (T129–T137, T140, T141) e com a retirada do grafo deste release (DS-08, 2026-12-08; T206/T144); seguem para a UI Swing até o cut-over. O `icepdf-core` fica (extração de texto e miniaturas de PDF). **Estado (2026-12-20)**: fora do `iped.rcp.libs` desde o T144 — o Kharon, o JFreeChart, o `jfreechartextensions` e o jcalendar com o `iped-app:classes`, o viewer do IcePDF e o `deltahex-swing`/`deltahex-highlight-swing` pelas `<exclusions>` do wrapper (`WrapperPruneProductTest`); o `deltahex-core` e o `deltahex-delta`, que não são Swing, ficam, dormentes. Com eles saíram o SWT 4.527 e o `officebean` do NOA (DS-02 (a)), o FFmpeg do JavaCPP (só o processamento o usa) e o `junit-4.10`/`hamcrest-core-1.1`; o `noa-libre`, o `com.ice:registry` e o runtime UNO `libreoffice-7.2.2.jar` ficam. |
| Bridge `SWT_AWT` (`SwtAwtBridgeHost`, `UiThreads`, `AbstractBridgedViewerPart`, `AbstractBridgedPart`, `LegacyApp`, `LegacyUiBridge`, `MirrorResultsModel`, `RcpLegacyProviders`) | Antes do gate (T143) | Apagado; varredura estrita e sonda de runtime verdes (T145, FR-031). **Estado (2026-12-20)**: apagado no código no T143, com o `FxSceneGraphInit` e o `LegacyPreviewFallbackViewer`, os exports `iped.rcp.viewers.bridge` e `iped.rcp.specialized.bridge` e as sementes `migration:T143` da allowlist (nenhuma `migration` restante); o `RcpBridgeFreeProductTest` confere o produto materializado. |
| `vmArgs` de toolkit do produto: `javafx.*` no `-Dorg.osgi.framework.bootdelegation` e `-Dsun.awt.xembedserver=true` (Linux) | Antes do gate (T143) | Retirados; o produto ganha `-Djava.awt.headless=true` (T145) e, no Windows, `-Dorg.eclipse.swt.browser.DefaultType=edge` (T128). Os `--add-exports` de `java.desktop` ficam (decodificação headless do ImageIO). **Estado (2026-12-20)**: retirados no T143 (`-Dorg.osgi.framework.bootdelegation=com.sun.*,jdk.*`, sem o `vmArgsLin`; o mesmo no `argLine` do SWTBot); a perna Linux do produto, na fase Linux (T154). |
| Aba Vínculos/Links da RCP (`GraphPart` bridgeada, `_partGraph` do `Application.e4xmi`) | Antes do gate (T206) | Apagada: este release não tem grafo na UI de análise (decisão do usuário DS-08, 2026-12-08); volta como plugin opcional da RCP, fora da 004. |
| Neo4j no produto RCP: zip `iped-graph-server-*-neo4j` (servidor Neo4j CE, via `iped-app:classes`), `neo4j-java-driver` com as dependências só dele (`reactive-streams`, `reactor-core`, `netty-*`) e os jars GPL-3.0-or-later da API (`neo4j-graphdb-api` e dependências) | Antes do gate (T144); a API, com a feature 010 | O zip sai com o `iped-app:classes` (PRJ-2 (a)), e o cliente Bolt (`neo4j-java-driver`) sai com o Kharon no T144: a RCP deste release não tem grafo (DS-08). Os jars da API ficam, dormentes, no `iped.rcp.libs` enquanto o `GraphTask` do engine referenciar `org.neo4j.graphdb.Label` (a configuração do caso instancia as tasks na JVM da UI, `Configuration.java:216-220`), e saem com a feature 010 (alcance da DS-08, variante A, decidido pelo usuário em 2026-12-08); tirá-los já na 004, com o engine pulando, com aviso no log, uma task que não carrega (a proposta A+ da linha "DS-08 (jar da API)" do [tasks.md](../tasks.md)), não foi adotado pelo usuário em 2026-12-08. Guarda `RcpGraphFreeProductTest` (T206), com linha de base que só encolhe. O release mantém o `lib/neo4j/` e os jars do Neo4j do processamento como estão, salvo o `neo4j-udc`, que sai do `lib/neo4j/` com o envio de estatísticas de uso do Neo4j desligado no `iped-graph-server` (T247, exceção ao FR-028 e ao alcance da DS-08 aprovada pelo usuário em 2026-12-14, feita na integração da onda 5, 2026-12-19). **Estado (2026-12-20)**: no T144 saíram do `iped.rcp.libs` o zip `iped-graph-server-*-neo4j` (com o `iped-app:classes`) e o `neo4j-java-driver` com `reactive-streams`, `reactor-core`, os `netty-*` e o `netty-tcnative-classes` (nada mais os pede); ficam, dormentes, o `neo4j-graphdb-api` e as seis dependências dele, a linha de base do `RcpGraphFreeProductTest`. |
| `tools/graphviz` (GraphViz 2.38) | Cut-over (T059) — decisão do usuário de 2026-12-08 | Sem consumidor depois do cut-over (só o layout do grafo da UI Swing o usa: `GraphVizIpedResolver`, `GraphVizLayoutUniqueEdges`, `GraphToolBar` e `AppGraphAnalytics`); execution `unpack-graphviz` (`iped-app/pom.xml:215-233`) fora do build default; entrada do `ThirdParty.txt` retirada no mesmo PR. |

## Critérios de aceitação do contrato

1. `mvn -P rcp clean verify` produz `ui/` funcional para win64 e linux64.
2. Caso processado pelo release novo abre por duplo clique na raiz do caso em
   máquina Windows **sem Java instalado** (JRE embarcada via `-vm`).
3. O mesmo caso em compartilhamento de rede somente leitura abre e exibe
   aviso ao tentar gravar bookmark.
4. Remoção de `plugins-ext/*.jar` não impede o boot (US6 cenário 2).
5. O produto sobe com `-Djava.awt.headless=true` em Windows e Linux, sem
   thread AWT/JavaFX depois de exercitar todas as parts e diálogos (FR-031,
   T145).
6. Sem o runtime do `Browser` (WebView2 no Windows, WebKitGTK no Linux), o produto
   abre o caso e degrada só as parts web, com mensagem localizada (T128); o PDF
   mostra o raster da primeira página com aviso (DS-01 (a), T136).
7. O release `mvn -P rcp clean install` contém `ui/progress/` com os 2 jars do
   layout acima (Windows e Linux), e processar uma pasta pequena **sem**
   `IPED_PROGRESS_UI_DIR` abre a janela de progresso SWT (log
   `SWT progress window loaded from …/ui/progress`); `--nogui` inalterado
   (T098, inventário PG-12).
