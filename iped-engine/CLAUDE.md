# Módulo `iped-engine`

> **Coração do IPED.** Orquestra todo o ciclo de processamento: leitura de evidências (imagens forenses, pastas, casos UFED/IPED), pipeline paralelo de tarefas, indexação Lucene, busca, geração de relatórios, API Web e graph analytics.

> Mudanças em `Manager`, `Worker`, `ProcessingQueues`, `IndexWriter` ou nas configs base têm impacto em **tudo**. Trate este módulo com cuidado redobrado.

## 1. Propósito

- **Ingestão**: ler imagens forenses (Sleuthkit), casos IPED, relatórios UFED, AD1 e pastas comuns.
- **Pipeline paralelo**: workers consumindo filas prioritárias com uma cadeia configurável de `AbstractTask`s.
- **Análises**: hashing, signature/MIME, parsing (Tika), carving, OCR, regex, NER, detecção de idioma, similaridade de imagens, reconhecimento facial, DIE (CSAM), PhotoDNA, transcrição de áudio.
- **Indexação Lucene 9.2.0** com `AppAnalyzer` customizado e suporte multi-source.
- **Busca**: `IPEDSearcher`, `IItemSearcher`, `LuceneSearchResult`.
- **Sleuthkit out-of-process**: `SleuthkitClient` + JVMs filhas `SleuthkitServer` (Java, libtsk via JNI) isolam crashes nativos (§8).
- **Relatórios**: HTML, CSV, casos portáteis, bookmarks.
- **Web API**: REST/Swagger (Jersey + Grizzly) para busca remota de casos.
- **Graph**: análise de relacionamentos em Neo4j 5 (chamadas, e-mails, mensagens, redes wireless). O banco roda **out-of-process** (JVM filha do módulo [`iped-graph-server`](../iped-graph-server/CLAUDE.md)) e é acessado via Bolt (§23).
- **Extensibilidade**: scripts JavaScript (Nashorn) e Python (Jep) para tarefas customizadas.

Versão: `4.4.0-SNAPSHOT`. Java 21+. Lucene 9.2.0, Tika 2.4.0, Sleuthkit 4.15.0.p3.

## 2. Estrutura de pacotes

```
iped/engine/
├── (raiz)        # CmdLineArgs (interface dos args de CLI; impl. CmdLineArgsImpl em iped-app), Version
├── core/         # Manager, Worker, ProcessingQueues, Statistics, EvidenceStatus, QueuesProcessingOrder
├── task/         # AbstractTask + ~50 classes de task (HashTask, ParsingTask, ...), TaskInstaller, ScriptTask/PythonTask
│   ├── carver/   # BaseCarveTask, CarverTask, KnownMetCarveTask, LedCarveTask, CarverTaskConfig, XMLCarverConfiguration
│   ├── die/      # DIETask + RandomForestPredictor (nudity detection)
│   ├── index/    # IndexTask, IndexItem, ElasticSearchIndexTask
│   ├── jumplist/ # JumpListTask + AppIDCalculator
│   ├── regex/    # RegexTask + ~30 validadores (CPF, CNPJ, cartões, crypto, ...)
│   ├── similarity/  # ImageSimilarityTask, ImageSimilarity
│   ├── transcript/  # AudioTranscriptTask + implementações Vosk/Microsoft/Google/Whisper/Wav2Vec2/remota
│   ├── video/    # VideoThumbTask, VideoThumbsMaker
│   └── yara/     # YaraScanTask, YaraEngine (JNA), YaraScanner, YaraInstallPaths, ... (§22)
├── config/       # ConfigurationManager, Configuration + ~40 Configurables (IndexTaskConfig, YaraConfig, ...)
├── data/         # Item, IPEDSource, IPEDMultiSource, CaseData, BitmapBookmarks, Category, DataSource
├── datasource/   # ItemProducer, SleuthkitReader, IPEDReader, FolderTreeReader, UfedXmlReader, AD1DataSourceReader
├── sleuthkit/    # SleuthkitClient (pool de JVMs SleuthkitServer), SleuthkitServer, SleuthkitInputStreamFactory
├── lucene/       # ConfiguredFSDirectory, CustomIndexDeletionPolicy; analysis/ (AppAnalyzer, StandardASCIIAnalyzer)
├── search/       # IPEDSearcher, ItemSearcher, LuceneSearchResult, QueryBuilder, SimilarImagesSearch
├── io/           # ParsingReader, MetadataInputStreamFactory, FragmentingReader, UFDRInputStreamFactory
├── graph/        # GraphTask, GraphFileWriter, GraphGenerator/GraphImportRunner, GraphServiceImpl (cliente Bolt),
│                 #   Neo4jChildLauncher, Bolt* (snapshots graphdb-api), links/ (SearchLinksQuery SPI) — §23
├── webapi/       # Jersey REST: Root, Sources, Docs, Content, Text, Thumbnail, Search, Bookmarks, Categories, Selection
├── preview/      # PreviewRepositoryManager, PreviewRepository (previews em H2 `previews.mv.db`)
├── localization/ # Messages, CategoryLocalization
├── hashdb/       # HashDBTool (CLI: import NSRL/ProjectVic/CSV), HashDB, HashDBDataSource (SQLite), PhotoDna*
├── tika/         # HtmlEncodingDetector, Icu4jEncodingDetector, SyncMetadata, EmptyEmbeddedDocumentExtractor
└── util/         # Util, UIPropertyListenerProvider, ...
```

Resources em `iped-engine/src/main/resources/`:
- `iped/engine/graph/links/*.cypher` — templates Cypher para análise de comunicação.
- `swift/*.csv` — códigos SWIFT.
- `META-INF/services/`:
  - `iped.engine.task.regex.RegexValidatorService` — plugins de validadores.
  - `iped.engine.graph.links.SearchLinksQuery` — plugins de queries de graph.
  - `org.apache.tika.detect.EncodingDetector` — `HtmlEncodingDetector`, `UniversalEncodingDetector` (Tika), `Icu4jEncodingDetector`.

## 3. Conceitos centrais

### Manager
Orquestrador único do caso. [`iped/engine/core/Manager.java`](src/main/java/iped/engine/core/Manager.java).
- Entrada: `process()`. Cria `IndexWriter` (Lucene) compartilhado entre workers.
- `initWorkers()` lança N `Worker`s — N = `LocalConfig.getNumThreads()` (`numThreads` no `LocalConfig.txt`; default = nº de processadores). Cada worker instala sua cadeia via `TaskInstaller`.
- Lança o `counter` (`ItemProducer` em modo `listOnly`: só conta) e o `producer` (efetivamente enfileira).
- Loop `monitorProcessing()`: reporta progresso, checa exceções, troca de fila de prioridade e dispara commits periódicos (em thread separada).
- Pós-processamento (após `finishProcessing()`): `filterKeywords()`, `removeEmptyTreeNodes()`, `ExportFileTask.deleteIgnoredItemData`, `P2PBookmarker`, `updateImagePaths()`, `shutDownSleuthkitServers()`, estatísticas.
- `prepareOutputFolder()` monta o caso **autocontido** em `<caso>/iped/`: copia `lib/` (inclusive `lib/neo4j/`, §23), `scripts/`, `jre/`, `localization/`, `tools/` (menos `mplayer`), `help/`, `htmlreport/`, `conf/` + profile; e, se o release tiver `ui/` (build `-P rcp`), copia a GUI RCP para `<caso>/iped/ui` (feature 004, T053 — commit 88b35c422). Fora do Windows, dá o bit de execução, para todos, ao `<caso>/iped/ui/iped-ui` logo depois da cópia do `ui/` e, num bloco do fork depois da cópia do `bin/` (do upstream, inalterada), ao `<caso>/IPED-SearchApp.sh`, se existir: o `IOUtil.copyDirectory` grava cada arquivo por fluxo, e as cópias saíam `644` (T240, `Manager.setExecutableOutsideWindows`; uma falha, como numa mídia que não aceita o bit, vira só WARN e o processamento segue; no Windows nada muda).

### Worker
Thread. [`iped/engine/core/Worker.java`](src/main/java/iped/engine/core/Worker.java). Estados `RUNNING`, `PAUSING`, `PAUSED`.
- Pop de item em `manager.getProcessingQueues().pollFromCurrentQueue()`.
- Executa a cadeia: `firstTask.processAndSendToNextTask(item)` → `process(item)` (só se `isEnabled()` e o item não estiver ignorado, salvo `processIgnoredItem()`) → `sendToNextTask(item)` → próxima task.
- Subitens (zip extraído, arquivo recuperado por carving) chamam `worker.processNewItem(item)` → enfileirados no topo se a fila está pequena (< 100 × nº de workers), senão processados na hora pelo próprio worker (`ProcessTime.AUTO`; há também `NOW`/`LATER`).
- Cada worker tem **instâncias próprias** de cada `AbstractTask` (evita sincronização).
- Excepção → propagada ao Manager, que aborta processamento.

### ProcessingQueues
[`iped/engine/core/ProcessingQueues.java`](src/main/java/iped/engine/core/ProcessingQueues.java). Uma fila por **prioridade de MIME** (`QueuesProcessingOrder`): prioridade 0 (default) é processada primeiro, depois 1, 2, 3… — tipos que dependem de outros (imagens E01/raw embarcadas, WAL SQLite, LNK, bancos Telegram/Skype, P2P…). Dois `TreeMap<Integer, …>`: `queuesTop` (`LinkedList` — itens priorizados no topo, ou FIFO) e `queuesRest` (`ArrayList` — sorteio via `SplittableRandom` quando `randomOrder=true`, #2541, para espalhar itens similares entre workers). `maxQueueSize` em `conf/ProcessingPriorityConfig.txt` (`auto` = heap/64 KB, mín. 1024); inserir na fila 0 cheia bloqueia (polling de 1 s).

### AbstractTask
[`iped/engine/task/AbstractTask.java`](src/main/java/iped/engine/task/AbstractTask.java). Base de toda tarefa do pipeline:
```java
public abstract class AbstractTask {
    protected Worker worker;
    protected Statistics stats;
    protected File output;          // <caso>/iped
    protected CaseData caseData;
    protected AbstractTask nextTask;

    public abstract List<Configurable<?>> getConfigurables();
    public abstract void init(ConfigurationManager configurationManager) throws Exception;
    abstract protected void process(IItem evidence) throws Exception;
    abstract public void finish() throws Exception;
    public boolean isEnabled() { return true; }
    public final void processAndSendToNextTask(IItem evidence) throws Exception { ... } // chamado pelo Worker
}
```

### TaskInstaller
[`iped/engine/task/TaskInstaller.java`](src/main/java/iped/engine/task/TaskInstaller.java). `installProcessingTasks(worker)` pede a `TaskInstallerConfig.getNewTaskInstances()`, que lê `conf/TaskInstaller.xml` e instancia as tasks via reflexão (construtor sem argumentos); entradas `script=` viram `PythonTask` (`.py`) ou `ScriptTask` (JS), com o arquivo procurado em `<profile>/scripts/tasks/` e depois em `<appRoot>/scripts/tasks/`. O encadeamento (`setNextTask`) é feito pelo `Worker`. Suporta:
```xml
<tasks>
  <task class="iped.engine.task.SignatureTask"/>
  <task script="MyTask.js"/>   <!-- relativo a scripts/tasks/ -->
  <task script="MyTask.py"/>
</tasks>
```

## 4. Pipeline padrão (ordem importa)

Ordem de `iped-app/resources/config/conf/TaskInstaller.xml` (fonte da verdade):

| # | Task | O que faz |
|---|---|---|
| 1 | `SkipCommitedTask` | Em `--continue`, ignora itens já commitados (containers com subitens perdidos são reprocessados). Em `--yara-only` só marca `IS_COMMITTED` (§22). |
| 2 | `IgnoreHardLinkTask` | Ignora hardlinks duplicados. |
| 3 | `TempFileTask` | Gera arquivo temporário do item antes do processamento (evita descompactar E01 várias vezes via libewf). Só ativa com temp em SSD (`indexTempOnSSD`) e fora de `fastmode`/`triage`. |
| 4 | `HashTask` | MD5, SHA-1/256/512, Edonkey (paralelo). |
| 5 | `SignatureTask` | Detecta MIME via Tika `Detector`, define `MediaType`. |
| 6 | `SetTypeTask` | Define o tipo (extensão correta) a partir do MIME. |
| 7 | `SetCategoryTask` + script `RefineCategoryTask.js` | Atribui e refina categorias. |
| 8 | `HashDBLookupTask` | Consulta a base de hashes (NSRL/ProjectVic/...); pode ignorar itens "known". Tasks que ignoram itens ficam **após** `SetCategoryTask` (categoria entra no CSV). |
| 9 | `DuplicateTask` | Ignora duplicados (`ignoreDuplicates`). |
| 10 | `AudioTranscriptTask` (Vosk/Whisper/Wav2Vec2/Google/Microsoft/remota) | Transcrição de áudio. |
| 11 | `VideoThumbTask` (`task.video`) | Thumbnails de vídeo (antes do parsing — issue #100). |
| 12 | `ParsingTask` | Extração de texto/metadata via Tika; expande containers (subitens). |
| 13 | `QRCodeTask`, `RegexTask`, `LanguageDetectTask`, `NamedEntityTask` | QR code; CPF/CNPJ/cartões/cripto/... (validators plugáveis); idioma; NER (Stanford NLP). |
| 14 | `ExportFileTask` | Extrai subitens de containers para o storage do caso (`storage/storage-*.db`, SQLite) e exporta itens (extração automática / seleção). |
| 15 | `EmbeddedDiskProcessTask`, `MakePreviewTask`, `JumpListTask` | Imagens de disco embarcadas; previews (H2); jump lists. |
| 16 | `DocThumbTask`, `ImageThumbTask` | Thumbnails de documentos e imagens. |
| 17 | `DIETask`, `ImageSimilarityTask`, `PhotoDNATask`, `PhotoDNALookup`, `RemoteImageClassifierTask` | Nudez (DIE), similaridade, PhotoDNA (cálculo + lookup local), classificador remoto. |
| 18 | scripts `NSFWNudityDetectTask.py`, `FaceRecognitionTask.py`, `AgeEstimationTask.py`, `SearchHardwareWallets.py`, `CSAMDetectorTask.py` | Tasks Python (Jep). |
| 19 | `LedCarveTask`, `CarverTask`, `KnownMetCarveTask` | Carving — **antes** do `IndexTask` (seta `hasChildren` no pai). |
| 20 | `YaraScanTask` | Aplica regras YARA-X (via `libyara-x-capi` em `tools/yara-x/`) ao conteúdo binário. Roda **após carving** para ver subitems carved e **antes do `IndexTask`** para que `yara:tag` e `yara:match:<rule_id>` entrem no documento Lucene. Ver §22. |
| 21 | `FragmentLargeBinaryTask`, `EntropyTask` | Fragmenta binários grandes (indexados por strings); entropia (`entropyTest`). |
| 22 | `MinIOTask`, `ElasticSearchIndexTask` | (opcionais) upload para MinIO; indexação paralela no OpenSearch/ES. |
| 23 | **`IndexTask`** | Cria `Document` Lucene e adiciona ao `IndexWriter`. |
| 24 | `GraphTask` (`iped.engine.graph`) | Grava os CSVs do grafo por item; no `finish()` gera o banco Neo4j out-of-process (§23). |
| 25 | `ExportCSVTask`, `HTMLReportTask` | Relatórios finais. |

- `ScriptTask`/`PythonTask` não aparecem no XML: são os wrappers criados para cada `<task script="...">`.
- `P2PBookmarker` **não** é task: o `Manager` o chama no pós-processamento.
- Dos profiles, só `triage` tem `TaskInstaller.xml` próprio (`profiles/triage/conf/`): acrescenta `IgnoreFilesByPathTask.js` e **não** instala `RemoteImageClassifierTask`, `AgeEstimationTask.py`, `SearchHardwareWallets.py`, `CSAMDetectorTask.py` nem `YaraScanTask`.

## 5. Sistema de Configuração

### `ConfigurationManager`
Singleton (`ConfigurationManager.createInstance(dir)` / `get()`). Guarda os `Configurable<?>` registrados (`addObject`) e os carrega via `IConfigurationDirectory.lookUpResource(configurable)` → `configurable.processConfigs(paths)`. `Configuration.loadConfigurables()` monta o `ConfigurationDirectory` (profile default `appRoot` + `-profile` escolhido ou o profile do caso), registra os configs base, depois os `getConfigurables()` de **cada task** do `TaskInstaller.xml`, e chama `loadConfigs()` (carga eager no startup; `loadConfig(c)` é idempotente). Busca: `findObject(Class)`, `getTaskConfigurable(fileName)`, `getEnableTaskProperty(name)`.

### Hierarquia base
```
Configurable<T> (iped-api)
├─ AbstractPropertiesConfigurable        (Configurable<UTF8Properties>: LocalConfig, FileSystemConfig, OCRConfig, EnableTaskProperty, ...)
└─ AbstractTaskConfig<T>                 (+ EnabledInterface: enable property no IPEDConfig.txt + arquivo próprio)
   └─ AbstractTaskPropertiesConfig       (AbstractTaskConfig<UTF8Properties>: HashTaskConfig, IndexTaskConfig, YaraConfig, ...)
```
`TaskInstallerConfig`, `ParsersConfig` e `ExternalParsersConfig` implementam `Configurable<String>` direto.

### Padrão por Task
```java
// em iped.engine.config: processProperties(...) é package-private
public class MyTaskConfig extends AbstractTaskPropertiesConfig {
    @Override public String getTaskEnableProperty() { return "enableMyTask"; }       // chave no IPEDConfig.txt
    @Override public String getTaskConfigFileName() { return "MyTaskConfig.txt"; }   // em conf/
    @Override void processProperties(UTF8Properties props) { /* parse */ }
}
```
Fora de `iped.engine.config`, estenda `AbstractTaskConfig<T>` (implementando `processTaskConfig`, `getConfiguration`, `setConfiguration` — ex.: `GraphTaskConfig`, `CarverTaskConfig`) ou use o genérico `DefaultTaskPropertiesConfig(enableProp, configFile)` (como os scripts Python). Task só com flag liga/desliga registra `new EnableTaskProperty("enableX")` (ex.: `DIETask`, `QRCodeTask`).

### Configurações relevantes (~40 Configurables concretos; 48 arquivos em `iped/engine/config/`)
- **Pipeline/Engine**: `Configuration` (não é Configurable: `appRoot`, `configPath`, `loadConfigurables`), `LocalConfig`, `AnalysisConfig`, `ProcessingPriorityConfig`, `TaskInstallerConfig`, `PluginConfig`.
- **Pasta temporária da execução** (`LocalConfig`, T213): o `processProperties` decide a pasta no primeiro `LocalConfig.txt` processado (o da raiz; um de perfil não a move): `iped-temp<n>` sob o `indexTemp` ou, com `indexTemp = default` ou sem como criá-lo, sob a pasta temporária de base (`java.io.basetmpdir`, gravado na primeira vez com o `java.io.tmpdir` da JVM); aponta o `java.io.tmpdir` para ela e, com o índice em SSD, põe o índice em `<pasta>/index`. Desde o JDK 17 o `File.createTempFile` e o `Files.createTempFile` usam o `java.io.tmpdir` da subida da JVM e não veem essa troca (research R18 da 004), então a JVM de processamento recebe a pasta já na linha de comando: o `Bootstrap` do `iped-app` a cria (`readIndexTemp` + `createRunTempFolder`) e passa `-Djava.io.tmpdir=<pasta>`, `-Djava.io.basetmpdir=<base>` e `-Diped.runTempDir=indexTemp|base` (`SYS_PROP_RUN_TEMP_DIR`), e o `LocalConfig`, avisado por essa propriedade, adota a pasta sem criar outra ([iped-app/CLAUDE.md](../iped-app/CLAUDE.md) §3.1) — só uma pasta com o nome que o `createRunTempFolder` dá (`iped-temp<n>`): o `Manager` apaga a pasta da execução no fim e o `Bootstrap` limpa a que a JVM filha informa, então, com a propriedade herdada por engano e outro `java.io.tmpdir` (a pasta temporária do sistema, por exemplo), o `LocalConfig` não adota essa pasta e cria outra, como antes. Sem ela (UI de análise, Web API, testes, `SleuthkitServer`), como antes. O `Manager` apaga a pasta no fim e o `Bootstrap` a limpa na saída (menos uma subpasta `index`). `getBaseTempDir()` dá a pasta de base (o `java.io.basetmpdir`, ou o `java.io.tmpdir` sem ele): o log sem `<raiz>/log` gravável, os arquivos do splash, os bookmarks temporários, a cópia do `sleuth.db`. As JVMs que o processamento lança recebem o `java.io.tmpdir` dele (§15). Coberto pelo `LocalConfigTest`.
- **I/O & Sleuthkit**: `FileSystemConfig` (`numImageReaders`, `robustImageReading`, `addUnallocated`, ...).
- **Tasks**: `HashTaskConfig`, `IndexTaskConfig`, `ParsingTaskConfig`, `SignatureConfig`, `CategoryConfig`, `CategoryToExpandConfig`, `OCRConfig`, `RegexTaskConfig`, `AudioTranscriptConfig`, `ImageThumbTaskConfig`, `VideoThumbsConfig`, `DocThumbTaskConfig`, `MakePreviewConfig`, `HtmlReportTaskConfig`, `PhotoDNAConfig`, `PhotoDNALookupConfig`, `MinIOConfig`, `ElasticSearchTaskConfig`, `HashDBLookupConfig`, `TempFileTaskConfig`, `SplitLargeBinaryConfig`, `ExportByCategoriesConfig`, `ExportByKeywordsConfig`, `YaraConfig`; fora de `config/`: `CarverTaskConfig` (`task.carver`), `AppIDsConfig` (`task.jumplist`), `GraphTaskConfig` (`graph`).
- **UI**: `LocaleConfig`, `SplashScreenConfig`, `BFACClientConfig` (`conf/BFACConfig.txt`: `enableBFACClient`, default `true`, `baseUrl`, `maxConcurrentUploads`; lido pelo menu da UI Swing e pelo módulo [`iped-bfac`](../iped-bfac/CLAUDE.md)).
- **AI**: `AIFiltersConfig`, `RemoteImageClassifierConfig`, `NamedEntityTaskConfig` (`NamedEntityRecognitionConfig.txt`). `FaceRecognitionConfig`/`AgeEstimationConfig` só guardam a constante `enableParam`; os `.txt` de face/idade/CSAM são lidos pelos scripts Python.

Arquivos físicos vivem em `iped-app/resources/config/conf/` e `profiles/{forensic,pedo,triage,fastmode,blind}/conf/`.

## 6. Modelo de Caso

| Classe | Responsabilidade |
|---|---|
| [`Item`](src/main/java/iped/engine/data/Item.java) | Implementa `IItem`. Metadados, hashes, categorias, bookmarks, atributos extras. Lazy I/O via `ISeekableInputStreamFactory`. |
| [`IPEDSource`](src/main/java/iped/engine/data/IPEDSource.java) | Implementa `IIPEDSource`. `IndexReader`, `IndexSearcher`, mapeia id ↔ lucene-doc, bookmarks, categoria. Diretório: `{caseDir}/iped/{index,data,lib}`. |
| `IPEDMultiSource` | Agregação multi-caso. |
| `CaseData` | Estado global mutável compartilhado entre tasks (map `objectMap`, via `getCaseObject`/`putCaseObject`), flags (`containsReport`, `ipedReport`), contadores (`discoveredVolume`, `discoveredEvidences`). Serializa para GZIP. |
| `BitmapBookmarks` | Implementação ativa (`IPEDSource`, `IPEDReader`): `RoaringBitmap` por marcador + `TreeMap`s de nomes, comentários, atalhos e cores. O legado `Bookmarks` (`ArrayList<byte[]>`) só é usado para ler estados antigos (e pelas constantes `EXT`/`STATEFILENAME`). |
| `MultiBitmapBookmarks` | Multi-caso (`MultiBookmarks` legado não é mais instanciado). |
| `Category` | Árvore (parent/children/cor) com filtragem hierárquica. |
| `DataSource` | Caminho/nome/timezone da fonte. |

## 7. Data Sources

`iped/engine/datasource/`:
- `SleuthkitReader` — E01/Ex01, DD/raw (`.000`/`.001`/`.dd`), AFF, VHD/VHDX, VMDK, ISO 9660, L01/Lx01 (Logical Evidence), disco físico, `sleuth.db`. Cria `SleuthkitCase` (SQLite, via `SleuthkitJNI`), itera o filesystem (NTFS, FAT, ext, HFS+, UFS). Configura `SleuthkitInputStreamFactory` para lazy stream.
- `IPEDReader` — carrega outro caso IPED a partir de um arquivo de marcadores `.iped` (index + thumbs + bookmarks).
- `FolderTreeReader` — pastas via `Files.walkFileTree` (NIO), respeita `skipFolderRegex` (`FileSystemConfig`). Fallback: é o último da lista.
- `UfedXmlReader` — relatórios Cellebrite (`.ufdr` ou pasta com o XML).
- `AD1DataSourceReader` — AccessData AD1 (em `ad1/AD1Extractor.java`).
- `ItemProducer` — `Thread` usada como counter (`listOnly=true`) e producer; instancia os readers de uma lista fixa em `installDataSourceReaders()` e usa o primeiro cujo `isSupported(File)` for `true`.

Imagens embutidas dentro de imagens (recursão) são abertas por `EmbeddedDiskProcessTask` + `SleuthkitReader`.

## 8. Sleuthkit out-of-process

**Por quê**: libtsk em JNI tem risco de leak/crash/freeze. Solução: com `robustImageReading = true` (valor do `conf/FileSystemConfig.txt` padrão; nenhum profile muda), a leitura de conteúdo sai do processo — `SleuthkitClient` mantém um pool de **JVMs filhas** rodando `SleuthkitServer` (classe Java deste pacote, que usa a libtsk via JNI), comunicando por arquivo memory-mapped (`<indexerTemp>/pipe-<id>`, 10 MB) + stdin/stdout do filho. Server que não responde ao ping ou estoura o timeout é reiniciado; também há reinício preventivo (contra leaks) depois de `MAX_STREAMS` (10000) streams abertos, quando nenhum está em uso. Com `robustImageReading = false`, a leitura é in-process (`SleuthkitInputStream`).

Componentes em `iped/engine/sleuthkit/`:
- `SleuthkitClient` — pool (`initSleuthkitServers`), `TIMEOUT_SECONDS = 3600` (`TimeoutMonitor`), ping/restart. O pool sobe uma vez por processo, com o `sleuth.db` da primeira chamada (o `initSleuthkitServers` volta na hora depois dela: `AtomicBoolean` estático), e lê pelo id TSK nesse banco: quem abre outro caso com imagem no mesmo processo precisa desligar antes a leitura robusta (`FileSystemConfig.setRobustImageReading(false)`), como fazem o `App.init` da UI Swing num multicaso e o `IPEDReader`; na GUI RCP isso é o T220 da 004. Só o processamento mata os servidores no fim (`Manager` → `shutDownServers`); numa UI eles saem quando o stdin acaba, com a JVM que os subiu (na GUI RCP, o T221 da 004 os mata na saída).
- `SleuthkitServer` — `main` da JVM filha: `java -cp <appRoot>/lib/* -Xmx128M -Djava.io.tmpdir=<pasta da execução>/tsk-server-<n> SleuthkitServer <sleuth.db> <appRoot> <pipe>`; o `SleuthkitClient` cria a `tsk-server-<n>` antes da subida (`createServerTempDir`; sem ela, o JDK 21 do servidor avisa `java.io.tmpdir directory does not exist`; T213).
- `SleuthkitClientInputStream` / `SleuthkitInputStream` — stream remoto / in-process.
- `SleuthkitInputStreamFactory` — entrega `SeekableInputStream` sob demanda e escolhe o modo conforme `robustImageReading`.
- `TouchSleuthkitImages` — pré-abre as imagens no Sleuthkit (cache warm-up).
- O binding nativo é `org.sleuthkit.datamodel.SleuthkitJNI` (jar `org.sleuthkit:sleuthkit`), usado direto pelo `SleuthkitReader` para montar o `sleuth.db`. Libs nativas: `tools/tsk/<arch>/` no Windows (`Configuration.loadNativeLibs`); no Linux, jar apontado por `tskJarPath` no `LocalConfig.txt`.

Config: `FileSystemConfig.getNumImageReaders()` (`numImageReaders`, `auto` = (CPUs + 5) / 6; a UI de análise usa 1) e `isRobustImageReading()`.

## 9. Indexação Lucene

`iped/engine/task/index/IndexTask.java` e `IndexItem.java`:
- Converte `IItem` em `org.apache.lucene.document.Document`.
- Campos: `BasicProps` + metadados + extras. Conteúdo (full-text) opcional.
- Fragmenta documentos grandes (`FragmentingReader`) para evitar OOM.
- `IndexWriter` único, compartilhado entre workers.
- Commits a cada ~30 min (`Manager.commitIntervalMillis`, vindo de `commitIntervalSeconds = 1800` em `conf/IndexTaskConfig.txt`) + commit final.

`iped/engine/lucene/` (analyzers em `lucene/analysis/`):
- `AppAnalyzer` — analyzer por campo: `StandardASCIIAnalyzer` (texto, default), `KeywordAnalyzer` (IDs, datas); hashes (MD5/SHA*/Edonkey/PhotoDNA) usam `StandardASCIIAnalyzer` sem limite de token + lowercase.
- Configurável (`IndexTaskConfig`): lowercase, ASCII fold, filtro de caracteres não-latinos, tamanho máximo de token, caracteres extras para tokenização (importante para PT-BR).
- `CustomIndexDeletionPolicy` — mantém só o commit mais antigo e o último (apaga intermediários); em `--restart` descarta o último (rollback), em `--continue` mantém.

Busca: `iped/engine/search/`:
- `IPEDSearcher` — implementa `IIPEDSearcher`. Executa `Query` Lucene.
- `ItemSearcher` — implementa `IItemSearcher`. Retorna `List<IItemReader>`.
- `QueryBuilder` — string → AST Lucene.
- `LuceneSearchResult` — arrays de lucene-ids + scores (`MultiSearchResult` para multi-caso).

## 10. Web API (`iped/engine/webapi/`)

Servidor HTTP **Grizzly + Jersey/JAX-RS** + Swagger. Entry point: `Main.java`.

Endpoints (`@Path` das classes do pacote):
- `GET /` — redireciona para `swagger.json`.
- `GET /sources`, `POST /sources`, `GET /sources/{sourceID}` — casos carregados.
- `GET /search?q=<query>&sourceID=<id>` — busca (sem `sourceID` = todos os casos).
- `GET /sources/{sourceID}/docs/{id}` — propriedades do item; `.../content`, `.../text`, `.../thumb` — bytes, texto extraído, thumbnail.
- `/bookmarks` — `GET` (lista), `GET|POST|DELETE /bookmarks/{bookmark}`, `PUT /bookmarks/{bookmark}/add|remove`, `PUT /bookmarks/{old}/rename/{new}`.
- `GET /categories`; `GET /selection`, `PUT /selection/add|remove`.

Config: argumentos de linha de comando do `Main` — `--sources=<URL|path>` (obrigatório; JSON `[{id, path}...]`), `--host=` (default `0.0.0.0`), `--port=` (default `8080`). Não há autenticação.

## 11. Hashes e bases

- Algoritmos suportados: **MD5, SHA-1, SHA-256, SHA-512, Edonkey** (definidos em `HashTask.HASH`).
- Cálculo (`HashTask`): os itens de até 1 MiB (tamanho declarado) são somados em linha, na thread do worker; os maiores, em blocos de 1 MiB, com os digests de cada bloco em jobs de um pool fixo compartilhado (`availableProcessors` threads) enquanto o bloco seguinte é lido. Cada worker reusa os `MessageDigest` e o estado do eDonkey da sua instância: o `process` nunca retorna com um job do item ainda rodando e os zera em toda saída, e um item que não foi lido e somado até o fim fica sem hash — falha de leitura (com `ioError` numa `IOException`), falha de um digest ou de um job (também com `Error`, que num job vira falha do item) ou interrupção (o estado de interrupção fica para o worker); um `Error` na thread do worker, da leitura ou de um digest em linha, se propaga. Antes, o item seguinte do mesmo worker podia receber MD5, SHA e eDonkey errados depois de uma leitura que falhava no meio (T212 da 004, porte do `3cce9520c` do branch `010-neo4j-optional-plugin`; coberto pelo `HashTaskTest`).
- **HashDBLookupTask** consulta SQLite local com bases importadas (NSRL, ProjectVic, custom CSV). Marca itens como "known" para exclusão de análise.
- **PhotoDNATask** calcula o hash PhotoDNA localmente (implementação restrita `br.dpf.sepinf.photodna.PhotoDNA`, carregada por reflexão; a API vem de `br.dpf:photodna-api`). **PhotoDNALookup** compara com os hashes PhotoDNA da base local (`hashesDB` no `LocalConfig.txt`, via `HashDBDataSource` + `PhotoDnaTree`; cache em `~/.iped/photodnalookup.cache`). Sem a implementação restrita (lib opcional na pasta `plugins/`), ambas logam erro e ficam inativas.
- `HashDBTool` (CLI, em `iped/engine/hashdb/`) constrói/manipula a base.

## 12. Profiles e configs

Em `iped-app/resources/config/profiles/`:
- `forensic` — pipeline completo.
- `pedo` — foco em CSAM (PhotoDNA, DIE, faces).
- `triage` — mais rápido, foco em triagem inicial (sem hash/assinatura; tem `TaskInstaller.xml` próprio, ver §4).
- `fastmode` — mínimo para máxima velocidade: sem hash, assinatura, parsing nem indexação de conteúdo.
- `blind` — extração automática de dados (`enableAutomaticExportFiles` + `CategoriesToExport.txt`), com carving e hashDB.

Cada profile sobrescreve seletivamente `IPEDConfig.txt`, `LocalConfig.txt` e arquivos em `conf/` (o `ConfigurationDirectory` empilha `appRoot` + profile).

## 13. Scripting

**JavaScript (Nashorn)** — `iped-app/resources/scripts/tasks/*.js`. Funções esperadas: `getName()`, `getConfigurables()`, `init(cm)`, `process(item)`, `finish()`.

**Python (Jep)** — `iped-app/resources/scripts/tasks/*.py`. Classe com `isEnabled()`, `getConfigurables()`, `init(configuration)`, `process(item)`, `finish()`; instância global no final. Requer libpython + libjep + `python-jep-dlib` (distribuído junto).

Bindings globais: `caseData`, `worker`, `stats` e `moduleDir` (= diretório `output` da task, `<caso>/iped`). JS recebe também `ipedCase` e `searcher` no `finish()`; Python recebe ainda `logger`, `javaConverter`, `ImageUtil` e `numThreads`.

Veja exemplos: `ExampleScriptTask.js`, `PythonScriptTask.py`, `AgeEstimationTask.py`, `FaceRecognitionTask.py`, `CSAMDetectorTask.py`, `Wav2Vec2Process.py`, `WhisperProcess.py`.

## 14. Dependências principais

| Lib | Versão | Para que |
|---|---|---|
| `org.apache.lucene:lucene-*` (core, analysis-common, backward-codecs, highlighter, queryparser, misc, join) | 9.2.0 | Indexação + busca |
| `org.apache.tika:tika-*` (parser-nlp-module, langdetect-optimaize; `tika-core` 2.4.0-p1 vem de `iped-api`/`iped-parsers-impl`) | 2.4.0(-p1) | Detecção + parsing |
| `org.sleuthkit:sleuthkit` | 4.15.0.p3 (`${sleuthkit.version}`) | Imagens forenses |
| `org.apache.pdfbox:pdfbox(+tools+xmpbox)`, `jbig2-imageio` | 2.0.27 / 3.0.4 | PDF |
| `org.xerial:sqlite-jdbc` | 3.51.3.0 (`${xerial.sqlite.version}`) | SQLite |
| `postgresql:postgresql` | 9.1-901-1.jdbc4 | Driver JDBC do suporte PostgreSQL do `SleuthkitCase` (o jar do Sleuthkit referencia `jdbc:postgresql`; sem uso direto em `iped-engine/src`) |
| `org.neo4j:neo4j-graphdb-api` + `org.neo4j.driver:neo4j-java-driver` | 5.26.0 | Graph (engine full Neo4j 5 isolado no módulo [`iped-graph-server`](../iped-graph-server/CLAUDE.md) → `lib/neo4j/`, acessado **out-of-process via Bolt**; o engine só carrega a API + o driver — §23) |
| `net.java.dev.jna:jna` | 5.14.0 | Bindings da `libyara-x-capi` (`YaraEngine`; mesma versão do `iped-parsers-impl`) |
| `org.glassfish.jersey.containers:jersey-container-grizzly2-servlet` + jersey-hk2 | 2.41 | Web API |
| `io.swagger:swagger-jersey2-jaxrs` | 1.6.10 | Swagger |
| `org.glassfish.jersey.media:jersey-media-json-jackson` | 2.41 | JSON |
| `io.minio:minio` | 8.6.0 | Object storage (o `bcprov-jdk18on` transitivo é excluído: o fork fica na linha BouncyCastle `jdk15on`, decisão da 003) |
| `com.squareup.okhttp3:okhttp` | 4.12.1 | HTTP do MinIO (declarado explicitamente pelo upstream; o minio 8.6.0 pede 5.1.0) |
| `org.opensearch.client:opensearch-rest-high-level-client` | 2.1.0 | ES/OpenSearch |
| `com.alphacephei:vosk` | 0.3.32 | Speech offline |
| `com.microsoft.cognitiveservices.speech:client-sdk` | 1.19.0 (provided) | Azure speech |
| `com.google.cloud:google-cloud-speech` | 1.22.5 (provided) | Google speech |
| `org.openjdk.nashorn:nashorn-core` | 15.4 | JS scripting |
| `dk.brics.automaton:automaton` | 1.11-8 | Regex automata |
| `org.bouncycastle:bcpkix-jdk15on` | 1.70 | Crypto |
| `com.zaxxer:HikariCP` | 7.0.2 | Pool de conexões do repositório de previews (H2) |
| `com.h2database:h2` | 2.3.232 | DB embarcado do repositório de previews (`previews.mv.db`, `preview/`) |
| `org.apache.commons:commons-compress` | 1.27.1 | ZIP, RAR, 7z, tar (#1068) |
| `com.googlecode.libphonenumber:libphonenumber` | 8.9.14 | Validação de telefone |
| `com.github.luben:zstd-jni` | 1.5.6-9 | Compressão Zstd |
| `com.mchange:c3p0` (+ `mchange-commons-java` transitivo) | 0.15.1 / 0.7.1 | JDBC pool usado pelo `SleuthkitCase` (o POM do jar do Sleuthkit não declara deps; sem uso direto no engine) |
| `com.zaxxer:SparseBitSet` | 1.1 | Bitsets esparsos |
| `org.apache.httpcomponents:httpmime` | 4.5.13 | HTTP MIME |
| `com.github.oshi:oshi-core-java11` | 6.2.2 | Info de sistema |
| `com.google.zxing:core+javase` | 3.5.1 / 3.5.0 | QR code |
| `org.bytedeco:ffmpeg` (+ nativos `windows-x86_64`/`linux-x86_64`; traz `javacpp` 1.5.14) | 8.1.2-1.5.14 (`${javacpp.ffmpeg.version}`) | Executáveis FFmpeg/FFprobe embarcados (extraídos pelo `Loader` do JavaCPP) para o `VideoThumbsMaker` (`VideoThumbTask`): fallback quando o MPlayer não gera thumbs e leitura da duração/info do vídeo |
| `br.dpf:photodna-api` | 1.0 | PhotoDNA (restrito) |
| `iped:iped-ahocorasick` | 1.1 | Aho-Corasick |
| `iped:iped-parsers-impl`, `iped-carvers-{api,impl}`, `iped-viewers-{api,impl}`, `iped-utils`, `iped-api` | `${project.version}` | Internas |
| `org.mockito:mockito-core` (escopo `test`) | 3.8.0 | Mocks dos testes (`HashTaskTest`); a mesma versão do `iped-parsers-impl` |

## 15. Padrões de design

- **Producer/Consumer** — `ProcessingQueues` entre `ItemProducer` e `Worker`s.
- **Pipeline / Chain of Responsibility** — `AbstractTask` encadeado por `nextTask`.
- **Strategy** — Configurables determinam comportamento por arquivo.
- **Out-of-process** — `SleuthkitClient`/`SleuthkitServer` (§8), `ForkParser` de `iped-parsers-impl` (`enableExternalParsing` em `ParsingTaskConfig.txt`, pool `numExternalParsers`) e as JVMs Neo4j via `Neo4jChildLauncher` (`GraphServer`, `GraphPostImport`, `neo4j-admin` — §23) para isolamento de crash/classpath. No processamento, todas usam a pasta temporária da execução como `java.io.tmpdir` (T213, §5): o `SleuthkitClient` passa `<pasta>/tsk-server-<n>`, o `ForkParser` copia todas as propriedades de sistema, e as JVMs da conversão externa de PDF (`DocThumbTask.externalPdfThumbCommand`, `PDFToImage.externalConversionCommand` do `iped-parsers`) e os filhos Neo4j recebem `-Djava.io.tmpdir=<java.io.tmpdir desta JVM>`.
- **Carga idempotente** — `ConfigurationManager.loadConfig(configurable)` só lê o arquivo se ainda não carregado (o startup carrega todos os registrados via `loadConfigs()`).
- **Per-worker state** — Tasks instanciadas N vezes (uma por worker) evitam sincronização.
- **Reflection + XML wiring** — `TaskInstaller.xml` define a cadeia; Spring-style sem Spring.

## 16. Como adicionar uma nova tarefa

```java
package com.example;

import iped.engine.config.ConfigurationManager;
import iped.engine.task.AbstractTask;
import iped.configuration.Configurable;
import iped.data.IItem;
import java.util.List;

public class MyTask extends AbstractTask {

    private MyTaskConfig config;

    @Override
    public List<Configurable<?>> getConfigurables() {
        // Chamado por Configuration.loadConfigurables ANTES do registro:
        // findObject(...) aqui devolveria null. Crie uma instância nova.
        return List.of(new MyTaskConfig());
    }

    @Override
    public void init(ConfigurationManager cm) throws Exception {
        config = cm.findObject(MyTaskConfig.class);
    }

    @Override
    public boolean isEnabled() { return config != null && config.isEnabled(); }

    @Override
    public void process(IItem evidence) throws Exception {
        if (evidence.isDir() || !isEnabled()) return;
        // ... seu processamento
        evidence.setExtraAttribute("my:result", value);
    }

    @Override
    public void finish() throws Exception { /* cleanup */ }
}
```

Config (opcional; fora de `iped.engine.config` estenda `AbstractTaskConfig<T>` — ver §5):
```java
public class MyTaskConfig extends AbstractTaskConfig<String> {
    private String content;
    @Override public String getTaskEnableProperty()  { return "enableMyTask"; }
    @Override public String getTaskConfigFileName() { return "MyTaskConfig.txt"; }
    @Override public void processTaskConfig(Path p) throws IOException { content = Files.readString(p, StandardCharsets.UTF_8); }
    @Override public String getConfiguration() { return content; }
    @Override public void setConfiguration(String c) { content = c; }
}
```

Registro:
1. Edite `iped-app/resources/config/conf/TaskInstaller.xml` adicionando `<task class="com.example.MyTask"/>` na posição correta.
2. Edite `IPEDConfig.txt` para `enableMyTask = true`.
3. Coloque `MyTaskConfig.txt` em `conf/`.

## 17. Como adicionar um novo `DataSourceReader`

1. Estenda `DataSourceReader` em `iped/engine/datasource/`, com construtor `(ICaseData, File output, boolean listOnly)`.
2. Implemente `isSupported(File)` e `read(File)`: em `listOnly` (counter) só chame `caseData.incDiscoveredEvidences(...)`/`incDiscoveredVolume(...)`; no producer, enfileire com `Manager.getInstance().addItemToQueue(item)`.
3. Registre a classe no array de `ItemProducer.installDataSourceReaders()` — a ordem importa (o primeiro `isSupported` vence; `FolderTreeReader` deve ficar por último).

## 18. ⚠️ Áreas críticas

| Área | Cuidado |
|---|---|
| `Manager.process()` | Sequência de init/monitor/close — alterar pode quebrar workers. |
| `Worker.run()` | Item fetching + pipeline — race conditions podem comer/duplicar itens. |
| `ProcessingQueues` | Synchronization complexo. |
| `IndexWriter` | **Apenas Manager comanda commits**; workers só fazem `addDocument`. Não chame `commit()` manualmente. |
| `SleuthkitClient` pool | Mudanças aqui afetam estabilidade global. |
| `TaskInstaller` order | A ordem das tarefas implica dependências; mover algo arbitrariamente quebra cadeia. |
| Strings literais em `BasicProps`/`IndexItem` | São nomes de campo Lucene; renomear invalida casos existentes. |
| `AppAnalyzer` configs | Mudar fold/ASCII/lowercase invalida queries antigas. |
| `commitIntervalMillis` | Muito baixo derruba performance; muito alto aumenta perda em crash. |

## 19. Debugging

- **Logs** Log4j2: `iped.engine.core.Manager`, `iped.engine.core.Worker`, `iped.engine.task.*`, `iped.engine.sleuthkit.SleuthkitClient`, `iped.engine.search.IPEDSearcher`.
- **Estatísticas**: singleton `Statistics.get()` (campo `stats` das tasks); resumo no log ao final (`Statistics.logStatistics`).
- Sintomas comuns:
  - Task não executa → confira `isEnabled()` + `IPEDConfig.txt`.
  - Index não busca → verifique `IndexTask` ativo e commit final.
  - OOM → reduza fragmento de documento, `maxQueueSize`, threads.
  - Sleuthkit crash → veja `SleuthkitClient` log + número de servers + formato da imagem.
  - Script error → bindings em `init()` + sintaxe.
  - Timeout de thumbnail → `ImageThumbTask` loga WARN; com DEBUG em `iped.engine.task.ImageThumbTask` loga também o stack trace (d81cbfc25).
  - Grafo não sobe ("no Bolt port reported") → DEBUG em `iped.engine.graph.GraphServiceImpl` mostra a saída `[graph-server]` da JVM filha; confira o `lib/neo4j/` resolvido (§23).

## 20. Convenções de nomenclatura

- Task: `*Task` (ex.: `HashTask`, `SignatureTask`).
- Config: `*Config` (ex.: `HashTaskConfig`).
- Propriedade enable (no `IPEDConfig.txt`): `enable<Feature>` (ex.: `enableHash`, `enableYara`, `enableGraphGeneration`); há nomes legados (`processFileSignatures`, `indexFileContents`, `ignoreDuplicates`, `entropyTest`, `exportFileProps`, `processEmbeddedDisks`).
- Config file: `<Feature>Config.txt` (UTF8Properties) em `conf/`; alguns são `.json`/`.xml` (`GraphConfig.json`, `CategoriesConfig.json`, `CarverConfig.xml`).
- Campos UI: `ExtraProperties.*`.
- Campos Lucene: constantes em `IndexItem` (alguns mapeiam direto de `BasicProps`).

## 21. Bons hábitos

✅ Use `ConfigurationManager.get().findObject(MyConfig.class)` para acessar configs.  
✅ Adicione itens via `worker.processNewItem()` (não diretamente em filas).  
✅ Compartilhe estado entre tasks via `caseData.putCaseObject()`/`getCaseObject()` com cleanup.  
✅ Implemente `isEnabled()` corretamente — respeita config.  
✅ Tarefas que abrem stream devem fechar (try-with-resources).  
✅ Itens diretórios (`item.isDir()`) geralmente não devem ter conteúdo aberto.  

❌ Não instancie `IndexWriter` manualmente.  
❌ Não faça commit manual em Lucene.  
❌ Não leia conteúdo via `SleuthkitJNI` direto — use o stream do item (`SleuthkitInputStreamFactory`), que roteia para `SleuthkitClient` quando `robustImageReading=true`.  
❌ Não armazene listas grandes em `caseData.objectMap` sem `finish()` que limpe.  
❌ Não assuma ordem de tasks — sempre marque dependências em `TaskInstaller.xml`.  
❌ Não bloqueie threads de worker em I/O lento sem timeout (regressão de throughput).

## 22. YARA Rules Engine (subpacote `iped.engine.task.yara`)

Feature adicionada na release 4.4.0 — ver `specs/001-yara-rules-engine/`.

### Componentes

| Classe | Responsabilidade |
|---|---|
| `YaraConfig` (em `iped.engine.config`) | `AbstractTaskPropertiesConfig` que lê `conf/YaraConfig.txt`: `ruleDirectories`, `maxFileSizeBytes`, `perItemTimeoutMs`, `scanAllItems`, `matchHexMaxBytes`, `engineLibraryHint`. `ruleDirectories` aceita `${IPED_HOME}` (expandido via `YaraInstallPaths`). Enable property: `enableYara` em `IPEDConfig.txt`. |
| `YaraInstallPaths` | Helper estático: `getIpedRoot()` sobe do code source do jar do `iped-engine` (`<raiz>/lib/`) até a raiz do release; `getBundledLibraryDir()` → `tools/yara-x/{win64,linux64}/`. Fora de um layout de release (IDE/testes) devolve `null` e vale o `engineLibraryHint`/`jna.library.path`/`YARA_X_LIB_PATH`. |
| `YaraEngine` | Bindings JNA finos para `libyara-x-capi` (YARA-X 1.16.0). API: `ensureAvailable/compileSources/createScanner(matchHexMaxBytes)/close`. Bindings incluem introspecção de regras (`yrx_rule_identifier`/`namespace`/`iter_tags`/`iter_patterns`) e de patterns/matches (`yrx_pattern_identifier`/`yrx_pattern_iter_matches`) + struct `YRX_MATCH{offset, length}`. Lib carregada via `Native.load("yara_x_capi", LibYaraX.class)` a partir de `tools/yara-x/<os>/`. |
| `YaraScanner` | Per-worker wrapper `AutoCloseable` em torno de `YRX_SCANNER*`. Instala callback uma vez na construção, reusa entre `scan()` calls. **Não é thread-safe** (cada worker tem o seu). No callback de rule: itera patterns (`yrx_rule_iter_patterns`) → matches (`yrx_pattern_iter_matches`), recorta os bytes do buffer Java mantido pelo `MatchCollector` durante o scan e codifica em hex lowercase (cap em `matchHexMaxBytes` do `YaraConfig`). Produz `MatchedString{id="$name", offset, hex, truncated}`. |
| `YaraRulesetLoader` | Descoberta recursiva determinística de `.yar`/`.yara` nos `ruleDirectories`. Pré-compilados (`.yarc`) fora de escopo na v1. |
| `YaraMatch` / `MatchedString` | POJOs imutáveis representando um match (namespace, name, tags, meta, matched-strings). Existem apenas em memória durante o scan — `YaraScanTask` consome via `YaraScanner.scan()` e denormaliza no formato `yara:match:<id>` antes do IndexTask. |
| `YaraScanTask` (em `iped.engine.task.yara`) | `AbstractTask` que: (a) shared-init via `synchronized` sobre `AtomicBoolean` (compila o catálogo uma vez), (b) per-worker `YaraScanner`, (c) `process(IItem)` aplica gate de elegibilidade (R-06), respeita `maxFileSizeBytes`/`perItemTimeoutMs`, persiste `ExtraProperties.YARA_TAGS` (união de tags cross-rule) e um campo `ExtraProperties.YARA_MATCH_PREFIX + namespace/name` por regra que casou, multi-valorado, com cada valor sendo um matched-string distinto decodificado (texto ASCII imprimível ou hex lowercase, via `YaraHighlightSupport.decodeHexForFacet`). Mirror do `Regex:CPF`/`Regex:EMAIL` faz a faceta do `MetadataPanel` funcionar idêntica à do `RegexTask` (drill-down + highlight automático no viewer de texto via o branch literal de `getHighlightTerms`). Os campos agregados `yara:rule` e `yara:matches` (JSON de auditoria) da v1 foram removidos na rev-5. |
| `YaraHighlightSupport` | Utilitário stateless. `decodeHexForFacet(hex)` converte o `hex` de uma `MatchedString` em texto ASCII imprimível trimmed (preferência) ou no hex lowercase original (fallback p/ binário) — consumido por `YaraScanTask.persistMatches()` para gerar os valores dos campos `yara:match:<rule_id>`. `decodePrintable(hex)` (package-private) é o caminho estrito que retorna `null` para qualquer byte fora de printable-ASCII + tab/LF/CR. Coberto por `YaraHighlightSupportTest` (13 testes). |
| _`--yara-only` rerun (via `SkipCommitedTask` + `IndexTask`)_ | Caminho de re-aplicação do catálogo sobre um caso já processado: passa pelo `Manager` normal (FR-011 redesenhado). `SkipCommitedTask` em modo `yara-only` marca itens commitados com `IS_COMMITTED=true` mas **NÃO** chama `setToIgnore(true)` — os itens seguem o pipeline. `IndexTask`, ao final, detecta `isAlreadyCommited && cmdArgs.isYaraOnly()` e usa `worker.writer.updateDocuments(new Term(IndexItem.TRACK_ID, Util.getTrackID(item)), docs)` em vez de `addDocuments`. A classe standalone `YaraRerunRunner` da v1 foi removida porque o ciclo `Document → IItem → Document` não é round-trip-safe (NPE em `setName` de docs-fragmento, conflito `SORTED` vs `SORTED_SET` em metadados multi-valor). |

### Ciclo de vida da engine nativa

1. **Process-wide bootstrap**: `YaraEngine.ensureAvailable(hint)` chama `Native.load(...)` na primeira invocação. Idempotente, sincronizado.
2. **Por catálogo (shared init)**: `YaraScanTask.init()` em `synchronized(initialized)` chama `YaraRulesetLoader.discover` + `YaraEngine.compileSources` UMA vez. O `YRX_RULES*` resultante é compartilhado read-only entre workers.
3. **Por worker**: cada instância de `YaraScanTask` cria seu próprio `YaraScanner` via `engine.createScanner()`.
4. **Por item**: `scanner.scan(buffer, len, timeout)` no hot path. O scanner zera a lista de matches antes do scan e reusa o `YRX_SCANNER*`.
5. **Shutdown**: `YaraScanTask.finish()` destrói o scanner per-worker; o **primeiro** `finish()` a rodar (guarda `AtomicBoolean finished`) fecha o `YaraEngine` compartilhado (libera `YRX_RULES*`) e loga o resumo do scan. Os workers são finalizados em sequência pelo `Manager.finishProcessing()`, depois de todo o processamento.

### Hooks de configuração

- `enableYara = true|false` **só** no `IPEDConfig.txt` raiz (default `false`, opt-in **beta**). Nenhum profile o define — as entradas dos 5 profiles e os stubs `profiles/{forensic,pedo}/conf/YaraConfig.txt` foram removidos em ff38aa334 — e o `TaskInstaller.xml` do `triage` nem instala a `YaraScanTask`.
- `conf/YaraConfig.txt` é o único arquivo hoje; um profile pode sobrescrevê-lo com `profiles/<X>/conf/YaraConfig.txt` (mecanismo geral do §12).
- Bin nativo em `tools/yara-x/{win64,linux64}/`: a `.so` Linux (compilada do fonte com `cargo build -p yara-x-capi --release`, 8d511fa4f) está versionada; a DLL Windows está no `.gitignore` deste branch (dbecd69f0) — baixe-a do release upstream conforme `tools/yara-x/README.md`.
- Faceta UI: `ColumnsManager.updateDinamicFields()` agrupa campos com prefixo `yara:` sob a label `ColumnsManager.Yara`.

### `--yara-only` (rerun)

Modo CLI para refrescar `yara:*` num caso já processado, mantendo os demais campos do índice consistentes.

```text
iped --yara-only -d <DATASOURCE> -o <CASE_OUTPUT_DIR>
```

- **Requer `-d` e `-o`**: o datasource original é necessário porque a `YaraScanTask` escaneia bytes; sem ele, não há fluxo de conteúdo.
- Implica `--continue` automaticamente (`CmdLineArgsImpl.isContinue()` retorna `true` quando `yaraOnly`).
- Pipeline completo roda também para itens commitados — alteração mínima em duas tasks:
  - `SkipCommitedTask.process(IItem)`: em modo `yara-only`, marca `IS_COMMITTED=true` mas pula `setToIgnore(true)`.
  - `IndexTask.process(IItem)`: detecta `isAlreadyCommited && cmdArgs.isYaraOnly()` e usa `updateDocuments(new Term(TRACK_ID, ...), docs)` no lugar de `addDocuments(...)`.
- Combinações rejeitadas: `--append`, `--restart`, `-remove`, `--continue` explícito.
- Pre-check: `Main.startManager()` falha rápido se `enableYara=false` (evitaria `updateDocuments` apagar `yara:*` sem reescrever).
- Histórico: a v1 standalone (`YaraRerunRunner`) foi removida — o round-trip `Document → IItem → Document` quebrou em produção (NPE/schema conflict).

> ⚠️ **Feche a UI do `iped`/`IPED-SearchApp.exe` apontando para o mesmo caso antes de rodar `--yara-only`.** A UI mantém conexões SHARED de leitura nos `<caso>/iped/storage/storage-*.db` (SQLite); o commit final do `ExportFileTask` precisa de lock EXCLUSIVE e fica em busy-wait nativo (`NativeDB.step` RUNNABLE) indefinidamente até a UI fechar. Sintoma: ProgressFrame mostra "Todos os Workers ociosos"; `jcmd <pid> Thread.print` mostra Worker-0 em `ExportFileTask.finish:888`. Solução: fechar a janela do SearchApp libera os locks e o commit conclui em segundos. Lição da validação manual: o processamento parece travado (workers ociosos), mas é só o lock SQLite da UI aberta — antes de depurar o pipeline, confira se há UI de análise aberta sobre o caso. Pre-check automático (detectar a UI aberta antes de iniciar o `--yara-only`) fica como melhoria futura. Presumivelmente vale também para a GUI RCP (`ui/iped-ui`), que lê o caso pelo mesmo `IPEDSource`/engine (não validado).

### Testes (`iped-engine/src/test/.../yara/` + `iped-engine/src/test/.../config/YaraConfigTest.java`)

| Classe | Cobertura |
|---|---|
| `YaraConfigTest` | 22 testes (parsing K/M/G suffixes, validation, defaults). |
| `YaraRulesetLoaderTest` | 9 testes (discovery recursiva, case-insensitive, ignora .yarc, etc.). |
| `YaraEngineTest` | 5 testes integration-gated (`assumeTrue` em `libyara-x-capi`). |
| `YaraScanTaskIntegrationTest` | 7 testes integration-gated end-to-end do task. Cobre: matched-item → yara:tag + per-rule field; non-matching item → zero campos yara:*; size cap; isolation de regras inválidas; múltiplas regras casando (uma per-rule field cada); per-rule values decoded ASCII; disabled config no-op. |
| `YaraHighlightSupportTest` | 13 testes (`decodeHexForFacet` retorna texto se imprimível ou hex como fallback; `decodePrintable` strict path; edge cases de trim/whitespace/odd-length). |
| _(removidos na rev-5)_ | `YaraMatchSerializerTest` (10 testes) e `YaraReportRendererTest` (10 testes) foram deletados junto com `YaraMatchSerializer` e `YaraReportRenderer` — JSON `yara:matches` e o bloco estruturado do HTML report não existem mais. |
| _(removido na rev-2)_ | A v1 `YaraRerunRunnerTest` foi deletada junto com o `YaraRerunRunner`; o caminho atual `--yara-only` (via Manager + `SkipCommitedTask` + `IndexTask`) é validado por execução manual ([specs/001-yara-rules-engine/quickstart.md §6](../specs/001-yara-rules-engine/quickstart.md)). |

Para rodar a suite YARA contra a libyara-x-capi real:

```powershell
$env:YARA_X_LIB_PATH = "$PWD\tools\yara-x\win64\yara_x_capi.dll"
mvn -pl iped-engine -Dtest='Yara*' test
```

Sem a engine nativa, os testes `YaraEngineTest`/`YaraScanTaskIntegrationTest` skipam via `Assume`; os demais (sem dependência nativa) sempre rodam.

## 23. Graph — Neo4j 5 out-of-process (Bolt)

Desde a migração Java 21 (feature 003) o engine **não carrega** o Neo4j embarcado: o Cypher do Neo4j 5.26 exige antlr4-runtime 4.13.x, incompatível com o antlr 4.9.2 fixado pelo `libfqlite` (`iped-parsers-impl`). O Neo4j completo roda em JVMs filhas com o classpath isolado `lib/neo4j/`, montado pelo módulo [`iped-graph-server`](../iped-graph-server/CLAUDE.md); este módulo depende só de `neo4j-graphdb-api` + `neo4j-java-driver`.

| Classe (`iped.engine.graph`) | Papel |
|---|---|
| `GraphTask` | Por item, grava nós/relacionamentos em CSV (`GraphFileWriter` → `<caso>/iped/neo4j/csv/`); `GraphTask.commit()` roda no commit periódico do `Manager`; no `finish()` chama o `GraphGenerator` e comprime os CSVs. |
| `GraphGenerator` | Roda o `GraphImportRunner` e, se ok, o filho `iped.engine.graph.server.GraphPostImport` (statements `post-generation` do `GraphConfig.json` + agrupamento de contatos). Exit code ≠ 0 do post-import só gera log de erro. A importação pode completar no lugar as linhas curtas dos CSV (abaixo): quem chama passa pastas graváveis — o processamento, `<caso>/iped/neo4j/csv/`; o multicaso da UI, as cópias do `GraphFileWriter.prepareMultiCaseCSVs`. |
| `GraphImportRunner` | Filho `org.neo4j.cli.AdminTool database import full <opções> -- graph.db` (CLI do Neo4j 5), com `NEO4J_HOME=<home>`, `NEO4J_CONF=<java.io.tmpdir>` (onde cria um `neo4j.conf` vazio) e cwd `<home>/csv`. Antes de lançar o filho, completa as linhas curtas dos CSV, e só lê os arquivos `import-tool-args-<sufixo>.txt` (abaixo). |
| `GraphServiceImpl` | `GraphService` cliente Bolt. `start(dbHome)` sobe o filho `iped.engine.graph.server.GraphServer <dbHome> graph.db`, lê `BOLT_PORT=<n>` + `GRAPH_SERVER_READY` no stdout e abre `GraphDatabase.driver("bolt://127.0.0.1:<n>", AuthTokens.none())`. `stop()` fecha o driver, escreve `STOP` no stdin e espera 30 s (senão `destroyForcibly`). Singleton via `GraphServiceFactoryImpl.getInstance().getGraphService()`. |
| `BoltEntity`/`BoltNode`/`BoltRelationship`/`BoltPath` | Snapshots read-only que implementam as interfaces `org.neo4j.graphdb` sobre os records do driver, para a UI do grafo (Kharon, `iped-app`) não mudar. O grau do nó vem da coluna `COUNT { (n)--() }` da query; travessia e mutação lançam `UnsupportedOperationException`. |
| `Neo4jChildLauncher` | Comando base dos 3 filhos: `<java.home>/bin/java -XX:+IgnoreUnrecognizedVMOptions --add-opens=... -Djava.io.tmpdir=<tmp> -cp <lib/neo4j>/*` (sem `-Xmx`). O `<tmp>` é o `java.io.tmpdir` desta JVM — no processamento, a pasta temporária da execução —, e a opção sai quando a pasta não existe (T213). Na UI de análise, o `<tmp>` é a `iped-temp<n>` que o `LocalConfig` dela criou: o servidor Bolt e a importação multicaso também gravam ali os temporários, e não mais na pasta temporária do sistema — alcance que a aprovação de 2026-12-09 do T213 não cita e que espera o usuário na linha "T213 (alcance na UI)" de "Decisões pendentes do usuário" do `tasks.md` da 004 (auditoria da integração da onda 4, 2026-12-12; a alternativa passa o `<tmp>` só com o `iped.runTempDir`, que só a JVM de processamento recebe). |
| `links/` (SPI `SearchLinksQuery`) | Queries `.cypher` de vínculos (chamadas, e-mails, contatos, mensagens, documentos, wireless) via `GraphService.searchPaths`. |

Os nomes das classes do servidor e o protocolo (`BOLT_PORT=`, `GRAPH_SERVER_READY`, `STOP`) são **literais** no engine: não há dependência de compilação entre `iped-engine` e `iped-graph-server`.

### Linhas curtas dos CSV antes da importação (T210, porte do 010)

O `GraphFileWriter` grava cada linha de um CSV de nós só com as colunas conhecidas naquele momento (`CSVWriter.write`) e o cabeçalho completo só no fechamento (`writeHeaderFile`): as linhas gravadas antes de uma propriedade aparecer pela primeira vez ficam mais curtas que o cabeçalho, e quantas ficam curtas depende da ordem de processamento. O Neo4j 4.4 da 4.3.1 aceitava essas linhas; o `neo4j-admin` 5.26 as recusa (`Error in input data`, `UnexpectedEndOfInputException`), e o caso ficava sem o banco do grafo (`IMPORT FAILED` e `ERROR Error generating database.`, achado do teste de bancada da UI RCP de 2026-12-08: 157 das 190 linhas do `nodes_PERSON_iped.csv` e 2 das 1.058 do `nodes_GENERIC_iped.csv`).

- `GraphImportRunner.padShortRows`, chamado no `run` depois do `writeArgs` e antes de lançar o filho, completa essas linhas **no lugar**, com um `,""` por coluna que falta antes do fim de linha original, nos pares cabeçalho e dados dos `--nodes=`/`--relationships=` resolvidos contra `<home>/csv`. Com `--ignore-empty-strings=true`, a coluna completada vira propriedade ausente, nunca texto vazio, como a coluna que faltava no Neo4j 4.4. O formato dos CSV do `GraphFileWriter` não muda.
- A primeira passada só lê, em blocos de 64 KiB, e para na primeira linha curta: arquivo completo, como todo CSV de relacionamentos, não é copiado nem regravado. O arquivo com linha curta é regravado em `<arquivo>.padding.tmp`, sincronizado (`fsync`) e movido sobre o original (movimento atômico, com o comum como recurso), com uma linha `INFO Padded <n> row(s) of <arquivo> to <colunas> columns, as required by the Neo4j 5 importer.` por arquivo completado, que a validação de um caso processado procura. Numa falha o temporário sai, salvo se o original sumiu num movimento não atômico que falhou: aí o temporário é a única cópia, fica no lugar e um `WARN` avisa.
- Campos contados com as aspas do RFC 4180 (vírgula entre aspas não separa campos, aspa dobrada é escape); os demais bytes (valores, NUL, os terminadores `\r\n` e `\n`, a última linha sem terminador) não mudam.
- Onde muda: no processamento, os CSV de `<caso>/iped/neo4j/csv/`, que a `GraphTask` compacta depois da importação (o caso guarda as linhas completadas); no multicaso da UI, as cópias descompactadas que o `GraphFileWriter.prepareMultiCaseCSVs` prepara na pasta do grafo multicaso, sem mudar os casos de origem. Por isso quem chama o `GraphGenerator` passa pastas graváveis. Descompactar os CSV de um caso para análise sempre numa cópia fora dele.
- O `ArgsFileFilter` aceita só `import-tool-args-<sufixo>.txt` (sufixo `[A-Za-z0-9_]+`, como o `import-tool-args-iped.txt` do `GraphFileWriter`), lido como UTF-8: um `.gzip` ou uma cópia manual deixados na pasta não quebram nem duplicam a importação.
- Testes: `GraphImportRunnerTest` (20 testes, só dados sintéticos: aspas, vírgulas, `\r\n`, NUL e linhas maiores que o buffer, o teste diferencial contra o laço byte a byte do `841f52128`, CSV gravados pelo próprio `GraphFileWriter` antes de uma propriedade nova, inclusive no multicaso, o filtro dos arquivos de argumentos, o temporário removido numa falha, a falha de substituição no Windows, a linha `Padded …` do log e o completamento antes do filho no `run`) e `GraphImportRunnerIntegrationTest`, que só roda com `-Diped.neo4j.lib.dir=<release>/lib/neo4j`: importa com o `neo4j-admin` real e confirma pela `GraphServiceImpl` que a coluna completada é propriedade ausente.
- Porte do `Neo4jImportRunner.padShortRows` da feature 010 (`841f52128` e `0f0afd1d9`, research R-15 de lá), exceção ao FR-028 aprovada pelo usuário em 2026-12-09 (T210 da 004). Na mescla da 010, que leva a importação ao plugin `iped-graph-neo4j`, prevalece a versão do plugin.

### `phone-region "auto"` num `locale` da JVM sem país (T242)

O `conf/GraphConfig.json` do release tem `"phone-region":"auto"`, que o `GraphConfiguration.decodePhoneRegion` resolve na carga do `GraphTaskConfig`, dentro do `Configuration.loadConfigurables` e depois do `LocaleConfig`:
1. o país do `locale` padrão da JVM, quando tem duas letras, como sempre — o `hostCountryCode` que o `LocaleConfig` guarda (system property; sem ela, o inicializador estático do `LocaleConfig` a preenche com o país do `Locale.getDefault()` antes de trocar o padrão para `en`);
2. senão, o país do `locale` do IPED: o `LocaleResolver.getLocale()` (`iped-api`), que o `LocaleConfig.processProperties` define a partir do `locale` do `LocalConfig.txt` (o `pt-BR` dá `BR`);
3. senão (o `en` do release), um WARN (`phone-region="auto" in <arquivo>: neither the JVM locale nor the IPED locale (<tag>) has a 2-letter country code, so the unknown region ZZ is used ...`) e a região desconhecida `ZZ` da libphonenumber: o `GraphTask.getPhones` não reconhece os números escritos sem DDI, e os escritos com `+` seguem normalizados.

Uma região explícita no JSON não muda. Antes, o passo 3 lançava `IllegalArgumentException`, que derrubava a carga inteira da configuração num `locale` da JVM sem país, como o `C.UTF-8` do WSL, de contêineres, de servidores e de runners de CI: o `java -jar iped.jar` terminava com `ERROR!!!`, e a primeira abertura de caso de cada processo das duas UIs falhava (o legado e o upstream têm o mesmo defeito). Exceção ao FR-028 aprovada pelo usuário em 2026-12-13 (T242 da 004); o `LocaleConfig` não mudou. Teste: `GraphConfigurationPhoneRegionTest` (país na JVM, só o do `locale` do `LocalConfig.txt`, nenhum — `ZZ` e um WARN —, região explícita e o `findNumbers` com `ZZ`).

### Resolução de `lib/neo4j/` (hook T082, commit e367b264b)

`Neo4jChildLauncher.getNeo4jLibDir()`:
1. Se a system property **`iped.neo4j.lib.dir`** (`Neo4jChildLauncher.NEO4J_LIB_DIR_PROPERTY`) estiver definida e não vazia, usa esse diretório.
2. Senão, `<diretório do jar do iped-engine>/neo4j` (code source via `URLUtil.getURL`). Funciona no release (`<release>/lib/`) e no caso autocontido (`<caso>/iped/lib/`, copiado por `Manager.prepareOutputFolder()`).

Sob OSGi (GUI RCP) as classes do engine vêm do bundle `iped.rcp.libs`, sem `neo4j/` ao lado, e sem o override um filho subiria com classpath inválido, nunca reportaria a porta e `start()` lançaria `IOException("Could not start neo4j graph server (no Bolt port reported).")`. Era para isso o hook do T082: o `iped.app.graph.LoadGraphDatabaseWorker.ensureNeo4jLibDir(cases)` apontava a property para `<caso[0]>/iped/lib/neo4j` antes de qualquer filho Neo4j da `GraphPart` da RCP. Desde o T206 (2026-12-12; decisão DS-08) a GUI RCP deste release não tem grafo nem sobe filho Neo4j, e o `LoadGraphDatabaseWorker` voltou ao texto do upstream: nenhum código de produção define a property. Ela fica como gancho de testes e de IDE — o `GraphImportRunnerTest.runPadsTheCsvFilesBeforeLaunchingTheImport` a aponta para um `lib/neo4j` vazio, e o `GraphImportRunnerIntegrationTest` só roda com ela (T210) —, por decisão do usuário de 2026-12-13 (opção (a) do item (5) do T206 — o item, como aprovado em 2026-12-08, previa tirá-la —; os testes do T210 não mudam); o Javadoc da constante e do `getNeo4jLibDir` diz isso desde 2026-12-13 (antes dizia que a UI RCP a definia). Em IDE (`target/classes`) a resolução cai em `iped-engine/target/neo4j`, que não existe — passe `-Diped.neo4j.lib.dir=<release>/lib/neo4j`.

### Ciclo de vida

- Processamento: `GraphTask.finish()` → import + post-import (filhos de vida curta). `Manager.removeEvidence()` (`-remove`) faz `start` → `deleteRelationshipsFromDatasource` → `stop`.
- UI (só a Swing; a GUI RCP deste release não tem grafo, T206): `AppGraphAnalytics.initGraphService()` → `LoadGraphDatabaseWorker` → `GraphService.start(<caso>/iped/neo4j)` (copia `data/` para o temp se não for gravável). Ninguém chama `stop()` na UI: o `GraphServer` encerra quando o stdin chega a EOF (processo pai encerrado).

## 24. Consumo pela nova GUI RCP (`iped-rcp`)

A GUI Eclipse RCP (features 004/005) usa este módulo de duas formas:
- **in-process** para **análise** (sessão de caso, busca Lucene, bookmarks, árvore TSK via SQLite). O engine roda dentro do bundle wrapper OSGi `iped.rcp.libs`, que junta engine + `iped-geo` + `iped-bfac` + as deps deles num único class space (sem o `iped-app` desde o T144, nem os jars que só a UI Swing, o NOA ou o processamento usam — entre eles o FFmpeg do `VideoThumbsMaker` e o `neo4j-java-driver`) e faz `Export-Package: iped.*`;
- **out-of-process** para **processamento** (`ProcessingLaunchService` → `java -jar iped.jar <args do Bootstrap>`).

O código de produção da RCP (`iped-rcp/bundles/*/src/main/java`) importa **77 tipos** deste módulo — 74 classes de topo, uma delas (`datasource.AD1DataSourceReader`) só pelo aninhado `AD1InputStreamFactory`, e os aninhados `core.Worker.STATE`, `search.TimelineResults.TimeItemId` e `task.index.IndexItem.KnnVector`; o `data.ItemId` também por nome qualificado (contagem de 2026-12-16, em `dd3d8e6c4`):

| Pacote | Classes consumidas pela RCP |
|---|---|
| `data` | `IPEDSource`, `IPEDMultiSource` (sessão de caso), `Bookmarks` (`STATEFILENAME`), `Category`, `SimpleFilterNode`, `ReportInfo`, `ItemId`, `ItemIdSet` (bookmarks, importação de palavras-chave), `Item` (nomes de campo), `CaseData` (o codificador de faces externas) |
| `search` | `IPEDSearcher`, `QueryBuilder`, `MultiSearchResult`, `LuceneSearchResult`, `LoadIndexFields`, `TimelineResults` (+ `TimeItemId`), `Similar{Images,Faces,Document}Search`, `ImageSimilarity{Scorer,LowScoreFilter}`, `SimpleNodeFilterSearch` |
| `task` | `index.IndexItem` (nomes de campo), `HashTask.HASH`, `jumplist.JumpListTask`, `regex.RegexTask`, `ThumbTask`/`ImageThumbTask`/`video.VideoThumbTask` (a galeria **instancia** `ImageThumbTask` + `init(ConfigurationManager.get())`), `ParsingTask` (extração de texto do viewer), `AbstractTask`/`ExportFileTask`/`carver.BaseCarveTask` (estatísticas da janela de progresso), `index.IndexTask` (`TEXT_SIZE` do texto do viewer), `index.IndexItem.KnnVector`, `LanguageDetectTask`/`NamedEntityTask`/`PhotoDNALookup`/`similarity.ImageSimilarityTask` (nomes de campo e referências externas), `similarity.ImageSimilarity` (features da imagem externa, na fronteira `iped.rcp.core.awt`), `PythonTask` (codificador de faces externas), `MinIOTask` (contêiner movido) |
| `core` | `Worker` (+ `STATE`), `Statistics` (janela de progresso), `EvidenceStatus` (detecta caso ainda em processamento → modo near-live) |
| `config` | `Configuration`, `ConfigurationManager`, `AIFiltersConfig`, `ImageThumbTaskConfig`, `AnalysisConfig` (abertura externa, colunas), `FaceRecognitionConfig`/`AgeEstimationConfig`/`IndexTaskConfig`/`EnableTaskProperty` (filtros de similares, de faces e salvos), `AbstractTaskPropertiesConfig`/`TaskInstallerConfig` (codificador de faces externas), `FileSystemConfig` (leitura robusta das imagens, T220), `LocalConfig` (pasta temporária do engine), `PluginConfig` (plugins do engine e a biblioteca nativa do Sleuthkit) |
| outros | `preview.{PreviewRepositoryManager,PreviewKey,PreviewConstants}`, `localization.{Messages,CategoryLocalization}`, `lucene.DocValuesUtil`, `io.ParsingReader`, `util.{Util,UIPropertyListenerProvider,TikaInitializer}`, `Version`; `datasource.AD1DataSourceReader.AD1InputStreamFactory`, `io.ZIPInputStreamFactory` e `sleuthkit.SleuthkitInputStreamFactory` (abertura das evidências e contêiner movido), `datasource.SleuthkitReader` (`IN_FAT_FS`, texto das células), `sleuthkit.SleuthkitClient` (`shutDownServers` na saída da UI, T221) |

Regras:
- Esses tipos são **API de fato** da GUI nova. Renomear ou mudar assinatura quebra o build Tycho do `iped-rcp`, que consome o engine do `.m2`. Depois de mudanças aqui, rode `mvn install` + `mvn -f iped-rcp/pom.xml clean verify`. A janela de progresso SWT lê campos/estáticos de `Worker`, `Statistics`, `BaseCarveTask`, `ExportFileTask` e `ParsingTask`, assim como o `ProgressFrame`, e quebra em **runtime**.
- **Estado global** que a RCP assume:
  - o construtor do `IPEDSource` chama `Configuration.getInstance().loadConfigurables(<caso>/iped, true)`;
  - `PreviewRepositoryManager` é process-global e, desde o #3071, serve um repositório vazio, guardado até `close()`, para um caso read-only sem `previews.mv.db`. O `CaseSessionService` reabre o repositório quando o banco aparece (caso aberto durante o processamento) e fecha os repositórios ao fechar a sessão; o `PreviewRepositoryReopenTest` fixa esse contrato;
  - `CategoryLocalization.getInstance()` e `Statistics.get()` são singletons;
  - `SleuthkitReader.sleuthCase` é estático;
  - `TikaManager` (`iped-api`) guarda o `TikaConfig` num estático process-global (desde o #2550): parsers (`StandardParser`), viewers e `MediaTypes` lançam `IllegalStateException` até `TikaInitializer.init(ConfigurationManager.get())` rodar depois de carregar os configurables (o `CaseSessionService.initializeTika()` faz isso; chamadas seguintes são no-op);
  - `SleuthkitInputStreamFactory.sleuthkitCaseMap` (estático, `ConcurrentHashMap<Path,SleuthkitCase>`, #2229) cacheia um `SleuthkitCase` por caminho normalizado do DB: reabrir o caso no mesmo processo (ciclo near-live, File ▸ Open Case) reusa a mesma instância, e `IPEDSource.close()` não a fecha.

  Não transforme nada disso em estado por instância sem rever `iped.rcp.core.session.CaseSessionService`, que reabre o source a cada ciclo near-live.
- **Toques do branch 004 no engine**:
  - `Manager.prepareOutputFolder` copia `ui/` para `<caso>/iped/ui` (T053, guardado por `uiDir.exists()`; o build default não tem `ui/`) e, fora do Windows, dá o bit de execução ao `iped/ui/iped-ui` e ao `IPED-SearchApp.sh` da raiz do caso (T240; o bloco novo vem depois da cópia do `bin/`, que não muda);
  - `Neo4jChildLauncher.NEO4J_LIB_DIR_PROPERTY` (`iped.neo4j.lib.dir`, do T082) permite apontar `lib/neo4j` quando o engine não roda de um jar ao lado dele (bundle cache do Equinox, IDE). Desde o T206 ninguém a define na produção (a GUI RCP deste release não tem grafo, e o `LoadGraphDatabaseWorker` voltou ao texto do upstream); fica como gancho dos testes do T210 e de IDE, por decisão do usuário de 2026-12-13 (opção (a) do item (5) do T206; §23).
- Mapa completo do acoplamento UI ↔ engine: [iped-rcp/CLAUDE.md](../iped-rcp/CLAUDE.md) §4.2.

## 25. Checklist de PR

- [ ] Nova task tem `Config` correspondente (mesmo que minimal).
- [ ] `IPEDConfig.txt` documenta a nova flag.
- [ ] `TaskInstaller.xml` foi atualizado na posição correta.
- [ ] `isEnabled()` é respeitado em `process`.
- [ ] Logging via SLF4J.
- [ ] Não modificou `Manager`, `Worker`, `ProcessingQueues` sem teste de regressão.
- [ ] Não renomeou strings que viram chave de campo Lucene.
- [ ] Não introduziu dependência nativa sem documentação em `tools/`.
- [ ] Adicionou teste JUnit em `iped-engine/src/test/java/...` se for caminho importante.
- [ ] Se mexeu em classe listada no §24 (usada pela GUI RCP): `mvn install` + `mvn -f iped-rcp/pom.xml clean verify`.
