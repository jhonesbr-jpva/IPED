# Inventário de candidatos ao upstream (IPED)

## Escopo e método

- **Data do retrato**: 2026-12-13.
- **Fork**: branch `004-rcp-gui-migration` em `1ea06a897` (650 commits sobre a base, 25 deles merges) mais a onda 5 em andamento, `w5/main` fixado em `1c10cdb7c` (35 commits a mais, lidos só pelos objetos do git, porque uma lane ainda faz commits lá). O branch carrega as features 003 (Java 21), 001 (YARA-X) e 004 (GUI RCP), com a 005 (wizard de Novo Caso) mesclada, o merge do upstream de 2026-11-29 e as exceções ao FR-028 aprovadas pelo usuário (T210–T213 em 2026-12-09; T242 em 2026-12-13, ainda sem código).
- **Base de comparação**: o `master` do upstream em `7af4f001a` (base de merge; igual ao `master` local e ao `upstream/master` da última busca, de 2026-11-28). Toda citação de código do upstream usa `arquivo:linha` nesse commit; mudanças do fork citam o commit (SHA curto e assunto) nos detalhes.
- **Estado do upstream**: conferido em modo leitura no GitHub em 2026-12-13, sem fetch: head `75fff422e` (2026-12-12), 480 commits e 43 merges de PR depois da base, última versão publicada 4.3.1, 53 PRs abertos. As mudanças do upstream depois da base foram lidas nos diffs desses 43 merges; issues e PRs, por busca.
- **Fora do escopo**: os branches 009 e 010 do fork (o 010 aparece só onde um item da 004 veio dele: T210, T211 e T212) e os demais branches do fork; os artefatos do Spec Kit, que constam de "Não enviar".
- **Método**: seis varreduras em modo leitura (código dos módulos do engine; módulos do lado da aplicação; spec e documentação; features; histórico de commits; estado do upstream) produziram candidatos. Este arquivo junta as seis: o mesmo assunto visto por ângulos diferentes vira um item só, com todos os commits; o que mistura correção do upstream com costura do fork foi separado; contradições entre as varreduras foram resolvidas no próprio git (código em `7af4f001a` e diffs dos merges do upstream); e cada item foi conferido contra o estado do upstream. Nenhum achado foi descartado em silêncio: cada um está numa tabela de itens, em "Não enviar" ou junto de outro item.
- **Nada foi enviado ao upstream.** A decisão sobre cada item é do usuário; a coluna "Decisão do usuário" começa como "(a decidir)" em todas as linhas. O fork só faz commits locais: qualquer issue, PR ou relato ao upstream é ação do usuário.

## Estado do upstream que afeta vários itens

- **PRs já enviados a partir do fork**: #2889 (Spec Kit; aberto no repositório errado e fechado no mesmo dia pela mesma conta que o abriu, "Wrong repository"), #2900 (YARA-X; aberto, aguardando resposta do fork a uma pergunta de 2026-11-17), #2903 (Java 21; fechado em 2026-11-17 em favor do #3036, que portou partes dele com crédito; levava também `4db5fa4a0` Fix contact grouping in graph post-import e `da86288f1` Harden Bolt graph snapshots and post-import failure handling, que não estão na 004 nem no w5) e #2938 (timeouts do ImageMagick, #2905; mesclado em 2026-09-18, já na base).
- **Java 25 LTS**: o #3036 (mesclado em 2026-12-05, fecha o #1522) levou o upstream para Java 25, Lucene 10.6, Neo4j 2026.10.1 embutido, SLF4J 2, IcePDF 8, BouncyCastle 1.87 `jdk18on`, BOMs de Jackson, Netty e Jersey, JNA 5.19.1, lançadores pelo `launch4j-maven-plugin`, JRE 25 baixado da BellSoft, `PngImageParser` e `WebKitNetworkGuard`. A descrição do #3036 credita ao PR #2903 do fork o alinhamento do Jersey, a remoção do FST, o zstd-jni 1.5.x, a troca de `scala.Array.copy`, as trocas de `DatatypeConverter` por hex e Base64 e os lançadores pelo launch4j. Por isso todo o grupo F já está resolvido no upstream.
- **Rebase obrigatório**: qualquer PR tem de sair do `master` atual do upstream (`75fff422e` ou depois), nunca do branch do fork. Fora de `iped-rcp/`, `specs/`, `.specify/` e `.claude/`, 54 arquivos mudaram nos dois lados depois da base, a maioria pelo #3036 e pelos PRs de catálogo (#3138, #3169, #3177, #3181). Casos processados pelo upstream atual (índice Lucene 10) não abrem no fork (Lucene 9.2), e a RCP chama APIs do Lucene que o 10 removeu.
- **Áreas em movimento**: PR aberto #3189 (Tika 4.3.0, 310 arquivos); #3113 (versão do analisador Lucene e `ChildProcessArgs` para caminhos fora do ANSI); #3169 (espaços das bordas tirados de todos os catálogos) e #3045/#3163 (catálogos pl_PL); #3170 (sufixos K/M/G/T nas configurações) e #3179 (perfis fastmode e triage); exportações refeitas (#3159, #3177, #3181); ordenação de colunas no engine (#3180); LibreOffice com o plugin X11 no Linux (#3140); trocas de dependências (commons-lang3, JEXL, GeoTools 35.2, Google Cloud Speech).
- **Interface**: nenhuma issue, PR ou discussão sobre uma UI em Eclipse RCP/SWT; o upstream segue investindo em Swing/JavaFX (PRs abertos #3211, #3100, #3102, #3110, #2766, #2787, #2816, #2163, #3062, #2998, #2094 e #3195); as Discussions estão habilitadas; a issue #23 (UI para configurar e iniciar o processamento) segue aberta, com o PR #1341 parado desde 2024.

## O que não foi verificado

- Nada foi executado (build, teste ou UI), nem em Java 11, nem em 21, nem em 25: "presente no upstream" vem da leitura do código em `7af4f001a` e dos diffs dos merges posteriores; os commits do upstream que não são merges não foram lidos um a um.
- O conteúdo das Discussions do upstream não foi pesquisado; das revisões do #2903 e dos comentários do #3189, só o estado.
- As listas de arquivos dos PRs abertos vieram limitadas aos 100 primeiros, em ordem alfabética: o #3189, o #3195 (que tira as marcas `$NON-NLS` de todo o código) e o #3211 podem mexer em outros arquivos dos itens, além dos citados.
- As decisões do usuário de 2026-12-13 (aprovação do T242; opção (a) do item (5) do T206) ainda não estão nos objetos do git lidos (`1c10cdb7c`); vêm do contexto desta rodada. O `w5/main` depois de `1c10cdb7c` não foi lido.
- O §18 do `parity-inventory.md` (cerca de 120 divergências) foi varrido só nas linhas que citam defeito do legado; os cerca de 560 commits que tocam só `iped-rcp/`, `specs/`, `.specify/`, `.claude/` ou os `CLAUDE.md` foram classificados pelo assunto.
- Afirmações de tempo de execução não conferidas: se o Neo4j 5.26 embutido no servidor de grafo do fork envia relatórios de uso com a configuração atual (UP-065); se as JVMs de conversão de PDF do upstream atual gravam temporários fora do `indexTemp` (UP-005).

## Como ler

- **ID**: `UP-001` em diante, estáveis; um ID nunca é reaproveitado (ver "Manutenção").
- **Grupos**: (A) correções prontas que se aplicam ao código do upstream (UP-001 a UP-011); (B) defeitos do upstream sem correção pronta (UP-012 a UP-054 e UP-087 a UP-089); (C) segurança, por canal privado (UP-055 e UP-056); (D) catálogos e licenças de terceiros (UP-057 a UP-061); (E) funcionalidades e infraestrutura (UP-062 a UP-068); (F) itens que só fazem sentido depois da migração para o Java 21 (UP-069 a UP-081); (G) itens futuros (UP-082 a UP-086 e UP-090). Em cada grupo, os itens que ainda se aplicam vêm em geral primeiro; no grupo B, os defeitos do mapa ficam juntos (UP-025 a UP-033), os já resolvidos no upstream vêm depois (UP-046 a UP-052), seguidos dos dois sem envio por outro motivo (UP-053 e UP-054), e os itens acrescentados na auditoria (UP-087 a UP-089) fecham o grupo.
- **Tipo**:
  - Correção pronta: o fork tem o código (commit) e, em geral, testes.
  - Defeito (relato): defeito do upstream sem correção pronta no fork; a correção sugerida vai no relato.
  - Segurança: defeito com impacto de segurança.
  - Catálogo: linha dos catálogos de mensagens (`iped-app/resources/localization/`).
  - Licenças: `ThirdParty.txt` e textos em `licenses/`.
  - Funcionalidade: capacidade nova.
  - Build/infra: POMs, dependências, CI, JRE, lançadores.
  - Testes e ferramentas: testes ou verificadores reaproveitáveis.
  - Ideia: técnica ou desenho do fork que pode virar contribuição, sem código pronto para o upstream.
- **Situação no fork**:
  - Pronto (no branch): commit em `004-rcp-gui-migration` até `1ea06a897`.
  - Pronto (w5): commit só no `w5/main` (até `1c10cdb7c`).
  - Correção pronta fora da 004: commit do fork fora do branch e do `w5/main` (por exemplo, num PR já enviado).
  - Em andamento: código parcial ou tarefa aberta.
  - Aprovado, a implementar: aprovado pelo usuário, sem código ainda.
  - Proposta pendente: tarefa de proposta no `tasks.md` à espera da aprovação do usuário.
  - Corrigido só na RCP / Planejado só na RCP: o fork trata o defeito só na GUI nova; a UI Swing do upstream segue com ele.
  - Planejado: trabalho previsto no fork (tarefa aberta ou decisão pendente), sem código ainda.
  - Só registrado: achado anotado no spec ou na documentação, sem tarefa de código.
  - Não se aplica: não há mudança do fork.
- **Aplica-se ao upstream** (em `75fff422e`):
  - Sim, como está: o código no ponto do defeito não mudou depois da base; a mudança aplica com rebase trivial.
  - Sim, com rebase: o arquivo mudou no upstream depois da base, fora do ponto do defeito; adaptar.
  - Sim, reimplementar: o commit do fork mistura partes só do fork; refazer só a parte do upstream.
  - Reconferir: o upstream mexeu na área depois da base; confirmar no upstream atual antes de decidir.
  - Depende de ...: só faz sentido depois de outra coisa.
  - Não: já corrigido (PR): resolvido no upstream depois da base (ou já na base); "Não: superado" quando o upstream resolveu de outro jeito.
  - Variações com qualificador (por exemplo, "Sim, em parte", "Sim (decisão de desenho)", "Sim, mas inalcançável") seguem o valor principal; o motivo vem entre parênteses.
- **Esforço**: P (pequeno: até cerca de um dia, poucos arquivos), M (médio: alguns dias, vários arquivos ou testes novos), G (grande: semanas, desenho a combinar com os mantenedores).
- **Recomendação** (sugestão, não decisão):
  - PR: abrir pull request com os testes.
  - Issue + PR: abrir issue com o relato e um PR com a correção.
  - Issue: só o relato, com a correção sugerida.
  - Comentar #N: comentar numa issue ou num PR já aberto no upstream.
  - Privado (GHSA): relato privado por GitHub Security Advisory, não issue pública.
  - Discutir: abrir uma discussão (Discussions) ou issue de proposta antes de qualquer código.
  - Reconferir: confirmar no upstream atual antes de decidir.
  - Esperar (fim da 004): reavaliar no fim da feature 004.
  - Não enviar: nada a enviar; o motivo vem entre parênteses (já no upstream, inalcançável no upstream, não confirmado).
  - Um qualificador entre parênteses, como "(opcional)" ou "(baixa prioridade)", não muda o valor principal.
- **Decisão do usuário**: "(a decidir)" em todas as linhas; o usuário preenche ao analisar.

## Resumo

- **Itens**: 90, assim distribuídos: (A) 11, (B) 46, (C) 2, (D) 5, (E) 7, (F) 13 e (G) 6; mais 20 linhas em "Não enviar".
- **Por tipo**: Defeito (relato) 48; Correção pronta 12; Build/infra 11; Funcionalidade 5; Catálogo 3; Licenças 3; Ideia 4; Segurança 2; Testes e ferramentas 2.
- **Por recomendação**: Issue + PR 16; PR 12; Issue 11; Comentar 7; Discutir 5; Esperar (fim da 004) 6; Reconferir 4; Privado (GHSA) 2; Não enviar 27 (25 já no upstream, 1 inalcançável no upstream e 1 não confirmado).
- **O que o upstream já resolveu**: 25 itens. O #3036 (Java 25), com o #3174 no CI, cobre todo o grupo F, com crédito ao PR #2903 do fork em seis pontos (alinhamento do Jersey, remoção do FST, zstd-jni, `scala.Array`, trocas de `DatatypeConverter` e lançadores pelo launch4j); o #3113 resolveu o T165, o #3169 o T182, o #3181 os três defeitos de exportação e o #3140 o plugin do LibreOffice no Linux. No rebase, as propostas T165, T182, T205, T217, T219, T236 e T238 do fork podem ser fechadas com a versão do upstream.
- **Itens para decidir primeiro** (sugestão, não decisão: baratos, independentes e com defeito claro no upstream):
  1. UP-001: hashes errados no item seguinte depois de uma falha de leitura na `HashTask` (correção e 30 testes prontos; arquivo idêntico no upstream).
  2. UP-012: `phone-region` "auto" derruba o IPED com um locale sem país (a issue pode ir já; o PR quando a lane B fizer o commit).
  3. UP-002: cache do Chromium resolvido contra homônimos apagados (correção e testes prontos; combinar com o PR #3189).
  4. UP-055: cliente BFAC que aceita qualquer certificado (relato privado; a decisão T114 já inclui o relato).
  5. UP-062 e UP-063: responder no PR #2900, que espera o fork desde 2026-11-17 (oferecer separar o `--yara-only`).
  6. UP-015: comentar na issue #2726 com a causa raiz e mandar a correção do `loadState`.
  7. UP-003: `PythonParser` com `ImportError` (PR pequeno).
  8. UP-004: trava do build do cache da timeline (PR pequeno).
  9. UP-016 e UP-017: tecla de bookmark no id -1 e arquivo aberto no `Util.readObject` (PRs pequenos no engine).
  10. UP-057 e UP-058: uma linha de catálogo e três de código (PRs pequenos).

## Tabela de itens

### (A) Correções prontas que se aplicam ao código do upstream

| ID | Item | Tipo | Módulos | Origem (tarefa, feature, commits) | Situação no fork | Aplica-se ao upstream | Esforço | Recomendação | Decisão do usuário |
|---|---|---|---|---|---|---|---|---|---|
| UP-001 | HashTask: zerar os digests do worker depois de uma leitura que falha ou é interrompida | Correção pronta | iped-engine | T212 (exceção ao FR-028); porte do 3cce9520c do 010; `367b8c18e` | Pronto (no branch) | Sim, como está (HashTask idêntico em `75fff422e`; ajustar o Mockito do teste) | P | Issue + PR | (a decidir) |
| UP-002 | Cache do Chromium/Discord: arquivos vivos antes dos homônimos apagados; placeholder do log | Correção pronta | iped-parsers | T211 (exceção ao FR-028); porte do a5c724030 do 010; `62ae1af67` | Pronto (no branch) | Sim, com rebase (`CacheEntry` mudou no #3036; #3189 aberto mexe no `CacheIndexParser`) | P | Issue + PR | (a decidir) |
| UP-003 | PythonParser: desativar o script que falha com ImportError em vez de derrubar o TikaConfig | Correção pronta | iped-parsers | T090 (merge do upstream); `04686702c` (parte) | Pronto (no branch) | Sim, reimplementar (commit misto; arquivo mudou no #3036 e no #3169, fora do trecho) | P | PR | (a decidir) |
| UP-004 | Timeline Swing: espera com guarda no build do cache (lost wake-up) e nomes de evento antes do build | Correção pronta | iped-app | T076, T077, DS-07; `5c6fc95bb` (parte); opcional `6b4ddadb4` (parte) | Pronto (no branch) | Sim, reimplementar (separar da costura `GUIHost`; `IndexTimeStampCache` intacto no upstream) | P | Issue + PR | (a decidir) |
| UP-005 | JVMs externas de conversão de PDF (DocThumbTask, PDFToImage) sem `-Djava.io.tmpdir` | Correção pronta | iped-engine, iped-parsers | T213 (parte); `717aef92e` (parte) | Pronto (no branch; T213 fechado no w5) | Reconferir (resíduo visto no código de `75fff422e`; falta uma rodada no Java 25) | P | Reconferir (depois PR) | (a decidir) |
| UP-006 | Processamento sem `--nogui` numa JVM headless: progresso no console em vez de erro | Correção pronta | iped-app | T039, FR-026, PG-16; `a491c34b8` (parte) | Pronto (no branch) | Sim, reimplementar (só o ramo headless, sem a janela SWT) | P | PR | (a decidir) |
| UP-007 | Messages (iped-api): busca limitada da pasta `localization/` e erro claro em vez de NPE | Correção pronta | iped-api | T065; `88b35c422` (parte) | Pronto (no branch) | Sim, reimplementar (sem a propriedade `iped.localization.dir`, só do fork, se o upstream não quiser) | P | PR (baixa prioridade) | (a decidir) |
| UP-008 | GraphImportRunner: aceitar só arquivos `import-tool-args-<sufixo>.txt` | Correção pronta | iped-engine | T210 (parte); `f992d8822` (parte) | Pronto (no branch) | Sim, com rebase (o arquivo mudou no #3036; o filtro não) | P | PR (opcional) | (a decidir) |
| UP-009 | Exclusão do `bcprov-jdk18on` trazido pelo minio 8.6.0 | Build/infra | iped-engine | merge do upstream; `881d0b2b7` | Pronto (no branch) | Não: já corrigido (#3036) | P | Não enviar (já no upstream) | (a decidir) |
| UP-010 | gson 2.10.1 do iped-bfac rebaixa o gson do release | Build/infra | iped-bfac | merge do upstream; `2c67b3e85` (parte) | Pronto (no branch) | Não: já corrigido (#3036) | P | Não enviar (já no upstream) | (a decidir) |
| UP-011 | RegexTask: cache ilegível tratado como ausência e reconstruído | Correção pronta | iped-engine | 003 (T014); `58ba4c541` (parte) | Pronto (no branch) | Não: já corrigido (#3036, portado do PR #2903) | P | Não enviar (já no upstream) | (a decidir) |

### (B) Defeitos do upstream sem correção pronta

| ID | Item | Tipo | Módulos | Origem (tarefa, feature, commits) | Situação no fork | Aplica-se ao upstream | Esforço | Recomendação | Decisão do usuário |
|---|---|---|---|---|---|---|---|---|---|
| UP-012 | `phone-region` "auto" com locale sem país (C.UTF-8) derruba o processamento e a abertura de casos | Defeito (relato) | iped-engine | T242 (aprovado em 2026-12-13), T154; registro `5aab452c4` (w5) | Aprovado, a implementar | Sim, como está | P | Issue + PR (issue já; PR com o commit da lane B) | (a decidir) |
| UP-013 | Web API com dois ou mais casos TSK: leitura robusta presa ao `sleuth.db` do primeiro caso | Defeito (relato) | iped-engine | T220 (causa raiz), CI-10; RCP: `0708b5868` (w5) | Corrigido só na RCP (w5; T220 aberto) | Sim, com rebase (o `SleuthkitClient` mudou no #3036 e no #3113, e o `SleuthkitInputStreamFactory` no #3113; o `tskDb` estático e o `AtomicBoolean` seguem) | P | Issue + PR | (a decidir) |
| UP-014 | `IPEDMultiSource.baseDocCache` estático e nunca limpo: o addSource da Web API mapeia itens no caso errado | Defeito (relato) | iped-engine | T158 (achado 2), T120 | Só registrado | Sim, com rebase (arquivo mudou no #3113, fora do campo) | P | Issue + PR | (a decidir) |
| UP-015 | `MultiBitmapBookmarks.loadState(File)`: bookmarks carregados gravam no caso de origem e os caches não são invalidados | Defeito (relato) | iped-engine | T179 (proposta), BM-06, DV-53; registro `62b639619` | Proposta pendente | Sim, como está (causa raiz da issue aberta #2726) | M | Comentar #2726 (e PR) | (a decidir) |
| UP-016 | Multicaso: tecla de bookmark gravada no id -1 das fontes sem o bookmark | Defeito (relato) | iped-engine | T167 (proposta), KB-04; registro `097b497eb` | Proposta pendente | Sim, como está | P | Issue + PR | (a decidir) |
| UP-017 | `Util.readObject` deixa o arquivo aberto quando falta o cabeçalho da serialização | Defeito (relato) | iped-engine | T180 (proposta); registro `62b639619` | Proposta pendente | Sim, com rebase (`Util.java` mudou fora do método) | P | PR | (a decidir) |
| UP-018 | `BitmapBookmarks`: `orNot` limitado pela cardinalidade em vez do último id | Defeito (relato) | iped-engine | T181 (proposta), BM-04; registro `62b639619` | Proposta pendente | Sim, como está | P | Issue + PR (baixa prioridade) | (a decidir) |
| UP-019 | UI Swing: "[Sem bookmarks]" junto com bookmarks ignora a seleção no formato não bitmap | Defeito (relato) | iped-app | DV-05, AR-03 | Corrigido só na RCP | Sim, como está | P | Issue | (a decidir) |
| UP-020 | HashTask: contador `int` do eDonkey estoura acima de 2 GiB | Defeito (relato) | iped-engine | T212 (deixado de fora); T096 do 010 | Só registrado | Sim, como está | P | Issue (ou junto do UP-001) | (a decidir) |
| UP-021 | Viewer de Office: `soffice` vivo e temporários do LibreOffice no Windows sem WMIC | Defeito (relato) | iped-viewers, iped-utils | T237 (proposta), DV-84, T095; registro `66f7909db` | Proposta pendente | Sim, com rebase (arquivo mudou no #3140 e no #3036) | M | Issue + PR | (a decidir) |
| UP-022 | Timeline Swing: deslocamento bruto sem horário de verão e precedência em `time % 24 * 3600000` | Defeito (relato) | iped-app | DS-07, DV-100, T140, T141 | Planejado só na RCP | Sim, com rebase (o #3036 mexeu nos arquivos sem tocar nessa lógica) | M | Issue + PR | (a decidir) |
| UP-023 | Timeline Swing: "antes de" começa em 1970 e o rótulo usa o ano da semana `YYYY` | Defeito (relato) | iped-app | DV-101 | Planejado só na RCP | Sim, como está | P | PR | (a decidir) |
| UP-024 | Timeline Swing: diálogo de intervalo usa `Calendar.HOUR` (PM vira AM) e formata no fuso da JVM | Defeito (relato) | iped-app | DV-102 | Planejado só na RCP | Sim, como está | P | PR | (a decidir) |
| UP-025 | Mapa Swing D-1: itens com várias localizações (ids repetidos, prefixo `marker_` duplicado, lote abortado) | Defeito (relato) | iped-geo | D-1, DV-92, T137 | Planejado só na RCP | Sim, com rebase | M | Issue (conferir antes o #2088) | (a decidir) |
| UP-026 | Mapa Swing D-2: realce de toda a faixa do evento de seleção | Defeito (relato) | iped-geo | D-2, DV-93 | Planejado só na RCP | Sim, como está | P | Issue + PR | (a decidir) |
| UP-027 | Mapa Swing D-3: primeira exibição sem os filtros da UI nem a ordem da tabela | Defeito (relato) | iped-geo, iped-app | D-3, DV-94 | Planejado só na RCP | Sim, como está | P | Issue | (a decidir) |
| UP-028 | Mapa Swing D-4: chave nova do Google não aplicada durante a sessão | Defeito (relato) | iped-geo | D-4, DV-95 | Planejado só na RCP | Reconferir (o #3036 acrescentou o ramo `googleScriptsLoaded`) | M | Reconferir | (a decidir) |
| UP-029 | Mapa Swing D-5: rótulo da ordenação ("none" e a ordem anterior) | Defeito (relato) | iped-geo | D-5, DV-96 | Planejado só na RCP | Sim, como está | P | Issue | (a decidir) |
| UP-030 | Mapa Swing D-9: feição GeoJSON do líder anterior continua desenhada | Defeito (relato) | iped-geo | D-9, DV-98 | Planejado só na RCP | Sim, como está | P | Issue + PR | (a decidir) |
| UP-031 | Mapa Swing: Leaflet e markercluster vêm do unpkg (mapa em branco sem rede) | Defeito (relato) | iped-geo | DV-88, DV-89, DS-06 | Planejado só na RCP | Sim, em parte (o #3036 já carrega o Google só com fonte Google) | M | Issue | (a decidir) |
| UP-032 | Mapa Swing D-6: tema escuro desligado (#1443) e exceção benigna do `applyLightTheme` | Defeito (relato) | iped-geo | D-6, DV-90, DS-06 (c) | Planejado só na RCP | Sim (já citado na issue #1443) | P | Comentar #1443 (opcional) | (a decidir) |
| UP-033 | Mapa Swing D-8: KML exportado no charset padrão sob cabeçalho UTF-8 | Defeito (relato) | iped-geo | D-8, DV-97 | Planejado só na RCP | Não: já corrigido (#3036) | P | Não enviar (já no upstream) | (a decidir) |
| UP-034 | Menu de valores da célula: "vazio/não vazio" em campo numérico com nome escapado deixa consulta nula e trava as listagens | Defeito (relato) | iped-app | DV-80, T187, TB-17 | Corrigido só na RCP | Sim, como está | P | Issue + PR | (a decidir) |
| UP-035 | Menu de valores da célula: três esquisitices (data "igual a", categoria traduzida, valor truncado) | Defeito (relato) | iped-app | T216 (proposta), T187; registro `c288c5bdc` | Proposta pendente | Sim, como está | M | Issue | (a decidir) |
| UP-036 | AppMain: `-multicases` sem valor lança `ArrayIndexOutOfBoundsException` e a mensagem cita `args[1]` | Defeito (relato) | iped-app | DV-120, T198 | Corrigido só na RCP (shim) | Sim, com rebase (o trecho não aparece nos diffs do #3036 e do #3113) | P | Issue + PR | (a decidir) |
| UP-037 | Grafo Swing: "filtrar arestas selecionadas" lança NPE com UUID fora do caso | Defeito (relato) | iped-app | DV-19, GR-04 | Não se aplica (grafo fora da RCP, DS-08) | Sim, como está | P | PR | (a decidir) |
| UP-038 | Viewer de imagem: rotação de imagens indexadas com cores erradas e de `TYPE_CUSTOM` com exceção; brilho de imagem de 1 a 4 bits lança na EDT; TIFF ignora os filtros ao trocar de página | Defeito (relato) | iped-viewers, iped-utils | DV-32, DV-34, DV-122, T132 | Corrigido só na RCP (em andamento) | Sim, como está | P | Issue | (a decidir) |
| UP-039 | Viewers HTML: Voltar/Avançar e links levam à página vazia ou a temporários apagados | Defeito (relato) | iped-viewers | DV-87, T128 | Planejado só na RCP | Reconferir (`HtmlViewer` reescrito no #3036 e no #3113) | M | Reconferir | (a decidir) |
| UP-040 | Bookmarks de caso somente leitura: backups do cookie numa pasta `bkp` comum a todos os casos | Defeito (relato) | iped-engine | T151 | Só registrado | Sim, como está | P | Issue | (a decidir) |
| UP-041 | `AbstractViewer.scrollToNextHit(forward, wrap, updater)` chama a si mesmo | Defeito (relato) | iped-viewers | iped-viewers/CLAUDE.md | Só registrado | Sim, como está | P | PR | (a decidir) |
| UP-042 | Pós-importação do grafo: agrupamento de contatos põe a evidência no mapa errado e não cria o último grupo | Defeito (relato) | iped-engine | revisão da 003; cópia em `9196ad87c` | Correção pronta fora da 004 (na cópia do fork: `4db5fa4a0`, do PR #2903, fechado) | Depende do PR aberto #3151, que remove a passada | P | Comentar #3151 | (a decidir) |
| UP-043 | Abrir um caso grava nele (schema e caminhos da imagem no `sleuth.db`, `PasswordPerImage.txt`, novas localizações, cache da timeline) | Defeito (relato) | iped-engine, iped-app | T057, T060, DS-11, DV-103, FR-004, I1 (nota de 2026-12-12), CI-02, T209 | Só registrado | Sim (decisão de desenho) | G | Discutir | (a decidir) |
| UP-044 | Configuração do engine global ao processo: multicaso e Web API usam as configurações do primeiro caso | Defeito (relato) | iped-engine | T120, CI-04, T158 | Planejado (decisão T120 pendente) | Sim (decisão de desenho) | G | Discutir | (a decidir) |
| UP-045 | Relatórios lançados pela UI deixam `%TEMP%/iped-start/<pid>.tmp` | Defeito (relato) | iped-app | T190, T059 | Só registrado | Reconferir (a pasta por rodada do #3036 deve recolher o arquivo) | P | Reconferir | (a decidir) |
| UP-046 | Miniaturas SVG com timeout no ImageMagick externo | Defeito (relato) | iped-engine, iped-utils | 003 (relatório de implementação §5) | Só registrado | Não: já corrigido (#2905, pelo PR #2938 do fork, na base) | P | Não enviar (já no upstream) | (a decidir) |
| UP-047 | `SleuthkitClient` espera para sempre um `SleuthkitServer` que morreu | Defeito (relato) | iped-engine | T165 (proposta, adiada em 2026-12-05); registro `af468b907` | Proposta pendente | Não: já corrigido (#3113) | M | Não enviar (já no upstream) | (a decidir) |
| UP-048 | Lista de arquivos em CSV do relatório com fuso instável (`Date.toString`) | Defeito (relato) | iped-engine | T217 (proposta); registro `c288c5bdc` | Proposta pendente | Não: já corrigido (#3036) | P | Não enviar (já no upstream) | (a decidir) |
| UP-049 | Exportação Swing: laço infinito quando a subpasta numerada não pode ser criada | Defeito (relato) | iped-app | DV-63, T152 | Corrigido só na RCP | Não: já corrigido (#3181) | P | Não enviar (já no upstream) | (a decidir) |
| UP-050 | Exportação para ZIP: cancelamento mostra e aplica o MD5 do ZIP parcial; ZIP aberto depois de erro | Defeito (relato) | iped-app | DV-63, T152 | Corrigido só na RCP | Não: já corrigido (#3181) | P | Não enviar (já no upstream) | (a decidir) |
| UP-051 | Sufixo MD5 do modo triagem por `lastIndexOf(".zip")` no caminho inteiro | Defeito (relato) | iped-app | DV-117, T191 | Corrigido só na RCP | Não: já corrigido (#3181) | P | Não enviar (já no upstream) | (a decidir) |
| UP-052 | Viewer de Office no Linux só registra que falta `SAL_USE_VCLPLUGIN=gen` | Defeito (relato) | iped-viewers | DV-84, T095 | Planejado só na RCP | Não: já corrigido (#3140) | P | Não enviar (já no upstream) | (a decidir) |
| UP-053 | `Manager.prepareOutputFolder` copia `jre/` sem checar se existe | Defeito (relato) | iped-engine | 003 (T053, smoke Linux) | Só registrado | Sim, mas inalcançável (o upstream põe o JRE em todo build) | P | Não enviar (inalcançável no upstream) | (a decidir) |
| UP-054 | Achados menores do legado não tratados como defeito (DV-29, DV-38, DV-49, DV-55, DV-65 (d), DV-109, DV-121, T153 (ii), T190, T221, `SleuthkitCase` estático, aviso do numpy) | Defeito (relato) | iped-app, iped-engine | DV-29, DV-38, DV-49, DV-55, DV-65, DV-109, DV-121, T153, T190, T221; relatório de implementação da 003 (§4.2) | Só registrado | Reconferir | P | Não enviar (não confirmado) | (a decidir) |
| UP-087 | Viewer de texto Swing: o Ctrl+C decodifica as entidades em ordem errada (um `&lt;` escrito no texto sai como `<`) | Defeito (relato) | iped-viewers, iped-utils | DV-79, T129 | Corrigido só na RCP | Sim, como está | P | PR | (a decidir) |
| UP-088 | Gerenciador de bookmarks Swing: "adicionar duplicatas (hash)" lê os doc values fora da ordem do índice e pode perder hashes | Defeito (relato) | iped-app | DV-53, T153 | Corrigido só na RCP | Sim, como está | P | Issue + PR | (a decidir) |
| UP-089 | Painel de metadados Swing: a lista refeita (recontagem ou ordenação) marca de novo valores pelo `ord` antigo ou solta a seleção com o filtro ainda ativo | Defeito (relato) | iped-app | DV-64, DV-75, T175 | Corrigido só na RCP | Sim, como está | M | Issue | (a decidir) |

### (C) Segurança (canal privado: GitHub Security Advisory, não issue pública)

| ID | Item | Tipo | Módulos | Origem (tarefa, feature, commits) | Situação no fork | Aplica-se ao upstream | Esforço | Recomendação | Decisão do usuário |
|---|---|---|---|---|---|---|---|---|---|
| UP-055 | iped-bfac: `TrustManager` que aceita qualquer certificado e verificação de nome desligada na JVM inteira | Segurança | iped-bfac | T114 (opção (a′), 2026-12-12), EX-05; registro `b5f71884a`, `1ea06a897` | Aprovado, a implementar (o relato faz parte da decisão) | Sim, como está | P | Privado (GHSA) | (a decidir) |
| UP-056 | Mapa Swing D-7: strings da evidência concatenadas como JavaScript (feição GeoJSON, rótulo da ordem, URL do tile) | Segurança | iped-geo | D-7, DV-23, T137, R15.7 | Planejado só na RCP | Sim, com rebase (o #3036 mexeu no arquivo fora desses pontos) | P | Privado (GHSA) | (a decidir) |

### (D) Catálogos e licenças de terceiros

| ID | Item | Tipo | Módulos | Origem (tarefa, feature, commits) | Situação no fork | Aplica-se ao upstream | Esforço | Recomendação | Decisão do usuário |
|---|---|---|---|---|---|---|---|---|---|
| UP-057 | Catálogo es_AR: valor de `UnsupportedIcon.Unavailable` começa com "Available=" | Catálogo | iped-app | T218 (proposta), GA-08; registro `c288c5bdc` | Proposta pendente | Sim, como está | P | PR | (a decidir) |
| UP-058 | Separadores perdidos onde o código concatena textos de catálogo: "Query syntax error:" (sobra do #2836) e "Hit 3of10" do Hex | Catálogo | iped-app, iped-viewers | merge do upstream (registro no parity-inventory), DV-40 | Só registrado | Sim, com rebase (o #3169 corrigiu os outros pontos; as linhas do Hex não mudaram) | P | PR | (a decidir) |
| UP-059 | Catálogo fr_FR: `KeywordListImporter.Msg.2` termina com barra invertida e engole a chave seguinte | Catálogo | iped-app | T182 (proposta), BU-06; registro `62b639619` | Proposta pendente | Não: já corrigido (#3169) | P | Não enviar (já no upstream) | (a decidir) |
| UP-060 | Textos de licença e entradas do `ThirdParty.txt` para componentes que o upstream distribui | Licenças | raiz (`ThirdParty.txt`, `licenses/`) | T159, T161, DS-12; `ad85be6af`, `4c291f8f3`, `bbac1295e`, `6354fbdfe`, `c4c7e70c5` | Em andamento | Sim, reimplementar (contra as versões de `75fff422e`, sem as entradas só do fork) | M | Issue + PR | (a decidir) |
| UP-061 | Lacunas de licença anteriores ao merge que o fork não fecha (ícone de telefone, DLLs do Graphviz, ferramentas e jars sem entrada) | Licenças | iped-app, raiz | DS-12 (b), T159, T060, T161; registro `97b5d4add`, `095a5ef00` | Só registrado | Sim | P | Issue | (a decidir) |

### (E) Funcionalidades e infraestrutura

| ID | Item | Tipo | Módulos | Origem (tarefa, feature, commits) | Situação no fork | Aplica-se ao upstream | Esforço | Recomendação | Decisão do usuário |
|---|---|---|---|---|---|---|---|---|---|
| UP-062 | YARA-X: `YaraScanTask` (JNA), `YaraConfig`, campos `yara:tag` e `yara:match:*`, grupo de colunas e realce na UI Swing | Funcionalidade | iped-engine, iped-api, iped-app | feature 001; PR #2900; `1ecd9d03f`, `5e8b0f183`, `3e2a7bb98`, `d429c422e`, `a3c4da6a5`, `4a28ab346`, `2d5e68b5f` | Pronto (no branch; o PR tem correções que o branch não tem) | Sim, com rebase (20 dos 45 arquivos do PR mudaram no upstream) | M | Comentar #2900 | (a decidir) |
| UP-063 | `--yara-only`: refazer só o YARA num caso processado (`updateDocuments`) | Funcionalidade | iped-engine, iped-app | feature 001 (R-08); `ff38aa334`, `2ed81acd5`; spec `e1bcd42de` | Pronto (no branch) | Depende da resposta à pergunta do mantenedor no #2900 | M | Comentar #2900 (separar ou retirar) | (a decidir) |
| UP-064 | Distribuição das bibliotecas nativas `libyara-x-capi` (`.so` de 32 MB no git, DLL ignorada, `LICENSE` provisório, passo de CI) | Build/infra | tools/yara-x, iped-app, CI | feature 001; `1ecd9d03f`, `dbecd69f0`, `8d511fa4f` | Pronto (no branch) | Depende de acordo no #2900 | M | Discutir (no #2900) | (a decidir) |
| UP-065 | Neo4j fora do processo: módulo `iped-graph-server` (Bolt) e adaptadores Bolt no engine | Funcionalidade | iped-graph-server, iped-engine, iped-app | feature 003; `d251bb6da`, `9196ad87c`, `3153a891a`, `6a030a664`, `011874f43`, `e367b264b` | Pronto (no branch) | Depende de pré-requisitos no fork; a issue aberta #3087 pede o mesmo desenho | G | Comentar #3087 (depois dos pré-requisitos) | (a decidir) |
| UP-066 | GUI de análise em Eclipse RCP (SWT/JFace), reator `iped-rcp` | Funcionalidade | iped-rcp, pom.xml, iped-app, iped-engine | feature 004 (FR-028, FR-031); `bfb785df5`, `46b3cc220`, `48a23a750`, `b2acc3a89`, `0354f877f`, `460ff09bb` (w5) | Em andamento (gates T055–T058 e cut-over T059 abertos) | Depende de rebase no Java 25 e Lucene 10, do Eclipse no JDK 25 e do UP-067 | G | Discutir (depois do T058/T059) | (a decidir) |
| UP-067 | Licenciamento de uma GUI RCP: plataforma Eclipse (EPL-2.0) com o IPED (GPL-3.0) e ativos web planejados | Licenças | iped-rcp, `ThirdParty.txt`, `licenses/` | DS-08, DS-01, DS-03, DS-06, DS-12, PRJ-1, T159, T161; `bfb785df5`, `46b3cc220`, `c4c7e70c5`, `4c291f8f3` | Em andamento | Depende do UP-066 | M | Discutir (com o UP-066) | (a decidir) |
| UP-068 | Wizard de Novo Caso e editor de perfis (feature 005) | Funcionalidade | iped-rcp (casecreation, core) | feature 005; `ac2cf88de`, `e18f9c602`, `4a62036fd`, `83aa047b2`, `e823e0a5e`, `4fd6e9af9`, `7875b2189`, `47e9e3c95` | Pronto (36 de 36 tarefas) | Depende do UP-066; responde à issue #23 | G | Comentar #23 (com o UP-066) | (a decidir) |

### (F) Itens que só fazem sentido depois da migração para o Java 21 (o upstream migrou para o Java 25 no #3036)

| ID | Item | Tipo | Módulos | Origem (tarefa, feature, commits) | Situação no fork | Aplica-se ao upstream | Esforço | Recomendação | Decisão do usuário |
|---|---|---|---|---|---|---|---|---|---|
| UP-069 | Toolchain Java 21: `release` 21, plugins Maven, `MIN/MAX_JAVA_VER` 21 e CI de um job | Build/infra | pom.xml, módulos, CI | feature 003; `58ba4c541`, `62c779201`, `d58cc50bf`, `2c67b3e85`, `64ee8f0e3` | Pronto (no branch) | Não: já corrigido (Java 25 no #3036; Maven Wrapper no #3174) | M | Não enviar (já no upstream) | (a decidir) |
| UP-070 | JRE 21 empacotado (`java:jre:21.0.11`) e o repositório `mvn-repo-raw` | Build/infra | pom.xml, iped-app | 003 (T050); `0a602e66c`, `81d6fb63e`, `5d6b273c6`, `237efc1cc` | Pronto (no branch) | Não: já corrigido (JRE 25 da BellSoft, #3036) | P | Não enviar (já no upstream) | (a decidir) |
| UP-071 | Lançadores Windows gerados pelo launch4j (e o `iped.bat`) | Build/infra | iped-app | 003 (T050); `7c6fdb56b`, `b8b15735a`, `ea1c465b9`, `ce76df836` | Pronto (no branch) | Não: já corrigido (#3036, portado do PR #2903) | M | Não enviar (já no upstream) | (a decidir) |
| UP-072 | APIs do JDK: `ClassLoadingMXBean`, Base64/HexFormat no lugar de `DatatypeConverter`, `System.arraycopy` | Correção pronta | iped-app, iped-parsers | 003 (T009); `1d48acea8`, `58ba4c541`, `9196ad87c` | Pronto (no branch) | Não: já corrigido (#3036, portado do PR #2903) | P | Não enviar (já no upstream) | (a decidir) |
| UP-073 | `-Djava.security.manager=allow` para o SecurityManager dos viewers HTML | Build/infra | iped-app | 003 (T029); `ce76df836`, `4b95f3088` | Pronto (no branch) | Não: superado (`WebKitNetworkGuard` e CSP, #3036) | P | Não enviar (já no upstream) | (a decidir) |
| UP-074 | `--add-exports` do leitor PNG embutido no Java 17+ | Build/infra | iped-app, iped-parsers, iped-geo | 003 (T029, T048); `e1c5e042c`, `d58cc50bf`, `af60eaa10` | Pronto (no branch) | Não: superado (`PngImageParser`, #3036) | P | Não enviar (já no upstream) | (a decidir) |
| UP-075 | Remoção do FST, cache de regex em serialização Java e carga lenta no Java 21 (T238) | Build/infra | iped-engine | 003 (T014, T015); T238 (proposta); `58ba4c541`, `30c542af9` | Pronto (no branch); T238 proposta pendente | Não: já corrigido (#3036, portado do PR #2903, com `regexAutomata-v2.cache`) | P | Não enviar (já no upstream) | (a decidir) |
| UP-076 | Dependências: JNA 5.14, Jersey 2.41 alinhado, zstd-jni 1.5.6 | Build/infra | iped-engine, iped-parsers | 003 (T018, T020, T021); `9e9c80348` | Pronto (no branch) | Não: já corrigido (JNA 5.19.1, BOM do Jersey, zstd-jni 1.5.7, #3036) | P | Não enviar (já no upstream) | (a decidir) |
| UP-077 | Temporários do processamento (T213) e da UI Swing (T219) no Java 17+ | Correção pronta | iped-app, iped-engine | T213 (exceção ao FR-028), T219 (proposta), R18; `717aef92e`, `09cf25f74` | Pronto (código no branch; T213 fechado no w5) | Não: já corrigido (#3036), menos o resíduo do UP-005 | M | Não enviar (já no upstream) | (a decidir) |
| UP-078 | AppMain copia o JRE do caso para `~/.iped/jre-11.0.13` | Defeito (relato) | iped-app | T236 (proposta); registro `66f7909db` | Proposta pendente | Não: já corrigido (#3036) | P | Não enviar (já no upstream) | (a decidir) |
| UP-079 | IcePDF 7.0.0 sem o texto das páginas no Java 19+ (viewer e OCR) | Defeito (relato) | iped-viewers, iped-parsers | T205 (proposta), VW-07; registro `bd8be31cb` | Proposta pendente | Não: já corrigido (IcePDF 8.0.0, #3036) | M | Não enviar (já no upstream) | (a decidir) |
| UP-080 | Linhas curtas dos CSV do grafo recusadas pelo importador do Neo4j 5 | Correção pronta | iped-engine | T210 (exceção ao FR-028); porte do 841f52128 e 0f0afd1d9 do 010; `f992d8822`, `71595ad93` | Pronto (no branch) | Não: já corrigido (#3036) | M | Não enviar (já no upstream) | (a decidir) |
| UP-081 | Neo4j 5: sintaxe Cypher 5, CLI de importação 5 e índices do `GraphConfig.json` | Build/infra | iped-engine, iped-app | 003 (T023, T025, T026); `d251bb6da`, `3153a891a` | Pronto (no branch) | Não: já corrigido (Neo4j 2026.10.1 e Cypher 25, #3036) | M | Não enviar (já no upstream) | (a decidir) |

### (G) Itens futuros (aprovados ou planejados no fork, a reconferir no fim da feature 004)

| ID | Item | Tipo | Módulos | Origem (tarefa, feature, commits) | Situação no fork | Aplica-se ao upstream | Esforço | Recomendação | Decisão do usuário |
|---|---|---|---|---|---|---|---|---|---|
| UP-082 | Testes-oráculo de tempo da timeline nova (UTC, America/Sao_Paulo, Europe/Berlin) para acompanhar o UP-022 a UP-024 | Testes e ferramentas | iped-rcp (testes), iped-app | T140, T141, DS-07 | Planejado | Depende do T140 e do T141 | M | Esperar (fim da 004) | (a decidir) |
| UP-083 | Técnica do mapa da RCP para o mapa Swing: literais Java→JS em JSON, Leaflet embutido, scripts do Google só com fonte Google | Ideia | iped-geo, iped-rcp | T137, DS-06 | Planejado | Depende do T137; serve ao UP-031 e ao UP-056 | M | Esperar (fim da 004) | (a decidir) |
| UP-084 | API de reset da configuração do engine (opção (b) do T120) | Ideia | iped-engine | T120 (decisão pendente) | Planejado (decisão pendente) | Depende da decisão T120; resolveria o UP-044 | G | Esperar (fim da 004) | (a decidir) |
| UP-085 | Conferência de licenças: guarda `ThirdParty.txt` × produto (T161) e verificador de caminhos de licença (T159) | Testes e ferramentas | raiz, testes | T161, T159; `bbac1295e` | Em andamento | Depende de uma versão sem o produto RCP | M | Esperar (fim da 004) | (a decidir) |
| UP-086 | Diálogo de erro de partida do processamento (um `Error` no `Main` e falha do `Bootstrap`) como melhoria da UI Swing | Ideia | iped-app | T166, T178 (propostas), T147, PG-15; registro `097b497eb`, `50e896586` | Proposta pendente | Depende: a implementação do fork é SWT; no upstream seria Swing/AWT | M | Esperar (fim da 004) | (a decidir) |
| UP-090 | Lógica sem toolkit dos viewers do upstream em classes sem UI (ex.: `EmailViewer.MailContentHandler`, `MsgViewer.createEmailHtml` e `parseMsg`), para reduzir o livro-razão de portes da RCP | Ideia | iped-viewers | research R4 da 004 (livro-razão de portes; alternativa rejeitada agora) | Só registrado | Depende do UP-066 | G | Esperar (fim da 004) | (a decidir) |

## Detalhes

### UP-001 — HashTask: zerar os digests do worker depois de uma leitura que falha ou é interrompida

- **O que é**: cada worker reaproveita um `digestMap` e o estado do eDonkey. Uma leitura que falha depois de somar dados deixa esses dados nos digests, e o item seguinte do mesmo worker recebe MD5/SHA/eDonkey errados, sem `ioError`; numa leitura interrompida, o hash parcial é gravado como hash do item.
- **Onde**: `iped-engine/src/main/java/iped/engine/task/HashTask.java:77-83` (estado por worker), `:123-173` (`process`; catch em `:165-172`), `:185` e `:210` (laços que só param na interrupção), `:147-163` (gravação do hash), `:200-249` (`hashPipelined`: falha de job checada só dentro do laço, `:241-243`; espera final em `:246-248`; `catch (Exception)` em `:233` deixa passar `Error`), `:282-284` (estado do eDonkey zerado só no `digestEd2k`). Commit do fork: `367b8c18e` Port of 3cce9520c from 010-neo4j-optional-plugin: Reset per-worker hash digests after a failed or interrupted hash.
- **Evidência no upstream**: nenhum caminho de falha zera os digests; os dois caminhos de hash vêm do #2918 (commit `a75447a6d`, mesclado em 2026-11-19), e a análise do fork diz que a 4.3.1 tem o mesmo defeito. O teste de bancada não o exercitou (as 24 falhas de leitura foram no deslocamento 0).
- **Mudança no fork**: zera digests e eDonkey depois de falha ou interrupção, espera os jobs do pipeline antes de propagar a falha e trata `Error` nos jobs; caminho de sucesso inalterado. `HashTaskTest` com 30 testes (os 11 do upstream mantidos; 16 dos novos falham com o `HashTask` antigo).
- **Dependências**: nenhuma.
- **Como enviar**: issue curta (hashes errados sem sinalização, em ferramenta forense) e PR só com `HashTask.java` e `HashTaskTest.java`. O teste usa Mockito, que o `iped-engine` do upstream não declara: declarar no `iped-engine/pom.xml` a dependência de teste `mockito-core` 5.24.0, com o agente no surefire, como o #3036 fez no `iped-parsers-impl/pom.xml` (o POM raiz não gere o Mockito), em vez do `mockito-core` 3.8.0 do fork. O `HexFormat` do teste já serve (o upstream está no Java 25). Pode levar junto o UP-020.
- **Situação no upstream em 2026-12-13**: `HashTask.java` idêntico em `7af4f001a` e `75fff422e`; nenhuma issue sobre o assunto (busca por HashTask, ed2k e MessageDigest).
- **Riscos e observações**: hashes do caminho de sucesso não mudam. Por ser integridade de evidência, o usuário pode preferir avisar os mantenedores antes da issue pública. Origem: tarefa T212, exceção ao FR-028 aprovada em 2026-12-09; o original `3cce9520c` existe só no branch 010.
- **Decisão do usuário**: (a decidir)

### UP-002 — Cache do Chromium/Discord: arquivos vivos antes dos homônimos apagados; placeholder do log

- **O que é**: o `CacheIndexParser` passa ao `Index` as listas de `f_*` e `data_0..data_5` na ordem da busca, e o `CacheAddr` pega o primeiro irmão com o nome certo; um `data_N` apagado e mais antigo pode tomar o lugar do vivo, gerando URLs lixo, entradas vazias e subitens diferentes da 4.3.1. Também um log sem `{}` no `CacheEntry`.
- **Onde**: `iped-parsers/iped-parsers-impl/src/main/java/iped/parsers/browsers/chrome/CacheIndexParser.java:84-89`; `iped-parsers/iped-parsers-impl/src/main/java/iped/parsers/discord/cache/CacheAddr.java:118-150` (`:125-128`, `:133-134`); `iped-parsers/iped-parsers-impl/src/main/java/iped/parsers/discord/cache/CacheEntry.java:209`; o `DiscordParser` usa o mesmo `Index`. Commits do fork: `62ae1af67` Port of a5c724030 from 010-neo4j-optional-plugin: Prefer live Chromium cache files over deleted namesakes; `a78e3ba14` Document the choice of the Chromium cache siblings (T211 review) (só `iped-parsers/CLAUDE.md`; não vai).
- **Evidência no upstream**: na imagem do teste de bancada, o rel-3 teve cerca de 1,7 mil WARN de `CacheIndexParser` e de `CacheEntry` e cerca de 1,7 mil entradas do cache do Chrome sem nome; com a correção, o teste de controle (T214) teve 0 e 0 WARN (a 4.3.1 teve 13 e 31).
- **Mudança no fork**: ordena os irmãos com os vivos primeiro e corrige o placeholder; `CacheIndexParserTest` com 2 testes.
- **Dependências**: nenhuma.
- **Como enviar**: issue + PR com os dois arquivos e o teste. Combinar o momento com o PR aberto #3189 (Tika 4.3.0), que mexe nos imports e na assinatura de `parse()` do `CacheIndexParser`: enviar depois dele ou já rebaseado.
- **Situação no upstream em 2026-12-13**: `CacheIndexParser.java` e `CacheAddr.java` idênticos em `75fff422e`; `CacheEntry.java` mudou no #3036 (charset), reaplicar só a linha do log; a issue #3207 com o PR #3210 (cabeçalhos HTTP do cache) é vizinha, mas é outra coisa; nenhuma issue sobre isto.
- **Riscos e observações**: com várias gerações apagadas, a escolha entre elas segue não determinística (resíduo deixado aberto no 010, T095 de lá). Origem: T211, exceção ao FR-028; o original `a5c724030` existe só no 010.
- **Decisão do usuário**: (a decidir)

### UP-003 — PythonParser: desativar o script que falha com ImportError em vez de derrubar o TikaConfig

- **O que é**: na varredura de `scripts/parsers`, só `ModuleNotFoundError` desativa o script; qualquer outra `JepException`, como um `ImportError` de uma classe Java que não existe mais, vira `RuntimeException` e derruba a criação do `TikaConfig`, e o processo fica sem nenhum parser.
- **Onde**: `iped-parsers/iped-parsers-impl/src/main/java/iped/parsers/python/PythonParser.java:118-126`; `iped-engine/src/main/java/iped/engine/task/ParsingTask.java:833` aponta a varredura para `<appRoot>/scripts/parsers`; o #3002 (`02db6b7bf`) renomeou `iped.parsers.whatsapp.Util` para `iped.parsers.util.ChatUtil`, e a cópia de `scripts/parsers/PythonParserJabber.py` dos casos anteriores importa o nome antigo. Commit do fork: `04686702c` merge integration: RCP build, Tika on pre-merge cases, hash flags, docs (só o `PythonParser`, o `PythonParserTest` e o `BrokenImportParser.py`).
- **Evidência no upstream**: um motor mais novo que os scripts fica sem parsing: caso antigo aberto por instalação nova, Web API (que carrega a configuração da pasta do primeiro caso, `iped-engine/src/main/java/iped/engine/webapi/Sources.java:62-65`) ou script do usuário com import errado.
- **Mudança no fork**: trata `ImportError` como `ModuleNotFoundError` (registra e desativa o script); teste com um script quebrado.
- **Dependências**: nenhuma.
- **Como enviar**: PR pequeno, recortado do commit misto; o `PythonParserTest` precisa de Python e jep e é pulado sem eles.
- **Situação no upstream em 2026-12-13**: o trecho segue igual em `75fff422e`; o arquivo mudou no #3036 (interpretador por `ThreadLocal`) e no #3169 (espaços das mensagens), fora dele; nenhuma issue.
- **Riscos e observações**: na UI Swing do upstream, que abre o caso pela própria cópia, o caso típico não acontece; o ganho é robustez.
- **Decisão do usuário**: (a decidir)

### UP-004 — Timeline Swing: espera com guarda no build do cache (lost wake-up) e nomes de evento antes do build

- **O que é**: `IndexTimeStampCache.run()` marca `running`, dispara os carregadores e chama `monitor.wait()` sem condição; se os carregadores terminam antes da espera, ou a lista é vazia, o `notifyAll` se perde e a thread espera para sempre segurando o `timeStampCacheSemaphore` (gráfico em branco). Os nomes de evento também podem estar nulos quando o build começa (NPE engolido, cache não montado).
- **Onde**: `iped-app/src/main/java/iped/app/timelinegraph/cache/IndexTimeStampCache.java:89-108` e `:143-147`; `iped-app/src/main/java/iped/app/timelinegraph/cache/EventTimestampCache.java:127-131`; `iped-app/src/main/java/iped/app/timelinegraph/IpedChartsPanel.java:708-720` e `:750-755`. Commits do fork: `5c6fc95bb` RCP UI: fix bridged timeline empty/blank (6 fixes, T075-T080) (só as partes do T076 e do T077); opcional, `6b4ddadb4` RCP UI: fix PNG icon decoding, timeline color overflow and null FilterManager (só o limite de cor de `iped-app/src/main/java/iped/app/timelinegraph/IpedChartPanel.java:210-215`).
- **Evidência no upstream**: corrida latente na UI Swing (a App costuma preencher os nomes bem antes da aba abrir), mas uma trava real; o fork mantém essas duas correções depois do T143 justamente por valerem para a UI Swing (DS-07 (h)).
- **Mudança no fork**: espera em laço enquanto `running > 0`, guarda de nulo e `ensureEventNamesPopulated()` síncrono e idempotente antes do build.
- **Dependências**: nenhuma.
- **Como enviar**: issue + PR só com `IndexTimeStampCache` e o `ensureEventNamesPopulated`, sem a costura `GUIHost` (da ponte da RCP), com os comentários reescritos sem citar a RCP.
- **Situação no upstream em 2026-12-13**: `IndexTimeStampCache.java` sem mudança depois da base; `EventTimestampCache.java` mudou no #3036 (laço por `docValueCount`) sem mexer no `notifyAll`; `IpedChartsPanel.java` mudou pouco no #3036; nenhuma issue; os PRs abertos #2094 (no `IndexTimeStampCache`) e #3062, #3195 e #3211 (no `IpedChartsPanel`) mexem nos mesmos arquivos: conferir antes de enviar.
- **Riscos e observações**: o limite de cor só importa com um tema de fundo que o upstream não distribui; vai só se o usuário quiser. A timeline da RCP passa a SWT (T140, T141), mas o fork mantém no `iped-app` as correções T076 e T077 depois do T143 (DS-07 (h)); o T143 desfaz só a costura `GUIHost`, as leituras mortas do `App`, o limite de cor e as guardas de `FilterManager` nulo.
- **Decisão do usuário**: (a decidir)

### UP-005 — JVMs externas de conversão de PDF (DocThumbTask, PDFToImage) sem `-Djava.io.tmpdir`

- **O que é**: o `DocThumbTask` (miniatura de PDF) e o `PDFToImage` (páginas para o OCR) iniciam `java -cp ...` sem `-Djava.io.tmpdir`; os temporários dessas JVMs vão para a pasta temporária do sistema, fora do `indexTemp` e da limpeza do fim da rodada. O `SleuthkitClient` já passa a pasta ao seu filho.
- **Onde**: `iped-engine/src/main/java/iped/engine/task/DocThumbTask.java:291-294`; `iped-parsers/iped-parsers-impl/src/main/java/iped/parsers/util/PDFToImage.java:171-173`; `iped-engine/src/main/java/iped/engine/sleuthkit/SleuthkitClient.java:202-205`. Commit do fork: `717aef92e` Give the processing JVM its run temp folder on the command line (T213) (só `externalPdfThumbCommand`, `externalConversionCommand`, `DocThumbTaskCommandTest` e `PDFToImageCommandTest`).
- **Evidência no upstream**: propriedades de sistema não passam ao processo filho em nenhuma versão do Java. Em `75fff422e` as duas linhas de comando ganharam `JavaExecutable.getPath()` e `ChildProcessArgs`, mas seguem sem `-Djava.io.tmpdir`.
- **Mudança no fork**: acrescenta `-Djava.io.tmpdir=<pasta da rodada>` às duas linhas de comando, com testes de linha de comando.
- **Dependências**: nenhuma; no upstream atual a pasta por rodada já existe (`6e2b9bae5`, do #3036).
- **Como enviar**: antes, confirmar numa rodada do upstream atual que essas JVMs gravam fora do `indexTemp` (no Windows elas herdam TMP e TEMP); se sim, PR pequeno com os dois testes, que podem conferir também a codificação dos caminhos do #3113.
- **Situação no upstream em 2026-12-13**: o principal do T213 já está no upstream (UP-077); este é o resíduo que o #3036 não cobriu; nenhuma issue.
- **Riscos e observações**: baixo. Origem: T213, exceção ao FR-028 (aprovada em 2026-12-09); o código está no branch e a tarefa fechou no w5 com a perna Linux.
- **Decisão do usuário**: (a decidir)

### UP-006 — Processamento sem `--nogui` numa JVM headless: progresso no console em vez de erro

- **O que é**: sem `--nogui`, o `Main` do processamento cria o `ProgressFrame` Swing mesmo numa JVM headless (servidor sem display), e a rodada termina com `HeadlessException` e ERROR; o próprio `Main` já testa `GraphicsEnvironment.isHeadless()` em outro ponto.
- **Onde**: `iped-app/src/main/java/iped/app/processing/Main.java:233-241` (sem a checagem), `:205` (com a checagem), `:327-329` (erro capturado); `iped-engine/src/main/java/iped/engine/core/Statistics.java:408-417` (o aviso de memória baixa abre um `JOptionPane` sob a mesma condição `!isNogui()`, sem checar `isHeadless()`: numa JVM headless sai `HeadlessException` em vez da `IPEDException` com o aviso; decisão PG-16 do fork). Commit do fork: `a491c34b8` [Spec Kit] Complete Phase 6 (US4): SWT progress window + near-live mode (004, T037-T041+T063) (o `ProgressUiChooser`).
- **Evidência no upstream**: código.
- **Mudança no fork**: o `ProgressUiChooser` escolhe o console, com aviso, quando a JVM é headless; no fork o mesmo seletor também escolhe a janela SWT.
- **Dependências**: nenhuma.
- **Como enviar**: PR reimplementado só com os ramos do frame legado e do console, mais um teste do seletor e a mesma checagem de `isHeadless()` no `Statistics`.
- **Situação no upstream em 2026-12-13**: trecho igual em `75fff422e` (o #3113 só acrescentou a decodificação dos argumentos no `main`); o aviso do `Statistics` segue igual (o #3113 só acrescentou linhas antes dele); nenhuma issue.
- **Riscos e observações**: muda o comportamento só onde hoje há erro.
- **Decisão do usuário**: (a decidir)

### UP-007 — Messages (iped-api): busca limitada da pasta `localization/` e erro claro em vez de NPE

- **O que é**: `getExternalBundle` só captura `URISyntaxException`; para uma URL de classe que não é `file:` (OSGi, IDE), `new File(URI)` lança `IllegalArgumentException`; e o laço que sobe a partir do `user.dir` não tem fim e desreferencia o pai nulo na raiz do sistema de arquivos.
- **Onde**: `iped-api/src/main/java/iped/localization/Messages.java:28-50` (`:31-35` e `:36-41`). Commit do fork: `88b35c422` [WIP] feature 004: RCP sleuthkit bundle split + product packaging + launcher (in-progress) (só `Messages.java`).
- **Evidência no upstream**: código; o layout do release (jar `file:` ao lado de `localization/`) nunca chega ao laço.
- **Mudança no fork**: busca limitada, que começa no próprio `user.dir`, `MissingResourceException` clara e a propriedade `iped.localization.dir`.
- **Dependências**: nenhuma.
- **Como enviar**: PR pequeno de robustez, sem a propriedade se o upstream não quiser (ela existe para a RCP) e com o Javadoc sem citar a RCP nem o T065.
- **Situação no upstream em 2026-12-13**: `Messages.java` sem mudança depois da base.
- **Riscos e observações**: pequena mudança de comportamento (olhar o `user.dir` antes de subir); valor modesto para o upstream.
- **Decisão do usuário**: (a decidir)

### UP-008 — GraphImportRunner: aceitar só arquivos `import-tool-args-<sufixo>.txt`

- **O que é**: o filtro aceita qualquer arquivo cujo nome comece com `import-tool-args` (menos `import-tool-args.txt`), e cada linha vira argumento do importador; uma cópia comprimida ou feita à mão na pasta dos CSV entra como argumento.
- **Onde**: `iped-engine/src/main/java/iped/engine/graph/GraphImportRunner.java:143-147` (leitura) e `:152-158` (`ArgsFileFilter`). Commit do fork: `f992d8822` Port of 841f52128 and 0f0afd1d9 from 010-neo4j-optional-plugin: Pad short CSV rows before the Neo4j 5 bulk import (só o filtro estrito).
- **Evidência no upstream**: código; risco baixo.
- **Mudança no fork**: o filtro aceita só `import-tool-args-<sufixo>.txt`.
- **Dependências**: nenhuma; perde o objeto se o #3087 mudar a importação.
- **Como enviar**: só junto de outro trabalho na importação do grafo.
- **Situação no upstream em 2026-12-13**: `GraphImportRunner.java` mudou no #3036 (`database import full`, `JavaExecutable`), mas o filtro segue igual.
- **Riscos e observações**: nenhum relevante.
- **Decisão do usuário**: (a decidir)

### UP-009 — Exclusão do `bcprov-jdk18on` trazido pelo minio 8.6.0

- **O que é**: o minio 8.6.0 traz o `bcprov-jdk18on` 1.81 ao lado da linha `jdk15on` 1.70 do engine: dois provedores BouncyCastle no `lib/`.
- **Onde**: `iped-engine/pom.xml:165-169` (minio sem exclusões) e `:279-283` (`bcpkix-jdk15on`). Commit do fork: `881d0b2b7` merge fix: exclude bcprov-jdk18on that minio 8.6.0 brings in.
- **Evidência no upstream**: POM na base.
- **Mudança no fork**: exclusão do `bcprov-jdk18on` na dependência do minio.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3036 acrescentou a mesma exclusão no minio e passou todo o BouncyCastle para `jdk18on` 1.87.
- **Riscos e observações**: no rebase, ficar com a versão do upstream.
- **Decisão do usuário**: (a decidir)

### UP-010 — gson 2.10.1 do iped-bfac rebaixa o gson do release

- **O que é**: o `iped-bfac` declara gson 2.10.1; como o `iped-app` depende dele diretamente, a regra do mais próximo do Maven põe o 2.10.1 no `lib/`, abaixo do 2.13.1 com que os parsers são construídos.
- **Onde**: `iped-bfac/pom.xml:44-48`; `iped-parsers/iped-parsers-impl/pom.xml:286-290`; `iped-app/pom.xml:32-36`. Commit do fork: `2c67b3e85` merge fix: align iped-bfac with the Java 21 toolchain and keep gson 2.13.1 (a linha do gson; os plugins do mesmo commit são do UP-069).
- **Evidência no upstream**: POMs na base.
- **Mudança no fork**: gson 2.13.1 no `iped-bfac`.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3036 tirou a versão do gson do `iped-bfac/pom.xml` (gerido no POM raiz, 2.13.1) e removeu do módulo o httpclient5 e as versões antigas de plugins.
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-011 — RegexTask: cache ilegível tratado como ausência e reconstruído

- **O que é**: na base, `RegexTask.loadCache` não tem `catch` e o `init` relança; um `~/.iped/regexAutomata.cache` truncado ou de outro formato aborta toda rodada até o arquivo ser apagado; a escrita não é atômica.
- **Onde**: `iped-engine/src/main/java/iped/engine/task/regex/RegexTask.java:61`, `:183`, `:219-232`, `:234-257`. Commit do fork: `58ba4c541` Migrate build toolchain to Java 21 LTS; remove FST; version check (003) (só o `catch` do `loadCache`).
- **Evidência no upstream**: visto no quickstart da 005 (T036): um motor com FST falhou ("unknown object tag") ao ler o cache gravado pelo fork no mesmo caminho e com o mesmo cabeçalho MD5.
- **Mudança no fork**: `catch` que registra um WARN, zera os campos e devolve `false` para reconstruir o cache.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3036 trouxe o mesmo `catch`, com o mesmo comentário, junto com a serialização Java e o nome novo `regexAutomata-v2.cache`, que separa os caches da 4.3.x e da 4.4; o PR aberto #2971 ("RegexTask: recover from optional cache failures") mexe no mesmo método.
- **Riscos e observações**: a escrita atômica (temporário e renomeação) segue só como sugestão; pode virar comentário no #2971, se o usuário quiser.
- **Decisão do usuário**: (a decidir)

### UP-012 — `phone-region` "auto" com locale sem país (C.UTF-8) derruba o processamento e a abertura de casos

- **O que é**: com `phone-region` = `auto` (padrão do release) e uma JVM sem país no locale (`LANG=C.UTF-8`: WSL, contêineres, muitos runners de CI), `decodePhoneRegion` lança `IllegalArgumentException`; a carga da configuração falha, `java -jar iped.jar` termina com ERROR e as UIs não abrem casos.
- **Onde**: `iped-engine/src/main/java/iped/engine/graph/GraphConfiguration.java:176-186` (lança em `:182`); `iped-engine/src/main/java/iped/engine/config/LocaleConfig.java:28-34`; `iped-engine/src/main/java/iped/engine/graph/GraphTaskConfig.java:41-44`; `iped-engine/src/main/java/iped/engine/config/AbstractTaskConfig.java:35-44` (roda mesmo com a tarefa desligada); `iped-app/resources/config/conf/GraphConfig.json:2`; `iped-app/resources/config/IPEDConfig.txt:88`. Registro no fork (só no w5): `5aab452c4` specs(004): Linux lane step L1 (T154): findings, new tasks for the Linux defects, locale proposal; `138b353f3` specs(004): audit fixes for the Linux lane step L1 record.
- **Evidência no upstream**: achado F1 da etapa L1 das pernas Linux do T154 (2026-12-12); já aparecera no smoke Linux da 003 (2026-06-03).
- **Mudança no fork (aprovada, sem código)**: sem país na JVM, `auto` usa o país do `locale` do `LocalConfig` (`pt-BR` dá `BR`); sem país também ali, registra um WARN e usa `ZZ`, a região desconhecida do libphonenumber. Primeiro passo da lane B, com teste unitário novo; perna no release Windows com `-Duser.country=` vazio; perna Linux (`LANG=C.UTF-8`, sem o contorno) na próxima etapa do T154.
- **Dependências**: nenhuma.
- **Como enviar**: a issue pode ir já, com os contornos (locale com país, `-DhostCountryCode=XX` ou região de duas letras no `GraphConfig.json`); o PR quando o commit do fork existir, com o teste do `decodePhoneRegion`.
- **Situação no upstream em 2026-12-13**: os dois arquivos Java são idênticos em `7af4f001a` e `75fff422e` (o #3036 mudou só os índices do `GraphConfig.json`); nenhuma issue (busca por phone-region, libphonenumber e GraphConfig); o PR aberto #3148 mexe em telefones dos parsers, não aqui.
- **Riscos e observações**: o resultado de `auto` muda só onde hoje há erro. Exceção ao FR-028 aprovada pelo usuário em 2026-12-13, ainda não registrada no spec em `1c10cdb7c`.
- **Decisão do usuário**: (a decidir)

### UP-013 — Web API com dois ou mais casos TSK: leitura robusta presa ao `sleuth.db` do primeiro caso

- **O que é**: com a leitura robusta ligada (padrão), o conteúdo dos itens de imagem TSK é lido por `SleuthkitServer`s iniciados uma vez por processo, com o `sleuth.db` do primeiro caso; numa Web API com dois ou mais casos TSK, conteúdo, texto e miniaturas de outro caso leem o mesmo id TSK no banco errado (conteúdo de outra evidência) ou falham.
- **Onde**: `iped-engine/src/main/java/iped/engine/sleuthkit/SleuthkitInputStreamFactory.java:147-157`; `iped-engine/src/main/java/iped/engine/sleuthkit/SleuthkitClient.java:53`, `:56` e `:139-155` (`initSleuthkitServers` volta logo depois da primeira chamada; `tskDb` estático); `iped-app/resources/config/conf/FileSystemConfig.txt:4` (`robustImageReading = true`). A UI Swing e o `IPEDReader` desligam a leitura robusta em multicaso (`iped-app/src/main/java/iped/app/ui/App.java:381-385`, `iped-engine/src/main/java/iped/engine/datasource/IPEDReader.java:152-157`); a Web API não: `iped-engine/src/main/java/iped/engine/webapi/Sources.java:47-82` (um `IPEDSource` por caso, a partir de `webapi/Main.java:45`) e `:106-120` (`addSource`).
- **Evidência no upstream**: causa raiz reproduzida pelo fork sem UI (IPEDSource e IPEDMultiSource no engine do rel-4, com o mesmo código) e na RCP (T220); o caminho da Web API foi inferido do código, não exercitado.
- **Mudança sugerida**: mínima, espelhar o `App.init` (desligar a leitura robusta com mais de um caso TSK aberto); completa, indexar os servidores pelo `sleuth.db`.
- **Dependências**: nenhuma.
- **Como enviar**: issue com o raciocínio e PR mínimo; um teste com dois casos TSK exige fixtures pequenos.
- **Situação no upstream em 2026-12-13**: o #3113 acrescentou só a leitura sem servidor quando `SleuthkitClient.get()` volta nulo; o `tskDb` estático e o `AtomicBoolean` seguem (`SleuthkitClient.java:61` e `:64` em `75fff422e`); nenhuma issue; o PR aberto #2961 mexe no `webapi/Sources.java`: conferir antes de enviar.
- **Riscos e observações**: integridade do conteúdo servido, em silêncio. A correção do fork está na RCP, no w5, sem mudar o engine (o `RobustImageReading` desliga a leitura robusta num multicaso e ao abrir um caso de outro `sleuth.db`): `53a2a7d88` WIP: T220 robust image reading rule in the case session, unit test and ISO-9660 writer, `1e3d0b21b` WIP: T220 harness over two ISO-9660 cases and the sleuthkit bundle notes, `0af8c7e06` WIP: T220 keep the sleuth.db a near-live reload brings, `0eedc0a95` WIP: T220 iped-rcp CLAUDE.md notes e o registro `0708b5868` T220: read the content of TSK image items from the sleuth.db of their own case; o T220 segue aberto até as pernas manuais.
- **Decisão do usuário**: (a decidir)

### UP-014 — `IPEDMultiSource.baseDocCache` estático e nunca limpo: o addSource da Web API mapeia itens no caso errado

- **O que é**: `baseDocCache` é estático; `init()` acrescenta a base de cada caso sem limpar e acumula `totalItens`; o `addSource` da Web API chama `init()` de novo, e a entrada do caso novo recebe a base do caso 0: documentos de outro caso e total inflado.
- **Onde**: `iped-engine/src/main/java/iped/engine/data/IPEDMultiSource.java:36`, `:148`, `:150-151`, `:297-301`; `iped-engine/src/main/java/iped/engine/webapi/Sources.java:106-120`.
- **Evidência no upstream**: achado 2 do T158 (troca de sessão na RCP; perna opcional do `MulticaseLuceneIdTest`); a consequência na Web API vem do código.
- **Mudança sugerida**: campo de instância, ou limpar em `init()`.
- **Dependências**: nenhuma.
- **Como enviar**: issue + PR com um teste de duas inicializações.
- **Situação no upstream em 2026-12-13**: o #3113 mexeu no `IPEDMultiSource` (versões do analisador), sem tocar no campo; nenhuma issue; o PR aberto #2961 mexe no `webapi/Sources.java`: conferir antes de enviar.
- **Riscos e observações**: baixo. O fork evita o caso na RCP pela decisão pendente T120, sem mudar o engine.
- **Decisão do usuário**: (a decidir)

### UP-015 — `MultiBitmapBookmarks.loadState(File)`: bookmarks carregados gravam no caso de origem e os caches não são invalidados

- **O que é**: "Carregar bookmarks" troca o mapa da sessão pelos objetos desserializados, sem `invalidadeCaches()`; os `BitmapBookmarks` carregados ficam sem `IPEDSource` (campo transiente) e com o `stateFile`, o `indexDir` e o cookie do caso onde o arquivo foi salvo: "marcar todos" lança NPE e as gravações seguintes vão para o `bookmarks.iped` do outro caso (ou para o cookie dele). Depois da carga, o "itens marcados" do gerenciador e das teclas de bookmark segue lendo a marcação das fontes atômicas, que a carga deixou para trás, e adiciona os itens marcados de antes dela (DV-53; `iped-app/src/main/java/iped/app/ui/BookmarksManager.java:533-547`).
- **Onde**: `iped-engine/src/main/java/iped/engine/data/MultiBitmapBookmarks.java:132-135` e `:409-428` (`:415`, `:420`, `:425`); `iped-engine/src/main/java/iped/engine/data/BitmapBookmarks.java:76-77`, `:82`, `:95-110`, `:148-150`, `:411-414`. Registro no fork: `62b639619` specs(004): wave 3 proposals T179-T182, pending the user's approval.
- **Evidência no upstream**: leitura do código, com a perna da RCP (T185); bate com a issue aberta #2726 (bookmarks salvos de um caso montado de ISO e carregados numa cópia gravável somem depois de reabrir).
- **Mudança sugerida (proposta T179)**: copiar o estado carregado para os objetos da sessão, como o `BitmapBookmarks.loadState(File)` já faz por fonte, e invalidar os caches; formato do arquivo inalterado.
- **Dependências**: nenhuma.
- **Como enviar**: comentar na #2726 com a análise, sem abrir issue nova, e mandar o PR do engine com um teste de carga noutra fonte.
- **Situação no upstream em 2026-12-13**: `BitmapBookmarks.java` idêntico em `75fff422e` (no `MultiBitmapBookmarks` o #3150 mudou só um import); a #2726 está aberta, com o rótulo "need info" e um pedido de reteste na 4.3.1 de 2026-11-15, sem resposta. Os PRs abertos #2766, #2787 e #3110 mexem no `BitmapBookmarks` (os dois primeiros também no `MultiBitmapBookmarks`), e o #2816 importa bookmarks de outro caso: conferir antes de enviar.
- **Riscos e observações**: muda o efeito de "carregar bookmarks" (deixa de gravar no outro caso). No fork é proposta de exceção ao FR-028 ainda pendente.
- **Decisão do usuário**: (a decidir)

### UP-016 — Multicaso: tecla de bookmark gravada no id -1 das fontes sem o bookmark

- **O que é**: em multicaso, `setBookmarkKeyStroke(name, key)` chama `setBookmarkKeyStroke(getBookmarkId(name), key)` em todas as fontes; onde o bookmark não existe, o id é -1 e a tecla fica gravada em -1; depois, `getBookmarkKeyStroke` de qualquer outro bookmark ausente naquela fonte devolve essa tecla, que aparece e se aplica no bookmark errado.
- **Onde**: `iped-engine/src/main/java/iped/engine/data/MultiBookmarks.java:239-251`; `iped-engine/src/main/java/iped/engine/data/MultiBitmapBookmarks.java:201-213`; `iped-engine/src/main/java/iped/engine/data/Bookmarks.java:315-321` e `:349-351`; `iped-engine/src/main/java/iped/engine/data/BitmapBookmarks.java:293-299`. Registro no fork: `097b497eb` specs(004): wave 2 proposals T166-T167 and gap tasks T168-T177.
- **Evidência no upstream**: código; vale para as duas UIs.
- **Mudança sugerida (proposta T167)**: gravar e ler só onde `getBookmarkId >= 0` e ignorar entradas -1 já gravadas; sem mudança de formato.
- **Dependências**: nenhuma.
- **Como enviar**: issue + PR com um teste de dois casos.
- **Situação no upstream em 2026-12-13**: igual em `75fff422e` (o #3150 mudou só imports); nenhuma issue (as encontradas, #2124, #2125 e #1875, tratam de outra coisa); os PRs abertos #2766 e #2787 mexem nos quatro arquivos, e o #3110 no `Bookmarks` e no `BitmapBookmarks`: conferir antes de enviar.
- **Riscos e observações**: baixo.
- **Decisão do usuário**: (a decidir)

### UP-017 — `Util.readObject` deixa o arquivo aberto quando falta o cabeçalho da serialização

- **O que é**: o `FileInputStream` e o `ObjectInputStream` são criados fora do try/finally; um arquivo sem o cabeçalho lança `StreamCorruptedException` no construtor e fica aberto até o GC (travado no Windows).
- **Onde**: `iped-engine/src/main/java/iped/engine/util/Util.java:292-303`; chamadores: `iped-engine/src/main/java/iped/engine/data/MultiBitmapBookmarks.java:410`, `iped-engine/src/main/java/iped/engine/task/HTMLReportTask.java:219`, `iped-app/src/main/java/iped/app/ui/columns/ColumnsManager.java:200`, `iped-engine/src/main/java/iped/engine/data/IPEDSource.java:244` e `iped-engine/src/main/java/iped/engine/task/index/IndexTask.java:285`. Registro no fork: `62b639619` specs(004): wave 3 proposals T179-T182, pending the user's approval.
- **Evidência no upstream**: código.
- **Mudança sugerida (proposta T180)**: try-with-resources; exceções e resultado iguais.
- **Dependências**: nenhuma.
- **Como enviar**: PR com teste unitário.
- **Situação no upstream em 2026-12-13**: igual em `75fff422e` (lá em `Util.java:285-296`); o arquivo mudou no #3036 e no #3113 em outros métodos; nenhuma issue.
- **Riscos e observações**: nenhum; a RCP contorna checando o cabeçalho antes de chamar o engine.
- **Decisão do usuário**: (a decidir)

### UP-018 — `BitmapBookmarks`: `orNot` limitado pela cardinalidade em vez do último id

- **O que é**: `getBookmarksOrNoBookmarksUnion` chama `union.orNot(unionOthers, max(cardinalidades) + 1)` e limita a faixa "sem bookmark" por uma contagem; `filterBookmarksOrNoBookmarks` devolveu 12 itens em vez de 502.282 no caso de teste do fork.
- **Onde**: `iped-engine/src/main/java/iped/engine/data/BitmapBookmarks.java:345-355` e `:564-580` (`:579`); versão multicaso em `iped-engine/src/main/java/iped/engine/data/MultiBitmapBookmarks.java:334-358`. Registro no fork: `62b639619` specs(004): wave 3 proposals T179-T182, pending the user's approval.
- **Evidência no upstream**: teste do fork numa cópia do caso de referência das suítes.
- **Mudança sugerida (proposta T181)**: `orNot` até `lastId + 1`.
- **Dependências**: nenhuma; relacionado ao UP-019.
- **Como enviar**: issue + PR com teste; baixa prioridade, porque nenhuma UI chama hoje.
- **Situação no upstream em 2026-12-13**: igual em `75fff422e`; nenhuma issue; os PRs abertos #2766, #2787 e #3110 mexem no `BitmapBookmarks` (os dois primeiros também no `MultiBitmapBookmarks`): conferir antes de enviar.
- **Riscos e observações**: nenhum para as UIs atuais.
- **Decisão do usuário**: (a decidir)

### UP-019 — UI Swing: "[Sem bookmarks]" junto com bookmarks ignora a seleção no formato não bitmap

- **O que é**: com "[Sem bookmarks]" e bookmarks selecionados juntos, o `getFilter` monta `NoBookMarkFilter(bookmarkSelection)`, mas o `filterResult` chama `filterNoBookmarks(src)` e ignora a seleção; só o `getBitmap` a respeita, então no formato antigo (não bitmap) os bookmarks escolhidos somem do filtro.
- **Onde**: `iped-app/src/main/java/iped/app/ui/BookmarksTreeListener.java:185-196`, `:250-252`, `:264-279`.
- **Evidência no upstream**: registrado pelo fork como defeito do legado (DV-05, AR-03 do inventário de paridade).
- **Mudança sugerida**: usar a seleção no `filterResult` (por exemplo, com `filterBookmarksOrNoBookmarks`, depois do UP-018).
- **Dependências**: UP-018, se a correção usar a união.
- **Como enviar**: issue.
- **Situação no upstream em 2026-12-13**: `BookmarksTreeListener.java` sem mudança depois da base; os PRs abertos #2766, #2787 e #3211 mexem nele: conferir antes de enviar.
- **Riscos e observações**: atinge só casos com o formato antigo de bookmarks; baixa prioridade.
- **Decisão do usuário**: (a decidir)

### UP-020 — HashTask: contador `int` do eDonkey estoura acima de 2 GiB

- **O que é**: `ed2kTotal` é `int`; acima de 2 GiB dá a volta, e o `digestEd2k` decide se acrescenta o digest do último bloco com `ed2kTotal % ED2K_CHUNK_SIZE != 0` sobre o valor errado.
- **Onde**: `iped-engine/src/main/java/iped/engine/task/HashTask.java:82`, `:264`, `:270`.
- **Evidência no upstream**: código; afeta itens de 2 GiB ou mais cujo total, ou o valor depois da volta, é múltiplo exato de 9.728.000 bytes.
- **Mudança sugerida**: contador `long`.
- **Dependências**: nenhuma.
- **Como enviar**: issue, ou no mesmo PR do UP-001.
- **Situação no upstream em 2026-12-13**: `HashTask.java` idêntico em `75fff422e`.
- **Riscos e observações**: muda o eDonkey só onde hoje está errado. Ficou fora do T212 de propósito; está aberto no 010 como T096 de lá.
- **Decisão do usuário**: (a decidir)

### UP-021 — Viewer de Office: `soffice` vivo e temporários do LibreOffice no Windows sem WMIC

- **O que é**: `restartLO()` e `dispose()` só matam o LibreOffice por `ProcessUtil.killProcess("soffice.bin", "--accept=pipe")`, cuja busca de PID no Windows roda `wmic` e engole erros; sem WMIC (Windows 11 recentes), o `soffice` fica vivo e o documento em branco, as cópias, os `lu*.tmp` e os `.~lock` ficam no `%TEMP%`; a busca pelo nome pode atingir o `soffice` de outra UI.
- **Onde**: `iped-viewers/iped-viewers-impl/src/main/java/iped/viewers/LibreOfficeViewer.java:461-472`, `:583-596`, `:168-171`, `:516`; `iped-utils/src/main/java/iped/utils/ProcessUtil.java:129-156` e `:192-215`. Registro no fork: `66f7909db` specs(004): triage of the rel-4 smoke findings without a task.
- **Evidência no upstream**: smoke do fork num Windows sem WMIC (processos vivos e temporários depois de fechar o viewer).
- **Mudança sugerida (proposta T237)**: `XDesktop.terminate` pelo UNO com prazo curto e, depois, os descendentes `soffice` da JVM da UI por `ProcessHandle` (Java 9+); apagar o documento em branco e as cópias no `dispose`. O viewer de Office da RCP (T095, DV-84) já encerra só a própria árvore de processos.
- **Dependências**: nenhuma.
- **Como enviar**: issue + PR.
- **Situação no upstream em 2026-12-13**: igual em `75fff422e` (o #3036 só pôs charsets no `ProcessUtil`; o #3140 mexeu no viewer para o X11 no Linux); nenhuma issue (busca por wmic, soffice e LibreOffice); o PR aberto #3110 mexe no `LibreOfficeViewer`: conferir antes de enviar.
- **Riscos e observações**: a parte dos temporários no `%TEMP%` também tem a ver com o Java 17+; a do WMIC independe da versão.
- **Decisão do usuário**: (a decidir)

### UP-022 — Timeline Swing: deslocamento bruto sem horário de verão e precedência em `time % 24 * 3600000`

- **O que é**: `computerTimezoneOffset` é o deslocamento bruto da JVM, sem horário de verão; em `ISO8601DateParse`, `time = time % 24 * 3600000` vale `(time % 24) * 3600000` e corrompe as horas quando a hora UTC mais o deslocamento passa de 24 h (fusos a leste de UTC); `ISO8601DateFormatUTC` subtrai o deslocamento bruto (1 h de erro no horário de verão); rótulos e diálogo formatam no fuso da JVM enquanto o calendário usa o do gráfico.
- **Onde**: `iped-app/src/main/java/iped/app/timelinegraph/DateUtil.java:57`, `:66` e `:82-85` (a precedência em `:85`); `iped-app/src/main/java/iped/app/timelinegraph/IpedDateAxis.java:306-322`; `iped-app/src/main/java/iped/app/timelinegraph/popups/PlotPopupMenu.java:22`; `iped-app/src/main/java/iped/app/timelinegraph/dialog/IntervalDefinitionDialog.java:325-328`.
- **Evidência no upstream**: código; passa despercebido no Brasil (o deslocamento negativo cai no outro ramo).
- **Mudança sugerida**: PR trivial para a precedência (`time % (24 * 3600000)`); o resto como issue, com `java.time` no fuso do gráfico e os testes-oráculo do fork (UP-082) quando existirem.
- **Dependências**: nenhuma; o UP-082 ajuda.
- **Como enviar**: issue + PR pequeno da precedência.
- **Situação no upstream em 2026-12-13**: o #3036 trocou só as APIs `Date` obsoletas em `DateUtil` e `IpedDateAxis`; o deslocamento bruto e a linha da precedência seguem iguais; o PR aberto #3062 (fuso de exibição configurável) mexe na timeline.
- **Riscos e observações**: muda a agregação para quem está a leste de UTC ou perto da troca de horário (para o correto).
- **Decisão do usuário**: (a decidir)

### UP-023 — Timeline Swing: "antes de" começa em 1970 e o rótulo usa o ano da semana `YYYY`

- **O que é**: `new SimpleDateFormat("dd/MM/YYYY")` usa o ano da semana (31/12/2024 sai 31/12/2025); "filtrar/realçar antes de" começa em `new Date(0)` e exclui datas anteriores a 1970.
- **Onde**: `iped-app/src/main/java/iped/app/timelinegraph/popups/PlotPopupMenu.java:22`, `:63`, `:79`.
- **Evidência no upstream**: código.
- **Mudança sugerida**: `yyyy` e início aberto.
- **Dependências**: nenhuma.
- **Como enviar**: PR pequeno.
- **Situação no upstream em 2026-12-13**: arquivo sem mudança depois da base.
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-024 — Timeline Swing: diálogo de intervalo usa `Calendar.HOUR` (PM vira AM) e formata no fuso da JVM

- **O que é**: ao editar uma data no diálogo de intervalo, `oldCal.get(Calendar.HOUR)` (relógio de 12 h) no lugar de `HOUR_OF_DAY` transforma uma hora da tarde em manhã; os formatadores usam o fuso da JVM enquanto o calendário usa o do gráfico.
- **Onde**: `iped-app/src/main/java/iped/app/timelinegraph/dialog/IntervalDefinitionDialog.java:100` e `:325-328`.
- **Evidência no upstream**: código.
- **Mudança sugerida**: `HOUR_OF_DAY` e formatadores no fuso do gráfico.
- **Dependências**: nenhuma.
- **Como enviar**: PR pequeno.
- **Situação no upstream em 2026-12-13**: arquivo sem mudança depois da base; o PR aberto #3195 mexe nele: conferir antes de enviar.
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-025 — Mapa Swing D-1: itens com várias localizações (ids repetidos, prefixo `marker_` duplicado, lote abortado)

- **O que é**: itens com várias localizações compartilham o id do marcador e a posição no tour (`subitem` fica -1); recargas passam ids já prefixados, que `showMarkers` prefixa de novo, e os marcadores somem; a entrada recarregada perde o "marcado"; ids sem o sufixo da localização fazem o laço `checkMarcador` parar no primeiro erro.
- **Onde**: `iped-geo/src/main/java/iped/geo/js/GetResultsJSWorker.java:212-228`, `:430`, `:440`, `:453`; `iped-geo/src/main/resources/iped/geo/openstreet/L.KML.js:354-364`, `:739`, `:837-841`, `:921`; `iped-geo/src/main/java/iped/geo/impl/MapViewer.java:177` e `:193`; `iped-geo/src/main/java/iped/geo/openstreet/MapCanvasOpenStreet.java:411-436`.
- **Evidência no upstream**: âncoras da pesquisa R15.7 do fork (lidas em `398d3850f`, igual ao master nesses arquivos).
- **Mudança sugerida**: id por localização, sem duplicar o prefixo, "marcado" preservado na recarga e laço tolerante a erro.
- **Dependências**: nenhuma.
- **Como enviar**: conferir antes o #2088; se ele cobre o D-1, comentar lá em vez de abrir issue para o D-1; os outros defeitos do mapa (D-2, D-3, D-4, D-5 e D-9, e o D-1 se o #2088 não o cobrir) numa issue só, com um subitem por defeito; PRs separados para os triviais (UP-026 e UP-030).
- **Situação no upstream em 2026-12-13**: `GetResultsJSWorker.java` mudou só em imports e APIs (#3150, #3036); `L.KML.js` e `MapViewer.java` sem mudança; o PR aberto #2088 (Multi valued item location map, parado desde 2024-06-05) mexe nesses mesmos arquivos e no `MapCanvasOpenStreet`, no `AppMapPanel`, no `AppMapMarkerEventListener` e no `AbstractMapCanvas`.
- **Riscos e observações**: conteúdo errado visível no mapa da UI Swing distribuída.
- **Decisão do usuário**: (a decidir)

### UP-026 — Mapa Swing D-2: realce de toda a faixa do evento de seleção

- **O que é**: o `MapViewer` percorre `e.getFirstIndex()..e.getLastIndex()` e realça todas as linhas da faixa do evento, selecionadas ou não (`selected` é calculado e não usado).
- **Onde**: `iped-geo/src/main/java/iped/geo/impl/MapViewer.java:213-227` (`:216`); aplicado em `iped-geo/src/main/java/iped/geo/openstreet/MapCanvasOpenStreet.java:362-385`.
- **Evidência no upstream**: código; mover a seleção da linha 3 para a 7 realça de 3 a 7, e um Ctrl+clique deixa realçada só a nova.
- **Mudança sugerida**: usar a seleção completa da tabela.
- **Dependências**: nenhuma.
- **Como enviar**: subitem da issue do mapa (UP-025) e PR pequeno.
- **Situação no upstream em 2026-12-13**: `MapViewer.java` sem mudança depois da base; o PR aberto #2088 (UP-025) mexe no `MapViewer` e no `MapCanvasOpenStreet`: conferir antes de enviar.
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-027 — Mapa Swing D-3: primeira exibição sem os filtros da UI nem a ordem da tabela

- **O que é**: a primeira carga consulta `LOCATIONS:*` por `app.createNewSearch(query, false)`, sem os filtros da UI e na ordem da busca; só as recargas usam o resultado ativo na ordem da tabela.
- **Onde**: `iped-geo/src/main/java/iped/geo/js/GetResultsJSWorker.java:133-182` e `:343-348`; `iped-app/src/main/java/iped/app/ui/App.java:1713-1719`.
- **Evidência no upstream**: código; o mapa contradiz a tabela até a primeira mudança de resultado.
- **Mudança sugerida**: montar a primeira carga a partir do resultado ativo.
- **Dependências**: nenhuma.
- **Como enviar**: subitem da issue do mapa (UP-025).
- **Situação no upstream em 2026-12-13**: igual em `75fff422e` nesses pontos.
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-028 — Mapa Swing D-4: chave nova do Google não aplicada durante a sessão

- **O que é**: `setTileServerUrl` só registra uma chave diferente e devolve `true`; o `AppMapPanel` então só recarrega os marcadores, e a página continua com a chave com que foi montada até a UI reiniciar.
- **Onde**: `iped-geo/src/main/java/iped/geo/openstreet/MapCanvasOpenStreet.java:58-64`, `:257-261`, `:546-551`; `iped-geo/src/main/java/iped/geo/impl/AppMapPanel.java:176-194`; `iped-geo/src/main/java/iped/geo/js/GetResultsJSWorker.java:89-96`.
- **Evidência no upstream**: análise do fork (R15.7).
- **Mudança sugerida**: recriar a página ao trocar a chave ou a fonte de tiles.
- **Dependências**: nenhuma.
- **Como enviar**: reconferir no upstream atual e, se seguir, subitem da issue do mapa (UP-025).
- **Situação no upstream em 2026-12-13**: o #3036 acrescentou em `setTileServerUrl` um ramo que devolve `true` quando a fonte é do Google e a página não tem os scripts dele, e o `WebKitNetworkGuard` passou a liberar os hosts por fonte; o tratamento do `true` no `AppMapPanel` não mudou, então o efeito precisa ser conferido.
- **Riscos e observações**: baixo.
- **Decisão do usuário**: (a decidir)

### UP-029 — Mapa Swing D-5: rótulo da ordenação ("none" e a ordem anterior)

- **O que é**: o rótulo da ordenação mostra "none" na primeira exibição (a primeira carga não envia a ordem) e a ordem anterior depois das recargas (é atribuído depois de `orderVisibleMarkers()` já ter disparado `doFullyLoaded`).
- **Onde**: `iped-geo/src/main/resources/iped/geo/openstreet/L.KML.js:254` e `:874-878`; `iped-geo/src/main/java/iped/geo/js/GetResultsJSWorker.java:330-334`; `iped-geo/src/main/java/iped/geo/openstreet/MapCanvasOpenStreet.java:580`, `:584`, `:598-618`; `iped-geo/src/main/resources/iped/geo/openstreet/main.html:188-191`.
- **Evidência no upstream**: código.
- **Mudança sugerida**: enviar a ordem também na primeira carga e atualizar o rótulo antes de `orderVisibleMarkers()`.
- **Dependências**: mesmo ponto do UP-056 (`MapCanvasOpenStreet.java:584`); corrigir junto.
- **Como enviar**: subitem da issue do mapa (UP-025).
- **Situação no upstream em 2026-12-13**: igual em `75fff422e` nesses pontos.
- **Riscos e observações**: cosmético, mas engana.
- **Decisão do usuário**: (a decidir)

### UP-030 — Mapa Swing D-9: feição GeoJSON do líder anterior continua desenhada

- **O que é**: `drawJSONFeature` só é chamado quando o novo líder tem feição; o ramo que esconde a anterior nunca roda, e a feição do líder anterior fica desenhada.
- **Onde**: `iped-geo/src/main/java/iped/geo/impl/AppMapMarkerEventListener.java:54-57`; `iped-geo/src/main/java/iped/geo/openstreet/MapCanvasOpenStreet.java:646-647`.
- **Evidência no upstream**: código.
- **Mudança sugerida**: chamar sempre (uma feição nula esconde a anterior).
- **Dependências**: nenhuma.
- **Como enviar**: subitem da issue do mapa (UP-025) e PR pequeno.
- **Situação no upstream em 2026-12-13**: `AppMapMarkerEventListener.java` sem mudança depois da base; o PR aberto #2088 (UP-025) mexe no `AppMapMarkerEventListener` e no `MapCanvasOpenStreet`: conferir antes de enviar.
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-031 — Mapa Swing: Leaflet e markercluster vêm do unpkg (mapa em branco sem rede)

- **O que é**: a página do mapa carrega `leaflet.css`, `leaflet.js` e o CSS do markercluster do unpkg.com a cada exibição; numa estação de exame sem rede, o mapa fica em branco. Na base, os scripts do Google Maps e do GoogleMutant também eram injetados em toda página, qualquer que fosse a fonte de tiles.
- **Onde**: `iped-geo/src/main/resources/iped/geo/openstreet/main.html:6-8`, `:16-18`, `:22-23`; `iped-geo/src/main/java/iped/geo/openstreet/MapCanvasOpenStreet.java:259-261`.
- **Evidência no upstream**: código; em uso forense, cada exibição contata o unpkg (e, na base, o Google): privacidade e sigilo da operação.
- **Mudança sugerida**: embutir o Leaflet 1.9.4 (e o GoogleMutant 0.15.0, carregado só com fonte Google), como planeja o mapa da RCP (DS-06 (a) e (b), T137), com os textos de licença; o CSS do markercluster já vai no `iped-geo`.
- **Dependências**: nenhuma; o UP-083 pode trazer a técnica.
- **Como enviar**: issue sobre a parte que resta.
- **Situação no upstream em 2026-12-13**: o #3036 passou a injetar os scripts do Google só no modo Google e liberou no `WebKitNetworkGuard` só os arquivos do Leaflet no unpkg e a fonte de tiles escolhida; o Leaflet segue vindo do unpkg, então sem rede o mapa continua em branco.
- **Riscos e observações**: licenças do Leaflet (BSD-2-Clause) e do GoogleMutant (Beerware) e os termos de uso do Google.
- **Decisão do usuário**: (a decidir)

### UP-032 — Mapa Swing D-6: tema escuro desligado (#1443) e exceção benigna do `applyLightTheme`

- **O que é**: o tema escuro do mapa está desligado no código com referência à issue #1443, e o `{{applyTheme}}` roda no `<head>` antes de `#barra_content` existir (exceção benigna na inicialização).
- **Onde**: `iped-geo/src/main/java/iped/geo/openstreet/MapCanvasOpenStreet.java:265-271` e `:473-481`; `iped-geo/src/main/resources/iped/geo/openstreet/main.html:81` e `:136`.
- **Evidência no upstream**: código.
- **Mudança sugerida**: nenhuma além do registro; a escolha do fork de não inverter as imagens de satélite no mapa escuro (DS-06 (c)) pode servir de contribuição à #1443.
- **Dependências**: nenhuma.
- **Como enviar**: comentário opcional na #1443.
- **Situação no upstream em 2026-12-13**: `main.html` sem mudança depois da base; o estado da #1443 não foi conferido nesta rodada.
- **Riscos e observações**: nenhum; a exceção é inofensiva.
- **Decisão do usuário**: (a decidir)

### UP-033 — Mapa Swing D-8: KML exportado no charset padrão sob cabeçalho UTF-8

- **O que é**: o `KMLResult` gravava com `new FileWriter(f)` (charset da plataforma) enquanto o conteúdo declara `encoding="UTF-8"`; nomes não ASCII saíam corrompidos no Windows com o Java 11.
- **Onde**: `iped-geo/src/main/java/iped/geo/kml/KMLResult.java:63-65`; `iped-geo/src/main/java/iped/geo/kml/GetResultsKMLWorker.java:73`.
- **Evidência no upstream**: código; mascarado no Java 18+ (JEP 400).
- **Mudança sugerida**: `FileWriter(f, UTF_8)`.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3036 passou a gravar com `new FileWriter(f, StandardCharsets.UTF_8)`.
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-034 — Menu de valores da célula: "vazio/não vazio" em campo numérico com nome escapado deixa consulta nula e trava as listagens

- **O que é**: o "vazio/não vazio" do menu de valores decide o tipo pelo nome escapado do campo; num campo numérico com `:` no nome (como `pdf:unmappedUnicodeCharsPerPage`), sai uma expressão de texto que o parser numérico recusa, o filtro fica com consulta nula e `boolQuery.add(null, MUST)` lança NPE em toda listagem, engolido pelo `AppListener.updateFileListing`, até "limpar todos os filtros".
- **Onde**: `iped-app/src/main/java/iped/app/ui/TableHeaderFilterManager.java:87-107` e `:173-177`.
- **Evidência no upstream**: reproduzido pelo fork no harness de paridade (T187, DV-80 (a)).
- **Mudança sugerida**: decidir o tipo pelo nome sem escape e nunca acrescentar consulta nula.
- **Dependências**: nenhuma.
- **Como enviar**: issue + PR; citar no relato as outras esquisitices do DV-80 (colunas sem campo abrem menus; `iped-app/src/main/java/iped/app/ui/FilterManager.java:361-374` engole erros de doc values; nomes realçados copiam o HTML, `iped-app/src/main/java/iped/app/ui/ResultTableModel.java:341-354`; Ctrl+botão direito na galeria abre o menu da tabela, `iped-app/src/main/java/iped/app/ui/GalleryListener.java:87-92`).
- **Situação no upstream em 2026-12-13**: `TableHeaderFilterManager.java` sem mudança depois da base; o PR aberto #3211 (estado e histórico dos filtros, ativo em 2026-12-12) mexe nele: conferir antes de enviar.
- **Riscos e observações**: a UI Swing para de atualizar as listagens em silêncio; correção pequena.
- **Decisão do usuário**: (a decidir)

### UP-035 — Menu de valores da célula: três esquisitices (data "igual a", categoria traduzida, valor truncado)

- **O que é**: (1) "igual a" numa data não lista nada (compara o texto da célula com a data indexada); (2) "começa com" numa categoria traduzida também pega as categorias entre o nome em inglês e o traduzido (371.295 contra 225.171 itens em pt-BR); (3) "começa com" num valor truncado com " ..." lista tudo abaixo do fim da faixa.
- **Onde**: `iped-app/src/main/java/iped/app/ui/popups/FieldValuePopupMenu.java:69-176` e `:196-256`; `iped-app/src/main/java/iped/app/ui/TableHeaderFilterManager.java`. Registro no fork: `c288c5bdc` WIP: specs(004): wave 4 integration bookkeeping of tasks.md (notes, sequences, T215-T232).
- **Evidência no upstream**: (1) e (2) reproduzidos com as mesmas contagens nas duas UIs pelo `ColumnFilterParityTest`; (3) por leitura do código.
- **Mudança sugerida**: comparar datas pelo valor indexado, montar a faixa pela categoria e tratar o " ..." como prefixo exato.
- **Dependências**: nenhuma.
- **Como enviar**: issue com as contagens; a correção do fork, se o usuário aprovar o T216, fica em classes da RCP e não porta para o Swing.
- **Situação no upstream em 2026-12-13**: as duas classes sem mudança depois da base; o PR aberto #3211 mexe nas duas: conferir antes de enviar.
- **Riscos e observações**: muda resultados de filtro (para o esperado).
- **Decisão do usuário**: (a decidir)

### UP-036 — AppMain: `-multicases` sem valor lança `ArrayIndexOutOfBoundsException` e a mensagem cita `args[1]`

- **O que é**: o `loadArgs` lê `args[i + 1]` logo depois de `-multicases`; sem o valor, lança `ArrayIndexOutOfBoundsException`. A mensagem de arquivo de casos inexistente imprime `args[1]` em vez do valor lido, errada quando `-multicases` não é o primeiro argumento (este segundo ponto é achado desta consolidação, na leitura do código).
- **Onde**: `iped-app/src/main/java/iped/app/ui/AppMain.java:132-139` (leitura em `:134`, mensagem em `:138`).
- **Evidência no upstream**: código (DV-120 do inventário de paridade; o shim do fork, T198, só passa o caso sem `-multicases`).
- **Mudança sugerida**: checar `i + 1 < args.length` com mensagem clara e imprimir o caminho lido.
- **Dependências**: nenhuma.
- **Como enviar**: issue + PR pequeno.
- **Situação no upstream em 2026-12-13**: o `AppMain.java` mudou no #3036 (pasta do JRE na home) e no #3113 (argumentos Unicode), mas o trecho não aparece nesses diffs; reconfirmar no rebase; os PRs abertos #3110 e #3195 mexem no `AppMain`: conferir antes de enviar.
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-037 — Grafo Swing: "filtrar arestas selecionadas" lança NPE com UUID fora do caso

- **O que é**: `new ItemId(map.get(uuid), Integer.valueOf(id))` desembrulha um nulo quando a UUID da evidência da aresta não está no caso.
- **Onde**: `iped-app/src/main/java/iped/app/graph/FilterSelectedEdges.java:156`.
- **Evidência no upstream**: registrado pelo fork no inventário de paridade (DV-19, GR-04).
- **Mudança sugerida**: ignorar, com registro, as arestas de UUID desconhecida.
- **Dependências**: nenhuma.
- **Como enviar**: PR trivial.
- **Situação no upstream em 2026-12-13**: o #3150 só trocou um import (commons-lang3); o PR aberto #3211 mexe no `FilterSelectedEdges`: conferir antes de enviar.
- **Riscos e observações**: nenhum; o grafo saiu da RCP do fork (DS-08), então só a UI Swing do upstream é afetada.
- **Decisão do usuário**: (a decidir)

### UP-038 — Viewer de imagem: rotação de imagens indexadas com cores erradas e de `TYPE_CUSTOM` com exceção; brilho de imagem de 1 a 4 bits lança na EDT; TIFF ignora os filtros ao trocar de página

- **O que é**: girar imagens indexadas dá cores erradas (a imagem destino recebe a paleta padrão) e girar imagens `TYPE_CUSTOM` lança `IllegalArgumentException` ("Unknown image type 0"), porque o `ImageUtil.rotate` cria `new BufferedImage(w, h, src.getType())` sem o `ColorModel` de origem (`ImageUtil.java:665`; sem `catch` em `ImageViewer.java:584`); no TIFF, a troca de página não reaplica o desfoque e os tons de cinza até um filtro ser alternado; o brilho de uma imagem `TYPE_BYTE_BINARY` (1 a 4 bits por pixel) chega sem conversão ao `RescaleOp`, que lança `IllegalArgumentException` ("Rescaling cannot be performed on an indexed image") na EDT, onde a exceção se perde, e o painel fica sem o brilho.
- **Onde**: `iped-viewers/iped-viewers-impl/src/main/java/iped/viewers/ImageViewer.java:584` e `:349-356` (`updateBrightness`, na EDT); `iped-utils/src/main/java/iped/utils/ImageUtil.java:647-652` e `:665`; `iped-viewers/iped-viewers-impl/src/main/java/iped/viewers/TiffViewer.java:217-218`; `iped-viewers/iped-viewers-impl/src/main/java/iped/viewers/components/ImageViewPanel.java:300-317` (conversão só em `:308-310`, `filter` em `:316`).
- **Evidência no upstream**: achado ao portar os viewers (DV-32, DV-34, T132); DV-122, achada no checkpoint Linux da lane F da onda 5 (registro só no w5: `51e41fd01` specs(004): fix of the Linux checkpoint s1 of wave 5 lane F (T125, T132; DV-122)).
- **Mudança sugerida**: imagem destino compatível com o `ColorModel` (ou converter para RGB antes de girar), filtros reaplicados na troca de página e converter também `TYPE_BYTE_BINARY` antes do `RescaleOp`.
- **Dependências**: nenhuma.
- **Como enviar**: issue.
- **Situação no upstream em 2026-12-13**: `ImageViewer.java` e `ImageUtil.java` sem mudança; `TiffViewer.java` mudou só em espaços de mensagem (#3169); `ImageViewPanel.java` não aparece nos diffs dos merges depois da base.
- **Riscos e observações**: visual, baixa severidade.
- **Decisão do usuário**: (a decidir)

### UP-039 — Viewers HTML: Voltar/Avançar e links levam à página vazia ou a temporários apagados

- **O que é**: na base, o `HtmlViewer` apaga o temporário anterior e carrega conteúdo vazio antes de cada item; o histórico do WebView guarda a página vazia e o arquivo apagado, Voltar e Avançar levam a eles, links relativos apontam para arquivos inexistentes e "abrir em nova janela" carrega no próprio viewer.
- **Onde**: `iped-viewers/iped-viewers-impl/src/main/java/iped/viewers/HtmlViewer.java:126-135`.
- **Evidência no upstream**: registrado pelo fork (DV-87, T128).
- **Mudança sugerida**: limpar o histórico ou vetar a navegação para fora do conteúdo atual.
- **Dependências**: nenhuma.
- **Como enviar**: reconferir no upstream atual antes de qualquer relato.
- **Situação no upstream em 2026-12-13**: o `HtmlViewer` foi reescrito no #3036 (documento-casca com CSP, `WebViewContentLoader`, conteúdo em memória) e no #3113 (realce em fatias); a navegação precisa ser reavaliada.
- **Riscos e observações**: baixa severidade; links de rede já eram bloqueados.
- **Decisão do usuário**: (a decidir)

### UP-040 — Bookmarks de caso somente leitura: backups do cookie numa pasta `bkp` comum a todos os casos

- **O que é**: num caso somente leitura, o estado dos bookmarks vai para um cookie na pasta temporária (`indexer<data>.iped`); o `SaveStateThread.backupAndDelete` usa uma pasta `bkp` comum, conta todos os `*.bkp.iped` (máximo 10), substitui o mais antigo de qualquer caso e pula o backup quando o mais recente de outro caso é novo.
- **Onde**: `iped-engine/src/main/java/iped/engine/data/BitmapBookmarks.java:104-110` e `:411-414`; `iped-engine/src/main/java/iped/engine/util/SaveStateThread.java:16` e `:78-105`.
- **Evidência no upstream**: código (achado do T151).
- **Mudança sugerida**: subpasta de backup por caso (ou por cookie).
- **Dependências**: nenhuma.
- **Como enviar**: issue.
- **Situação no upstream em 2026-12-13**: os dois arquivos sem mudança depois da base; o PR aberto #2816 (importação de bookmarks de outro caso) mexe no `SaveStateThread`, e os #2766, #2787 e #3110 no `BitmapBookmarks`: conferir antes de enviar.
- **Riscos e observações**: backups de bookmarks de casos examinados em mídia somente leitura podem se perder.
- **Decisão do usuário**: (a decidir)

### UP-041 — `AbstractViewer.scrollToNextHit(forward, wrap, updater)` chama a si mesmo

- **O que é**: o método padrão de três argumentos chama `scrollToNextHit(forward, false, null)`, ele mesmo: um viewer que habilite a busca sem sobrescrevê-lo cai em `StackOverflowError`.
- **Onde**: `iped-viewers/iped-viewers-api/src/main/java/iped/viewers/api/AbstractViewer.java:126-129`; só o `HtmlViewer` sobrescreve (`iped-viewers/iped-viewers-impl/src/main/java/iped/viewers/HtmlViewer.java:536`); o `MultiViewer` chama a forma de três argumentos (`iped-viewers/iped-viewers-impl/src/main/java/iped/viewers/MultiViewer.java:50` e `:52`).
- **Evidência no upstream**: código; inalcançável hoje (o painel de busca fica oculto a cada carga, `MultiViewer.java:126`, e o botão só se habilita com `isSearchSupported()`, `iped-app/src/main/java/iped/app/ui/ViewerController.java:322`).
- **Mudança sugerida**: delegar para `scrollToNextHit(forward)`.
- **Dependências**: nenhuma.
- **Como enviar**: PR de uma linha.
- **Situação no upstream em 2026-12-13**: `AbstractViewer.java` sem mudança depois da base.
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-042 — Pós-importação do grafo: agrupamento de contatos põe a evidência no mapa errado e não cria o último grupo

- **O que é**: `GraphGenerator.groupContacts` põe o nó de evidência no mapa `inputs` em vez de `evidences` (que nunca é preenchido), então nenhuma relação do grupo para a evidência é criada e cada evidência ganha a relação invertida; depois do laço, o grupo pendente do último contato de cada rótulo (TELEFONE, EMAIL e FACEBOOK) não é criado antes do `tx.commit()`.
- **Onde**: `iped-engine/src/main/java/iped/engine/graph/GraphGenerator.java:131`, `:137-188` (o `put` errado em `:173`, o commit em `:188`) e `:195-199`. O fork copiou o trecho literalmente para o `GraphPostImport` em `9196ad87c` Run embedded Neo4j 5 out-of-process over Bolt to isolate antlr (003) (o mesmo `put` em `iped-graph-server/src/main/java/iped/engine/graph/server/GraphPostImport.java:139`, em `1ea06a897`).
- **Evidência no upstream**: leitura do código, ao revisar a cópia do fork; o fork já mandou a correção, na cópia do `GraphPostImport`, em `4db5fa4a0` Fix contact grouping in graph post-import, do PR #2903 (fechado em 2026-11-17 em favor do #3036, que não mexeu no `GraphGenerator`).
- **Mudança sugerida**: `evidences.put(...)` e criar o grupo pendente depois do laço.
- **Dependências**: o PR aberto #3151 ("Remove obsolete contact grouping pass (graph)") remove a passada inteira.
- **Como enviar**: comentar no #3151 com os dois defeitos, que reforçam a remoção, citando o `4db5fa4a0` do PR #2903; se o #3151 não entrar, issue + PR pequeno. A cópia do fork (UP-065) segue a mesma decisão; o branch 004 ainda não tem o `4db5fa4a0` (N-18).
- **Situação no upstream em 2026-12-13**: `GraphGenerator.java` sem mudança depois da base; o #3151 está aberto (atualizado em 2026-12-09).
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-043 — Abrir um caso grava nele (schema e caminhos da imagem no `sleuth.db`, `PasswordPerImage.txt`, novas localizações, cache da timeline)

- **O que é**: abrir um caso grava nele: o TSK 4.15 atualiza no lugar um `sleuth.db` antigo e gravável (schema 9.3 para 9.6; casos somente leitura recebem uma cópia temporária), o `data/PasswordPerImage.txt` é migrado para o banco (#2229, #2865), o `IPEDSource` grava no `sleuth.db` de um caso gravável, em toda abertura e sem perguntar, os caminhos da imagem que acha quando o gravado não existe (caso portátil, letra de drive trocada, compartilhamento de rede, imagem movida para perto do caso), e o diálogo de imagem TSK movida grava ali o caminho escolhido, o diálogo de contêiner movido (fontes não TSK) grava `data/newDataSourceLocations.txt` e a timeline Swing grava `<caso>/iped/data/timecache`.
- **Onde**: `iped-engine/src/main/java/iped/engine/data/IPEDSource.java:209`, `:212-213`, `:636-689` (`fixImagePathsToLocalEnvironment`), `:691-718` (`updateImagePaths`, que chama `sleuthCase.setImagePaths`) e `:720-736` (`askNewImagePath`); `iped-engine/src/main/java/iped/engine/sleuthkit/SleuthkitInputStreamFactory.java:105` e `:126-134`; `iped-engine/src/main/java/iped/engine/datasource/SleuthkitReader.java:104`; `iped-engine/src/main/java/iped/engine/task/index/IndexItem.java:120`; `iped-app/src/main/java/iped/app/timelinegraph/cache/persistance/CachePersistance.java:70-86`.
- **Evidência no upstream**: observado pelo fork (abrir na RCP um caso processado com o TSK 4.12 atualiza o schema no lugar).
- **Mudança sugerida**: decisão de desenho do upstream: abrir somente leitura por padrão, avisar antes de atualizar ou, no mínimo, uma nota de release.
- **Dependências**: nenhuma.
- **Como enviar**: discussão (Discussions) ou issue de proposta.
- **Situação no upstream em 2026-12-13**: nada encontrado; o comportamento segue.
- **Riscos e observações**: o hash do caso muda na primeira abertura por uma versão nova, e versões antigas podem não abrir o banco atualizado. O fork trata como exceção do FR-004 (T057) com aviso na nota de release (T060); o usuário aprovou a gravação de `newDataSourceLocations.txt` na DS-11. A relocalização automática faltava na lista do FR-004 do fork (nota de 2026-12-12 da decisão I1, CI-02); o T209 (CI-09 (a)) grava os caminhos novos como o legado.
- **Decisão do usuário**: (a decidir)

### UP-044 — Configuração do engine global ao processo: multicaso e Web API usam as configurações do primeiro caso

- **O que é**: `Configuration.loadConfigurables` não faz nada depois da primeira chamada (`AtomicBoolean` estático), embora cada `IPEDSource` a chame com a própria pasta; num multicaso, e na Web API (que carrega só a do primeiro caso), todos os casos são buscados com as configurações do primeiro, como as opções do analisador que o `AppAnalyzer` lê do `IndexTaskConfig`.
- **Onde**: `iped-engine/src/main/java/iped/engine/config/Configuration.java:56` e `:157-160`; `iped-engine/src/main/java/iped/engine/data/IPEDSource.java:199`; `iped-engine/src/main/java/iped/engine/webapi/Sources.java:62-65`.
- **Evidência no upstream**: código (T120, CI-04, T158).
- **Mudança sugerida**: uma API de reset da configuração (opção (b) do T120; ver UP-084) ou configuração por caso.
- **Dependências**: decisão pendente do usuário sobre o T120.
- **Como enviar**: discussão.
- **Situação no upstream em 2026-12-13**: o #3036 mexeu no `Configuration.java` (troca do SecurityManager) sem tocar nesse campo; o #3113 passou a versionar o analisador por caso (`AnalyzerVersion`), o que trata a parte do analisador nas buscas em multicaso.
- **Riscos e observações**: limitação de desenho conhecida.
- **Decisão do usuário**: (a decidir)

### UP-045 — Relatórios lançados pela UI deixam `%TEMP%/iped-start/<pid>.tmp`

- **O que é**: o `StartUpControlClient` da JVM de processamento grava `<pid>.tmp` em `java.io.tmpdir/iped-start`, que só o lado do splash apaga; um relatório lançado pelo `ReportDialog` (`java -cp ... Bootstrap`, sem `SplashScreen-Image`) não tem splash, e o arquivo fica; também fica quando a JVM de processamento morre antes do `finish()`.
- **Onde**: `iped-app/src/main/java/iped/app/ui/splash/StartUpControl.java:24-25`; `iped-app/src/main/java/iped/app/ui/splash/StartUpControlClient.java:17-49`; `iped-app/src/main/java/iped/app/ui/ReportDialog.java:296-312` (protocolo do #1416).
- **Evidência no upstream**: 113 arquivos desses na máquina de smoke do fork.
- **Mudança sugerida**: o cliente apagar o próprio arquivo no fim, ou a pasta da rodada recolhê-lo.
- **Dependências**: nenhuma.
- **Como enviar**: reconferir no upstream atual; se seguir, issue.
- **Situação no upstream em 2026-12-13**: depois do #3036, o `Bootstrap` dá ao filho uma pasta temporária por rodada e a apaga no fim, e o `StartUpControlClient` usa o `java.io.tmpdir` do filho; o arquivo deve sumir com a pasta, o que falta confirmar numa rodada.
- **Riscos e observações**: lixo que acumula, sem outro efeito. No fork, o item (4) do T059 tira o `StartUpControlClient` do `Main` de processamento.
- **Decisão do usuário**: (a decidir)

### UP-046 — Miniaturas SVG com timeout no ImageMagick externo

- **O que é**: miniaturas SVG, mesmo de arquivos pequenos, estouravam o tempo da conversão externa pelo ImageMagick, e cada uma custava o `imgConvTimeout` inteiro (cerca de 9,8 mil timeouts no Java 11 e no 21, no relatório de implementação da 003).
- **Onde**: `iped-engine/src/main/java/iped/engine/task/ImageThumbTask.java:248` e `:331-338`; `iped-app/resources/config/conf/ImageThumbsConfig.txt:26-30`; `iped-utils/src/main/java/iped/utils/ExternalImageConverter.java`.
- **Evidência no upstream**: era a issue #2905 ("Thousands of timeouts when generating thumbnails from SVG images"): o ImageMagick portátil do release não achava a própria configuração e pagava cerca de 0,5 s por processo.
- **Mudança no fork**: o PR #2938 do próprio fork, `1286ecebc` Fix ImageMagick thumbnail timeouts on machines without ImageMagick installed (#2905), define `MAGICK_CONFIGURE_PATH`; mesclado em 2026-09-18, já está na base.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: #2905 fechada; correção presente em `7af4f001a`.
- **Riscos e observações**: antes de qualquer relato novo, reconferir a contagem numa rodada atual; o log DEBUG do `d81cbfc25` Enable optional debug message granularity. (ver "Não enviar") ajudaria a investigar se ainda houver timeouts.
- **Decisão do usuário**: (a decidir)

### UP-047 — `SleuthkitClient` espera para sempre um `SleuthkitServer` que morreu

- **O que é**: na base, o construtor repete `start()` sem limite enquanto o processo não está vivo, e `start()` espera o byte DONE/ERROR com `Thread.sleep(1)` sem checar se o processo morreu nem ter prazo; um servidor que morre antes de sinalizar trava a thread de leitura sem log.
- **Onde**: `iped-engine/src/main/java/iped/engine/sleuthkit/SleuthkitClient.java:184-188`, `:232-237`, `:245-248`. Registro no fork: `af468b907` specs(004): wave 1b bookkeeping, T164 and T165, counters (94 of 166 done); `baf45add9` specs(004): record that the user deferred the T165 decision.
- **Evidência no upstream**: reproduzido pelo fork depois de uma troca de caso em tempo de execução cujo primeiro caso sumiu.
- **Mudança sugerida (proposta T165)**: parar quando o processo sai, falhar com erro registrado e limitar as tentativas.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3113 trouxe `startWithRetries()` com `MAX_START_ATTEMPTS = 5`, erro registrado e saída do laço de espera quando o servidor morre.
- **Riscos e observações**: no rebase, a proposta T165 (adiada pelo usuário em 2026-12-05) pode ser fechada com a versão do upstream.
- **Decisão do usuário**: (a decidir)

### UP-048 — Lista de arquivos em CSV do relatório com fuso instável (`Date.toString`)

- **O que é**: o `ExportCSVTask` escreve as três datas com `Date.toString()`, cujo nome curto do fuso depende do provedor de nomes do JDK: o mesmo fuso saiu "BRT" numas linhas e "GMT-03:00" noutras, entre gerações do mesmo relatório no Java 21.
- **Onde**: `iped-engine/src/main/java/iped/engine/task/ExportCSVTask.java:169-192`. Registro no fork: `c288c5bdc` WIP: specs(004): wave 4 integration bookkeeping of tasks.md (notes, sequences, T215-T232).
- **Evidência no upstream**: 24 e 34 de 132 linhas diferindo só no nome do fuso entre duas gerações (T190).
- **Mudança sugerida (proposta T217)**: formatador fixo com o mesmo leiaute e deslocamento estável.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3036 passou a escrever ISO 8601 em UTC (`DateUtil.dateToString`), com nota de compatibilidade; a issue #801 (outras datas dependentes do fuso) segue aberta.
- **Riscos e observações**: depois do rebase, os goldens de relatório e exportação do fork vão mostrar datas ISO 8601 em UTC.
- **Decisão do usuário**: (a decidir)

### UP-049 — Exportação Swing: laço infinito quando a subpasta numerada não pode ser criada

- **O que é**: depois de 1000 itens, `do { subdir = new File(dir, ...); } while (!subdir.mkdir());` nunca termina se o `mkdir` falha por outro motivo que não a pasta existir (permissão, disco cheio, caminho longo).
- **Onde**: `iped-app/src/main/java/iped/app/ui/CopyFiles.java:80-84`.
- **Evidência no upstream**: código (DV-63, T152).
- **Mudança no fork**: só no exportador da RCP (T152), que termina com o erro do legado.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3181 trocou o laço por `while (subdir.exists())` seguido de `Files.createDirectory`, que lança o erro.
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-050 — Exportação para ZIP: cancelamento mostra e aplica o MD5 do ZIP parcial; ZIP aberto depois de erro

- **O que é**: na base, um erro de escrita voltava sem fechar o ZIP; o `done()` checava só `error`, então, depois de um cancelamento, mostrava o MD5 do arquivo parcial e, no modo triagem, o punha no nome; exceções que não fossem `IOException` morriam caladas no SwingWorker.
- **Onde**: `iped-app/src/main/java/iped/app/ui/ExportFilesToZip.java:110-115` e `:179-186`; o mesmo cancelamento no `ExportFileTree.done`.
- **Evidência no upstream**: código (DV-63, T152).
- **Mudança no fork**: só no exportador da RCP.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3181 refez as exportações (`ZipExport`: resultado só com o ZIP completo, `discard()` no cancelamento e na falha, erro mostrado ao fechar o progresso).
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-051 — Sufixo MD5 do modo triagem por `lastIndexOf(".zip")` no caminho inteiro

- **O que é**: na base, `appendHashSuffixIfTriageMode` usava `lastIndexOf(".zip")` no caminho inteiro: com `.ZIP`, o índice -1 lançava no `done()` (sem sufixo e sem o diálogo do MD5), e um `.zip` no nome de uma pasta mãe tirava o arquivo da pasta.
- **Onde**: `iped-app/src/main/java/iped/app/ui/ExportFileTree.java:367-374`.
- **Evidência no upstream**: código (DV-117, T191).
- **Mudança no fork**: só na RCP.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3181 passou a checar `path.toLowerCase().endsWith(".zip")` e a devolver o arquivo renomeado.
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-052 — Viewer de Office no Linux só registra que falta `SAL_USE_VCLPLUGIN=gen`

- **O que é**: na base, fora do Windows, o viewer de Office só registrava um ERROR pedindo `SAL_USE_VCLPLUGIN=gen`, em vez de usá-lo no `soffice` que ele mesmo inicia.
- **Onde**: `iped-viewers/iped-viewers-impl/src/main/java/iped/viewers/LibreOfficeViewer.java:240-242`.
- **Evidência no upstream**: código (DV-84).
- **Mudança no fork**: o viewer de Office planejado da RCP (T095) define a variável no ambiente do `soffice`.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3140 (fecha a #3139, mesclado em 2026-12-03) passa `-env:SAL_USE_VCLPLUGIN=gen` ao `soffice` no Linux quando a variável não está definida.
- **Riscos e observações**: a RCP no GTK provavelmente precisa da mesma escolha de plugin (nota para o T095).
- **Decisão do usuário**: (a decidir)

### UP-053 — `Manager.prepareOutputFolder` copia `jre/` sem checar se existe

- **O que é**: `prepareOutputFolder` copia `appRoot/jre` com `IOUtil.copyDirectory`, que lança "Source is not a directory" quando a pasta não existe; um release sem `jre/` aborta a criação do caso.
- **Onde**: `iped-engine/src/main/java/iped/engine/core/Manager.java:875`; `iped-utils/src/main/java/iped/utils/IOUtil.java:365-367`.
- **Evidência no upstream**: smoke Linux da 003 (T053), com um release sem JRE.
- **Mudança sugerida**: um `exists()` antes da cópia (endurecimento opcional).
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar, salvo se o usuário quiser o endurecimento.
- **Situação no upstream em 2026-12-13**: o upstream põe o JRE do Windows em todo build desde a base (`unpack-jre` incondicional, `iped-app/pom.xml:87-105`; download da BellSoft desde o #3036), então o caso não ocorre no empacotamento dele; a cópia segue incondicional.
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-054 — Achados menores do legado não tratados como defeito (DV-29, DV-38, DV-49, DV-55, DV-65 (d), DV-109, DV-121, T153 (ii), T190, T221, `SleuthkitCase` estático, aviso do numpy)

- **O que é**: comportamentos menores do legado que o fork registrou só como divergência, sem tratá-los como defeito: o `KeywordListImporter` imprime a pilha e não importa nada de uma lista ilegível (DV-55); o `HintTextField` trata um texto só de espaços como a dica (DV-65 (d)); "Novo bookmark" compara nomes sem distinguir maiúsculas (T153 (ii)); a JVM do relatório registra em ERROR a falta dos plugins DBX e mplayer (T190); o `Bootstrap` apaga a pasta temporária da UI Swing enquanto um `SleuthkitServer` ainda pode estar saindo (nota do T221); o `SleuthkitCase` fica num mapa estático por caminho e nunca é fechado com o TSK 4.15 (inofensivo para uma UI de um caso por JVM; não avaliado para a Web API); o aviso `ModuleNotFoundError: No module named 'numpy'` na partida do processamento, inofensivo e igual no Java 11, sem origem rastreada no código da base (relatório de implementação da 003, §4.2); o diálogo de contêiner movido grava um caminho escolhido que não existe (a abertura seguinte pergunta de novo) e, num multicaso, pergunta uma vez por caminho no processo e grava só no caso do primeiro item carregado da fonte (DV-121 (c) e (e), só no w5); em mídia somente leitura a gravação do caminho novo falha em silêncio e ele vale só na sessão (DV-109; `iped-engine/src/main/java/iped/engine/task/index/IndexItem.java:1053-1065`); a falta dos módulos do reconhecimento facial aparece como "nenhuma face encontrada" e a falha do JEP como a mensagem crua da exceção (DV-38); o aviso de Ctrl+B do `BookmarksManager` nunca aparece, porque o `KeyEventDispatcher` da `App` consome a tecla antes (DV-29; `iped-app/src/main/java/iped/app/ui/BookmarksManager.java:616-620`, `iped-app/src/main/java/iped/app/ui/App.java:899-929`); a busca por digitação reage nas colunas de data, contra o próprio Javadoc (`iped-app/src/main/java/iped/app/ui/ResultTableListener.java:386-390`), e nas quatro datas do arquivo acha linhas a esmo (DV-49; o `RowComparator` mudou no #3180).
- **Onde**: registros no `parity-inventory.md` (DV-29, DV-38, DV-49, DV-55, DV-65, DV-109 e, só no w5, DV-121), no `tasks.md` (T153, T190, T221), no `iped-rcp/CLAUDE.md` §4.1 e no relatório de implementação da 003 (`specs/003-java21-migration/implementation-report.md` §4.2); as linhas de código estão citadas em "O que é".
- **Evidência no upstream**: só registro; não confirmados como defeito.
- **Mudança sugerida**: nenhuma por ora.
- **Dependências**: nenhuma.
- **Como enviar**: nada agora; reavaliar um a um, se o usuário quiser.
- **Situação no upstream em 2026-12-13**: não conferida item a item.
- **Riscos e observações**: baixo valor; listados para que nenhum achado fique de fora.
- **Decisão do usuário**: (a decidir)

### UP-055 — iped-bfac: `TrustManager` que aceita qualquer certificado e verificação de nome desligada na JVM inteira

- **O que é**: o inicializador estático do `BfacApiClient` define `jdk.internal.httpclient.disableHostnameVerification=true` para a JVM inteira, e `createHttpClient` instala um `X509TrustManager` cujo `checkServerTrusted` aceita qualquer certificado: o login com usuário e senha, os lotes de hashes e os uploads de arquivos aceitam qualquer servidor, e todo `java.net.http.HttpClient` da mesma JVM deixa de checar o nome do host.
- **Onde**: `iped-bfac/src/main/java/iped/bfac/api/BfacApiClient.java:45-48`, `:198-239` e `:269-287`; ligado por padrão (`iped-engine/src/main/java/iped/engine/config/BFACClientConfig.java:23`; `iped-app/resources/config/conf/BFACConfig.txt:7`). Registro no fork: `b5f71884a` specs(004): user decisions of 2026-12-12: WSL for the Linux legs, BFAC ported to SWT (T114); `1ea06a897` specs(004): audit fixes for the user decisions of 2026-12-12 (T114, WSL).
- **Evidência no upstream**: código; o próprio Javadoc do método diz que ele serve para desenvolvimento e teste.
- **Mudança sugerida**: verificar por padrão, com um truststore próprio opcional no `BFACConfig.txt`, e restringir qualquer relaxamento ao cliente do BFAC, sem propriedade da JVM inteira.
- **Dependências**: nenhuma.
- **Como enviar**: relato privado por GitHub Security Advisory, sem citar o endereço padrão do backend; como o módulo entrou depois da 4.3.1 (ainda não está numa versão publicada), os mantenedores podem preferir tratar em público.
- **Situação no upstream em 2026-12-13**: `BfacApiClient.java` sem mudança depois da base; nada encontrado sobre o assunto.
- **Riscos e observações**: o fork reaproveita esse cliente sem mudança na porta SWT do T114 (FR-028) e herda a exposição. A decisão T114 (a′) do usuário, de 2026-12-12, já inclui o relato ao upstream.
- **Decisão do usuário**: (a decidir)

### UP-056 — Mapa Swing D-7: strings da evidência concatenadas como JavaScript (feição GeoJSON, rótulo da ordem, URL do tile)

- **O que é**: strings que podem vir da evidência chegam como código à única WebView com rede e com a ponte Java `window.app`: `executeScript("...track.drawFeature(" + jsonFeature + ")...")` com o `geo:featureString` que o `GeofileParser` grava a partir de KML e GPX; o rótulo da ordem entre aspas simples, sem escape, que o `main.html` atribui a `innerHTML`; e as URLs de tiles entre aspas simples.
- **Onde**: `iped-geo/src/main/java/iped/geo/openstreet/MapCanvasOpenStreet.java:584`, `:645`, `:263`, `:556` e `:113-114`; `iped-geo/src/main/resources/iped/geo/openstreet/main.html:189`; `iped-geo/src/main/java/iped/geo/parsers/GeofileParser.java:57`, `:161`, `:212`, `:216`.
- **Evidência no upstream**: código; exploração não demonstrada (a saída do `FeatureJSON` é JSON, e a descrição é escapada em `GeofileParser.java:212`).
- **Mudança sugerida**: escapar o rótulo antes do `innerHTML`, passar a feição como string JSON para `JSON.parse` e codificar em JSON todo literal de Java para JS, como planeja o mapa da RCP (T137).
- **Dependências**: nenhuma; o UP-083 traria a técnica pronta.
- **Como enviar**: relato privado; os mantenedores decidem se tratam em público, como endurecimento.
- **Situação no upstream em 2026-12-13**: o #3036 mudou o `MapCanvasOpenStreet` fora desses pontos (scripts do Google só no modo Google) e criou o `WebKitNetworkGuard`, que restringe a rede da WebView; a página do mapa segue com as concatenações.
- **Riscos e observações**: a escolha de divulgação é dos mantenedores; corrigir junto com o UP-029 (mesma linha `:584`).
- **Decisão do usuário**: (a decidir)

### UP-057 — Catálogo es_AR: valor de `UnsupportedIcon.Unavailable` começa com "Available="

- **O que é**: no catálogo es_AR, o valor de `UnsupportedIcon.Unavailable` é "Available=Miniatura no compatible", e a galeria Swing mostra o texto inteiro na célula sem miniatura.
- **Onde**: `iped-app/resources/localization/iped-desktop-messages_es_AR.properties:362`; lido em `iped-app/src/main/java/iped/app/ui/GalleryCellRenderer.java:136`. Registro no fork: `c288c5bdc` WIP: specs(004): wave 4 integration bookkeeping of tasks.md (notes, sequences, T215-T232).
- **Evidência no upstream**: catálogo.
- **Mudança sugerida (proposta T218)**: "UnsupportedIcon.Unavailable=Miniatura no compatible", com um teste de catálogo que recuse valor começando por outra chave seguida de "=".
- **Dependências**: nenhuma.
- **Como enviar**: PR de uma linha, com o teste se o usuário quiser.
- **Situação no upstream em 2026-12-13**: a linha segue igual em `75fff422e` (`:388` lá), mesmo depois da limpeza de espaços do #3169; o catálogo pl_PL novo tem o valor limpo; nenhuma issue.
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-058 — Separadores perdidos onde o código concatena textos de catálogo: "Query syntax error:" (sobra do #2836) e "Hit 3of10" do Hex

- **O que é**: o #2836 (no `81b7a7326`) tirou os espaços das bordas de valores dos catálogos (o #3111, no `7404523ca`, só levou para o código o espaço de uma chave do `TextParserListener`), e a UI Swing mostra "Query syntax error:" colado à mensagem do parser, porque o código concatena sem separador. O viewer hexadecimal concatena o valor `of` sem espaços e mostra "Hit 3of10" e "of10" (DV-40; o valor nunca teve espaços, então não é sobra do #2836).
- **Onde**: `iped-app/resources/localization/iped-desktop-messages.properties:360`; `iped-app/src/main/java/iped/app/ui/CaseSearcherFilter.java:94`; `iped-viewers/iped-viewers-impl/src/main/java/iped/viewers/HexViewerPlus.java:2107` e `:2167`; `iped-app/resources/localization/iped-viewer-messages.properties:54`.
- **Evidência no upstream**: catálogo e código (registro de 2026-11-29 do inventário de paridade, "Regressões do upstream não reproduzidas"; DV-40, do T130).
- **Mudança sugerida**: pôr os separadores no código (`+ " " +`), como o #3169 fez nos outros pontos.
- **Dependências**: nenhuma.
- **Como enviar**: PR pequeno (três linhas de código).
- **Situação no upstream em 2026-12-13**: o #3169 corrigiu o título da aba de ocorrências (`TextParser`, `TextParserListener`) e as exportações passaram ao diálogo novo (#3177, #3181); o `CaseSearcherFilter.java` não mudou; o #3169, o #3113 e o #3036 mexeram em outras linhas do `HexViewerPlus`, não nessas; o título em alemão do seletor de imagem movida (DV-121 (b), só no w5) foi corrigido no #3169 (`SelectImagePathWithDialog.java:44` passou a pôr o espaço); o PR aberto #3195 mexe no `CaseSearcherFilter`: conferir antes de enviar.
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-059 — Catálogo fr_FR: `KeywordListImporter.Msg.2` termina com barra invertida e engole a chave seguinte

- **O que é**: na base, a linha `KeywordListImporter.Msg.2` do catálogo fr_FR termina com barra invertida e engole a linha seguinte, e `KeywordListImporter.SyntaxError` some do catálogo francês.
- **Onde**: `iped-app/resources/localization/iped-desktop-messages_fr_FR.properties:197-198`; lido em `iped-app/src/main/java/iped/app/ui/KeywordListImporter.java:123` e `:126-127`. Registro no fork: `62b639619` specs(004): wave 3 proposals T179-T182, pending the user's approval.
- **Evidência no upstream**: catálogo.
- **Mudança sugerida (proposta T182)**: tirar a barra e escapar o espaço inicial.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3169 (mesclado em 2026-12-09) corrigiu a linha e passou os espaços para o código.
- **Riscos e observações**: no rebase, tirar a entrada correspondente do `LEGACY_GAPS` do `ContextMenuCatalogTest` do fork.
- **Decisão do usuário**: (a decidir)

### UP-060 — Textos de licença e entradas do `ThirdParty.txt` para componentes que o upstream distribui

- **O que é**: o upstream distribui componentes sem entrada no `ThirdParty.txt` ou sem o texto da licença em `licenses/`; o fork escreveu as entradas e copiou os textos byte a byte das fontes, com sha256 registrado.
- **Onde**: no upstream, o FFmpeg da bytedeco com os nativos embutidos (`iped-engine/pom.xml:15` e `:333-348`), o lz4-java 1.14.1 com os nativos do LZ4 e do xxHash (`iped-utils/pom.xml:19-23`), a pilha OkHttp/Okio/Kotlin do minio (`iped-engine/pom.xml:165-174`), o httpclient5 e o gson (`iped-bfac/pom.xml:37-48`; `iped-parsers/iped-parsers-impl/pom.xml:286-290`), o Kharon 0.1.6 (`iped-app/pom.xml:47-51`), os plugins do Leaflet de `iped-geo/src/main/resources/iped/geo/openstreet/` (`leaflet.geometryutil.js`, `leaflet-arrowheads.js`, `L.KML.js`), os ícones de nó do grafo de `iped-app/src/main/java/iped/app/graph/renderers/` (flaticon em CC BY 3.0, Open Iconic em MIT e o carro do Material Design), o Graphviz 2.38 (`iped-app/pom.xml:164-177`), o JNA 5.7.0 (`iped-parsers/iped-parsers-impl/pom.xml:97-101`) e Jersey/HK2/Grizzly em EPL 2.0 (`iped-engine/pom.xml:234-254`) sem o texto da EPL 2.0; `ThirdParty.txt:15` ainda diz IcePDF 6.1.3. No fork, `licenses/EPL 2.0.txt`, `licenses/CC BY 3.0.txt`, `licenses/Open Iconic.txt`, `licenses/Kharon.txt`, `licenses/LZ4.txt`, `licenses/Leaflet.GeometryUtil.txt`, `licenses/leaflet-arrowheads.txt`, `licenses/FreeType.txt`, `licenses/LGPL 2.0.txt`, `licenses/MPL 2.0.txt` e os 26 arquivos de `licenses/FFmpeg-JavaCPP/`. Commits do fork: `6354fbdfe` Register migration deps in ThirdParty.txt (T055, 003); `c4c7e70c5` specs(004): SWT/JFace-only RCP decision (FR-031) and no-decision remediation of the 2026-11-29 analysis (parte do `ThirdParty.txt`); `ad85be6af` WIP: T159 license texts copied from their sources; `4c291f8f3` WIP: T159 ThirdParty.txt points at the new license texts; `bbac1295e` T159: license texts for the ThirdParty.txt entries of 2026-11-30 (só o verificador; a mensagem registra os sha256); `011874f43` merge fix: libfqlite 1.57.09 now uses antlr 4.13.2 (redação do ANTLR).
- **Evidência no upstream**: a pasta `licenses/` é a mesma em `7af4f001a` e `75fff422e` (22 arquivos).
- **Mudança no fork**: entradas novas no `ThirdParty.txt` e os textos acima (T159, em andamento).
- **Dependências**: nenhuma.
- **Como enviar**: issue + PR recortado contra `75fff422e`: usar as versões do upstream atual (JNA 5.19.1, BOM do Jersey, zstd-jni 1.5.7, BouncyCastle 1.87), conferir cada texto contra a versão distribuída (o FFmpeg do fork é o dos fontes do JavaCPP 1.5.14) e confirmar se o httpclient5 ainda vai para o `lib/` (o #3036 o tirou do `iped-bfac`). Tirar o que é só do fork: YARA-X (vai com o UP-062); plataforma Eclipse, Nebula, SWTBot, Tycho, Felix, OSGi, Jakarta, Orbit e `W3C.txt` (ficam com a RCP, UP-067); Neo4j 5 e o driver; menções a `ui/plugins` e ao `iped.rcp.libs`. O verificador `specs/004-rcp-gui-migration/tools/t159_check_license_paths.py` precisaria de casa no upstream (UP-085).
- **Situação no upstream em 2026-12-13**: o #3036 acrescentou ao `ThirdParty.txt` só ANTLR 4, Launch4j (MIT), Jersey/Grizzly/HK2 (EPL 2.0, sem o texto), Neo4j Community Edition e o JRE Liberica, além de atualizar Lucene e Tika; nenhuma das outras entradas.
- **Riscos e observações**: licença é decisão dos mantenedores; o PR em si é mecânico. Contradição entre as varreduras, resolvida no git: `Open Iconic.txt` e `CC BY 3.0.txt` cobrem os ícones do grafo Swing do upstream (`CompanyNodeRenderer`, `MoneyBagNodeRenderer` e outros, em `7af4f001a`), não ícones da RCP.
- **Decisão do usuário**: (a decidir)

### UP-061 — Lacunas de licença anteriores ao merge que o fork não fecha (ícone de telefone, DLLs do Graphviz, ferramentas e jars sem entrada)

- **O que é**: lacunas de licença do upstream anteriores ao merge que o fork decidiu não fechar (DS-12 (b)): o ícone de telefone do grafo (coleção "Simple" do flaticon, item 34067, sem licença confirmada), as DLLs de terceiros do zip do Graphviz 2.38 (libiconv, Expat 1.95.5, GLib 2.24.0, GtkGLExt, libltdl, zlib 1.2.3), o mplayer, o python-jep-dlib, o RegRipper, o Stanford CoreNLP, o libfqlite, o BouncyCastle e outros jars do `lib/` sem entrada.
- **Onde**: `iped-app/src/main/java/iped/app/graph/renderers/PhoneNodeRenderer.java:12-16`; `iped-app/pom.xml:116`, `:126-135`, `:164-177` e `:223-232`; `pom.xml:157-166`. Registro no fork: `97b5d4add` specs(004): T159 progress note (texts in, phone icon and Graphviz DLLs open); `095a5ef00` specs(004): record the user decisions of 2026-12-08.
- **Evidência no upstream**: `ThirdParty.txt` da base sem entradas para esses componentes.
- **Mudança sugerida**: o upstream, dono desses componentes, completar as entradas ou trocar o ícone.
- **Dependências**: nenhuma.
- **Como enviar**: issue com a lista; o fork vai listar as mesmas lacunas no `ReleaseNotes.txt` (T060 (a)).
- **Situação no upstream em 2026-12-13**: o #3036 não tratou esses componentes.
- **Riscos e observações**: nenhum. O Graphviz sai do release do fork no cut-over (T059, item 6); a guarda planejada T161 produziria a lista dos jars.
- **Decisão do usuário**: (a decidir)

### UP-062 — YARA-X: `YaraScanTask` (JNA), `YaraConfig`, campos `yara:tag` e `yara:match:*`, grupo de colunas e realce na UI Swing

- **O que é**: varredura de regras YARA-X pela C API (`libyara-x-capi` 1.16.0) via JNA: a `YaraScanTask` (entre o `KnownMetCarveTask` e o `FragmentLargeBinaryTask`), o `YaraConfig`, os campos `yara:tag` e `yara:match:<regra>`, o grupo YARA do `ColumnsManager` e o realce dos valores `yara:match:*` no `MetadataPanel`; desligada por padrão (`enableYara = false`).
- **Onde**: no upstream, os pontos de encaixe são `iped-app/resources/config/conf/TaskInstaller.xml:53-55`, `iped-app/src/main/java/iped/app/ui/MetadataPanel.java:421` e `iped-app/src/main/java/iped/app/ui/columns/ColumnsManager.java:62` e `:350`. No fork: `iped-engine/src/main/java/iped/engine/task/yara/` (8 classes), `iped-engine/src/main/java/iped/engine/config/YaraConfig.java`, `iped-api/src/main/java/iped/properties/ExtraProperties.java`, `iped-app/resources/config/conf/YaraConfig.txt`, `IPEDConfig.txt`, `TaskInstaller.xml`, a dependência do JNA 5.14.0 no `iped-engine/pom.xml`, a chave `ColumnsManager.Yara` dos catálogos e os testes de `iped-engine/src/test/java/iped/engine/task/yara/` e `YaraConfigTest`. Commits do fork: `1ecd9d03f` Mudanca para yara-x; `5e8b0f183` Primeira implementacao US1; `a3c4da6a5` Correção pequenos bugs. IPED subiu, YaraScanTask rodando.; `3e2a7bb98` US2 feito; `d429c422e` US 3; `4a28ab346` Yara hits corrected; `2d5e68b5f` Comments translated to english. Commits do PR #2900 (fora da 004): `725eace59` Add YARA-X rules engine (YaraScanTask) integration; `964aff9a5` Address Copilot PR review: timeout/read-size fixes + doc sync; `c48cb6b1d` Document --yara-only re-index limitations; mark it experimental (#15); `92663c9ed` --yara-only: fail fast if the YARA engine would not actually run.
- **Evidência no upstream**: nenhum código YARA em `7af4f001a`; nenhuma outra issue ou PR sobre YARA (só a #650, ClamAV, e a #2128, carving de base64).
- **Mudança no fork**: cerca de 1,8 mil linhas de código e 0,9 mil de testes, sem API posterior ao Java 11 (a primeira versão rodou no Java 11 com o JNA 5.7.0); validada manualmente num caso de cerca de 438 mil itens.
- **Dependências**: JNA (o upstream gere a 5.19.1 no POM raiz); bibliotecas nativas (UP-064).
- **Como enviar**: responder no #2900 à pergunta do mantenedor de 2026-11-17 (o `--yara-only` é processamento incremental?) e aos 5 comentários da terceira revisão automática, oferecendo separar ou retirar o `--yara-only` (UP-063) e manter a tarefa, a faceta, as colunas e o relatório; depois, rebasear o PR em `75fff422e` (JNA 5.19.1, catálogos sem espaços nas bordas, pl_PL). Antes, traduzir o Javadoc PT-BR de `ExtraProperties.YARA_PREFIX` e de `CmdLineArgs.isYaraOnly`, tirar referências a `specs/`, FR, R-xx e aos campos removidos `yara:rule` e `yara:matches`, os comentários do `HTMLReportTask` (um aponta para a classe inexistente `YaraReportRenderer`) e as chaves `YaraScanTask.*` e `HTMLReportTask.Yara*`, que nenhum código lê.
- **Situação no upstream em 2026-12-13**: PR #2900 aberto desde 2026-06-17 (45 arquivos, +4198/-14, revisão pendente); três rodadas de revisão automática (2026-06-17, 06-18 e 06-19); o fork respondeu às duas primeiras (em 2026-06-18 e 06-19, com `964aff9a5`, `c48cb6b1d` e `92663c9ed`); a terceira (2026-06-19, 5 comentários) segue sem resposta; 20 dos 45 arquivos do PR mudaram no upstream depois da base.
- **Riscos e observações**: o branch 004 não tem as correções do PR (N-18): o que vai é a versão do PR, não a do branch. Lacunas que o fork adiou: teste de paridade da CLI, teste da faceta, teste por perfil e benchmarks (001/T018, T026, T032, T046). Licença: YARA-X é BSD-3-Clause (`licenses/YARA-X.txt`). A RCP compila contra `ExtraProperties.YARA_MATCH_PREFIX`.
- **Decisão do usuário**: (a decidir)

### UP-063 — `--yara-only`: refazer só o YARA num caso processado (`updateDocuments`)

- **O que é**: modo de CLI que refaz o YARA num caso processado: os itens já gravados voltam a passar pelo pipeline e a `IndexTask` troca os documentos por `trackId` (`updateDocuments`); exige `-d` e `-o`, implica `--continue`, recusa `--append`, `--restart` e `-remove` e não roda com `enableYara=false`.
- **Onde**: no upstream, `iped-engine/src/main/java/iped/engine/task/SkipCommitedTask.java:271-279` (itens gravados ignorados), `iped-engine/src/main/java/iped/engine/task/index/IndexTask.java:105-108` e `:149` (só `addDocuments`) e `iped-app/src/main/java/iped/app/processing/CmdLineArgsImpl.java:219-220`. Commits do fork: `2ed81acd5` Começando os testes. Constituição atualizada para gerar comentários em ingles.; `ff38aa334` --yara-only rev-2 (pivota para Manager) + beta opt-in nos profiles; registro só no spec: `e1bcd42de` Documenta rev-2 do --yara-only e validacao manual nos specs.
- **Evidência no upstream**: não existe; mexe nos invariantes de gravação e de indexação que o upstream guarda com cuidado.
- **Mudança no fork**: ramos novos em `SkipCommitedTask` e `IndexTask`, o método padrão `CmdLineArgs.isYaraOnly` (`iped-engine`, interface compatível) e a validação no `CmdLineArgsImpl` e no `Main`; contrato em `specs/001-yara-rules-engine/contracts/cli-yara-only.contract.md`.
- **Dependências**: UP-062.
- **Como enviar**: na resposta ao #2900, propor tirar o `--yara-only` do PR (ou deixá-lo para um PR separado), já que o mantenedor questionou o custo de manter um processamento incremental só para uma feature.
- **Situação no upstream em 2026-12-13**: pergunta do mantenedor sem resposta; ele cita uma issue geral de processamento incremental (número não conferido); `SkipCommitedTask.java` e `IndexTask.java` mudaram no #3036.
- **Riscos e observações**: armadilha de perda de dados achada na leitura do código: se tarefas pesadas forem desligadas para a nova rodada, como o contrato sugere, o `updateDocuments` regrava os documentos sem os campos delas (texto de OCR, por exemplo). Nenhum teste automatizado cobre os ramos de `SkipCommitedTask` e `IndexTask`; uma UI aberta no caso bloqueia o commit final do SQLite.
- **Decisão do usuário**: (a decidir)

### UP-064 — Distribuição das bibliotecas nativas `libyara-x-capi` (`.so` de 32 MB no git, DLL ignorada, `LICENSE` provisório, passo de CI)

- **O que é**: no fork, `tools/yara-x/linux64/libyara_x_capi.so` (31.940.896 bytes, compilado numa máquina de desenvolvimento) está versionado; a DLL do Windows está no `.gitignore` (um build limpo sai sem ela e a tarefa se desliga em silêncio); `tools/yara-x/LICENSE` ainda é provisório; o `README.md` mistura PT-BR e inglês e está desatualizado; há uma execução `copy-yara-x` no `iped-app/pom.xml` e um passo de conferência da biblioteca no CI.
- **Onde**: no upstream, as ferramentas nativas do Windows vêm como zips do registro Maven (`pom.xml:199-226` e as execuções `unpack` seguintes) e as do Linux, de pacotes da distribuição no CI (`.github/workflows/maven.yml:51-69`). Commits do fork: `1ecd9d03f` Mudanca para yara-x; `dbecd69f0` For now, ignore yara lib on this branch.; `8d511fa4f` Empacota libyara_x_capi.so para Linux x86_64 (YARA-X 1.16.0).
- **Evidência no upstream**: a VirusTotal publica só o zip MSVC da C API 1.16.0 para Windows, não a versão Linux.
- **Mudança no fork**: a descrita acima.
- **Dependências**: UP-062.
- **Como enviar**: discutir no #2900 como hospedar os binários (artefatos no registro Maven, como as outras ferramentas, ou compilação da C API no CI) e trocar a DLL e o `.so` versionados no PR por um passo de download documentado.
- **Situação no upstream em 2026-12-13**: o PR #2900 versiona os dois binários; o upstream agora baixa o JRE da BellSoft com SHA-256 (#3036), um modelo possível.
- **Riscos e observações**: proveniência não reprodutível do `.so`; o `IPEDConfig.txt` do fork diz que a DLL do Windows vem pronta, o que é falso no branch.
- **Decisão do usuário**: (a decidir)

### UP-065 — Neo4j fora do processo: módulo `iped-graph-server` (Bolt) e adaptadores Bolt no engine

- **O que é**: o Neo4j 5.26 roda numa JVM filha (`GraphServer`, Bolt em 127.0.0.1) do módulo novo `iped-graph-server`, com o `GraphPostImport` e adaptadores `Bolt*` no engine; o `GraphService` perde `getGraphDb()` e ganha `searchPaths()`, e o SPI `SearchLinksQuery.search` passa a receber um `GraphService` em vez de um `GraphDatabaseService`.
- **Onde**: no upstream, `iped-engine/pom.xml:260-278` (Neo4j 4.4.4 no processo) e, em `iped-engine/src/main/java/iped/engine/graph/`, `GraphServiceImpl.java:425-465`, `GraphImportRunner.java:74-122`, `GraphService.java:20` e `links/SearchLinksQuery.java:9`. No fork: `iped-graph-server/` (5 arquivos), as classes `BoltEntity`, `BoltNode`, `BoltPath`, `BoltRelationship` e `Neo4jChildLauncher` e as mudanças em `GraphService`, `GraphServiceImpl`, `GraphGenerator` (pós-import movido para o `GraphPostImport`), `AbstractSearchLinksQuery` e `SearchLinksQuery` (`iped-engine/src/main/java/iped/engine/graph/`), o `iped-app/src/main/java/iped/app/graph/SearchLinksWorker.java`, a execução `unpack-graph-server` do `iped-app/pom.xml` e o `<module>iped-graph-server</module>` do `pom.xml` raiz. Commits do fork: `d251bb6da` Bump Neo4j embedded 4.4.4 -> 5.26.0 for Java 21 (003); `9196ad87c` Run embedded Neo4j 5 out-of-process over Bolt to isolate antlr (003); `3153a891a` Fix Neo4j 5 graph tab: node degree over Bolt + Cypher 5 post-import (003); `6a030a664` Add .gitignore for iped-graph-server module (003); `011874f43` merge fix: libfqlite 1.57.09 now uses antlr 4.13.2; `e367b264b` RCP UI: fix Vínculos (graph) — out-of-process neo4j lib dir hook (T082).
- **Evidência no upstream**: o motivo original (antlr 4.13 contra o 4.9.2 do libfqlite) acabou com o libfqlite 1.57.09 (#3052); separar o processo virou escolha de desenho: tira do classpath principal cerca de 240 jars do Neo4j e isola falhas.
- **Mudança no fork**: a descrita, com cerca de 1,4 mil linhas.
- **Dependências (pré-requisitos no fork antes de oferecer)**: (1) Bolt sem autenticação: `iped-graph-server/src/main/java/iped/engine/graph/server/GraphServer.java:68-70` e `GraphPostImport.java:62` (mesma pasta) usam `auth_enabled=false` e `iped-engine/src/main/java/iped/engine/graph/GraphServiceImpl.java:92` conecta com `AuthTokens.none()` (em `1ea06a897`), então qualquer usuário local lê e altera o grafo do caso enquanto ele está aberto; o #3087 pede senha aleatória por sessão, passada pelo stdin; (2) o relatório de uso do Neo4j não está desligado (o #3036 exclui o `neo4j-udc` e define `udc_enabled=false`); (3) 25 arquivos do engine e do app ainda importam `org.neo4j.graphdb`, e o #3087 quer o `neo4j-graphdb-api` (GPLv3) fora de todo classpath do IPED; (4) Neo4j 2026.10.1 e Cypher 25 no upstream contra 5.26.0 no fork; (5) a corrida do `findFreePort`, que fecha a porta antes de o Neo4j abri-la; (6) as correções que o PR #2903 levava e que o branch 004 não tem: portar `4db5fa4a0` Fix contact grouping in graph post-import e `da86288f1` Harden Bolt graph snapshots and post-import failure handling (N-18).
- **Como enviar**: comentar no #3087 oferecendo o `GraphServer`, o lançador e o pós-import como base, depois de resolver os pré-requisitos; antes de portar, perguntar qual motor os mantenedores escolhem (Neo4j fora do processo ou ArcadeDB).
- **Situação no upstream em 2026-12-13**: a issue #3087 (aberta em 2026-11-17) propõe o mesmo desenho, com o mesmo nome de módulo, jars em `lib/neo4j/`, `GraphServiceImpl` sobre o `neo4j-java-driver`, tipos de grafo próprios e Bolt autenticado; cita o PR #2903 como estrutura reaproveitável, mas nota que ele manteve o `neo4j-graphdb-api`; um colaborador adiou para o #3087 a troca de `getId()` por `elementId()` (51 usos em 11 classes); o autor do ArcadeDB (Apache 2.0) propôs a alternativa em 2026-11-18 e um colaborador respondeu que ela resolve a licença. O upstream segue com o Neo4j embutido (2026.10.1, #3036).
- **Riscos e observações**: quebra do SPI para implementações externas de `SearchLinksQuery`; o pós-import carrega o defeito do UP-042. No fork, o grafo saiu só da RCP (T206, DS-08); o branch 010 (fora do escopo) transforma o Neo4j em plugin opcional; a `NEO4J_LIB_DIR_PROPERTY` fica como gancho dos testes do T210 e da IDE (decisão do usuário de 2026-12-13 sobre o item (5) do T206).
- **Decisão do usuário**: (a decidir)

### UP-066 — GUI de análise em Eclipse RCP (SWT/JFace), reator `iped-rcp`

- **O que é**: GUI de análise nova em Eclipse RCP e4 4.32, só SWT/JFace (FR-031), num reator Tycho opcional (`-P rcp`) que consome o `iped-engine` e o `iped-app` do `.m2`; o engine roda sem mudança dentro do bundle `iped.rcp.libs` e o processamento segue fora do processo pelo `Bootstrap`.
- **Onde**: no upstream, nada equivalente: a UI é Swing com JavaFX e DockingFrames (`iped-app/src/main/java/iped/app/ui/App.java:193`; `iped-app/pom.xml:43-45`), e o único código Eclipse é o SWT 4.527 do viewer de Office (`iped-viewers/iped-viewers-impl/pom.xml:88-92`). No fork, `iped-rcp/` (586 arquivos e cerca de 157 mil linhas no w5). Commits principais: `118c9fa1e` [Spec Kit] Add specification and clarifications (004-rcp-gui-migration) (só spec); `bfb785df5` [Spec Kit] Implement Phase 1: Tycho reactor skeleton + parity inventory (004, T001-T005); `46b3cc220` [Spec Kit] Implement T006/T007: engine wrapper bundle + provisional API (004); `48a23a750` [Spec Kit] Complete Phase 3 (US1): triage MVP green on Windows (004, T014-T023+T064); `b2acc3a89` [Spec Kit] Complete Phase 8 (US6): drop-in third-party extension API (004, T048-T051); `0354f877f` Merge lane A (s4/t121): T121 toolkit guard and T160 Nebula URL; `d73c04a51` RCP UI: add macOS Apple Silicon (cocoa.macosx.aarch64) product target; `460ff09bb` T206: take the graph out of the RCP GUI (w5); ao todo, 439 commits tocam `iped-rcp/`.
- **Evidência no upstream**: nenhuma issue, PR ou discussão sobre uma UI em RCP/SWT; Discussions habilitadas.
- **Mudança no fork**: em andamento: 115 das 239 tarefas da 004 abertas em `1ea06a897`, gates T055–T058 e cut-over T059 pendentes, cerca de 120 divergências (DV-01 a DV-120) a aprovar, e viewers, mapa e timeline ainda pela ponte `SWT_AWT` até o T143.
- **Dependências**: rebase no Java 25 e na Lucene 10 (a RCP chama `IndexReader.document()` e `IndexSearcher.doc()`, removidos no Lucene 10, em 19 pontos (13 arquivos) do código principal, como `iped-rcp/bundles/iped.rcp.core/src/main/java/iped/rcp/core/export/FileTreeExporter.java:234` e `iped-rcp/bundles/iped.rcp.core/src/main/java/iped/rcp/core/items/ItemAccessService.java:164`, em `1ea06a897`); suporte do Eclipse 4.32 e do Tycho 4.0.10 ao JDK 25 (não conferido); regenerar o `iped.rcp.libs` contra as dependências atuais (SLF4J 2, BOMs, JNA 5.19.1); a questão de licença (UP-067).
- **Como enviar**: se o usuário quiser, uma discussão depois do T058/T059 (telas, inventário de paridade, toolkit só SWT, plataforma EPL-2.0, build opcional), perguntando se um módulo opcional seria bem-vindo; nunca como um PR único.
- **Situação no upstream em 2026-12-13**: o upstream segue investindo em Swing/JavaFX (#3145, #3177, #3181, #3180 e #3127 mesclados; #3211, #3110 e #3102 abertos) e bloqueia a rede do HTML da evidência com `WebKitNetworkGuard` e CSP; a RCP aceita o "Salvar como", os downloads e o DevTools do `Browser` como limitação de rede conhecida (DS-05), ponto que os mantenedores devem perguntar.
- **Riscos e observações**: mudanças visíveis para o usuário do upstream: modo quase ao vivo em vez da visão ao vivo no processo, sem grafo (DS-08), uma cópia de `ui/` em todo caso (cerca de 0,4 GB de jars), WebView2 e WebKitGTK 4.1 como pré-requisitos e XWayland forçado no Wayland; API de extensão provisória `iped.rcp.api`. O spec da 004 registra a decisão do usuário de que a RCP é do fork, com contribuição ao upstream só como possibilidade futura. As partes que iriam junto estão em "Não enviar" (N-05 a N-11).
- **Decisão do usuário**: (a decidir)

### UP-067 — Licenciamento de uma GUI RCP: plataforma Eclipse (EPL-2.0) com o IPED (GPL-3.0) e ativos web planejados

- **O que é**: a RCP liga código do IPED (GPL-3.0-or-later, com permissões da seção 7 só para o Sleuthkit e para plugins) à plataforma Eclipse (EPL-2.0); o usuário tirou o grafo da RCP pela licença do Neo4j (DS-08), sinal de que o fork vê GPL com EPL como questão; a mesma pergunta vale para toda a RCP.
- **Onde**: no upstream, `LICENSE.txt:1` e `:7-11`; o upstream já redistribui o SWT em EPL-1.0 (`ThirdParty.txt:95-97`; `iped-viewers/iped-viewers-impl/pom.xml:88-92`) e o Neo4j Community (GPL-3.0) no processo (`iped-engine/pom.xml:260-277`). No fork: as entradas da plataforma Eclipse, Nebula, SWTBot, Tycho, Felix e dos bundles não EPL do produto no `ThirdParty.txt`, `licenses/EPL 2.0.txt` e a pesquisa R13 (sem análise jurídica). Commits do fork: `bfb785df5` [Spec Kit] Implement Phase 1: Tycho reactor skeleton + parity inventory (004, T001-T005) e `46b3cc220` [Spec Kit] Implement T006/T007: engine wrapper bundle + provisional API (004) (entradas iniciais); `c4c7e70c5` specs(004): SWT/JFace-only RCP decision (FR-031) and no-decision remediation of the 2026-11-29 analysis; `4c291f8f3` WIP: T159 ThirdParty.txt points at the new license texts.
- **Evidência no upstream**: a lista "Before merge" do #3036 diz que a questão de licença do Neo4j e do TSK (#523) fica para o #3087.
- **Mudança no fork**: entradas e textos; o `neo4j-graphdb-api` (GPL) fica dormente no `iped.rcp.libs` até a feature 010 (decisão "DS-08 (jar da API)").
- **Dependências**: UP-066.
- **Como enviar**: junto da discussão do UP-066; a decisão é dos mantenedores (por exemplo, uma permissão da seção 7 para as bibliotecas Eclipse em EPL).
- **Situação no upstream em 2026-12-13**: a issue #523 (Sleuthkit como plugin, para voltar à compatibilidade plena com a GPLv3) segue aberta; nada sobre EPL.
- **Riscos e observações**: ativos web planejados com licenças próprias: pdf.js 6.5.438 (Apache-2.0 com partes BSD, MIT, CC0 e GPL com exceção de fontes; DS-01, T136), Leaflet 1.9.4 (BSD-2-Clause) e GoogleMutant 0.15.0 (Beerware e termos do Google; DS-06, T137) e o `WebView2Loader.dll` redistribuído pelo fragmento SWT do Windows; WebView2 e WebKitGTK são pré-requisitos, não redistribuídos (DS-03); o Draw2D (EPL-2.0) só no plugin futuro do grafo (PRJ-1).
- **Decisão do usuário**: (a decidir)

### UP-068 — Wizard de Novo Caso e editor de perfis (feature 005)

- **O que é**: menu File da RCP com New Case (wizard que lança `java -jar iped.jar` fora do processo), Open Case, Recent Cases e um editor de perfis no estilo das Preferences do Eclipse; o `iped.exe` segue como entrada headless.
- **Onde**: no upstream, casos são criados pela linha de comando e perfis são editados à mão em `profiles/`. No fork: `iped-rcp/bundles/iped.rcp.casecreation/`, `iped-rcp/bundles/iped.rcp.core/src/main/java/iped/rcp/core/processing/` e `.../profiles/`, o `CaseCreationEquivalenceTest` e `specs/005-case-creation-wizard/`. Commits do fork: `ac2cf88de` [Spec Kit] Add feature 005: case creation & opening in the RCP GUI (só spec); `e18f9c602` [Spec Kit] Implement 005 T010: ProcessingLaunchService (out-of-process Bootstrap launch); `4a62036fd` [Spec Kit] Implement 005 US1 UI: New Case menu + wizard (T004, T005, T013, T014, T016; T015 partial); `83aa047b2` [Spec Kit] 005 US3: rework profile editor to the Eclipse-Preferences idiom + search; `e823e0a5e` RCP UI: File > Recent Cases submenu (005 T019-T023); `4fd6e9af9` RCP 005 T012: headless engine-equivalence test (wizard launch vs CLI); `7875b2189` RCP 005 T032: UI-only guard for a missing or read-only IPED install; `47e9e3c95` Merge feature 005 (case creation & opening in the RCP GUI) into 004.
- **Evidência no upstream**: a issue #23 (UI para configurar as opções e iniciar o processamento) está aberta desde 2020, e o PR Swing #1341 está parado desde 2024-08.
- **Mudança no fork**: cerca de 13 mil linhas com testes; 36 de 36 tarefas.
- **Dependências**: UP-066 (é código SWT/JFace que só roda dentro da RCP); o upstream mudou o que um editor de perfis precisa tratar (sufixos K/M/G/T do #3170 e padrões dos perfis do #3179).
- **Como enviar**: comentar na #23 só junto da proposta da RCP; as partes sem toolkit (`BootstrapCommandBuilder`, modelo do `ProfileService`, teste de equivalência entre o wizard e a CLI) poderiam servir a um wizard Swing.
- **Situação no upstream em 2026-12-13**: #23 aberta; #1341 aberto e parado.
- **Riscos e observações**: o editor grava na pasta `profiles/` da instalação, que precisa ser gravável; perfis embutidos são somente leitura.
- **Decisão do usuário**: (a decidir)

### UP-069 — Toolchain Java 21: `release` 21, plugins Maven, `MIN/MAX_JAVA_VER` 21 e CI de um job

- **O que é**: `maven.compiler.release` 21; compiler 3.13.0, surefire 3.5.4, dependency 3.8.1, jar 2.6 (abaixo do 3.4, que recusa os jars secundários sem classificador do `iped-app`) e jacoco 0.8.12; findbugs removido; `MIN_JAVA_VER = MAX_JAVA_VER = 21`; CI com um job Liberica 21.
- **Onde**: no upstream, `pom.xml:23-24`, `:202`, `:392`, `:397-398`; `iped-app/pom.xml:410-420` e `:652-653`; versões antigas de plugins também nos POMs do `iped-carvers`, `iped-viewers`, `iped-utils`, `iped-geo`, `iped-bfac` e `iped-parsers-impl`; `iped-engine/src/main/java/iped/engine/util/Util.java:82-83`; `.github/workflows/maven.yml:7-19` e `:95-107`. Commits do fork: `58ba4c541` Migrate build toolchain to Java 21 LTS; remove FST; version check (003); `62c779201` Fix release packaging: pin iped-app maven-jar-plugin to 2.6 (003); `d58cc50bf` Fix Java 21 CI: grant png-reader JDK-internal exports to test JVM (T048, 003); `2c67b3e85` merge fix: align iped-bfac with the Java 21 toolchain and keep gson 2.13.1 (plugins); `64ee8f0e3` CI: replace Java 11/14 matrix with single Java 21 job (FR-013, 003).
- **Evidência no upstream**: a base é Java 11 (faixa aceita de 11 a 14).
- **Mudança no fork**: a descrita.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3036 levou o upstream ao Java 25 (plugins no `pluginManagement` do POM raiz, enforcer exigindo Java 25 e Maven 3.9+, findbugs removido) e o #3174 pôs o Maven Wrapper no CI (ubuntu-26.04, JDK 25).
- **Riscos e observações**: no rebase, o fork passa a seguir o toolchain do upstream; o perfil `rcp`, o jar `classes` e a propriedade `searchapp.launcher.jar` desses POMs ficam com a RCP (N-05).
- **Decisão do usuário**: (a decidir)

### UP-070 — JRE 21 empacotado (`java:jre:21.0.11`) e o repositório `mvn-repo-raw`

- **O que é**: o JRE 21.0.11 (Liberica Full com JavaFX) empacotado no release, vindo da árvore bruta do repositório Maven do projeto (`mvn-repo-raw`), porque o registro de pacotes não tem esse artefato.
- **Onde**: no upstream, `iped-app/pom.xml:88-103` (`java:jre:11.0.13`) e `pom.xml:64-73` (registro do GitLab, #3047). Commits do fork: `0a602e66c` Bundle Java 21 JRE: bump unpack-jre to java:jre:21.0.11 (003, T050); `81d6fb63e` Bundle JRE from local iped-jre/ folder instead of java:jre artifact (003); `5d6b273c6` Now JRE 21 comes from maven repo.; `237efc1cc` merge fix: keep the raw iped-maven tree as a fallback for the Java 21 JRE.
- **Evidência no upstream**: POM na base.
- **Mudança no fork**: a descrita.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3036 baixa o JRE 25 da BellSoft (versão, build e SHA-256 em propriedades do `iped-app/pom.xml`), em todo build.
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-071 — Lançadores Windows gerados pelo launch4j (e o `iped.bat`)

- **O que é**: `iped.exe` e `IPED-SearchApp.exe` gerados pelo `launch4j-maven-plugin` (perfil `windows-launchers`) em vez dos binários versionados, mais `iped.bat` e `iped.ico`; usam só o `jre/` empacotado, sem procurar Java no registro do Windows.
- **Onde**: no upstream, `iped-app/resources/root/iped.exe` e `iped-app/resources/root/bin/IPED-SearchApp.exe` (binários, sem configuração no repositório). Commits do fork: `7c6fdb56b` Rebuild Windows .exe launchers for Java 21 via launch4j (T050, 003); `b8b15735a` Fix IPED-SearchApp.exe launcher to resolve the case's iped/ jre+jar (003); `ea1c465b9` Add iped.bat launcher using bundled Java 21 JRE (003); `ce76df836` Allow SecurityManager on Java 21 (-Djava.security.manager=allow) (003).
- **Evidência no upstream**: os binários antigos aceitavam só o Java de 11 a 14.
- **Mudança no fork**: a descrita.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3036 gera os dois lançadores com o `launch4j-maven-plugin` em qualquer SO, procurando primeiro o JRE copiado na home e depois o empacotado, com crédito ao PR #2903.
- **Riscos e observações**: a versão do fork só era gerada no Windows, perdia a cópia do JRE na home e fixava a versão 4.4.0.0; superada.
- **Decisão do usuário**: (a decidir)

### UP-072 — APIs do JDK: `ClassLoadingMXBean`, Base64/HexFormat no lugar de `DatatypeConverter`, `System.arraycopy`

- **O que é**: o `StartUpControl` conta as classes pelo `ClassLoadingMXBean` em vez de ler `ClassLoader.classes` por reflexão; o `TelegramParser` e o `CachePersistance` trocam o `DatatypeConverter` por Base64 e `HexFormat`; o `CacheTimePeriodEntry` troca `scala.Array.copy` (o Scala vinha do Neo4j 4.4) por `System.arraycopy`.
- **Onde**: no upstream, `iped-app/src/main/java/iped/app/ui/splash/StartUpControl.java:10-21`; `iped-parsers/iped-parsers-impl/src/main/java/iped/parsers/telegram/TelegramParser.java:31` e `:439`; `iped-app/src/main/java/iped/app/timelinegraph/cache/persistance/CachePersistance.java:28` e `:98`; `iped-app/src/main/java/iped/app/timelinegraph/cache/CacheTimePeriodEntry.java:8`, `:108-109` e `:129-130`. Commits do fork: `1d48acea8` Fix StartUpControl class-count via ClassLoadingMXBean for Java 21 (003); `58ba4c541` Migrate build toolchain to Java 21 LTS; remove FST; version check (003) (TelegramParser e CachePersistance); `9196ad87c` Run embedded Neo4j 5 out-of-process over Bolt to isolate antlr (003) (CacheTimePeriodEntry).
- **Evidência no upstream**: reflexão sobre internos do JDK, JAXB e uma dependência acidental do Scala.
- **Mudança no fork**: a descrita.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3036 fez as mesmas trocas, com crédito ao PR #2903 nas de hex, Base64 e `scala.Array`.
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-073 — `-Djava.security.manager=allow` para o SecurityManager dos viewers HTML

- **O que é**: `-Djava.security.manager=allow` passado à JVM filha, ao `iped.bat`, aos dois lançadores e, no lado da RCP, ao `ProcessingLaunchService`, para que o `System.setSecurityManager` que bloqueia a rede dos viewers HTML funcione no Java 18+.
- **Onde**: no upstream, `iped-engine/src/main/java/iped/engine/config/Configuration.java:228-236` e `iped-app/src/main/java/iped/app/bootstrap/Bootstrap.java:237-248`. Commits do fork: `ce76df836` Allow SecurityManager on Java 21 (-Djava.security.manager=allow) (003); `4b95f3088` [Spec Kit] 005 fix: pass -Djava.security.manager=allow to the processing subprocess (lado RCP).
- **Evidência no upstream**: o JDK 24 desativou de vez o SecurityManager (JEP 486).
- **Mudança no fork**: a descrita.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3036 trocou a política pelo `WebKitNetworkGuard` (um `ProxySelector` que bloqueia HTTP(S), WebSocket e mídia da WebView, menos as URLs do mapa) e por CSP no conteúdo HTML.
- **Riscos e observações**: o token `allow` não existe no Java 11 (a JVM nem sobe); superado.
- **Decisão do usuário**: (a decidir)

### UP-074 — `--add-exports` do leitor PNG embutido no Java 17+

- **O que é**: `--add-exports` de `java.desktop/com.sun.imageio.plugins.common` e de `sun.awt.image` para o leitor PNG modificado (`png-reader`), na JVM filha e nos surefire do `iped-parsers-impl` e do `iped-geo`.
- **Onde**: no upstream, `iped-app/src/main/java/iped/app/bootstrap/Bootstrap.java:237-248`. Commits do fork: `e1c5e042c` Add --add-exports for bundled PNG reader internals on Java 17+ (003); `d58cc50bf` Fix Java 21 CI: grant png-reader JDK-internal exports to test JVM (T048, 003); `af60eaa10` merge fix: give the new iped-geo tile test the PNG reader exports on Java 21.
- **Evidência no upstream**: no Java 17+, `ImageIO.read` de PNG voltava nulo com o `png-reader` (JEP 396).
- **Mudança no fork**: a descrita.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3036 trocou o `png-reader` pelo `PngImageParser`.
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-075 — Remoção do FST, cache de regex em serialização Java e carga lenta no Java 21 (T238)

- **O que é**: remoção do FST 2.57 (usa `Unsafe` e quebra no Java 17+); o cache de autômatos de regex passou à serialização Java, e a carga passou a levar cerca de 40 s contra cerca de 1 s na 4.3.1 (T214); a proposta T238 guarda só os `RunAutomaton`, num arquivo versionado.
- **Onde**: no upstream, `iped-engine/src/main/java/iped/engine/task/regex/RegexTask.java:26`, `:67`, `:104` e `:219-257`; `iped-engine/pom.xml:284-294`; o upstream tinha adotado o FST no #643 (`6ba12fbd8`) contra a desserialização lenta do Java 11. Commits do fork: `58ba4c541` Migrate build toolchain to Java 21 LTS; remove FST; version check (003) (RegexTask); `30c542af9` Remove dangling FST dependency (T015, 003). Registro do T238: `b83ad3658` specs(004): T214 control bench run approved; T211 closed; proposal for the regexAutomata.cache load on Java 21.
- **Evidência no upstream**: o FST não roda no Java 17+ com encapsulamento forte.
- **Mudança no fork**: a descrita.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3036 removeu o FST (crédito ao PR #2903), tornou o `automaton` transiente e liberado depois da união, renomeou o cache para `regexAutomata-v2.cache` e trouxe o `catch` do UP-011; a descrição dá cerca de 0,1 s de carga e o cache de 76 para 58 MB. Os PRs abertos #2971 e #3224 também mexem no `RegexTask`.
- **Riscos e observações**: no rebase, ficar com a versão do upstream; a proposta T238 pode ser fechada com ela.
- **Decisão do usuário**: (a decidir)

### UP-076 — Dependências: JNA 5.14, Jersey 2.41 alinhado, zstd-jni 1.5.6

- **O que é**: JNA 5.7.0 para 5.14.0; Jersey e HK2 alinhados em 2.41 (na base, `jersey-media-json-jackson` 2.28 ao lado de 2.30.1); zstd-jni 1.3.3-3 para 1.5.6-9 (o commons-compress 1.27 usa `BufferPool` e métodos que a 1.3.3 não tem).
- **Onde**: no upstream, `iped-parsers/iped-parsers-impl/pom.xml:97-101`, `iped-engine/pom.xml:187-191` e `:234-254`. Commits do fork: `9e9c80348` Bump JNA 5.14, Jersey 2.41, zstd-jni 1.5.6 for Java 21 (003); `1cf84987d` Normalize iped-engine/pom.xml line endings to LF (sem valor; N-16).
- **Evidência no upstream**: POMs na base, ainda no Java 11: o commons-compress 1.27.1 (`iped-engine/pom.xml:297-299`) já exigia o zstd-jni 1.5.x e o Jersey já estava misturado (`:234-254`); só o JNA 5.14 é do Java 21; o item fica no grupo F por ter vindo com a 003 e já estar resolvido no #3036.
- **Mudança no fork**: a descrita.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3036 gere o JNA 5.19.1 no POM raiz, alinha o Jersey pelo BOM 2.48 e usa o zstd-jni 1.5.7-22 (as duas últimas com crédito ao PR #2903).
- **Riscos e observações**: nenhum.
- **Decisão do usuário**: (a decidir)

### UP-077 — Temporários do processamento (T213) e da UI Swing (T219) no Java 17+

- **O que é**: do JDK 17 em diante, `File.createTempFile` e `Files.createTempFile` usam o `java.io.tmpdir` da partida; a troca em tempo de execução do `LocalConfig` deixou de valer, e os temporários de Tika, POI, Java 2D e ImageIO iam para o `%TEMP%` (cerca de 10 mil arquivos e 380 MB por rodada e 113 bloqueios do Windows Defender no teste de bancada de 2026-12-08). O fork passa a pasta da rodada na linha de comando da JVM de processamento e das filhas; a UI Swing (T219) tem o mesmo problema.
- **Onde**: no upstream, `iped-engine/src/main/java/iped/engine/config/LocalConfig.java:63-97`; `iped-app/src/main/java/iped/app/bootstrap/Bootstrap.java:164-180`; `iped-app/src/main/java/iped/app/config/LogConfiguration.java:41` e `:69`; `iped-app/src/main/java/iped/app/ui/splash/StartUpControl.java:25`; `iped-engine/src/main/java/iped/engine/sleuthkit/SleuthkitClient.java:202-205`. Commits do fork: `717aef92e` Give the processing JVM its run temp folder on the command line (T213); `09cf25f74` Adopt only a folder named as a run folder in LocalConfig (T213 review).
- **Evidência no upstream**: a issue #3028 (fechada) registrou o mesmo problema no `master` do upstream.
- **Mudança no fork**: pasta da rodada na linha de comando, adoção só de pasta com nome `iped-temp<n>` (para um marcador herdado não esvaziar outra pasta), pasta `tsk-server` criada antes (aviso do JDK 20+) e os testes `BootstrapRunTempFolderTest` (com o `RunTempFolderProbe`), `ProcessingBaseTempFolderTest`, `LocalConfigTest`, `SleuthkitClientTempDirTest` e `Neo4jChildLauncherTest`; o `LocalConfig.RunTempFolder` é um record (Java 16).
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar, além do resíduo do UP-005.
- **Situação no upstream em 2026-12-13**: o `6e2b9bae5` do #3036 cria `<indexTemp>/iped-temp<n>`, inicia as JVMs de processamento e de análise com `-Djava.io.tmpdir` e apaga a pasta no fim; o #3113 acrescentou TMP e TEMP quando o caminho não pode ser codificado; a `tsk-server-<n>` do `SleuthkitServer` já ficava no `java.io.tmpdir` na base (`SleuthkitClient.java:203`), e o #3036 passou a criá-la antes de iniciar o servidor, como o fork; o `BootstrapUI` herda isso, então o T219 também está coberto.
- **Riscos e observações**: o upstream testou a correção só no Linux; a parte do `Neo4jChildLauncher` é só do fork (N-19). Origem: T213, exceção ao FR-028 aprovada em 2026-12-09.
- **Decisão do usuário**: (a decidir)

### UP-078 — AppMain copia o JRE do caso para `~/.iped/jre-11.0.13`

- **O que é**: o `AppMain` copia o JRE do caso para `~/.iped/jre-<BUNDLED_JRE_VERSION>`, com a constante "11.0.13"; com o JRE 21 do fork, a pasta que os lançadores antigos do upstream procuram primeiro recebe um Java 21.
- **Onde**: no upstream, `iped-app/src/main/java/iped/app/ui/AppMain.java:33-35`, `:223`, `:255`, `:265`. Registro no fork: `66f7909db` specs(004): triage of the rel-4 smoke findings without a task.
- **Evidência no upstream**: a constante acompanha o JRE 11.0.13 do upstream, então o defeito só existe no fork.
- **Mudança sugerida (proposta T236)**: conferir o `JAVA_VERSION` do arquivo `jre/release`.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3036 passou a nomear a pasta pela versão e pelo build lidos do arquivo `release` do JRE (`jre-<versão>+<build>`), com o teste `AppMainTest`, e os lançadores procuram essa cópia.
- **Riscos e observações**: nenhum para o upstream; a RCP não copia o JRE e a UI Swing sai do fork no cut-over (T059).
- **Decisão do usuário**: (a decidir)

### UP-079 — IcePDF 7.0.0 sem o texto das páginas no Java 19+ (viewer e OCR)

- **O que é**: no Java 19+, todo bloco de texto falha com `ClassCastException` (`Rectangle2D$Double` para `Rectangle2D$Float`) em `GlyphText.normalizeToUserSpace`, e as páginas saem sem texto no viewer de PDF Swing e na renderização para o OCR.
- **Onde**: no upstream, `pom.xml:49` (`icepdf.version` 7.0.0) e `iped-viewers/iped-viewers-impl/pom.xml:100-104`. Registro no fork: `bd8be31cb` specs(004): T202-T205 from the findings of the wave 3 release smokes.
- **Evidência no upstream**: latente na base (Java 11); reproduzido pelo fork no Java 21, também com um IcePDF 7.0.0 avulso.
- **Mudança sugerida (proposta T205)**: IcePDF mais novo ou remendo do caminho do texto.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3036 subiu o IcePDF para 8.0.0, num módulo novo `iped-icepdf` com o FontBox 3 relocado; o PR aberto #3189 (PDFBox 3) poderia dispensar esse módulo.
- **Riscos e observações**: no fork, a regressão do OCR de PDF vale até o rebase; na RCP, o T136 troca o IcePDF pelo pdf.js.
- **Decisão do usuário**: (a decidir)

### UP-080 — Linhas curtas dos CSV do grafo recusadas pelo importador do Neo4j 5

- **O que é**: o `GraphFileWriter` grava cada linha com as colunas conhecidas no momento e o cabeçalho completo só no fim; o importador do Neo4j 4.4 aceita as linhas curtas, o do 5.26 recusa (IMPORT FAILED, caso sem grafo). O fork completa as linhas no `GraphImportRunner` antes do `neo4j-admin`.
- **Onde**: no upstream, `iped-engine/src/main/java/iped/engine/graph/GraphFileWriter.java:197`, `:208`, `:414-421` e `:622-636`; `iped-engine/src/main/java/iped/engine/graph/GraphImportRunner.java:124-150`. Commits do fork: `f992d8822` Port of 841f52128 and 0f0afd1d9 from 010-neo4j-optional-plugin: Pad short CSV rows before the Neo4j 5 bulk import; `71595ad93` WIP: audit fixes of the wave 4 integration in code and tests (testes do grafo).
- **Evidência no upstream**: no teste de bancada de 2026-12-08 o caso ficou sem grafo; o teste de controle T214 importou o grafo com a correção.
- **Mudança no fork**: a descrita (T210).
- **Dependências**: Neo4j 5 (UP-065, UP-081).
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3036 completa as linhas ao gravar e ao juntar os CSV (`GraphFileWriter.padColumns()` e `countHeaderColumns()`, com o `GraphFileWriterTest`).
- **Riscos e observações**: os testes do fork (`GraphImportRunnerTest` e o de integração com o `neo4j-admin` de `lib/neo4j`) dependem do desenho fora do processo e só iriam com o UP-065; no rebase, ficar com a versão do upstream. Origem: T210, exceção ao FR-028 aprovada em 2026-12-09, porte do branch 010.
- **Decisão do usuário**: (a decidir)

### UP-081 — Neo4j 5: sintaxe Cypher 5, CLI de importação 5 e índices do `GraphConfig.json`

- **O que é**: Neo4j 4.4.4 para 5.26.0, com as mudanças obrigatórias: Cypher 5 (`COUNT {}`, `:A|B`, colunas de `startNode` e `endNode`), CLI de importação 5 (`database import full`, `--high-parallel-io=on`, nome do banco no fim) e índices na forma `CREATE INDEX IF NOT EXISTS FOR ... ON` no `GraphConfig.json`.
- **Onde**: no upstream, `iped-engine/pom.xml:260-277`; `iped-engine/src/main/java/iped/engine/graph/GraphServiceImpl.java:80` (`size((n)--())`, removido no Cypher 5); `iped-engine/src/main/java/iped/engine/graph/GraphImportRunner.java:88` e `:124-139`; `iped-app/resources/config/conf/GraphConfig.json:149-151`. Commits do fork: `d251bb6da` Bump Neo4j embedded 4.4.4 -> 5.26.0 for Java 21 (003); `3153a891a` Fix Neo4j 5 graph tab: node degree over Bolt + Cypher 5 post-import (003).
- **Evidência no upstream**: o Neo4j 4.4 não sobe no Java 21.
- **Mudança no fork**: a descrita.
- **Dependências**: nenhuma.
- **Como enviar**: nada a enviar.
- **Situação no upstream em 2026-12-13**: o #3036 subiu o Neo4j embutido para 2026.10.1 (que exige Lucene 10), fixou o Cypher 25, usa `database import full` e mudou os índices do `GraphConfig.json` para a mesma forma.
- **Riscos e observações**: o Neo4j 5+ não abre o banco 4.4 dos casos antigos (o caso guarda os CSV comprimidos, então dá para reimportar); no rebase, ficar com a versão do upstream.
- **Decisão do usuário**: (a decidir)

### UP-082 — Testes-oráculo de tempo da timeline nova (UTC, America/Sao_Paulo, Europe/Berlin) para acompanhar o UP-022 a UP-024

- **O que é**: a timeline nova da RCP (T140, T141) usa `java.time` no fuso do gráfico e terá testes-oráculo em UTC, America/Sao_Paulo e Europe/Berlin; os casos de teste podem acompanhar as issues e os PRs do UP-022 ao UP-024 como prova do comportamento esperado.
- **Onde**: no upstream, os pontos do UP-022 ao UP-024. No fork: planejado (T140, T141, decisão DS-07).
- **Evidência no upstream**: ver UP-022.
- **Mudança no fork**: planejada.
- **Dependências**: fim do T140 e do T141; adaptar os casos à API da timeline Swing.
- **Como enviar**: anexar aos PRs do UP-022 ao UP-024, se o usuário quiser.
- **Situação no upstream em 2026-12-13**: nada encontrado.
- **Riscos e observações**: os testes do fork exercitam a timeline SWT; o valor para o upstream está nos casos, não no código.
- **Decisão do usuário**: (a decidir)

### UP-083 — Técnica do mapa da RCP para o mapa Swing: literais Java→JS em JSON, Leaflet embutido, scripts do Google só com fonte Google

- **O que é**: o mapa SWT planejado (T137, DS-06) embute o Leaflet 1.9.4 e o GoogleMutant 0.15.0, carrega os scripts do Google só com fonte Google, escapa o rótulo antes do `innerHTML`, passa a feição a `JSON.parse`, codifica em JSON todo literal de Java para JS e corrige o D-1 ao D-9 na RCP.
- **Onde**: no upstream, os pontos do UP-025 ao UP-031 e do UP-056. No fork: planejado.
- **Evidência no upstream**: pesquisa R15.7 do fork.
- **Mudança no fork**: planejada.
- **Dependências**: T137; reescrever para o JavaFX WebView da UI Swing.
- **Como enviar**: depois do T137, oferecer a técnica nos relatos do UP-031 e do UP-056.
- **Situação no upstream em 2026-12-13**: o #3036 já carrega o Google só com fonte Google.
- **Riscos e observações**: licenças do Leaflet e do GoogleMutant.
- **Decisão do usuário**: (a decidir)

### UP-084 — API de reset da configuração do engine (opção (b) do T120)

- **O que é**: a opção (b) da decisão T120 (reiniciar o engine em vez de relançar a UI ao trocar de caso) traria uma API para recarregar a configuração do engine, que resolveria o UP-044 também no upstream.
- **Onde**: no upstream, `iped-engine/src/main/java/iped/engine/config/Configuration.java:56` e `:157-160` (ver UP-044). No fork: decisão pendente do usuário.
- **Evidência no upstream**: ver UP-044.
- **Mudança no fork**: nenhuma ainda.
- **Dependências**: decisão T120.
- **Como enviar**: se a opção (b) for escolhida e implementada no engine, propor junto do UP-044.
- **Situação no upstream em 2026-12-13**: nada encontrado.
- **Riscos e observações**: muda o engine (no fork, exceção ao FR-028).
- **Decisão do usuário**: (a decidir)

### UP-085 — Conferência de licenças: guarda `ThirdParty.txt` × produto (T161) e verificador de caminhos de licença (T159)

- **O que é**: a guarda planejada T161 confere o `ThirdParty.txt` contra os jars do produto (`licenses/thirdparty-map.properties`), e o verificador `specs/004-rcp-gui-migration/tools/t159_check_license_paths.py` confere os caminhos e os sha256 dos textos de licença; uma versão sem o produto RCP poderia ajudar o upstream a manter o `ThirdParty.txt`.
- **Onde**: no fork, `ad85be6af` WIP: T159 license texts copied from their sources (os textos), `4c291f8f3` WIP: T159 ThirdParty.txt points at the new license texts e `bbac1295e` T159: license texts for the ThirdParty.txt entries of 2026-11-30 (só o verificador; a mensagem registra os sha256), e o T161 planejado.
- **Evidência no upstream**: as lacunas do UP-060 e do UP-061.
- **Mudança no fork**: em andamento.
- **Dependências**: uma versão independente da RCP; UP-060.
- **Como enviar**: oferecer junto do UP-060, se o usuário quiser.
- **Situação no upstream em 2026-12-13**: nada encontrado.
- **Riscos e observações**: baixo.
- **Decisão do usuário**: (a decidir)

### UP-086 — Diálogo de erro de partida do processamento (um `Error` no `Main` e falha do `Bootstrap`) como melhoria da UI Swing

- **O que é**: no upstream, uma falha na partida do processamento só aparece no console: o `Main` captura só `Exception` (um `Error` como `UnsatisfiedLinkError` escapa) e o `Bootstrap` imprime e sai; quem inicia o `iped.jar` sem console não vê nada. O fork tem um diálogo SWT localizado (T041, T147) e propostas para cobrir também um `Error` (T166) e as falhas do `Bootstrap` (T178).
- **Onde**: no upstream, `iped-app/src/main/java/iped/app/processing/Main.java:298-342` (captura em `:327-329`) e `iped-app/src/main/java/iped/app/bootstrap/Bootstrap.java:204-213`. Registro no fork: `097b497eb` specs(004): wave 2 proposals T166-T167 and gap tasks T168-T177; `50e896586` specs(004): proposal T178, the Bootstrap failure shown only on the console; diálogo atual em `09fe8bfe6` WIP: T147 localized error dialogs (boot, near-live wait, processing initializer).
- **Evidência no upstream**: código; ninguém pediu isso no upstream, e os lançadores dele (`iped.exe` de console) mostram o console.
- **Mudança no fork**: o diálogo é SWT e fica no fork (N-08); as propostas T166 e T178 esperam a aprovação do usuário.
- **Dependências**: uma versão Swing/AWT do diálogo.
- **Como enviar**: só como ideia, se o usuário quiser, depois da 004.
- **Situação no upstream em 2026-12-13**: nada encontrado.
- **Riscos e observações**: baixo valor para o upstream.
- **Decisão do usuário**: (a decidir)

### UP-087 — Viewer de texto Swing: o Ctrl+C decodifica as entidades em ordem errada (um `&lt;` escrito no texto sai como `<`)

- **O que é**: o Ctrl+C das linhas do viewer de texto copia o HTML de cada linha e o decodifica com `LuceneSimpleHTMLEncoder.htmlDecode`, que troca `&amp;` antes de `&lt;` e `&gt;`; um `&lt;` ou `&gt;` escrito no próprio texto, que o realce codifica como `&amp;lt;` e `&amp;gt;`, sai no clipboard como `<` e `>`.
- **Onde**: `iped-viewers/iped-viewers-impl/src/main/java/iped/viewers/ATextViewer.java:261-272` (decodificação em `:269`); `iped-viewers/iped-viewers-impl/src/main/java/iped/viewers/util/LuceneSimpleHTMLEncoder.java:33-45` (`&amp;` em `:39`, `&lt;` e `&gt;` em `:40-41`); a mesma ordem em `iped-utils/src/main/java/iped/utils/SimpleHTMLEncoder.java:31-39`, usado em `iped-parsers/iped-parsers-impl/src/main/java/iped/parsers/whatsapp/WhatsAppParser.java:1188` e `iped-parsers/iped-parsers-impl/src/main/java/iped/parsers/threema/ThreemaParser.java:434`.
- **Evidência no upstream**: código (DV-79 do inventário de paridade, achada no T129).
- **Mudança sugerida**: decodificar `&amp;` por último.
- **Dependências**: nenhuma.
- **Como enviar**: PR pequeno com teste do decodificador.
- **Situação no upstream em 2026-12-13**: `ATextViewer.java`, `LuceneSimpleHTMLEncoder.java` e `SimpleHTMLEncoder.java` não aparecem nos diffs dos merges do upstream depois da base; não houve busca de issue nesta rodada.
- **Riscos e observações**: muda só o texto copiado onde hoje está errado; antes de mexer no `SimpleHTMLEncoder`, conferir o efeito nas consultas dos parsers de chat (`revertEscapeQuery`).
- **Decisão do usuário**: (a decidir)

### UP-088 — Gerenciador de bookmarks Swing: "adicionar duplicatas (hash)" lê os doc values fora da ordem do índice e pode perder hashes

- **O que é**: com muitos itens, o "adicionar duplicatas (hash)" usa a passada pelos documentos, que lê o hash dos itens escolhidos com `DocValuesUtil.getOrd` na ordem da lista; para os itens destacados, essa é a ordem do modelo da tabela (a do resultado), não a do índice, apesar do comentário "we must add items in index order"; os `SortedDocValues` só andam para frente (`advanceExact`), então hashes se perdem e menos duplicatas são marcadas, sem aviso.
- **Onde**: `iped-app/src/main/java/iped/app/ui/BookmarksManager.java:317-323` (escolha da passada), `:381-393` (leitura em `:383`), `:394-395` (o próprio código reabre os doc values para a segunda leitura) e `:548-555` (destacados na ordem do modelo); `iped-engine/src/main/java/iped/engine/lucene/DocValuesUtil.java:39-48`.
- **Evidência no upstream**: código (DV-53 do inventário de paridade, T153: na ordem do índice as duas UIs adicionam as mesmas duplicatas).
- **Mudança sugerida**: ordenar os ids do Lucene antes da primeira leitura (ou reabrir os doc values quando o id recua).
- **Dependências**: nenhuma.
- **Como enviar**: issue + PR com teste de uma seleção fora da ordem do índice.
- **Situação no upstream em 2026-12-13**: `BookmarksManager.java` e `DocValuesUtil.java` não aparecem nos diffs dos merges do upstream depois da base; os PRs abertos #2766, #2787, #2816, #3100, #3102 e #3195 mexem no `BookmarksManager`: conferir antes de enviar; não houve busca de issue nesta rodada.
- **Riscos e observações**: bookmark incompleto sem sinal, em ferramenta forense; correção pequena.
- **Decisão do usuário**: (a decidir)

### UP-089 — Painel de metadados Swing: a lista refeita (recontagem ou ordenação) marca de novo valores pelo `ord` antigo ou solta a seleção com o filtro ainda ativo

- **O que é**: o `updateList` refaz a lista e marca de novo a seleção anterior pelos `ValueCount` iguais (a igualdade é pelo `ord`), e só quando `updateAction` é falso: (1) depois de uma recontagem começada com valores escolhidos e filtrados, os `ord` marcados de novo são de outra propriedade ou de outra escala, e esses valores sem relação viram o filtro vivo do painel, que a próxima listagem aplica (no `FacetPanelParityTest` do fork, 225.290 itens em vez dos 502.283 do caso); (2) depois do "Atualizar" e de uma nova escolha, ordenar os valores desmarca a seleção com a tabela ainda filtrada (o `valueChanged` ignora a mudança enquanto `updatingList`), e a próxima listagem sai sem o filtro.
- **Onde**: `iped-app/src/main/java/iped/app/ui/MetadataPanel.java:323-347` (re-marcação em `:332-339`), `:349-358` (`updateAction`), `:375-385` (`valueChanged`), `:394-401` (`isFiltering`) e `:567-601` (`sortAndUpdateList`); `iped-app/src/main/java/iped/app/metadata/ValueCount.java:49-56`.
- **Evidência no upstream**: DV-64 reproduzida no harness de paridade do fork (T175); DV-75 é o achado (a) do T175, da integração da onda 3.
- **Mudança sugerida**: limpar a seleção quando a propriedade ou a escala mudam e, na ordenação, marcar de novo a seleção qualquer que seja o `updateAction`.
- **Dependências**: nenhuma.
- **Como enviar**: issue com os dois roteiros.
- **Situação no upstream em 2026-12-13**: `MetadataPanel.java` e `ValueCount.java` não aparecem nos diffs dos merges do upstream depois da base; os PRs abertos #3211 e #3195 mexem nos dois: conferir antes de enviar; não houve busca de issue nesta rodada.
- **Riscos e observações**: filtro errado ou perdido sem aviso na UI Swing.
- **Decisão do usuário**: (a decidir)

### UP-090 — Lógica sem toolkit dos viewers do upstream em classes sem UI (ex.: `EmailViewer.MailContentHandler`, `MsgViewer.createEmailHtml` e `parseMsg`), para reduzir o livro-razão de portes da RCP

- **O que é**: a RCP copia, num livro-razão de portes, lógica sem toolkit que vive dentro das classes Swing e JavaFX dos viewers do upstream, e cada re-baseline exige conferir e portar essas cópias à mão; a research da 004 registra como possibilidade futura extrair essa lógica para classes sem UI no upstream, o que exigiria PR lá.
- **Onde**: no upstream, `iped-viewers/iped-viewers-impl/src/main/java/iped/viewers/EmailViewer.java:211` (`MailContentHandler`) e `iped-viewers/iped-viewers-impl/src/main/java/iped/viewers/MsgViewer.java:120` (`createEmailHtml`) e `:163` (`parseMsg`), mais os demais arquivos do livro-razão; no fork, `specs/004-rcp-gui-migration/research.md:158` e `:230-232`, em `1ea06a897`.
- **Evidência no upstream**: código.
- **Mudança no fork**: nenhuma; o `GraphModel`, que a research também cita, sai da RCP com o grafo (DS-08; T206, no w5).
- **Dependências**: UP-066.
- **Como enviar**: só como ideia, junto da discussão do UP-066, se o usuário quiser.
- **Situação no upstream em 2026-12-13**: `EmailViewer.java` e `MsgViewer.java` mudaram pouco no #3036 e no #3185; não houve busca de issue nesta rodada.
- **Riscos e observações**: refatoração em classes de UI do upstream, sem ganho funcional para ele.
- **Decisão do usuário**: (a decidir)

## Não enviar (só do fork)

O que fica no fork, para que toda mudança do fork esteja contada. Da base até `1c10cdb7c` são 685 commits (25 merges); dos 660 sem merge, 560 tocam só `iped-rcp/`, `specs/`, `.specify/`, `.claude/` ou os `CLAUDE.md`, e 100 tocam caminhos do upstream. Os 169 arquivos que o fork mudou fora daquelas pastas (diff líquido até `1c10cdb7c`) estão todos num item da tabela ou numa linha abaixo.

| ID | O que fica no fork | Arquivos e commits (exemplos) | Por quê | Decisão do usuário |
|---|---|---|---|---|
| N-01 | Artefatos do Spec Kit: `.specify/` (43 arquivos), `specs/` (001, 003, 004 e 005; 50 arquivos) e `.claude/skills/` | `75abf77a6` Inicio adoção speckit; `dd445e2e8`; `f06c7a840`; `118c9fa1e`; `ac2cf88de`; 328 commits tocam `specs/` | O PR #2889 foi aberto no repositório errado e fechado no mesmo dia pela mesma conta que o abriu ("Wrong repository"); o upstream não se manifestou sobre o Spec Kit nem tem documentação de agente. Nenhum PR deve levar referências a tarefas, FR ou specs. Os specs servem de fonte para descrições de PR. | (a decidir) |
| N-02 | Documentação de agentes: `CLAUDE.md` na raiz e em 11 módulos; `.claude/settings.json` e `.claude/settings.local.json` (versionado, embora seja um arquivo local de máquina) | `e69540ba9` Enriquecendo projeto com Claude.; `781e11c71`; `b13126ef6`; `592496cde`; 215 commits sem merge tocam algum `CLAUDE.md` (75 deles fora de `iped-rcp/`) | Notas internas em PT-BR, presas às decisões do fork; o upstream não tem documentação de agente. O fork pode querer tirar o `settings.local.json` do versionamento. | (a decidir) |
| N-03 | Aviso do `README.md` de que este não é o repositório oficial | `e24135dfd` Added Readme warning note. | Aviso do fork. | (a decidir) |
| N-04 | Ambiente de desenvolvimento: `.vscode/settings.json`, `iped-utils/.settings/org.eclipse.jdt.apt.core.prefs` e padrões do `.gitignore` (DLL do YARA, log de build, POMs de consumidor do Tycho, `target/` global) | `457a5bce2` Nothing to say; `dbecd69f0`; `e69540ba9`; `81d6fb63e`; `bfb785df5`; `cb5256457`; `71595ad93` | Arquivos pessoais e de IDE; o `.settings` entrou por engano (o upstream ignora só o `/.settings/` da raiz, `.gitignore:3`). | (a decidir) |
| N-05 | Reator RCP `iped-rcp/` (586 arquivos no w5) e a fiação do build `-P rcp`: perfis `rcp` no `pom.xml` e no `iped-app/pom.xml`, jar `classes` anexado, propriedade `searchapp.launcher.jar`; retirada do grafo da RCP (T206, no w5) | `bfb785df5`; `98e189dcc`; `88b35c422`; `12e1a9090`; `cfe254b12`; `9a9c0c010`; `9140a4835` e `460ff09bb` (w5); `1c10cdb7c` (w5); 439 commits tocam `iped-rcp/` | Só iria com o UP-066, se um dia for. | (a decidir) |
| N-06 | Costuras da RCP em módulos do upstream: cópia de `ui/` no `Manager.prepareOutputFolder` (T053; o T240 planejado acrescenta o bit de execução no Linux); `Neo4jChildLauncher.NEO4J_LIB_DIR_PROPERTY` (T082; fica como gancho dos testes do T210 e da IDE, pela decisão de 2026-12-13 sobre o item (5) do T206); propriedade `iped.localization.dir` do `Messages` (T065); costura `GUIHost` e as demais costuras da timeline (T036, T073–T075: popups, leituras mortas do `App` no `IpedTimelineDataset`); guardas de `FilterManager` nulo no `CaseSearcherFilter` (T074); costura do T082 no `LoadGraphDatabaseWorker` (desfeita no w5) | `88b35c422`; `e367b264b`; `98e189dcc`; `6b4ddadb4`; `5c6fc95bb` (partes da ponte); `9140a4835` (w5) | Servem só para hospedar ou lançar a RCP; as da ponte saem no T143 (DS-07 (h)). A parte do `Messages` que serve ao upstream virou o UP-007; o limite de cor ficou como opcional no UP-004. | (a decidir) |
| N-07 | Lançador do caso para a RCP: `SearchAppLauncher`, `SearchAppLauncherTest` e `iped-app/resources/rcp/bin/IPED-SearchApp.sh` | `88b35c422`; `9d35217c6` WIP: T198 the IPED-SearchApp shims pass the case only without -multicases | Inicia o `ui/iped-ui` da RCP; não faz sentido sem ela. | (a decidir) |
| N-08 | Janela de progresso SWT na JVM de processamento e diálogo de erro de partida: `SwtProgressBridge`, `ProgressWindowClassLoader`, ramo SWT do `ProgressUiChooser`, trechos do `Main` e os testes `SwtProgressBridgeLoaderTest` e `MainStartupErrorMessageTest` | `a491c34b8`; `dc920cb46`; `7e62c870c`; `de68be3a3`; `3b211d611`; `09fe8bfe6`; `c77494633` | Depende do bundle `iped.rcp.progress` em `ui/progress`; o ramo headless virou o UP-006 e a ideia do diálogo, o UP-086. | (a decidir) |
| N-09 | Chaves de catálogo da RCP, do wizard, do editor de perfis e da janela de progresso: cerca de 199 por idioma nos `iped-desktop-messages*` (mais 5 no w5) e 25 (en e pt_BR) ou 9 (de, es, fr e it) nos `iped-engine-messages*`; nenhuma linha existente do upstream foi alterada | 28 commits só de chaves (por exemplo, `23e3faa11`, `1863d60b1`, `6b7a8095b`, `2cd1fb475`, `f5afb89b3`, `9018595fd`); `5e8b0f183` e `d429c422e` (chaves do YARA) | Lidas só pela RCP. Exceções: `ColumnsManager.Yara` vai com o UP-062; `YaraScanTask.*` e `HTMLReportTask.Yara*` não são lidas por código nenhum (descartar); `AppLifeCycle.selectCase.*` e `ContentViewer.PrevHit`, `NextHit` e `TabView` estão sem uso. | (a decidir) |
| N-10 | Licenças só da RCP: `licenses/W3C.txt` (bundle Orbit `xml-apis-ext`) e as entradas do `ThirdParty.txt` da plataforma Eclipse, Nebula, SWTBot, Tycho, Felix, OSGi, Jakarta e Orbit | `ad85be6af`; `bfb785df5`; `46b3cc220`; `4c291f8f3` | O upstream não distribui esses componentes; iriam com o UP-067. | (a decidir) |
| N-11 | Testes e CI da RCP: `iped-rcp/tests/` (paridade, SWTBot e a guarda de toolkit por bytecode do T121), `.github/workflows/rcp.yml` e o `PreviewRepositoryReopenTest` do `iped-engine` (fixa um comportamento do #3071 de que a RCP depende) | `d6381b2ed`; `0354f877f`; `fbb30814c`; `64251e21e`; `832a5277f` (w5) | Só com a RCP; a maior parte das pernas precisa dos casos de referência locais do fork. | (a decidir) |
| N-12 | Correções de merge que só adaptam a RCP ou a documentação, e os próprios merges | `8083acca2` Merge upstream master (upstream IPED at 7af4f001a) into 004-rcp-gui-migration [assunto abreviado: sem o dono do repositório e sem a arroba]; `250918a74` (mesmo assunto e mesma abreviação); `fea23d972`; `cfe254b12`; `10554c3bb`; `6349ed02a`; `be6d2028e`; `0eaccc9d6`; `64251e21e`; partes RCP e docs do `04686702c`; `7de2a0614` Merge the processing fixes approved after the RCP bench test (T210-T213) into wave 4 | Das 15 correções do branch `merge/upstream-20261128` e do commit de integração, só o `881d0b2b7` (UP-009), a linha do gson do `2c67b3e85` (UP-010) e a parte do `PythonParser` do `04686702c` (UP-003) interessam ao upstream. | (a decidir) |
| N-13 | Correções de merge do Java 21 | `af60eaa10` (UP-074); `237efc1cc` (UP-070); `04b3f1bcf` (N-15); `8b62a5b51` (N-14); `6e42611cb` merge fix: note that allowRestrictedHeaders has no effect on Java 21 (só o `iped-app/CLAUDE.md`) | Superadas pelo Java 25 do upstream. | (a decidir) |
| N-14 | Bloco "TBD: IPED-4.4.0" do `ReleaseNotes.txt` (001 e 003) | `2ed81acd5`; `6bc8bbaa8` Add Java 21 migration entry to ReleaseNotes.txt (T057, 003); `8b62a5b51` merge fix: correct the 003 release-notes entry after the upstream merge | O upstream escreve as próprias notas por issue; o parágrafo da 001 está desatualizado (`yara:rule`, `yara:matches`, perfis com `enableYara=true`, JNA 5.7.0); a entrada da 004 está pendente (T060). Serve de texto para descrições de PR. | (a decidir) |
| N-15 | Regra de cache do CI para pushes de qualquer branch | `04b3f1bcf` merge fix: let fork branch pushes save the Java 21 CI caches | Só faz sentido no fork, cujo `master` acompanha o upstream e não roda o job Java 21. | (a decidir) |
| N-16 | Miudezas: log DEBUG do timeout de miniatura no `ImageThumbTask` (com espaço sobrando no fim da linha); fins de linha LF e espaço em branco no `iped-engine/pom.xml`; comentários do YARA no `HTMLReportTask` | `d81cbfc25` Enable optional debug message granularity.; `1cf84987d` Normalize iped-engine/pom.xml line endings to LF; `ef72f8fd1` Sync issues; `4a28ab346` (comentários) | Sem valor sozinhas; o log DEBUG poderia ir junto de outro PR que toque o `ImageThumbTask`. | (a decidir) |
| N-17 | Propostas que tratam só consequências do próprio fork | T215 (idioma da UI e do caso na RCP); a implementação SWT do T166 e do T178 (a ideia virou o UP-086); T219 e T236 (já resolvidos no upstream, UP-077 e UP-078); registros `097b497eb`, `50e896586`, `c288c5bdc` e `66f7909db` | Nada a corrigir no upstream. | (a decidir) |
| N-18 | Manutenção no fork das correções que os PRs já enviados levam e o branch 004 não tem: as do PR #2900 no YARA (timeout arredondado para cima, leitura limitada a `maxFileSizeBytes + 1` e falha rápida do `--yara-only` quando o motor não rodaria) e as do PR #2903 no grafo (agrupamento de contatos do `GraphPostImport`, `BoltEntity.getProperty` com `NotFoundException` e código de saída do pós-import propagado pelo `GraphGenerator.runChild`) | `964aff9a5` e `92663c9ed` (fora da 004); diferenças em `iped-engine/src/main/java/iped/engine/task/yara/YaraScanTask.java:123`, `:188` e `:243-248` em `1ea06a897`; `4db5fa4a0` Fix contact grouping in graph post-import e `da86288f1` Harden Bolt graph snapshots and post-import failure handling (do PR #2903, fora da 004 e do w5) | Portar para o fork; nada a enviar (o #2900 já tem as correções; a cópia do grafo só existe no fork, e o defeito do `GraphGenerator` do upstream é o UP-042). | (a decidir) |
| N-19 | Parte do T213 só do fork: a pasta temporária do `Neo4jChildLauncher` (arquivo que só o fork tem) | `717aef92e` (parte) | O upstream fez a própria versão no #3036 (UP-077). | (a decidir) |
| N-20 | Binários e cabeçalho do YARA versionados: `tools/yara-x/linux64/libyara_x_capi.so` (32 MB), `tools/yara-x/win64/yara_x.h` e o `tools/yara-x/LICENSE` provisório | `1ecd9d03f`; `8d511fa4f` | Não enviar binário em git; a forma de distribuição é o UP-064. | (a decidir) |

## Manutenção

- Este inventário é um retrato de 2026-12-13: branch `004-rcp-gui-migration` em `1ea06a897`, `w5/main` em `1c10cdb7c` e upstream em `75fff422e`, comparados com a base `7af4f001a`.
- Atualizar no fim da feature 004, antes da revisão do usuário: (1) a situação de cada item no fork (o T242 implementado; as propostas T165 a T167, T178 a T182, T205, T215 a T219 e T236 a T238 decididas; o T213 fechado no branch; o T137, o T140 e o T141 entregues); (2) exceções novas ao FR-028 e propostas novas que toquem módulos do upstream; (3) o estado do upstream (head, merges depois de `75fff422e`, e os PRs e issues citados: #2900, #3087, #3151, #2726, #2971, #3189, #23, #1443, #3062, #523 e #2088, mais os PRs abertos que mexem nos arquivos dos itens, como #2094, #2766, #2787, #2816, #2961, #3110, #3195 e #3211); (4) os PRs e relatos que o usuário enviar e as respostas.
- Depois do rebase do fork no Java 25, refazer as citações de linha contra o upstream de então; o que o upstream já resolveu (UP-009 a UP-011, UP-033, UP-046 a UP-052, UP-059 e todo o grupo F) sai das pendências do fork com a versão do upstream.
- IDs nunca são reaproveitados: um item que deixa de valer fica marcado como encerrado, com o motivo; um item novo recebe o próximo ID livre, mesmo que entre noutro grupo.
- Cada PR para o upstream sai do `master` atual do upstream, sem `specs/`, `.specify/`, `.claude/`, `CLAUDE.md` nem referências a tarefas, FR ou decisões do fork, com descrição e Javadoc em inglês e autossuficientes.
