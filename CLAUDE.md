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
| UI (nova, `-P rcp`) | Eclipse RCP **e4 puro** 4.32 (2024-06) + SWT/JFace/Equinox, Tycho 4.0.10, Nebula Gallery 3.1.1, SWTBot 4.2.0. **Só SWT/JFace** (decisão do usuário de 2026-11-30, spec FR-031): o código da RCP não usa AWT, Swing nem JavaFX (as imagens e os valores headless do AWT só pelo pacote-fronteira `iped.rcp.core.awt`, T122), a JVM da UI roda com `-Djava.awt.headless=true` (T145), e as classes do bridge `SWT_AWT` saíram no T143. Pré-visualização: imagem e TIFF em SWT; HTML, e-mail, MSG, chats, prévias com links, áudio e PDF (pdf.js 6.5.438) no `Browser` do SWT (Edge/WebView2 ou WebKitGTK, pré-requisitos do sistema, não redistribuídos), com o conteúdo local por um servidor de loopback em `127.0.0.1` (T128, T133–T136); Office pela janela do LibreOffice embutida pelo UNO, CAD e arquivo referenciado (T095). Texto, Hex e Metadados também em SWT (T129–T131). Mapa: Leaflet 1.9.4 e GoogleMutant 0.15.0 embutidos, no `Browser`, com os tiles pela entrega local `MapTileServer` (T137). Timeline: um `Canvas` SWT próprio (T140, T141). Os `Browser` ficam atrás do proxy morto do T128 (c), que só os hosts do Google Maps contornam, para o modo Google do mapa (T137 (b), exceção datada do FR-011). Sem o grafo neste release (T206, DS-08; volta como plugin opcional). Detalhes: [iped-rcp/CLAUDE.md](iped-rcp/CLAUDE.md) |
| YARA | YARA-X 1.16.0 (`libyara-x-capi` via JNA 5.14, in-process) |
| PDF | Apache PDFBox 2.0.27; IcePDF 7.0.0 (viewer da UI Swing); pdf.js 6.5.438 *legacy build* (viewer da GUI RCP desde a onda 5, T136, decisão DS-01 (a)) |
| SQLite | xerial-sqlite-jdbc 3.51.3.0, libfqlite 1.57.09 (undelete) |
| Office | LibreOffice via UNO bridge (jars UNO 7.2.2; o `tools/libreoffice.zip` do release no Windows, o do sistema no Linux) + NOA-Libre na UI Swing; na GUI RCP, a janela do LibreOffice embutida num `Composite` SWT só pelo UNO, sem NOA (desde a onda 6, T095, decisão DS-02 (a)) |
| Graph | Neo4j 5.26.0 (engine full embarcado **out-of-process via Bolt**, isolado em `lib/neo4j/` pelo módulo `iped-graph-server`; o engine consome só `neo4j-graphdb-api` + `neo4j-java-driver`; sem o envio de estatísticas de uso ao Neo4j desde a T247 da 004 — integração da onda 5, 2026-12-19: `dbms.usage_report.enabled` desligado nos builders do `GraphServer` e do `GraphPostImport` e o `neo4j-udc` fora do `lib/neo4j/`) |
| Web API | Jersey 2.41 + Grizzly + Swagger |
| Storage opcional | MinIO 8.6.0 (sem o `bcprov-jdk18on` que ele puxa), OpenSearch 2.1 |
| Cliente BFAC (upstream) | `iped-bfac`: o cliente HTTP do JDK (`java.net.http`) + Gson 2.13.1 (o Apache HttpClient 5.6.3 está declarado, sem uso); diálogo Swing na UI legada e, desde o T114 (2026-12-20), diálogo e envio próprios em SWT/JFace na GUI RCP, sobre o mesmo cliente |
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
- **Idioma do código**: todo **código novo** (Java, JS, Python, XML, properties) **DEVE** ser comentado e documentado em **inglês** — Javadocs, comentários, mensagens de log, exceções técnicas. Constituição v1.1.0 §"Fluxo de Desenvolvimento" item 2. Javadocs/comentários PT-BR no código legado **podem permanecer**; ao reescrever substancialmente uma região, traduzir o comentário/Javadoc afetado no mesmo PR. Strings visíveis ao usuário final continuam regidas pelo Princípio III (bundles em `iped-app/resources/localization/`, PT-BR + EN). Na GUI RCP, uma chave nova entra já traduzida nos 6 catálogos (EN, PT-BR, de, es, fr e it) e só pode ficar em inglês num idioma em que a UI Swing também não tem o texto (G10, decisão do usuário de 2026-12-22).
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
- **Medições e soak da validação final (T056 e T057)**: em duas cópias descartáveis em `F:`, decididas pelo usuário em 2026-12-22 — no SC-003, uma do caso criado em 2026-12-12 pelo File ▸ New Case do `rel-4` a partir da imagem acima (T214); nas demais, uma do caso de referência. Os originais não são abertos; meça o caso e o espaço livre de `F:` antes de copiar.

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
| UI principal Swing legada (gallery, filtros, bookmarks, timeline) | `iped-app` (até o cut-over T059; a RCP não hospeda nenhuma UI dele desde a onda 5: leve a mudança também à RCP, por porte, ou registre a lacuna na 004) |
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
- **Out-of-process** — `SleuthkitClient`/`SleuthkitServer`, `ForkParser` (parsing externo, `iped.parsers.fork`), `Bootstrap` (UI executa em JVM filha), Neo4j (`Neo4jChildLauncher` → `GraphServer` via Bolt), e na GUI RCP o processamento (`ProcessingLaunchService` → `java -jar iped.jar`), o LibreOffice (`soffice`, pelo UNO) e o CaffViewer (T095).
- **Bridge de UI legada (apagada no T143)** — a GUI RCP hospedava Swing/JavaFX em `SWT_AWT` até a onda 5. Desde a decisão de 2026-11-30 (spec FR-031) o bridge era dívida a remover: os viewers e as views especializadas que ele hospedava foram reescritos em SWT/JFace dentro de `iped-rcp/`, sem tocar `iped-viewers`, `iped-geo` nem as UIs do `iped-app` (FR-028); desde a integração da onda 5 (2026-12-16) nenhuma part monta o bridge nem sobe o JavaFX, e as classes dele saíram no T143 (onda 6, 2026-12-20), com o `javafx.*` do boot delegation do produto.
- **Service Provider Interface (SPI)** — `META-INF/services/...` (Tika detectors, regex validators, graph queries).

## 12. Guia rápido para Agentes de IA

1. **Sempre comece lendo o `CLAUDE.md` do módulo afetado** antes de editar.
2. Use o `Grep` para localizar implementações/consumidores antes de mudar APIs.
3. **GUI RCP**: antes de fazer a UI tocar a engine, leia [iped-rcp/CLAUDE.md](iped-rcp/CLAUDE.md) §4.2. Prefira serviços do `iped.rcp.core` a chamadas diretas nas views, e não traga de volta o singleton `App` legado (nenhuma classe da RCP o usa desde o T143). Pacote de engine novo numa UI bundle = `Export-Package` do `iped.rcp.libs`. **Toolkit**: código novo em `iped.rcp.*` usa só SWT/JFace (FR-031) — nada de `java.awt`/`javax.swing`/`javafx`/`SWT_AWT`, nem classes de UI de `iped.viewers.*` (implementações de viewer), `iped.app.{ui,graph,timelinegraph}` ou da UI do `iped-geo` — tipos legados sem toolkit (ex.: `iped.viewers.api.IFilter`, `AttachmentSearcher`, `MessageSelector`) só como entrada `permitted` da allowlist do T121; classes headless de imagem e valor (`BufferedImage`, `Color`, `ImageIO`, `KeyStroke`) só no pacote-fronteira `iped.rcp.core.awt` (T122). Guardas: a varredura de bytecode no build (T121, desde 2026-11-30; estrita desde o T145) e, desde o T145 (2026-12-20), a JVM da UI com `-Djava.awt.headless=true`, a sonda de runtime `ToolkitProbe` no `@AfterClass` de toda classe SWTBot (nenhuma thread do AWT ou do JavaFX, nenhuma classe de JavaFX carregada, nenhum componente AWT ou Swing inicializado) e o teclado do SWTBot só por eventos SWT ao widget (`MockKeyboardStrategy`; nunca `Display.post` nem `java.awt.Robot`), conferidos pelo `SwtBotToolkitDisciplineTest` — ver [iped-rcp/CLAUDE.md](iped-rcp/CLAUDE.md) §12.1.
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

**Branch `004-rcp-gui-migration`** (revisado em 2026-12-22). Contém as features 003 (Java 21), 001 (YARA) e 004+005 (GUI RCP). Base upstream `7af4f001a` desde o merge de 2026-11-29 (antes `ff8a22d31`, de 2026-05-20), que deixou o branch **0 commits atrás** do `master` local daquela data. Aqui fica só o resumo. O que cada tarefa fez e o que falta nela está no [tasks.md](specs/004-rcp-gui-migration/tasks.md) da 004; as linhas de paridade e as divergências (DV), no [parity-inventory.md](specs/004-rcp-gui-migration/parity-inventory.md); as lacunas conhecidas, no [iped-rcp/CLAUDE.md](iped-rcp/CLAUDE.md) §4.3.

- **GUI RCP só com SWT/JFace (FR-031, decisão do usuário de 2026-11-30)**: nada de AWT, Swing ou JavaFX no código da RCP. O desenho está na research (R4, R15–R17), e as tarefas são T121–T146 e T206–T209. O código está pronto desde a onda 6, salvo o T279 (o raster de um PDF no modo degradado sobe a thread `AWT-Windows`); faltam pernas de teste.
- **Decisões do usuário em vigor** (texto completo no `tasks.md`, "Decisões pendentes do usuário", e nas Clarifications da spec):
  - 2026-12-05: a T165 (espera sem fim do `SleuthkitClient.start`) ficou para outro momento, e foi aprovada em 2026-12-22 (abaixo).
  - 2026-12-08, viewers: PDF pelo pdf.js (DS-01 (a)); Office pela janela do LibreOffice embutida pelo UNO, com o `IPED-SearchApp.sh` no XWayland numa sessão Wayland (DS-02 (a)); WebView2 e WebKitGTK como pré-requisitos do sistema, sem redistribuição (DS-03 (a)); conteúdo local por servidor de loopback (DS-04 (a)); menu padrão e DevTools do motor nos viewers de evidência (DS-05 (b)), que podem ir à rede quando o usuário os aciona, limitação conhecida (DS-05 (rede), (i)); o conteúdo do `Browser` não é chrome (INT-8 (a)); Hex em `~/.iped/hexviewer.properties` (DS-09 (a)); metadados em tabelas JFace (DS-10 (b)).
  - 2026-12-08, mapa e timeline: mapa com o Leaflet embutido, os defeitos legados corrigidos, os satélites sem inversão no tema escuro e a limpeza opcional dos dados do `Browser` (DS-06); timeline com as correções de tempo e sem cache persistido (DS-07), com o limite de 110% da UI Swing na primeira abertura sem cache (A6), e o `iped-app` sem o que o fork mudou só para o bridge (DS-07(h), feito em 2026-12-22).
  - 2026-12-08, grafo: fora da GUI RCP deste release, pela licença do Neo4j, para voltar como plugin opcional com o Draw2D (DS-08, PRJ-1 (b)). O processamento com o grafo fica como está, a cargo da feature 010, e até ela o jar da API do Neo4j fica dormente no wrapper; o `tools/graphviz` sai do release no cut-over (T059).
  - 2026-12-08, casos movidos, licenças e wrapper: contêiner e imagem do Sleuthkit movidos perguntados na abertura e gravados no caso, como no legado (DS-11 (b), CI-09 (a), DV-109, DV-110); lacunas de licença anteriores ao merge fora, com o ícone de telefone do grafo (DS-12 (b), T159); classes Swing do engine dormentes no wrapper (INT-9 (a)) e o `iped-app` fora dele (PRJ-2 (a)).
  - 2026-12-09: as correções do processamento T210–T213, exceções ao FR-028, e o teste de bancada de controle T214.
  - 2026-12-12: o cliente BFAC portado para SWT/JFace sem mudar o `iped-bfac` (T114, opção (a′)); autorizados os pacotes das pernas Linux no WSL desta máquina.
  - 2026-12-13: nenhuma perna Linux até o lado Windows do porte terminar; depois, uma fase Linux num host Linux real (T154), sem o WSL. A T242, exceção ao FR-028: um `locale` da JVM sem país não derruba mais a configuração do engine. O `iped.neo4j.lib.dir` fica como gancho de teste (T206).
  - 2026-12-14: os `Browser` atrás de um proxy morto (T128 (c)); o envio de estatísticas de uso do Neo4j desligado no `iped-graph-server` (T247). 2026-12-16: só os hosts do Google Maps passam desse proxy, exceção datada do FR-011 (T137 (b)).
  - 2026-12-22, a GUI RCP: abrir outro caso relança a UI num processo novo (T120 (a)), e ela abre no idioma do caso (T215 (a)); a área de workspace é por caso e, com o mesmo caso aberto duas vezes, por instância (DV-12 e U1 (i), T203); o Ctrl+C copia as linhas destacadas (DV-13, T184); "salvar/carregar layout" e "mudar disposição" não são portados (DV-22); splash SWT (T104); Ctrl+Q desfoca, Ctrl+W deixa em cinza e o File ▸ Exit fica sem atalho próprio (T105); o `ResultSetViewersConf.xml` mostra ou esconde o mapa e a linha do tempo (T111 (a′)); o log da UI na pasta do caso (C5, T149); os rótulos do JFace e do e4 pelo Eclipse Babel (G8 (a), T155) e a regra das chaves novas (G10, §4); as páginas de evidência só abrem ou marcam com um clique ou uma tecla (T252 (a)); um aviso antes de carregar um documento Office com endereço de rede (T274 (a)); três correções no menu de valores de uma célula (T216 (a)); o FR-031 vale para o processo da UI, e as janelas de outras JVMs ficam fora (INT-7 (a), PG-16); mantidas a DV-101, a DV-118 e a pasta temporária das JVMs filhas da UI.
  - 2026-12-22, módulos do upstream (exceções ao FR-028, sem mudar o formato dos casos): PDFBox como biblioteca padrão da conversão de PDF em imagem do OCR, com o IcePDF como opção (T205); no engine, T165, T167, T179–T181, T217, T238, T249, T275, T276, T284 e T285; no `iped-api` e no `iped-utils`, T318 (a UI numa pasta com espaço ou colchete); na partida do processamento, T166 e T178; nos catálogos, T182, T218, T251, T273, T286 e T319. Recusadas, fechadas sem código: T219, T236, T237, T248 e T250.
  - 2026-12-22, a validação final: medições e soak em duas cópias descartáveis (A1, T057, §5); contagens de baseline pelo caminho do engine (I2, T097); as escritas que a UI Swing também faz ao abrir um caso nomeadas no FR-004 (I1); 20 reinícios, contraste de 4,5:1 e escalas de 100/150/200% (A6); o re-baseline de 2026-11-29 aprovado, o último antes do cut-over (T090, I7); macOS aarch64 sem meta de paridade (I9); a imagem raw dividida do harness como evidência do T209; e cada divergência do §18 aprovada pelo usuário, sem dispensar um MUST (A2): a tabela das 113 foi aprovada na mesma data, 23 delas na forma corrigida, a fazer na onda 7, e o complemento vem no T058.
- **Merge do upstream de 2026-11-29** (`250918a74`), o que muda para quem trabalha aqui: o Tika global exige o `TikaInitializer` (#2550; a RCP o chama no `CaseSessionService`); um caso sem `previews.mv.db` tem o repositório de previews vazio (#3071; a RCP o reabre quando o banco aparece); o `mvn-repo` é o registry de pacotes do GitLab (#3047), e o JRE 21 do fork vem do `mvn-repo-raw`; entraram o Sleuthkit 4.15.0.p3, o módulo `iped-bfac`, o log4j 2.26.1, o sqlite-jdbc 3.51.3.0 e o libfqlite 1.57.09 (antlr 4.13.2, a mesma do Neo4j 5). ⚠️ Abrir na RCP, ou em qualquer UI do release, um caso processado com o TSK 4.12 atualiza no lugar o schema do `sleuth.db` dele (9.3 → 9.6).
- **GUI RCP (004 e 005), por onda**. Cada onda termina com auditoria, um release `-P rcp`, os smokes dele no Windows e a suíte completa (testes de paridade + SWTBot, nos números abaixo); as notas das tarefas dizem o que ela fechou, abriu e deixou para depois.
  - Antes das ondas: shell, parts, viewers bridgeados e release da 004 (T001–T089), e a 005 inteira (File ▸ New/Open/Recent Cases, wizard que lança `java -jar iped.jar`, editor de perfis; 36/36 desde 2026-11-29).
  - Onda 1 (2026-11-30 a 2026-12-05; `rel-1b`): guarda de toolkit por varredura de bytecode (T121), SPI e pipeline SWT dos viewers (T126), janela de progresso no release (T098).
  - Onda 2 (2026-12-05/06, `w2/int`; `rel-2`): Texto, Ocorrências, imagem e Hex em SWT (T129, T132, T130), busca por imagem ou face externa (T107), ordenação mantida (T164).
  - Onda 3 (2026-12-06/07, `w3/main`; `rel-3`, 597 + 159): seleção, menus, bookmarks, facetas e exportações como no legado (T151–T153, T168–T177).
  - Onda 4 (2026-12-08/12, `w4/main`; `rel-4`, 766 + 204): tabela, filtros, galeria e relatório (T183, T185–T200) e as correções do processamento (T210–T213), com o teste de bancada aprovado com diferenças conhecidas contra a 4.3.1 (T214).
  - Onda 5 (2026-12-12/19, `w5/main`; `rel-5`, 1.140 + 333): viewers web, mapa e timeline em SWT (T133–T137, T140, T141); nenhuma part monta mais o bridge `SWT_AWT` nem sobe o JavaFX.
  - Onda 6 (2026-12-19/22, `w6/main`; `rel-6`, 1.289 + 426): Office, CAD e arquivos referenciados (T095), bridge apagado (T143), wrapper sem o `iped-app` (T144), JVM da UI headless com sonda de toolkit (T145), cliente BFAC (T114), imagem do Sleuthkit movida (T209), pasta temporária própria da UI (T229), timeline dividida por bookmark (T100), guarda de licenças (T161).
- **003 (Java 21)**: toolchain Java 21, FST removido, Neo4j 5 out-of-process via Bolt (`iped-graph-server`), `MIN/MAX_JAVA_VER = 21`.
- **Trabalho aberto da 004**: 158 de 330 tarefas (172 concluídas).
  - No código, à espera de pernas de teste: a fase Linux (T154) e a inspeção manual do T058, com a lista por tema na linha dele. As pernas Windows que se fazem por programa rodaram nos smokes do `rel-6`, em 2026-12-22. As superadas T093, T099, T113, T117, T138 e T139 fecham com as tarefas que as absorvem.
  - Código por fazer, na onda 7: T271 e T277–T283 (triagem e build da onda 6); T287–T328, dos desenhos da onda 7, da varredura de paridade com a UI Swing e dos smokes do `rel-6` — os mais graves: o Novo Caso e o relatório falham com a UI da mesma instalação aberta (T317), e a UI não abre caso nenhum de uma pasta com espaço ou colchete (T318) —; o que as decisões de 2026-12-22 liberaram — T104, T105, T111, T120, T149, T155, T184 e T203 (o T157 fecha com o T155 e a T215) — e as correções aprovadas — T165–T167, T178–T182, T215–T218, T249, T251, T252, T273–T276 e T284–T286, do gate T058, e T205 e T238, do T059 —; na fase Linux, T244–T246 e T265.
  - Uma proposta pendente, a T329 (um apóstrofo no nome da pasta, no `iped-engine` e no `iped-parsers`); das 26 anteriores, o usuário aprovou 21 e recusou 5 em 2026-12-22. Mais duas linhas esperam o usuário: a área de configuração que o Equinox grava dentro do caso (FR-004), da auditoria do registro dessas decisões, e quatro ajustes pequenos dos desenhos da onda 7 (T178, T205, T319 e T322).
  - Depois: a passada de re-evidência do inventário (T146), os gates T055–T058 (no T058 o usuário aprova também as divergências do §18 do inventário que ainda esperam), o **cut-over T059** e T060, T061, T101 e T103.
  - As listas: as subseções da Phase 9 e a tabela "Decisões pendentes do usuário" do `tasks.md` (restam a "Faces (T173/T174)", que pede um caso com faces do usuário, a "T101/T103", a "T059", a "T329", a "FR-004 (configuração do Equinox)", a "T178, T205, T319 e T322", a "§18" e a linha do Log de re-baseline da integração da onda 6).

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
