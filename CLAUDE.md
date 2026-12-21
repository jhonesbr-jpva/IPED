# IPED — Indexador e Processador de Evidências Digitais

> Documentação destinada a agentes de IA (Claude Code, Cursor, etc.) e desenvolvedores humanos que vão modificar este fork do projeto **IPED** ([github.com/sepinf-inc/IPED](https://github.com/sepinf-inc/IPED)). Mantenha-a coerente — atualize quando alterar a arquitetura ou as dependências.

## 1. O que é o IPED

IPED é uma ferramenta open source de **forense digital** desenvolvida desde 2012 pela Polícia Federal Brasileira. Processa imagens forenses (E01, DD, VHD, VMDK, UFDR, AD1...) e fontes lógicas, extraindo, indexando e correlacionando evidências em larga escala (até centenas de milhões de itens por caso, 400 GB/h em hardware moderno).

Capacidades centrais: hashing (MD5, SHA-1/256/512, Edonkey, PhotoDNA), bases de hash (NSRL, ProjectVic, ICSE), detecção de assinatura, parsing recursivo de containers, expansão de imagens embarcadas, OCR (Tesseract), detecção de idioma, NER (Stanford CoreNLP), regex com validação (CPF/CNPJ/cartões/cripto), gallery imagem/vídeo, georreferenciamento, transcrição de áudio (Vosk/Whisper/Google/Azure), similaridade visual, reconhecimento facial, detecção de nudez (DIE/Yahoo NSFW), graph analytics (Neo4j), relatórios HTML, casos portáteis e Web API REST.

Build: **Java 21 LTS + JavaFX**, Maven multi-módulo, distribuído com JRE embarcado + ferramentas externas (Sleuthkit, ImageMagick, Tesseract, LibreOffice, MPlayer, RegRipper, libpff, libesedb, evtxexport, rifiuti2, GraphViz, etc.).

## 2. Estrutura do repositório

```
IPED/
├── pom.xml                                 # Parent POM (versão 4.4.0-SNAPSHOT)
├── README.md, LICENSE.txt, ThirdParty.txt, ReleaseNotes.txt
├── licenses/                                # licenças de terceiros distribuídas
├── .github/workflows/maven.yml              # CI (Ubuntu 22.04, Java 21 Liberica Full FX)
├── .github/workflows/rcp.yml                # CI do reactor RCP (paths iped-rcp/**, xvfb)
├── .specify/, specs/                        # Spec Kit: constituição + features 001, 003, 004, 005 (spec/plan/tasks/contracts)
├── tools/yara-x/                            # libyara-x-capi nativa (copiada p/ release/tools/yara-x)
│
├── iped-api/         → docs em [iped-api/CLAUDE.md](iped-api/CLAUDE.md)
├── iped-utils/       → docs em [iped-utils/CLAUDE.md](iped-utils/CLAUDE.md)
├── iped-parsers/     → docs em [iped-parsers/CLAUDE.md](iped-parsers/CLAUDE.md)
│   ├── iped-parsers-impl/
│   └── java-dbf/
├── iped-viewers/     → docs em [iped-viewers/CLAUDE.md](iped-viewers/CLAUDE.md)
│   ├── iped-viewers-api/
│   └── iped-viewers-impl/
├── iped-carvers/     → docs em [iped-carvers/CLAUDE.md](iped-carvers/CLAUDE.md)
│   ├── iped-ahocorasick/
│   ├── iped-carvers-api/
│   └── iped-carvers-impl/
├── iped-geo/         → docs em [iped-geo/CLAUDE.md](iped-geo/CLAUDE.md)
├── iped-engine/      → docs em [iped-engine/CLAUDE.md](iped-engine/CLAUDE.md)
├── iped-graph-server/ → docs em [iped-graph-server/CLAUDE.md](iped-graph-server/CLAUDE.md)  # Neo4j 5 out-of-process (Bolt) → lib/neo4j/
├── iped-bfac/        → docs em [iped-bfac/CLAUDE.md](iped-bfac/CLAUDE.md)  # cliente BFAC (envio de hashes/arquivos ao backend BFAC; upstream)
├── iped-app/         → docs em [iped-app/CLAUDE.md](iped-app/CLAUDE.md)  # binário final + UI Swing legada
│   ├── src/main/java/iped/app/{bootstrap,config,processing,ui,graph,timelinegraph,metadata}
│   └── resources/{config,scripts,localization,plugins,rcp,root,checkstyle}
└── iped-rcp/         → docs em [iped-rcp/CLAUDE.md](iped-rcp/CLAUDE.md)  # NOVA GUI Eclipse RCP (reactor Tycho, perfil -P rcp)
    └── {target-platform,bundles,features,products,samples,tests}
```

`iped-app` consome todos os módulos e empacota o release final em `target/release/iped-${version}/`. O reactor `iped-rcp` (opt-in `-P rcp`) roda **depois**: consome `iped-engine`, `iped-geo` e `iped-bfac` do `.m2` (o jar `classes` do `iped-app` só no harness de paridade, para os oráculos legados, desde o T144), materializa o produto `iped-ui` e o copia para `release/ui/`.

## 3. Pilha de tecnologia

| Camada | Stack |
|---|---|
| Linguagem | Java 21 LTS (Liberica/BellSoft Full JDK com JavaFX) |
| Build | Maven 3+ (multi-módulo, parent pom em `pom.xml`) |
| Indexação/busca | Apache Lucene 9.2.0 |
| Parsing | Apache Tika 2.4.0(-p1) + parsers customizados |
| Imagens forenses | The Sleuthkit 4.15.0.p3 (JNI + processo isolado) |
| UI (legada, default até o cut-over) | Swing + JavaFX (`JFXPanel`) + DockingFrames 1.1.2 |
| UI (nova, `-P rcp`) | Eclipse RCP **e4 puro** 4.32 (2024-06) + SWT/JFace/Equinox, Tycho 4.0.10, Nebula Gallery 3.1.1, SWTBot 4.2.0. Desde a onda 5 (integração de 2026-12-16) nenhuma part monta o bridge `SWT_AWT` nem sobe o JavaFX: a Pré-visualização só tem viewers SWT (imagem, TIFF, HTML, e-mail, MSG, chats e prévias com links, áudio e o PDF pelo pdf.js 6.5.438; Office, CAD e arquivo referenciado no T095), o mapa é SWT sobre o `Browser` (Leaflet 1.9.4 e GoogleMutant 0.15.0 embutidos, tiles pela entrega local `MapTileServer`, T137) e o gráfico da timeline também (T140/T141); as classes do bridge saíram no T143 (onda 6, 2026-12-20), com o `javafx.*` do boot delegation do produto, e os `Browser` ficam atrás do proxy morto do T128 (c) (decisão do usuário de 2026-12-14), salvo os hosts do Google Maps, que a decisão do usuário de 2026-12-16 (opção (b) da linha "T137 (rede do modo Google)") põe na lista de desvio para o modo Google do mapa — no código desde o passo "T137 (b)" (2026-12-18), com o resíduo de toda página alcançá-los aceito como exceção datada do FR-011 —; o grafo saiu da GUI RCP deste release no T206 (decisão do usuário de 2026-12-08, DS-08 — licença do Neo4j —; volta como plugin opcional da RCP, e o processamento fica como está, a cargo da feature 010, salvo o envio de estatísticas de uso do Neo4j, que a T247 desliga no `iped-graph-server`, exceção ao FR-028 e ao alcance da DS-08 aprovada pelo usuário em 2026-12-14); por decisão do usuário de 2026-11-30 (spec FR-031) a RCP passa a usar **só SWT/JFace** — reescrita em `iped-rcp/` (T121–T146 e T206–T209 da 004, em andamento), com o `Browser` do SWT (Edge/WebView2, WebKitGTK — pré-requisitos do sistema, não redistribuídos; conteúdo local por servidor de loopback em `127.0.0.1`; PDF pelo pdf.js) para conteúdo web e a janela do LibreOffice embutida pelo UNO para Office (decisões de 2026-12-08) |
| YARA | YARA-X 1.16.0 (`libyara-x-capi` via JNA 5.14, in-process) |
| PDF | Apache PDFBox 2.0.27; IcePDF 7.0.0 (viewer da UI Swing); pdf.js 6.5.438 *legacy build* (viewer da GUI RCP desde a onda 5, T136 — aberto pelas pernas do release, manuais e Linux —, decisão DS-01 (a)) |
| SQLite | xerial-sqlite-jdbc 3.51.3.0, libfqlite 1.57.09 (undelete) |
| Office | LibreOffice via UNO bridge (jars UNO 7.2.2; o `tools/libreoffice.zip` do release no Windows, o do sistema no Linux) + NOA-Libre na UI Swing; na GUI RCP, a janela do LibreOffice embutida num `Composite` SWT só pelo UNO, sem NOA (planejado, T095, decisão DS-02 (a)) |
| Graph | Neo4j 5.26.0 (engine full embarcado **out-of-process via Bolt**, isolado em `lib/neo4j/` pelo módulo `iped-graph-server`; o engine consome só `neo4j-graphdb-api` + `neo4j-java-driver`; sem o envio de estatísticas de uso ao Neo4j desde a T247 da 004 — integração da onda 5, 2026-12-19: `dbms.usage_report.enabled` desligado nos builders do `GraphServer` e do `GraphPostImport` e o `neo4j-udc` fora do `lib/neo4j/`) |
| Web API | Jersey 2.41 + Grizzly + Swagger |
| Storage opcional | MinIO 8.6.0 (sem o `bcprov-jdk18on` que ele puxa), OpenSearch 2.1 |
| Cliente BFAC (upstream) | `iped-bfac`: Apache HttpClient 5.6.3 + Gson 2.13.1 (só na UI Swing) |
| Scripting | Nashorn 15.4 (JS), JEP 4.0.3 (Python embarcado) |
| Speech | Vosk 0.3.32, Microsoft Cognitive Speech 1.19, Google Cloud Speech 1.22 |
| Logging | SLF4J 1.7.25 + Log4j 2.26.1 |
| Cache/serial | Caffeine 3.2.2, Zstd-JNI (FST removido na migração Java 21) |
| OCR | Tesseract 5 (via JEP) |
| ML/IA | RandomForest (DIE), Yahoo OpenNSFW (Keras/TensorFlow), PhotoDNA (lib restrita) |

Dependências de terceiros completas: [`ThirdParty.txt`](ThirdParty.txt).

## 4. Convenções globais

- **Java 21 LTS** (`maven.compiler.release = 21`), `UTF-8` por todo o source.
- **Versão**: `4.4.0-SNAPSHOT` no parent; modules herdam.
- **Branch padrão**: `master` (instável, dev). Releases nas tags.
- **Locale**: detectado por `LocaleResolver` (lê system property `iped-locale`). Mensagens em PT-BR e EN; arquivos em `iped-app/resources/localization/`.
- **Idioma do código**: todo **código novo** (Java, JS, Python, XML, properties) **DEVE** ser comentado e documentado em **inglês** — Javadocs, comentários, mensagens de log, exceções técnicas. Constituição v1.1.0 §"Fluxo de Desenvolvimento" item 2. Javadocs/comentários PT-BR no código legado **podem permanecer**; ao reescrever substancialmente uma região, traduzir o comentário/Javadoc afetado no mesmo PR. Strings visíveis ao usuário final continuam regidas pelo Princípio III (bundles em `iped-app/resources/localization/`, PT-BR + EN).
- **Codificação**: SEMPRE explicita charset. UTF-8 para texto; ISO-8859-1 para nomes NTFS antigos.
- **Logging**: SLF4J + Log4j 2 (`Log4j2Configuration*.xml` em `conf/`). Sem `System.out`/`err`.
- **Threading**: cada `Worker` do engine roda sozinho; tasks têm instância por worker. Swing na EDT; JavaFX em `Platform.runLater`; SWT (GUI RCP) na UI thread (`Display.asyncExec`).
- **Sem chamadas diretas a `SleuthkitJNI`** — sempre via `SleuthkitClient`.

## 5. Como buildar

Pré-requisitos:
- Git, Maven 3.6+, JDK 21 com JavaFX (Liberica OpenJDK 21 Full, por exemplo).
- Variável `JAVA_HOME` apontando para esse JDK.
- No Linux, é necessário compilar/instalar libagdb + dependências (ver wiki "Linux").

Comandos:
```bash
git clone <este-fork>
cd IPED
mvn clean install         # gera target/release/iped-<versão>/
```

Outras receitas:
```bash
mvn -pl iped-api -am install                     # build incremental
mvn -pl iped-engine test                          # testes só do engine
mvn -pl iped-parsers/iped-parsers-impl test       # testes só de parsers
mvn -B package --file pom.xml                     # como o CI (Ubuntu)

# Nova GUI Eclipse RCP (feature 004/005) — SEMPRE depois de um build full:
mvn clean install                                 # publica iped-engine, iped-geo, iped-bfac e iped-app(classes) no .m2
mvn -f iped-rcp/pom.xml clean verify              # reactor Tycho standalone (consome o .m2)
mvn -P rcp clean install                          # passada única: release com ui/ (produto iped-ui) + shim IPED-SearchApp → RCP
```

> No Windows o perfil `windows-launchers` (auto-ativado) gera `iped.exe`/`bin/IPED-SearchApp.exe` via launch4j; os `.exe` não são mais versionados. Detalhes e armadilhas do build RCP (subsets `-am` quebram o p2, ECJ do IDE envenena `target/classes`): [iped-rcp/CLAUDE.md](iped-rcp/CLAUDE.md) §12.

O CI (`.github/workflows/maven.yml`) instala várias dependências nativas (`libscca-utils`, `rifiuti2`, `libevtx-utils`, `pff-tools`, `libesedb-utils`, `tesseract-ocr-por`, `imagemagick`, `python3-pip` + `jep==4.0.3`, libagdb). Replique localmente se for rodar todos os testes.

### Casos de referência (máquina de desenvolvimento)

Dados locais da máquina de desenvolvimento, fora do repositório, usados nos testes e nas medições. Os originais são **somente leitura**: nunca os abra, altere ou passe como `-Dcase.dir`.
- **`F:\test_yara_java21`**: o caso de referência das suítes da GUI RCP (cerca de 502 mil itens). Os testes usam as cópias descartáveis `F:\test_yara_java21_uitest` (`-Dcase.dir`) e `F:\test_yara_java21_uitest2` (`-Dcase.dir2`); ver [iped-rcp/CLAUDE.md](iped-rcp/CLAUDE.md) §12.1.
- **Caso maior, do teste de bancada**: a única imagem `.E01` de `E:\reference-test-image` (68 GB) e o caso `F:\test_IPED_4.3.1_reference_image`, processado dela pelo IPED 4.3.1 (Java 11, Sleuthkit 4.12.0.p1, perfil `forensic`, em 2026-10-23): 2.318.160 itens indexados, 677.043 subitens, 515.975 itens de carving, 77 minutos de processamento e 76 GB de caso (65 GB de índice). É a linha de base do teste de bancada (agente `iped-bench-test`, kit em `F:\iped_compare_tools\bench\`, com o `README.md`); todo caso que se compara com ele é processado com o `iped\LocalConfig.txt` dele (locale, `indexTemp`, `numThreads` e base de hashes) e fica em `F:\agent-generated-iped-case-for-bench\`.
  - A imagem é evidência sensível: nunca a copie, mova ou altere, e nunca escreva o nome do arquivo nem nomes de pastas de usuário de dentro dela fora das pastas de caso e do kit (nem em documentação, scripts, logs de agente ou relatórios). Resolva o caminho em tempo de execução (o único `*.E01` da pasta).
  - Não abra o caso original numa UI do 4.4.0 (Swing ou RCP): o Sleuthkit 4.15 atualizaria o schema do `sleuth.db` dele no próprio lugar, e a UI grava estado no caso. Para olhar o original, use o `IPED-SearchApp.exe` do próprio caso (IPED 4.3.1); para testes de UI do 4.4.0, uma cópia descartável (76 GB).
  - Todo processamento regrava o `~/.iped/ipedRoot.txt` do usuário com a instalação usada (o `Main` de processamento grava a raiz a cada execução, também pelo New Case da GUI RCP): guarde o arquivo antes e restaure-o depois.

## 6. Como rodar

Estrutura do release (`target/release/iped-<version>/`):
```
iped-<version>/
├── iped.jar                          # main class: iped.app.bootstrap.Bootstrap
├── lib/                              # dependências (copy-dependencies)
│   ├── neo4j/                       # stack Neo4j 5 das JVMs filhas do grafo (iped-graph-server)
│   ├── iped-search-app.jar          # main: iped.app.bootstrap.BootstrapUI (UI Swing legada)
│   ├── iped-webapi.jar              # main: iped.engine.webapi.Main
│   └── iped-hashdb.jar              # main: iped.engine.hashdb.HashDBTool
├── conf/                             # configurações editáveis
├── localization/                     # bundles
├── tools/                            # ferramentas externas (Sleuthkit, Tesseract, ImageMagick, LibreOffice, yara-x, ...)
├── scripts/                          # tasks JS/Python
├── models/                           # modelos AI (DIE, NSFW, Vosk)
├── jre/                              # JRE embutido (Windows)
├── plugins/                          # JARs externos (Stanford CoreNLP, telegram-decoder, java-dbx, ...)
├── ui/                               # GUI RCP (iped-ui[.exe]) — análise + criação/abertura interativa de casos (feature 004/005)
└── iped.exe / bin/                   # launchers de processamento headless (CLI)
```

CLI principais (entry points):
- `iped.app.bootstrap.Bootstrap` — processamento de caso (CLI). Flags principais: `-d`/`-data` (datasource), `-o`/`-output` (saída), `-profile` (forensic/pedo/triage/fastmode/blind), `--append`/`--continue`/`--restart`, `--yara-only` (refresca `yara:*` sobre um caso pronto; requer `-d`+`-o`, implica `--continue`; `SkipCommitedTask` deixa itens commitados fluindo e `IndexTask` os atualiza via `updateDocuments`. Ver `iped-engine/CLAUDE.md` §22 + `specs/001-yara-rules-engine/contracts/cli-yara-only.contract.md`).
- `iped.app.bootstrap.BootstrapUI` — UI de busca/análise **Swing** (legada; default até o cut-over T059).
- `ui/iped-ui[.exe]` (launcher Equinox, `-P rcp`) — **nova** UI de análise Eclipse RCP. Na raiz do caso, `IPED-SearchApp.exe` (launch4j sobre `iped.app.bootstrap.SearchAppLauncher`) ou `IPED-SearchApp.sh` executam `<caso>/iped/ui/iped-ui -vm <caso>/iped/jre/bin <caso>`, seguido dos argumentos do usuário; com `-multicases <lista>` entre eles vão só os argumentos do usuário, e abre o multicaso da lista, como no `AppMain` legado (T198). As system properties dadas ao shim — as linhas `-D…` do `IPED-SearchApp.l4j.ini` ao lado do exe (por exemplo `-DenableTriageGui`, o modo de triagem); no `.sh`, os `-D…` antes dos demais argumentos — vão por último, depois de `--launcher.appendVmargs -vmargs`, sem as chaves que o `iped-ui.ini` do caso define, como o `BootstrapUI` legado repassa as do lançador à UI Swing (T228); o produto tem `--launcher.appendVmargs`, então um `-vmargs` na linha soma-se aos vmargs dele em vez de trocá-los. Desde o T229 os shims (e o "Abrir análise" da janela de progresso) criam a pasta da execução da JVM da UI — `iped-temp<n>` sob o `indexTemp` do `LocalConfig.txt` do caso, ou sob a pasta temporária de base — e a passam no fim da linha como `-Djava.io.tmpdir`, `-Djava.io.basetmpdir` e `-Diped.runTempDir`, como o `Bootstrap` faz com a JVM de processamento (T213): no Java 21 só assim os temporários do JDK e das bibliotecas da UI ficam no `indexTemp`; a sessão adota a pasta e a apaga na saída. Desde o T095 (passo 4/4), numa sessão Wayland com XWayland (`WAYLAND_DISPLAY` e `DISPLAY` definidos), o `IPED-SearchApp.sh` exporta `GDK_BACKEND=x11` antes de subir a UI, salvo um `GDK_BACKEND` já definido, para a pré-visualização Office embutir a janela do LibreOffice pelo XWayland (opção (a) da linha "DS-02 (Wayland)", decisão do usuário de 2026-12-08; o `ui/iped-ui` aberto direto numa sessão Wayland degrada, DV-83).
- `iped.engine.webapi.Main` — Web API.
- `iped.engine.hashdb.HashDBTool` — ferramenta de base de hashes.

> **Criação/abertura interativa de casos (feature 005, FR-020/FR-021)**: no release com a GUI RCP, a porta **promovida** para criar/abrir casos interativamente é o **`ui/iped-ui`** — menu **File ▸ New Case** (wizard) / **Open Case** + **Manage Profiles** (editor de perfis). O wizard dispara o processamento **out-of-process via `java -jar iped.jar`** (não usa `iped.exe`; verificado, SC-006). O **`iped.exe`/`Bootstrap` CLI permanece distribuído e inalterado** como entry **headless** (automação, scripts, servidores) — apenas **deixa de ser a porta promovida** para criação interativa. Remover o `iped.exe` é passo **futuro/fora de escopo**, condicionado a um modo headless no novo launcher RCP. Ver [iped-rcp/CLAUDE.md](iped-rcp/CLAUDE.md) §11.1 e [specs/005-case-creation-wizard/](specs/005-case-creation-wizard/).

`Bootstrap` é responsável por:
- Ler `-Xms/-Xmx` (limita ao tamanho da RAM física; default = 25% da RAM, máx 32 GB).
- Carregar configs (`Configuration.loadConfigurables`).
- Montar classpath com plugins, LibreOffice (UNO jars), `tools/sleuthkit/`, etc.
- Disparar JVM filha com `iped.app.processing.Main` (out-of-process — facilita restart e isola crashes).

## 7. Pipeline de alto nível

Ordem real de `conf/TaskInstaller.xml` (detalhada em [iped-engine/CLAUDE.md](iped-engine/CLAUDE.md) §4):

```
arquivo/imagem → DataSourceReader (Sleuthkit via SleuthkitClient, pastas, UFDR, AD1...) → ProcessingQueues → Worker(s)
                                                                                         ↓  AbstractTask chain
SkipCommited → IgnoreHardLink → TempFile → Hash → Signature → SetType → SetCategory → RefineCategory.js
   → HashDBLookup → Duplicate → AudioTranscript → VideoThumb
   → ParsingTask (Tika + parsers IPED; subitens: zip, e-mail, chats...; parsers frágeis podem rodar em processo filho via ForkParser)
   → QRCode → Regex → LanguageDetect → NamedEntity → ExportFile → EmbeddedDiskProcess → MakePreview → JumpList
   → DocThumb → ImageThumb → DIE → ImageSimilarity → PhotoDNA(+Lookup) → RemoteImageClassifier
   → scripts Python (NSFW, FaceRecognition, AgeEstimation, HardwareWallets, CSAMDetector)
   → LedCarve → Carver (Aho-Corasick) → KnownMetCarve → YaraScan (YARA-X)
   → FragmentLargeBinary → Entropy → MinIO → ElasticSearchIndex → IndexTask (Lucene IndexWriter)
   → GraphTask (CSV → import Neo4j out-of-process no finish) → ExportCSV → HTMLReport
```

Tudo configurável por `conf/IPEDConfig.txt`, `conf/TaskInstaller.xml`, `conf/*.properties|.xml|.json` e profiles (`profiles/{forensic,pedo,triage,fastmode,blind}`).

## 8. Módulos e suas docs

| Módulo | Papel | Documentação |
|---|---|---|
| `iped-api` | API base — interfaces, exceções, constantes de propriedades e MIME types. Tudo que outros módulos consomem ou implementam. | [iped-api/CLAUDE.md](iped-api/CLAUDE.md) |
| `iped-utils` | Utilitários transversais (I/O, streams, hashes, imagens, datas, ImageMagick wrapper, UTF8Properties, ícones). | [iped-utils/CLAUDE.md](iped-utils/CLAUDE.md) |
| `iped-parsers` | Camada de extração (Apache Tika estendido). ~70 categorias de parsers (chats, browsers, registry, P2P, e-mails, SQLite, ...). | [iped-parsers/CLAUDE.md](iped-parsers/CLAUDE.md) |
| `iped-viewers` | Renderização de itens na UI: PDF, HTML, imagens, áudio, hex, Office (LibreOffice UNO), e-mail, CAD, multi-viewer. | [iped-viewers/CLAUDE.md](iped-viewers/CLAUDE.md) |
| `iped-carvers` | Data carving (recuperação por assinatura) usando Aho-Corasick. | [iped-carvers/CLAUDE.md](iped-carvers/CLAUDE.md) |
| `iped-geo` | Georreferenciamento e visualização cartográfica (Leaflet/Google Maps em JavaFX WebView, parsing KML/GPX). | [iped-geo/CLAUDE.md](iped-geo/CLAUDE.md) |
| `iped-engine` | **Core**: orquestração, workers, indexação, busca, Sleuthkit out-of-process, configs, Web API, graph (Neo4j via Bolt), scripting, YARA-X. | [iped-engine/CLAUDE.md](iped-engine/CLAUDE.md) |
| `iped-graph-server` | Neo4j 5 embarcado **out-of-process**: `GraphServer` (Bolt) + `GraphPostImport`, empacotados como zip `neo4j` → `lib/neo4j/`. Isola o stack Neo4j (antlr 4.13) do classpath do engine. | [iped-graph-server/CLAUDE.md](iped-graph-server/CLAUDE.md) |
| `iped-bfac` | Integração com o BFAC (Banco Federal de Arquivos Conhecidos), vinda do upstream: diálogo Swing `BfacDialog` aberto pelo item `MenuClass.OpenBfacClient` da UI legada (login, escolha de bookmarks, envio de hashes e upload de arquivos). Config `conf/BFACConfig.txt` via `iped.engine.config.BFACClientConfig` (`enableBFACClient`, default `true`); catálogos `iped-bfac-messages*`; httpclient5 5.6.3 e gson 2.13.1. Na GUI RCP, o porte SWT/JFace do diálogo e do envio, reusando sem mudança o cliente deste módulo, é o T114 da 004 (opção (a′), decisão do usuário de 2026-12-12; no código desde 2026-12-20): o mesmo item no menu de contexto da tabela e da galeria, o `iped.rcp.views.bfac.BfacDialog`, o `iped.rcp.core.bfac.BfacSubmissionJob` e a pergunta de saída com envio em andamento. | [iped-bfac/CLAUDE.md](iped-bfac/CLAUDE.md) |
| `iped-app` | Empacotamento final + UI Swing principal: `Bootstrap`/`BootstrapUI`, `App` (JFrame singleton), gallery, bookmarks, filtros, AppGraphAnalytics (Neo4j+Kharon), timeline (JFreeChart), recursos de release. | [iped-app/CLAUDE.md](iped-app/CLAUDE.md) |
| `iped-rcp` | **Nova GUI** Eclipse RCP (e4/SWT, reactor Tycho, `-P rcp`): sessão de caso, parts SWT nativos, viewers, mapa (Leaflet no `Browser` do SWT) e timeline em SWT/JFace desde a onda 5 (FR-031; nenhuma part monta mais o bridge `SWT_AWT`, cujas classes saíram no T143), sem grafo neste release (saiu no T206, decisão DS-08), wizard de Novo Caso + editor de perfis, janela de progresso SWT, API de extensão provisória `iped.rcp.api`. | [iped-rcp/CLAUDE.md](iped-rcp/CLAUDE.md) |

## 9. Onde editar configurações (não código)

| Quero alterar… | Edite |
|---|---|
| Habilitar/desabilitar features | `iped-app/resources/config/IPEDConfig.txt` |
| Pipeline de tasks | `iped-app/resources/config/conf/TaskInstaller.xml` |
| Carvers | `iped-app/resources/config/conf/CarverConfig.xml` |
| Assinaturas customizadas | `iped-app/resources/config/conf/CustomSignatures.xml` |
| Regex e validadores | `iped-app/resources/config/conf/RegexConfig.txt` + `scripts/regex_validators/` |
| Profiles | `iped-app/resources/config/profiles/{forensic,pedo,triage,fastmode,blind}/` |
| Localização | `iped-app/resources/localization/` |
| Scripts customizados | `iped-app/resources/scripts/tasks/*.{js,py}` |
| Hash DB (NSRL/ProjectVic) | `iped-app/resources/config/conf/HashDBLookupConfig.txt` + base externa |
| Categorias | `CategoriesConfig.json`, `CategoriesToExpand.txt`, `CategoriesToExport.txt` |
| Regras YARA (catálogo + limites) | `iped-app/resources/config/conf/YaraConfig.txt` (único; os overrides por profile foram removidos e `enableYara` fica só no `IPEDConfig.txt` raiz, default `false`). Engine nativa em `tools/yara-x/<os>/`. ⚠️ A DLL Windows (`tools/yara-x/win64/yara_x_capi.dll`) está no `.gitignore` e precisa ser obtida à parte (ver `tools/yara-x/README.md`); sem ela a `YaraScanTask` se desabilita. Ver `specs/001-yara-rules-engine/` e `iped-engine/CLAUDE.md` §22. |
| Layout/menus da GUI RCP | `iped-rcp/bundles/iped.rcp.app/Application.e4xmi` (+ bump de `WorkspaceLocationResolver.LAYOUT_VERSION`) |
| Cliente BFAC (liga/desliga, URL do backend, uploads paralelos) | `iped-app/resources/config/conf/BFACConfig.txt` |

## 10. Onde editar código

| Tarefa | Módulo de destino |
|---|---|
| Adicionar/alterar interface pública | `iped-api` (entender impacto antes!) |
| Helper de I/O/imagem/data | `iped-utils` |
| Suportar novo formato de arquivo | `iped-parsers/iped-parsers-impl` |
| Novo visualizador de conteúdo | `iped-viewers/iped-viewers-impl` |
| Novo formato a recuperar via carving | `iped-carvers/iped-carvers-impl` + `CarverConfig.xml` |
| Nova fonte de dados (DataSourceReader) | `iped-engine/.../datasource/` |
| Nova task no pipeline | `iped-engine/.../task/` + `TaskInstaller.xml` |
| Lógica de match YARA / engine YARA-X | `iped-engine/.../task/yara/` (subpacote dedicado: `YaraScanTask`, `YaraEngine` JNA, `YaraScanner`, `YaraRulesetLoader`, `YaraReportRenderer`, `YaraInstallPaths`). O modo `--yara-only` é orquestrado pelo `Manager` normal — branches específicas vivem em `SkipCommitedTask` + `IndexTask`. |
| Novo Configurable | `iped-engine/.../config/` |
| Novo endpoint REST | `iped-engine/.../webapi/` |
| UI principal Swing legada (gallery, filtros, bookmarks, timeline) | `iped-app` (até o cut-over T059; testar também na RCP se tocar `timelinegraph/` — a RCP deixou de hospedar o `graph/` no T206, DS-08) |
| Nova GUI RCP (parts SWT, sessão, busca/filtros/bookmarks da UI, wizard, perfis) | `iped-rcp/bundles/iped.rcp.{core,views,viewers,specialized,casecreation,app}` — leia antes [iped-rcp/CLAUDE.md](iped-rcp/CLAUDE.md) §4.2 (acoplamento com a engine) |
| Processo do Neo4j (servidor Bolt, pós-import) | `iped-graph-server` (lado servidor) + `iped-engine/.../graph/` (`Neo4jChildLauncher`, `GraphServiceImpl`) |
| Integração BFAC (envio de hashes/arquivos ao backend BFAC) | `iped-bfac` (diálogo, cliente HTTP, serviço de envio) + `iped-engine/.../config/BFACClientConfig` + item de menu em `iped-app` (`MenuClass`/`MenuListener`) — ver [iped-bfac/CLAUDE.md](iped-bfac/CLAUDE.md) |

## 11. Padrões de design recorrentes

- **Configurable** (`iped.configuration.Configurable<T>` em `iped-api`) — todo componente externamente configurável.
- **Chain of Responsibility** — `AbstractTask.nextTask` no engine.
- **Strategy** — `AbstractViewer` em viewers, `Carver` em carvers, `AbstractMapCanvas` em geo.
- **Factory** — `ISeekableInputStreamFactory`, `IItem.createChildItem()`, `MapCanvasFactory`.
- **Composite/CardLayout** — `MultiViewer`.
- **Producer/Consumer com filas prioritárias** — `ProcessingQueues` + `Worker`.
- **Out-of-process** — `SleuthkitClient`/`SleuthkitServer`, `ForkParser` (parsing externo, `iped.parsers.fork`), `Bootstrap` (UI executa em JVM filha), Neo4j (`Neo4jChildLauncher` → `GraphServer` via Bolt), e na GUI RCP o processamento (`ProcessingLaunchService` → `java -jar iped.jar`).
- **Bridge de UI legada (apagada no T143)** — a GUI RCP hospedava Swing/JavaFX em `SWT_AWT` até a onda 5. Desde a decisão de 2026-11-30 (spec FR-031) o bridge era dívida a remover: os viewers e as views especializadas que ele hospedava foram reescritos em SWT/JFace dentro de `iped-rcp/`, sem tocar `iped-viewers`, `iped-geo` nem as UIs do `iped-app` (FR-028); desde a integração da onda 5 (2026-12-16) nenhuma part monta o bridge nem sobe o JavaFX, e as classes dele saíram no T143 (onda 6, 2026-12-20), com o `javafx.*` do boot delegation do produto.
- **Service Provider Interface (SPI)** — `META-INF/services/...` (Tika detectors, regex validators, graph queries).

## 12. Guia rápido para Agentes de IA

1. **Sempre comece lendo o `CLAUDE.md` do módulo afetado** antes de editar.
2. Use o `Grep` para localizar implementações/consumidores antes de mudar APIs.
3. **GUI RCP**: antes de fazer a UI tocar a engine, leia [iped-rcp/CLAUDE.md](iped-rcp/CLAUDE.md) §4.2. Prefira serviços do `iped.rcp.core` a chamadas diretas nas views, e não amplie o uso do singleton `App` legado. Pacote de engine novo numa UI bundle = `Export-Package` do `iped.rcp.libs`. **Toolkit**: código novo em `iped.rcp.*` usa só SWT/JFace (FR-031) — nada de `java.awt`/`javax.swing`/`javafx`/`SWT_AWT`, nem classes de UI de `iped.viewers.*` (implementações de viewer), `iped.app.{ui,graph,timelinegraph}` ou da UI do `iped-geo` — tipos legados sem toolkit (ex.: `iped.viewers.api.IFilter`, `AttachmentSearcher`, `MessageSelector`) só como entrada `permitted` da allowlist do T121; classes headless de imagem e valor (`BufferedImage`, `Color`, `ImageIO`, `KeyStroke`) só no pacote-fronteira `iped.rcp.core.awt` (T122). Guardas: a varredura de bytecode no build (T121, desde 2026-11-30; estrita desde o T145) e, desde o T145 (2026-12-20), a JVM da UI com `-Djava.awt.headless=true`, a sonda de runtime `ToolkitProbe` no `@AfterClass` de toda classe SWTBot (nenhuma thread do AWT ou do JavaFX, nenhuma classe de JavaFX carregada, nenhum componente AWT ou Swing inicializado) e o teclado do SWTBot só por eventos SWT ao widget (`MockKeyboardStrategy`; nunca `Display.post` nem `java.awt.Robot`), conferidos pelo `SwtBotToolkitDisciplineTest` — ver [iped-rcp/CLAUDE.md](iped-rcp/CLAUDE.md) §12.1.
4. **Não** modifique:
   - Interfaces de `iped-api` removendo/renomeando métodos.
   - Strings literais que viram chave de campo Lucene (`BasicProps`, `IndexItem`).
   - `Manager`, `Worker`, `ProcessingQueues`, `IndexWriter` sem revisar invariantes de concorrência.
   - `AppAnalyzer` (mudar quebra busca em casos antigos).
   - Aho-Corasick (`iped-ahocorasick`).
5. Para novas features, prefira:
   - **Adicionar** propriedade em `ExtraProperties`.
   - **Adicionar** task com seu `Configurable` em vez de tocar tasks existentes.
   - **Adicionar** parser/viewer/carver novo em vez de modificar comportamento existente.
6. Charset **sempre** explícito. UTF-8 por padrão.
7. EDT/JavaFX:
   - Swing → `SwingUtilities.invokeLater` ou já estar na EDT.
   - JavaFX → `Platform.runLater`.
   - SWT (GUI RCP) → UI thread via `Display.asyncExec`/`syncExec`; trabalho longo em Jobs (`org.eclipse.core.jobs`). Desde a onda 5 nenhuma part monta conteúdo Swing bridgeado (as classes do bridge saíram no T143, FR-031).
8. Threading no engine: tasks têm uma instância por worker → use campos de instância sem locks; estado global em `caseData.objectMap` (com cleanup em `finish()`).
9. Subitens: gere via `EmbeddedDocumentExtractor.parseEmbedded(...)` (parsers) ou `IItem.createChildItem()` + `worker.processNewItem(item)` (tasks/carvers).
10. Antes de commit:
   - `mvn -pl <módulo> -am install` no módulo afetado.
   - `mvn test` se há cobertura relevante.
   - Atualize o `CLAUDE.md` do módulo se alterou contratos/dependências.

## 13. Histórico recente (alta-frequência)

**Branch `004-rcp-gui-migration`** (revisado em 2026-12-19). Contém as features 003 (Java 21), 001 (YARA) e 004+005 (GUI RCP). Base upstream `7af4f001a` desde o merge de 2026-11-29 (antes `ff8a22d31`, de 2026-05-20); depois do merge o branch ficou **0 commits atrás** do `master` local, que acompanha o upstream.
- **Decisão SWT/JFace-only (2026-11-30)** — o usuário decidiu remover toda dependência de AWT/Swing/JavaFX da RCP (spec FR-031; research R4 reescrita e R15–R17 novas). Planejado: viewers (texto, hex, imagem, HTML/e-mail/chat, PDF, metadados, Office/CAD) e views de mapa e timeline reescritos em SWT/JFace dentro de `iped-rcp/` (o grafo saiu da GUI RCP deste release no T206, pela decisão de 2026-12-08, DS-08); `Browser` do SWT para conteúdo web; pacote-fronteira headless `iped.rcp.core.awt`; remoção do bridge e poda do `iped.rcp.libs`; JVM headless (T145). Já existe a guarda por varredura de bytecode (T121, 2026-11-30: `RcpToolkitFreeBytecodeTest`, com a allowlist que só encolhe). Tarefas T121–T146 e T206–T209 (pré-requisitos do gate T058) e remediação da análise de 2026-11-29 (T147–T161; o T161 é do T059); decisões DS-01..DS-12, INT-8, INT-9, PRJ-1 e PRJ-2 tomadas pelo usuário em 2026-12-08 (conteúdo web: runtimes do `Browser` como pré-requisitos, entrega por loopback, menu padrão e DevTools nos viewers de evidência, PDF pelo pdf.js, conteúdo do `Browser` não é chrome; Office com o LibreOffice embutido pelo UNO; Hex em `~/.iped/hexviewer.properties`; metadados em tabelas JFace; mapa com o Leaflet embutido e os defeitos legados corrigidos; timeline com as correções de tempo e sem cache persistido; o grafo fora da GUI RCP deste release — o processamento e o Neo4j do release ficam como estão, a cargo da feature 010, salvo o envio de estatísticas de uso do Neo4j, desligado no `iped-graph-server` pela T247, decisão de 2026-12-14 —, para virar plugin opcional da RCP, com o Draw2D; classes Swing dos módulos do engine dormentes no wrapper; `iped-app:classes` fora do wrapper; contêiner movido pela pré-checagem na abertura; lacunas de licença anteriores ao merge fora) e, na mesma data, aprovadas as seis propostas que esse registro deixava pendentes (imagens de satélite sem inversão no mapa escuro; no Linux, dados e cache do `Browser` nas pastas XDG padrão; limite de 110% da UI Swing para a primeira abertura da timeline sem cache; costura do T082 desfeita no T206 — só o `ensureNeo4jLibDir`: o override do engine fica, decisão de 2026-12-13 —; ícone de telefone do grafo com as lacunas de licença anteriores ao merge; `tools/graphviz` fora do release no cut-over) e, mais tarde, decididas as cinco pendências que restavam (o jar da API do Neo4j dormente na RCP até a feature 010, sem mudança no engine; o "Salvar como", os downloads e o DevTools dos viewers de evidência como limitação conhecida de rede; a recusa do contêiner movido sem nova localização e o seletor em dois passos aprovados; a imagem do Sleuthkit movida perguntada em SWT, com os caminhos novos gravados no `sleuth.db`, no T209; `GDK_BACKEND=x11` no `IPED-SearchApp.sh` numa sessão Wayland com XWayland); seguem pendentes, no `tasks.md` da 004, a INT-7, o resto da A6 e outras.
- **Merge do upstream (2026-11-29)** — o `master` @ `7af4f001a` (745 commits) entrou pelo branch `merge/upstream-20261128` (merge `8083acca2` + 15 correções) e pelo merge `250918a74`. Trouxe Sleuthkit 4.15.0.p3, o módulo `iped-bfac` (cliente BFAC, só na UI Swing), o Tika global que exige `TikaInitializer` (#2550; a RCP o chama no `CaseSessionService`), o repositório de previews vazio para caso sem `previews.mv.db` (#3071; a RCP reabre o repositório quando o banco aparece), o registry de pacotes do GitLab no `mvn-repo` (#3047; o JRE 21 do fork vem do `mvn-repo-raw`), log4j 2.26.1, sqlite-jdbc 3.51.3.0 e libfqlite 1.57.09 (antlr 4.13.2, a mesma do Neo4j 5). ⚠️ Abrir na RCP (ou em qualquer UI do release) um caso processado com o TSK 4.12 atualiza in place o schema do `sleuth.db` dele (9.3 → 9.6). Os portes de UI que o merge pede à RCP entram no re-baseline do inventário de paridade da 004 (Phase 9).
- **RCP UI (004)** — viewers de conteúdo como 4 parts e4 de topo (Preview/Texto/Metadados/Hex) + aba **Ocorrências** (T083–T089); toggle de timeline na tabela (T081); correções da timeline bridgeada (T075–T080) e do grafo (`ensureNeo4jLibDir`, T082, desfeita com a saída do grafo da RCP no T206); zoom da galeria, ícones de categoria, menus Exit/About; alvo de produto macOS aarch64. Fechamento da 005 (2026-11-28/29): File ▸ Recent Cases, abertura near-live após o New Case e guarda de instalação (T032). Revisões de 2026-11-29: trocar de caso em runtime esvazia tabela e galeria (resultado preso à sessão; busca de sessão fechada = cancelamento) e o título segue o caso; árvores e galeria acompanham o recarregamento near-live e o painel de metadados recarrega a lista de campos (os filtros de bookmark e de valores de metadados, que liam o source substituído, acompanham o recarregamento desde o T156, de 2026-12-07; os de similares ainda guardam o source em que foram montados). Integração da onda 2 (2026-12-06, branch `w2/int`): fecharam o T096 (realce por faceta), o T108 (teclas de bookmark), o T109 (leiaute do painel de facetas) e o T164 (ordenação mantida a cada resultado); o T106 (seleção e teclas comuns à tabela e à galeria) e o T158 (multicaso aberto primeiro no processo), dados como fechados pelas lanes, foram reabertos na auditoria da integração, por falta da perna manual de cada um; andaram, sem fechar, T094, T098, T107, T110, T116, T127, T129, T130, T132, T147 e T159; as divergências DV-31..DV-47 (e a DV-48, da auditoria) foram para o §18 do inventário, a aprovar no T058, e as lacunas e defeitos que a onda deixou fora da linha viraram as tarefas T168–T177 e as propostas T166 e T167; o smoke do release `rel-2` da integração acrescentou a proposta T178 (falha do `Bootstrap` só no console). Integração da onda 3 (2026-12-07, branch `w3/main`): fecharam o T156 (filtros depois do recarregamento near-live, cancelamento das buscas similares e pasta temporária do engine), o T168 (seleção numa mudança de resultado), o T169 (busca por digitação), o T170 (menu da galeria), o T172 (marcação nas tabelas auxiliares), o T175 e o T176 (recontagem, filtros e cópia do painel de facetas) e o T177 (caminho de caso inexistente no boot); ficaram parciais o T112, o T119 (plugins do engine; no release `rel-3` a conferência da RCP passou no Windows, faltam a comparação com o Swing, no T058, e a perna Linux), o T147, o T151 (17 das 18 linhas), o T152 (exportações, falta o golden do Swing), o T153 (menu de contexto), o T171 (ícones de bookmark, falta a conferência lado a lado com o Swing), o T173 e o T174 (faces, à espera da decisão "Faces (T173/T174)"); as divergências DV-49..DV-77 (e a DV-78, dos smokes do release) foram para o §18 do inventário, a aprovar no T058; as propostas T179–T182 (três defeitos do engine nos bookmarks e na leitura de objetos serializados e uma linha do catálogo francês do upstream) esperam a aprovação do usuário; e as lacunas e defeitos que a onda deixou fora da linha viraram as tarefas T183–T204 — as T202–T204, com a proposta T205, vieram dos achados dos smokes do release `rel-3`: a validação da área de workspace (a default resetada por uma subida sem caso com `-data`, e nenhuma área validada numa subida com caso), a área por caso do T043 nunca aplicada (à espera da aprovação da DV-12), duas UIs sobre uma área de configuração ainda não iniciada e, na UI Swing, o viewer de PDF legado (IcePDF 7.0.0) sem o texto das páginas no Java 21 —; a suíte completa no release `rel-3` da integração passou em 2026-12-07 (paridade 597 testes e SWTBot 159, 0 falhas; 8 e 5 pulados por suposição, os mesmos das suítes anteriores). Onda 4 (2026-12-08/12, branch `w4/main`, quatro lanes empilhadas, mais as correções do processamento do branch `w4/engine-fixes`): fecharam o T116 (parsing sob demanda dos viewers no processo da UI, VW-17), o T183 (Ctrl+A e menu da galeria acima do limite de células), o T185 (contador de marcados), o T186 (texto das células), o T187 (filtros pelo valor da célula e pelo cabeçalho), o T188 (duplo clique no gerenciador de bookmarks), o T190 (propriedades do relatório), o T192 e o T193 (filtros de faces escondidos e "limpar tudo" no painel de facetas), o T194 (listagens concorrentes), o T195 (corrida da linha de status), o T196 (estado preso ao source do near-live), o T200 (palavras-chave no combo) e o T201 (higiene dos testes); ficaram parciais o T129 (Texto e Ocorrências), o T153 (que espera o T134 e a DV-22 e tem por fazer o item dos documentos similares), o T189, o T191 (que espera a DV-22), o T197, o T198, o T199 (que espera a decisão "Faces (T173/T174)"), o T202 e o T204, os demais pelas pernas Linux (T154) e do T058 (as do release `rel-4` passaram nos smokes Windows de 2026-12-12; o T204 espera também a aprovação da DV-118); as decisões do usuário de 2026-12-08 (DS-01..DS-12, INT-8, INT-9, PRJ-1 e PRJ-2 — o grafo sai só da GUI RCP, T206 —, as seis propostas (a)–(f) aprovadas e as respostas às cinco pendências) foram registradas, com as tarefas T206–T209; o teste de bancada da UI RCP de 2026-12-08 (um caso da imagem de referência de 68 GB criado pelo File ▸ New Case do `rel-3` e comparado com a linha de base 4.3.1) foi REPROVADO e trouxe as correções do processamento T210–T214, aprovadas pelo usuário em 2026-12-09 como exceções ao FR-028 (fecharam o T210, as linhas curtas dos CSV do grafo antes da importação no Neo4j 5, e o T212, os digests da `HashTask` depois de uma leitura que falha, e, em 2026-12-12, o T214, o teste de bancada de controle no `rel-4` — o caso da imagem de referência criado pelo File ▸ New Case de uma instalação limpa dele, APROVADO COM DIFERENÇAS CONHECIDAS contra a 4.3.1, com o grafo importado, nenhum bloqueio do Defender nem temporário do processamento no `%TEMP%` e o tempo 11,17% abaixo do dela; a carga do `regexAutomata.cache` no Java 21 virou a proposta T238 —, e o T211, o cache do Chromium, conferido nele; o T213, a pasta temporária do processamento no Java 21, ficou aberto só pela perna Linux, depois das pernas do `rel-4`, das manuais e do T214, que passaram no Windows, e fechou com ela na etapa L1 das pernas Linux do T154, em 2026-12-12); as divergências DV-79..DV-81 e DV-111..DV-117 (das lanes) e DV-118..DV-120 (da integração) foram para o §18 do inventário, a aprovar no T058; e o que a onda deixou fora da linha virou as propostas T215–T219 (o idioma da UI e o do caso, três esquisitices do legado no menu de valores, o fuso das datas do CSV do relatório, a linha do catálogo es_AR do upstream e os temporários da UI Swing no Java 21) e as tarefas T220–T232, com o T220 (o conteúdo de imagem TSK lido no `sleuth.db` do primeiro caso num multicaso e depois de uma troca de caso) como prioridade; o release da integração, `rel-4` (build `-P rcp` da raiz no `w4/main` em `75a6e812e`), passou nos smokes Windows de 2026-12-12 — o balão nativo das dicas do T199, o gesto com o mouse de verdade do T187 e as comparações com o Swing, que não se fazem só com mensagens de janela e capturas na área de trabalho bloqueada, ficam para a inspeção do T058 —, que reproduziram em tempo de execução o defeito do T220 e cujos achados sem tarefa viraram, na triagem da mesma data, as tarefas T233–T235 (o rótulo dos filtros ativos e as abas dos itens relacionados vazios numa part criada depois da mudança e a lista dos filtros aplicados do legado) e as propostas T236 e T237 (a cópia do JRE 21 do caso pela UI Swing para a `~/.iped/jre-11.0.13` e o `soffice` que o viewer de Office da UI Swing deixa vivo num Windows sem `wmic`), e a suíte completa no `rel-4` passou em 2026-12-12 (paridade 766 testes e SWTBot 204, 0 falhas; 11 e 6 pulados por suposição, os mesmos da suíte da lane D; guarda de toolkit com 579 classes, 145 referências negadas e 37 entradas). Onda 5 (2026-12-12/19, branch `w5/main`, seis lanes empilhadas — A, F, B, C, D e E —, a integração em 2026-12-16 e 2026-12-18/19 e, entre as duas partes dela, a lane G, de um passo, "T137 (b)", em 2026-12-18): a Pré-visualização passou a ter só viewers SWT (o HTML, o e-mail e o MSG, os chats e as prévias com links, o áudio e o PDF pelo pdf.js; T133, T135, T134, T112 e T136), o mapa (Leaflet 1.9.4 e GoogleMutant 0.15.0 embutidos no `Browser`, com a entrega local de tiles `MapTileServer`; T137) e o gráfico da timeline (T140 e T141) passaram a SWT, e nenhuma part monta mais o bridge `SWT_AWT` nem sobe o JavaFX (as classes do bridge saem no T143); os `Browser` ficaram atrás do proxy morto do T128 (c), com o WebRTC fora do UDP (decisão do usuário de 2026-12-14; as outras decisões do usuário da onda: em 2026-12-13, a proposta T242 aprovada — exceção ao FR-028 no `iped-engine`, no código desde a lane B —, a opção (a) do item (5) do T206 e as pernas Linux deixadas para uma fase Linux, num host Linux real que o usuário indica, com as etapas L1 e L2a no WSL como descoberta preliminar; em 2026-12-14, a T247 aprovada — o envio de estatísticas de uso do Neo4j desligado no `iped-graph-server`, feito na integração da onda 5 —; e, em 2026-12-16, a opção (b) da linha "T137 (rede do modo Google)", abaixo), o Hex ganhou as configurações em `~/.iped/hexviewer.properties` (T130), e os metadados do item, tabelas JFace (T131); fecharam o T127, o T131, o T140, o T151, o T159, o T207, o T213 (pela perna Linux da etapa L1 do T154), o T222–T227, o T230–T234, o T239, o T241 e o T243 e, nos smokes do release `rel-5`, o T240 e o T247; andaram sem fechar o T220, o T221, o T206 e o T125 (lane A), o T242, o T128 e o T208 (B), o T133, o T135, o T134, o T112 e o T136 (C), o T153 e o T235 (D) e o T128 (c), o T130, o T141 e o T137 (E), pelas pernas do release `rel-5`, da fase Linux e do T058; as divergências DV-121..DV-133 e DV-136 (das lanes; a DV-136, da lane G) e DV-134, DV-135 e DV-137 (da integração; a DV-137, da triagem dos smokes do `rel-5`) foram para o §18 do inventário, a aprovar no T058; e o que a onda deixou fora da linha virou as tarefas T253–T272 (o T265 da fase Linux; o T266, da lane G; os T267–T272, da triagem dos smokes do `rel-5`), as propostas T248–T252 e T273 e a decisão pendente "T137 (rede do modo Google)" (o modo Google do mapa fica sem tiles atrás do proxy morto), decidida pelo usuário na mesma data pela opção (b): os hosts do Google Maps na lista de desvio dos `EdgeArgs` fixos, com o resíduo de toda página do `Browser` alcançar esses hosts aceito como exceção datada do FR-011, no código desde o passo "T137 (b)" da onda 5 (lane G, 2026-12-18; `BrowserDataFolder.GOOGLE_MAPS_HOSTS`); na auditoria da integração (2026-12-19) entraram a lacuna T266 (a JVM da UI RCP sem o proxy do sistema) e a decisão pendente "T140 (depois de uma data)". O release da integração, `rel-5` (build `-P rcp` da raiz no `w5/main` em `86564c44a`), passou nos smokes Windows de 2026-12-19 — cinco agentes, só por mensagens de janela e capturas, com a área de trabalho bloqueada; as pernas de entrada real e as comparações com o Swing ficaram para a inspeção do T058 —, que fecharam o T240 e o T247 e cujos achados sem tarefa viraram, na triagem da mesma data, as tarefas T267–T272 (o `HexCanvas` e a galeria claros no tema escuro, o botão "Opções" do Hex fora da área visível, a data fora da faixa do seletor no padrão do catálogo, o diálogo das fontes de tiles que abre no Google e fecha no Enter, o Imprimir do pdf.js antes de todas as páginas e a barra de status do WebView2 com a URL da entrega local), a proposta T273 (o "It para" do catálogo pt-BR e os apóstrofos dobrados do italiano, do upstream) e a DV-137 (a abertura recusada pela pergunta do contêiner movido, pelo Abrir Caso e pelos Casos Recentes, deixa a UI sem caso); a suíte completa no `rel-5` passou em 2026-12-19 (paridade 1.140 testes e SWTBot 333, 0 falhas; 14 e 7 pulados por suposição, os mesmos da suíte da integração no `rel-4`, com o `GoToChatTest` pulado pela altura da Pré-visualização nesta tela; guarda de toolkit com 806 classes, 105 referências negadas e 35 entradas). Ver [iped-rcp/CLAUDE.md](iped-rcp/CLAUDE.md) §4.3/§6/§7/§11.1.
- **005 mesclada na 004** — File ▸ New/Open Case, wizard que lança `java -jar iped.jar`, editor de perfis no idioma Preferences.
- **003 (Java 21)** — toolchain Java 21, FST removido, Neo4j 5 out-of-process via Bolt (`iped-graph-server`), `MIN/MAX_JAVA_VER = 21`.
- Pendências abertas: a 004 tem 127 de 274 tarefas abertas — a Phase 9 (T090, T093–T095, T097–T107, T110–T115 e T117–T120: lacunas de paridade e portes do merge; T093, T099, T102, T113 e T117 superadas, fecham com as tarefas que as absorvem — o T099 e o T113 com o T206, pela retirada do grafo da GUI RCP deste release (DS-08) —; o T092 fechou com o T126), a UI somente SWT/JFace (T122, T125, T128–T130, T132–T139 e T141–T146 — o T138 e o T139 superados pela DS-08, fecham com o T206 — e as novas T206 (retirada do grafo da RCP), T208 (limpeza opcional dos dados do `Browser`, DS-06(d)) e T209 (imagem do Sleuthkit movida, com a pergunta do T125, CI-09 (a)); concluídas a guarda de toolkit T121, em 2026-11-30, o T123 e o T124, em 2026-12-01, o T126, em 2026-12-04, o T207 (ícones legados copiados para a RCP, PRJ-2 (a)), em 2026-12-13, na lane B da onda 5 — que deixou parciais, no código, o T128 (infraestrutura do `Browser`) e o T208 —, o T127 (serviços do pipeline: abertura externa, Ajuda e caminho na linha de status) e o T131 (visualizador de metadados do item em SWT), em 2026-12-14, na lane C da onda 5, e o T140 (núcleo sem toolkit da timeline), em 2026-12-15, na lane E), a remediação (T147, T149, T152–T155, T157, T158 e T161, da análise de 2026-11-29; concluídas T148, T150, T156, T160, T162, T163 e T164 e, em 2026-12-14, na lane C da onda 5, o T151 e o T159), as lacunas e defeitos achados na integração da onda 2 que seguem abertos (T171, T173 e T174, pré-requisitos do T058: ícones e cores de bookmark da galeria e do gerenciador, à espera da conferência lado a lado com o Swing, e a ordenação devolvida ao limpar o filtro de similares e o diálogo de opções das faces, à espera das pernas num caso com faces; os outros sete fecharam na onda 3), os achados na integração da onda 3 que seguem abertos (T184, T189, T191, T197–T199 e T202–T204, pré-requisitos do T058: Ctrl+C que trava a UI, ícones das células sem miniatura, modo de triagem, caminho inexistente entre vários casos, o shim com `-multicases`, painéis dos filtros de similares e, dos smokes do release, a validação da área de workspace (a default resetada por uma subida sem caso com `-data`, nenhuma numa subida com caso), a área por caso nunca aplicada — à espera da aprovação da DV-12 — e duas UIs sobre uma área de configuração ainda não iniciada; os outros treze — Ctrl+A e menu da galeria acima do limite de células, contador de marcados, texto das células, filtros pelo valor da célula e pelo cabeçalho, duplo clique no gerenciador de bookmarks, propriedades do relatório, filtros de faces escondidos, "limpar tudo" no painel de facetas, listagens concorrentes, corrida da linha de status, estado preso ao source que o near-live troca, palavras-chave do caso no combo e higiene dos testes — fecharam na onda 4), os achados na integração da onda 4 e na triagem dos smokes do release dela (T220, T221, T228, T229 e T235, pré-requisitos do T058: o conteúdo de imagem TSK lido no `sleuth.db` do primeiro caso num multicaso e depois de uma troca de caso — prioridade —, os `SleuthkitServer` que sobrevivem à UI, as system properties do shim, os temporários da UI no Java 21 e, da triagem, a lista dos filtros aplicados do legado; o T230, o T231 e o T232 — os textos de vários casos, o contrato da API de extensão e a higiene do SWTBot — fecharam na lane A da onda 5, o T225 e o T234 — a célula de bookmarks no fechamento do caso e as abas dos itens relacionados vazias numa part criada depois da mudança —, na lane B, e o T222, o T223, o T224, o T226, o T227 e o T233 — os refreshes e as ordenações concorrentes e a consulta aparada, o filtro de facetas com duas listagens, os filtros sobre a visão de timeline, a tabela de bookmarks do wizard de relatório e o item sem caso, o botão de limpar todos os filtros e o rótulo dos filtros ativos vazio numa part criada depois da mudança —, na lane D), os achados na integração da onda 5 (T253–T266, 2026-12-16 e 2026-12-19, pré-requisitos do T058: o ouvinte do `ESelectionService` que o `UiEventsAddon` nunca registra, o `Error` do recarregamento quase-ao-vivo, o rádio do tema sem item marcado na subida, as abas vazias dos itens relacionados depois de um "ir para o chat", a busca com erro de sintaxe, o refresh dos itens relacionados no fechamento do caso, a tabela de bookmarks do wizard de relatório, a escolha das UIs dos filterers que a limpeza de um filtro não limpa, o texto cru das exceções na timeline SWT, o aviso de runtime ausente quando o WebView2 recusa a pasta de dados de outra UI, o destaque vindo do mapa e da timeline linha a linha, o Cancelar da pergunta do contêiner movido logado como falha da fase Linux, o Texto de um item enorme no `StyledText` do GTK e, da lane G, a JVM da UI RCP sem o proxy do sistema, que deixa sem tiles as fontes de modelo de URL do mapa atrás de um proxy obrigatório), os achados nos smokes do release `rel-5` da integração da onda 5 (T267–T272, 2026-12-19, pré-requisitos do T058: o `HexCanvas` e a galeria claros no tema escuro, o botão "Opções" do Hex fora da área visível no leiaute padrão, a data fora da faixa do seletor do diálogo de intervalos no padrão do catálogo, o diálogo das fontes de tiles que abre no Google e fecha no Enter do campo, o Imprimir do pdf.js que só funciona depois de todas as páginas e a barra de status do WebView2 com a URL da entrega local), os defeitos achados nas pernas Linux que seguem abertos (T242, da etapa L1 do T154, 2026-12-12/13, e T244–T246, da etapa L2a, 2026-12-13, pré-requisitos do T058: o `locale` da JVM sem país, como o `C.UTF-8` do WSL, que derruba a carga da configuração do engine pelo `phone-region "auto"` do `GraphConfig.json`, no processamento e nas duas UIs — a proposta T242, aprovada pelo usuário em 2026-12-13 como exceção ao FR-028 no engine, com o código feito na lane B da onda 5 —, e, da etapa L2a, a tabela de resultados que no GTK prende a UI thread por minutos quando uma listagem encolhe uma tabela grande ou quando as colunas são refeitas sobre ela e dois defeitos dos testes SWTBot no GTK (o `Control.update()` que não pinta na hora e a ordem dos botões do JFace), os três da fase Linux; o T239, o T241 e o T243 — a `libtsk_jni` do Sleuthkit que a UI de análise não carregava no Linux, o auxiliar do T156 que não subia com `:` no caminho da pasta temporária e as JVMs filhas do harness de paridade acima do limite do Linux — fecharam na lane F da onda 5, em 2026-12-13, e o T240 — o bit de execução que o lançador do caso processado no Linux perdia —, nos smokes do `rel-5`, em 2026-12-19; as correções do processamento achadas no teste de bancada da UI RCP de 2026-12-08, pré-requisitos do T059, fecharam todas — T210–T213 e o teste de bancada de controle T214 —, a última o T213, pela perna Linux da mesma etapa; e a correção do servidor do grafo achada no precedente do upstream, T247 — o envio de estatísticas de uso do Neo4j desligado no `iped-graph-server`, exceção ao FR-028 e ao alcance da DS-08 aprovada pelo usuário em 2026-12-14, pré-requisito do T059 —, no código desde a integração da onda 5, fechou nos smokes do `rel-5`, em 2026-12-19, com a perna do processamento com o grafo), as propostas fora do gate — T165 (espera sem fim do `SleuthkitClient.start`, mudança no engine pendente de aprovação do usuário, adiada pelo usuário em 2026-12-05 para outro momento), T166 (diálogo do inicializador do processamento também para `Error`, no `iped-app`), T167 (tecla de bookmark gravada no id -1 em multicaso, no engine), T178 (diálogo de erro também para uma falha do `Bootstrap` antes do processamento, no `iped-app`), T179–T182 (carga de bookmarks de arquivo com objetos sem a fonte, `Util.readObject` que deixa o arquivo aberto e `filterBookmarksOrNoBookmarks` com o limite errado, no engine, e a linha `KeywordListImporter.Msg.2` do catálogo francês do upstream), T205 (o viewer de PDF legado da UI Swing, IcePDF 7.0.0, sem o texto das páginas no Java 21, no `iped-viewers`), T215–T219 (o idioma da UI e o do caso, três esquisitices do legado no menu de valores de uma célula, o fuso das datas da lista em CSV do relatório, no engine, a linha `UnsupportedIcon.Unavailable` do catálogo es_AR do upstream e os temporários da UI Swing no Java 21, no `iped-app`), T236 (a cópia do JRE 21 do caso pela UI Swing para a `~/.iped/jre-11.0.13`, a pasta do JRE 11 do upstream, no `iped-app`), T237 (o `soffice` que o viewer de Office da UI Swing deixa vivo num Windows sem `wmic`, com os temporários do LibreOffice no `%TEMP%`, no `iped-viewers`), T238 (a carga do `regexAutomata.cache` na partida do processamento no Java 21, cerca de 40 s contra cerca de 1 s na 4.3.1, no engine), T248–T252 (as conexões do armazenamento de um caso fechado e a expansão da visão de timeline, com o score deslocado e cerca de 128 MB por expansão, no engine, os valores multivalorados do `MetadataViewer` legado, no `iped-viewers`, os apóstrofos dobrados e o "Filte" do catálogo francês do upstream e as páginas de evidência com scripts próprios que abrem e gravam sem gesto do usuário, na RCP) e T273 (o "It para" do catálogo pt-BR e os apóstrofos dobrados do italiano no menu da lista dos filtros aplicados, catálogos do upstream), estas vinte e duas pendentes de aprovação do usuário —, os gates T055–T058, o **cut-over T059** e T060/T061; as decisões do usuário estão em "Decisões pendentes do usuário" do `tasks.md` (DS-01..DS-12, INT-8, INT-9, PRJ-1 e PRJ-2 tomadas em 2026-12-08, com o alcance da DS-08 — só a GUI RCP perde o grafo, e o processamento fica como está, a cargo da feature 010 —; aprovadas na mesma data as seis propostas que o registro deixava pendentes — detalhes do mapa, limite da timeline da A6, costura do T082 desfeita no T206, ícone de telefone do grafo e `tools/graphviz` fora no cut-over —; decididas depois, na mesma data, as linhas DS-02 (Wayland), DS-05 (rede), DS-08 (jar da API) e CI-09 e a recusa do DS-11 (DV-109 e DV-110); decididas em 2026-12-12 a linha T114 — o cliente BFAC portado para SWT/JFace, reusando o cliente do `iped-bfac`, opção (a′) — e a instalação no WSL do JDK 21, do WebKitGTK 4.1 e do LibreOffice para as pernas Linux (T154), só desses três pacotes, e, mais tarde, na mesma data, o resto da preparação delas (o Liberica Full JDK 21, o Sleuthkit compilado e o jar dele no Maven do WSL só para os testes, os pacotes do Xvfb e das capturas e cerca de 40 GB do disco do WSL) — ambiente sem novas pernas Linux desde a decisão do usuário de 2026-12-13 e que, pelo plano do orquestrador (não é decisão do usuário), fica como está até o usuário decidir: decidida nessa data a linha "Plataforma Linux (T154)", sem as opções (a) e (b), as pernas Linux esperam uma fase Linux, depois do lado Windows do porte e antes do gate T058, num host Linux real que o usuário indica no início dela —; decididas em 2026-12-13 também a linha T242 — a proposta aprovada, opção (a), exceção ao FR-028 no `iped-engine` — e o item (5) do T206, pela opção (a): o `NEO4J_LIB_DIR_PROPERTY` fica no `Neo4jChildLauncher`, sem quem o defina na produção, como gancho dos testes do T210; decididas em 2026-12-14 a linha "T128 (rede do WebView2)" (as requisições de navegação que o WebView2 manda apesar do veto), pela opção (c) — um proxy morto nos `EdgeArgs` fixos, com a exceção de rede do mapa desenhada no T137 —, e a tarefa nova T247, o envio de estatísticas de uso do Neo4j desligado no `iped-graph-server`, como exceção ao FR-028 e ao alcance da DS-08; decidida em 2026-12-16 a linha "T137 (rede do modo Google)" (o modo Google do mapa, sem tiles atrás do proxy morto do T128 (c)), pela opção (b) — os hosts da Maps JavaScript API e dos tiles dela na lista de desvio dos `EdgeArgs` fixos, sem PAC, com o resíduo de toda página do `Browser` alcançar esses hosts aceito pelo usuário como exceção datada do FR-011, no código desde o passo "T137 (b)" da onda 5 (lane G, 2026-12-18) —; pendentes, entre outras, a INT-7, o resto da A6 e, desde a integração da onda 5 (2026-12-16), as linhas das propostas T248–T252, desde a auditoria dela (2026-12-19), a linha "T140 (depois de uma data)" e, desde a triagem dos smokes do `rel-5` (2026-12-19), a da proposta T273). A 005 não tem tarefa aberta (36/36 desde 2026-11-29); as lacunas que sobraram das revisões estão em [iped-rcp/CLAUDE.md](iped-rcp/CLAUDE.md) §4.3.

Upstream (`master`) antes da base anterior (`ff8a22d31`):
- **`spec 001-yara-rules-engine` (4.4.0)** — adicionada engine de regras YARA-X via `libyara-x-capi` 1.16.0 (JNA, in-process). Nova `YaraScanTask` no pipeline (entre carving e indexação), faceta UI dedicada, integração no HTML report, modo `--yara-only` para reaplicar catálogo sobre caso já processado. Ver `iped-engine/CLAUDE.md` §22 + `specs/001-yara-rules-engine/`.
- `#2873` — fix python warnings (escapes).
- `#2874` `#2875` — fix shutdown JavaFX (race condition em `EmbeddedScene/GlassScene`).
- `#2857` — corrige parsing de chats Telegram; otimiza query; recupera msgs sem chat via tabela `media`.
- `#2842` — externaliza timeouts de configuração.

A árvore de releases está em `ReleaseNotes.txt` (180 KB) — referência detalhada de versões.

## 14. Referências externas úteis

- Repositório upstream: <https://github.com/sepinf-inc/IPED>
- Wiki/manual: <https://github.com/sepinf-inc/IPED/wiki>
- Guia de contribuição: <https://github.com/lfcnassif/IPED/wiki/Contributing>
- Beginner's Start Guide: <https://github.com/lfcnassif/IPED/wiki/Beginner's-Start-Guide>
- The Sleuthkit: <https://www.sleuthkit.org/>
- Apache Tika: <https://tika.apache.org/>
- Apache Lucene 9: <https://lucene.apache.org/core/9_2_0/>
- LibreOffice UNO: <https://wiki.openoffice.org/wiki/Uno>

## 15. Glossário rápido

| Termo | Significado |
|---|---|
| **Caso / case** | Saída do processamento: pasta com índice Lucene, dados, bookmarks. |
| **Evidência / data source** | Fonte ingerida (imagem forense, pasta, caso). |
| **Item** | Unidade de análise (arquivo, registro, mensagem). Modelado por `IItem`. |
| **Subitem** | Item gerado a partir de outro (anexo de e-mail, entrada de zip). |
| **Carved item** | Item recuperado por carving (sem entrada no filesystem). |
| **Bookmark / tag** | Marcador atribuído pelo perito para destacar/exportar itens. |
| **Pipeline** | Cadeia de `AbstractTask` executada para cada item. |
| **Profile** | Conjunto de configs (forensic, pedo, triage, fastmode, blind). |
| **Out-of-process** | Componente que roda em JVM/processo separado para isolar crashes. |
| **UFED / UFDR** | Cellebrite Universal Forensic Extraction Device. |
| **AD1** | Container forense AccessData. |
| **PhotoDNA** | Hash perceptual da Microsoft/NCMEC para CSAM. |
| **CSAM** | Child Sexual Abuse Material. |
| **DIE** | "Detector of Indecent Exposure" — RandomForest local de nudez. |
| **NER** | Named Entity Recognition (Stanford CoreNLP). |

<!-- SPECKIT START -->
For additional context about technologies to be used, project structure,
shell commands, and other important information, read the current plan:
[specs/004-rcp-gui-migration/plan.md](specs/004-rcp-gui-migration/plan.md)
(feature ativa: migração da GUI do IPED para Eclipse RCP, na fase 9 — lacunas
de paridade da revisão de 2026-11-28, merge do upstream com re-baseline
controlado do inventário, UI somente SWT/JFace (FR-031, decisão de 2026-11-30),
remediação da análise de 2026-11-29, gates T055–T058, cut-over de distribuição
T059 e validação final. Ver também research.md, data-model.md, contracts/,
parity-inventory.md, quickstart.md e tasks.md no mesmo diretório).
Extensão já mesclada na 004: [specs/005-case-creation-wizard/](specs/005-case-creation-wizard/)
(criação/abertura de casos na GUI RCP — menu File com New/Open Case, wizard
que lança o `Bootstrap` out-of-process e editor de perfis).
<!-- SPECKIT END -->
