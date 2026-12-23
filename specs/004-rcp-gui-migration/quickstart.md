# Quickstart — Validação da GUI Eclipse RCP do IPED

**Feature**: `004-rcp-gui-migration` | Guia de build, execução e validação
ponta-a-ponta. Detalhes de design: [plan.md](plan.md), [research.md](research.md),
[contracts/](contracts/).

## Pré-requisitos

- JDK: **Liberica Full 21** (com JavaFX — exigido pelo build raiz, também depois
  do cut-over (`iped-viewers-impl` e `iped-geo` compilam contra ele, FR-028), e pela
  UI Swing legada até o cut-over; a UI RCP não usa JavaFX, FR-031, T143) — em
  Windows deste projeto: `H:\java\LibericaJDK-21-Full` (`JAVA_HOME` apontando
  para ele).
- Maven 3.9+.
- Build raiz instalado no repo local (o reactor Tycho consome os módulos como
  binários):
  ```bash
  mvn clean install -DskipTests
  ```
- Linux (para SWTBot/CI): GTK3 + Xvfb (`xvfb-run`) + WebKitGTK 4.1
  (`libwebkit2gtk-4.1-0`, para o `Browser` das pré-visualizações web, do mapa e
  do PDF). O PDF pede um motor que rode o pdf.js (versão mínima do spike S2,
  research R15.8); abaixo dela, raster da primeira página.
- Windows: runtime Microsoft Edge WebView2 (Evergreen; vem com o Windows 11; no
  Windows 10 e em estações isoladas, o administrador o instala pelo bootstrapper ou
  pelo instalador standalone da Microsoft) para o `Browser` — pré-requisito do
  sistema, que o release não redistribui (DS-03 (a), 2026-12-08).
- Pré-visualização Office (T095, DS-02 (a)): no Windows, o `tools/libreoffice.zip`
  do release, extraído uma vez em `~/.iped/libreoffice6`; no Linux, o LibreOffice do
  sistema numa sessão X11 ou XWayland. Numa sessão Wayland com XWayland, o
  `IPED-SearchApp.sh` do caso exporta `GDK_BACKEND=x11` (desde o T095; opção (a) da
  linha "DS-02 (Wayland)", decisão do usuário de 2026-12-08); aberto direto,
  `GDK_BACKEND=x11 ui/iped-ui`; sem isso, a
  pré-visualização Office degrada. Nas pernas SWTBot fora do release, aponte a
  instalação com `-DlibreOfficePath=<instalação>`.
- Um **caso de referência** processado pelo release corrente (para validação
  de paridade: idealmente ≥ 1 M itens, com imagens, comunicações e eventos
  datados — ver Assumptions da spec). Para smoke rápido, qualquer caso pequeno
  serve.

## Build do produto RCP

```bash
# build full do raiz (publica iped-engine/iped-app no .m2) e depois o reactor Tycho (produto win64 + linux64)
mvn clean install
mvn -f iped-rcp/pom.xml clean verify

# produto materializado em:
#   iped-rcp/products/iped.rcp.product/target/products/iped.rcp.product/
#     win32/win32/x86_64/   e   linux/gtk/x86_64/
```

Release integrado (produto dentro de `target/release/iped-<ver>/ui/`):

```bash
mvn -P rcp clean install   # passada única a partir do raiz: release com ui/ (produto iped-ui)
```

> Lembrete do projeto: sempre `clean` (Eclipse m2e contamina `target/classes`).

## Executar

```bash
# Windows — instalação standalone (abre seletor de caso)
target\release\iped-<ver>\ui\iped-ui.exe

# abrir caso direto
ui\iped-ui.exe H:\casos\caso-teste

# multicase
ui\iped-ui.exe -multicases H:\casos\lista.txt

# a partir de um caso autocontido (fluxo do perito)
H:\casos\caso-teste\IPED-SearchApp.exe   # duplo clique
```

Reset de layout corrompido: apagar `~/.iped/ui-workspaces/<case-id>/` ou
lançar com `-clearPersistedState`.

**Atualização (2026-12-07)**: no produto, até o T203, toda subida sem `-data`, com caso ou
sem, usa a área default `~/.iped/ui-workspaces/default/` (a área por caso não é aplicada:
defeitos T202 e T203 do [tasks.md](tasks.md); a área por caso é a divergência DV-12,
aprovada pelo usuário em 2026-12-22); o reset é apagar essa área, ou a do `-data` quando
houver um, ou lançar com `-clearPersistedState`.

## Cenários de validação (mapeiam as user stories)

| # | Cenário | Comando/ação | Resultado esperado |
|---|---|---|---|
| 1 | **US1 — triage** | Abrir caso de referência; buscar termo conhecido; ordenar por nome; abrir item nos viewers; criar bookmark; exportar seleção | Contagens idênticas à UI atual; viewers renderizam; bookmark persiste e é legível pela UI atual; arquivos exportados idênticos |
| 2 | **US2 — galeria/filtros** | Ativar galeria; combinar categoria + faceta de metadado + bookmark; busca por imagem similar; salvar filtro | Contagens iguais à UI atual em cada passo; rolagem sem travar (SC-004) |
| 3 | **US3 — views especializadas** | Abrir mapa e timeline no caso de referência; o grafo não existe neste release (DS-08): nenhuma aba Vínculos/Links | Mesmos dados da UI atual; seleção sincronizada com a tabela; conjunto plotado no mapa == itens geo do resultado ativo pelo Lucene, desde a primeira exibição (MP-07; D-3 corrigido, DS-06(e)); sem rede o mapa abre sem os tiles e, com fonte que não é do Google, não busca nada no Google nem no unpkg (MP-12; DS-06(a)/(b)); contagens da timeline por período == oráculo de força bruta (`java.time`) nos fusos UTC, `America/Sao_Paulo` e `Europe/Berlin` e == UI atual num fuso de offset fixo (TL-04; DS-07(a)) — achado G11 |
| 4 | **US4 — progresso** | `iped.exe -d <evidência> -o <saída>` | Janela SWT com campos do contrato [progress-ui-events](contracts/progress-ui-events.contract.md); `--nogui` idêntico ao atual |
| 5 | **US5 — workspace** | Rearranjar parts; trocar tema; reiniciar | Layout restaurado em pelo menos 20 reinícios seguidos (SC-005); idioma do caso, como na UI atual (T215); legível a 100/150/200% (AN-07; com dois monitores de escalas diferentes, comportamento registrado e comparado com o da UI atual); tema escuro com contraste ≥ 4,5:1 (números da A6, decisão do usuário de 2026-12-22) no chrome e no conteúdo gerado pela aplicação, com o conteúdo de evidência mostrado como está (AN-06, FR-018) |
| 6 | **US6 — extensão** | Copiar `iped.rcp.sample.view.jar` para `ui/plugins-ext/`; reabrir; depois remover | View aparece com seleção funcionando (SC-007); remoção não quebra o boot |
| 7 | **Edge — mídia RO** | Abrir caso em pasta marcada somente leitura | Abre; aviso ao gravar bookmark |
| 8 | **Edge — concorrência** | Duas instâncias no mesmo caso (rede); duas UIs de casos diferentes abertas juntas, cada uma pelo seu `IPED-SearchApp` (atualização de 2026-12-07) | As duas abrem lado a lado, como no legado (decisão do usuário de 2026-12-22, U1 (i) e DV-12; depois do T203). Mesmo caso: a segunda instância numa área de workspace própria, com o layout padrão na primeira vez e, depois, com o que ela guardou, leitura nas duas, bookmarks visíveis após recarregar e lock de escrita atual (IB-08). Casos diferentes: cada uma na área do seu caso |
| 9 | **FR-002 — multicase** | `ui\iped-ui.exe -multicases H:\casos\lista.txt` (2+ casos) | Contagens, filtros e bookmarks com a mesma semântica da UI atual |
| 10 | **FR-029 — quase-ao-vivo** | Durante processamento, abrir análise pela janela de progresso | Dados consolidados visíveis; atualização a cada consolidação; processamento sem atraso (FR-030, medido pelo protocolo da research R14 no T056) |
| 11 | **FR-031 — somente SWT/JFace** | Produto com `-Djava.awt.headless=true` (padrão desde o T145); abrir todas as parts e diálogos; `mvn -f iped-rcp/pom.xml verify` | Nenhuma janela, diálogo ou thread AWT/Swing/JavaFX (sonda `ToolkitProbe`); varredura de bytecode estrita verde (AN-08) |
| 12 | **Runtimes do `Browser` ausentes e presentes** | Windows sem WebView2 (VM de teste) ou Linux sem `libwebkit2gtk-4.1-0`; abrir item HTML, e-mail, PDF e o mapa; com o runtime presente, Ctrl+B com o foco dentro do HTML, menu de contexto e Voltar num item HTML depois de outro, F12 | Sem runtime: mensagem localizada nas parts web, o PDF no raster da primeira página com aviso e o resto da UI funcional (VW-10, DS-03 (a)); com o runtime: nenhuma requisição originada pela página de evidência, com o DevTools fechado (VW-29), salvo, depois do passo "T137 (b)", as navegações e as conexões especulativas aos hosts do Google Maps da lista de desvio do proxy morto — o resíduo aceito pelo usuário em 2026-12-16, exceção datada do FR-011 —, atalhos de janela ativos com o foco no `Browser` (KB-07), menu padrão do motor e DevTools nos viewers de evidência e Voltar sem trocar o item mostrado (DS-05 (b), DV-86/DV-87), e o mapa sem menu de contexto (DV-99) |

## Testes automatizados

```bash
# testes de bundle + SWTBot (Linux: sob Xvfb)
mvn -P rcp verify -DskipUiTests=false -Dcase.dir=<cópia descartável do caso>   # tycho-surefire incluso; sem -DskipUiTests=false o SWTBot é pulado
xvfb-run -a mvn -P rcp -pl :iped.rcp.tests.swtbot verify -DskipUiTests=false -Dcase.dir=<cópia descartável do caso>

# harness de paridade headless (compara contagens com baseline)
mvn -P rcp -pl :iped.rcp.tests.parity verify -Dcase.dir=<cópia descartável do caso de referência>
```

Suíte completa (paridade + SWTBot), como no gate da revisão de 2026-11-29
(`f6a70836f`, ~9–10 min; na onda 6, em 2026-12-22, ~70 min). Use uma **cópia descartável** do caso de referência:
o produto grava no caso aberto, como a UI Swing: a primeira abertura de um caso
processado antes do merge do upstream (`250918a74`) atualiza no lugar o schema do
`sleuth.db` (9.3 → 9.6); a cada abertura em que um caminho de imagem gravado no
`sleuth.db` não existe, a relocalização automática do engine grava nele os caminhos
que achou pelo caminho relativo ao caso (`IPEDSource.java:212-213,636-718`, nas duas
UIs); e, quando o usuário relocaliza uma fonte movida, a UI grava o mapeamento do
contêiner em `iped/data/newDataSourceLocations.txt` (T125, DS-11 (b)) ou os caminhos
novos da imagem do Sleuthkit no `sleuth.db` (T209, CI-09 (a)) (linha CI-02 do
inventário; escritas nomeadas no FR-004 desde a decisão do usuário de 2026-12-22, I1). A
timeline SWT não grava no caso (sem cache persistido, DS-07(g)), e o grafo, que gravava
em `iped/neo4j`, saiu da RCP (T206).

```bash
mvn -B -f iped-rcp/pom.xml clean verify -DskipUiTests=false \
    -Dcase.dir=<cópia do caso de referência> \
    -Dcase.dir2=<segunda cópia> \
    -Diped.install.dir=<repo>/target/release/iped-4.4.0-SNAPSHOT \
    -Diped.rcp.tests.network=true \
    -Dui.log4j=file:///C:/<pasta>/log4j2.xml   # opcional; só no harness SWTBot
```

Sem `-Dcase.dir2`, as pernas de dois casos são puladas; sem `-Diped.rcp.tests.network=true`,
as três pernas que alcançam a internet também (`iped-rcp/CLAUDE.md` §12.1).

`-Dui.log4j` recebe a URL da configuração log4j2 do harness SWTBot; sem ela,
esse harness não grava INFO/WARN do código RCP (o harness de paridade ignora a
property e usa o próprio `log4j2-test.xml`). No Windows use `file:///C:/...`:
o log4j 2.26.1 lê `C:/...` como uma URL de esquema `c:`, recusa com "Invalid
URL" e não grava nada.

Opt-ins, pernas do `DropinExtensionTest` em execuções separadas e limpeza dos
testes: `iped-rcp/CLAUDE.md` §12.1.

## Gates de aceitação (antes do cut-over)

1. `parity-inventory.md` 100% `paridade` ou `divergência justificada` aprovada,
   contadas pelas Regras do inventário (SC-001), incluindo interoperabilidade de
   bookmarks (SC-009), aparência nativa por tela AN-01..AN-08 (SC-010) e o §19.
2. Medições SC-002/003/004 e do FR-030 registradas no `perf-report.md` contra a
   UI atual no mesmo hardware (T056), sobre o produto do gate (depois do T145).
3. Sessão de 8 h sobre o caso de referência dentro dos limites do SC-008 (T057),
   sobre o mesmo produto.
4. Critérios dos 3 contratos verificados em Windows e Linux.
5. PT-BR e EN sem chaves cruas em todas as telas (SC-006).
6. UI somente SWT/JFace: varredura estrita e sonda de runtime verdes (FR-031,
   T145).
7. Cenários 1–12 deste guia em Windows e Linux: executados na validação final do T061,
   depois do cut-over T059 (não são pré-requisito do T058).

Os itens 2 e 3 (T056, T057) e o T055 são pré-requisitos do gate T058 (regra única
I3, 2026-11-30).
