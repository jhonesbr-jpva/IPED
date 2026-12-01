# Módulo `iped-utils`

> Biblioteca de utilitários transversais usada por **todos** os outros módulos do IPED (exceto o `iped-graph-server`, que só depende do Neo4j), inclusive a GUI RCP (`iped-rcp`, §8). Trate qualquer mudança aqui como sensível: modificações em `IOUtil`/`ImageUtil` impactam engine, parsers, viewers, app e a GUI RCP.

## 1. Propósito

Fundação técnica do IPED: I/O, streams, hashes, imagens, formatação localizada, datas, processo externo (ImageMagick), ícones e XML. Sem lógica de negócio — apenas helpers reutilizáveis.

- Empacotamento: `jar`. Compilado para **Java 21**.
- Versão: `4.4.0-SNAPSHOT` (parent `iped:iped-parent`).
- Consome do `iped-api`: `IItem`/`IItemReader`, `IStreamSource`, `ISeekableInputStreamFactory`, as classes abstratas `IHashValue` e `SeekableInputStream`, `LocaleResolver` e `iped.localization.Messages` (catálogo `iped-utils-messages`).

## 2. Layout

Tudo vive no pacote único `iped.utils` (33 classes públicas). Organização lógica:

| Grupo | Classes |
|---|---|
| **I/O & Streams** | [`SeekableFileInputStream`](src/main/java/iped/utils/SeekableFileInputStream.java), [`LimitedInputStream`](src/main/java/iped/utils/LimitedInputStream.java), [`LimitedSeekableInputStream`](src/main/java/iped/utils/LimitedSeekableInputStream.java), `ByteArrayImageInputStream`, `EmptyInputStream`, `FileInputStreamFactory`, `SeekableInputStreamFactory`, `SimpleInputStreamFactory`, `RandomFilterInputStream`, `ReadOnlyRAFSeekableByteChannel`, `SeekableByteChannelImpl`, `PreviewStreamSource` |
| **Image** | [`ImageUtil`](src/main/java/iped/utils/ImageUtil.java), [`IconUtil`](src/main/java/iped/utils/IconUtil.java), [`ExternalImageConverter`](src/main/java/iped/utils/ExternalImageConverter.java), `QualityIcon`, `SelectImagePathWithDialog` |
| **Hash & Conteúdo** | [`HashValue`](src/main/java/iped/utils/HashValue.java), `FileContentSource` |
| **Formato/i18n** | [`UTF8Properties`](src/main/java/iped/utils/UTF8Properties.java), [`LocalizedFormat`](src/main/java/iped/utils/LocalizedFormat.java), `Messages` |
| **Data/Tempo** | [`DateUtil`](src/main/java/iped/utils/DateUtil.java), [`TimeConverter`](src/main/java/iped/utils/TimeConverter.java) |
| **String/Encoding** | `StringUtil`, `SimpleHTMLEncoder`, `EmojiUtil` |
| **Sistema** | [`IOUtil`](src/main/java/iped/utils/IOUtil.java), `ProcessUtil` *(parcialmente deprecated)*, `XMLUtil`, `LockManager` |
| **UI** | `UiUtil`, `SpinnerDialog` |

Recursos: `src/main/resources/iped/utils/emoji/` — ~3,4 mil PNGs embutidos como base64 pelo `EmojiUtil` (respondem pela maior parte do tamanho do jar).

## 3. Classes-chave

### 3.1 [`IOUtil`](src/main/java/iped/utils/IOUtil.java) — núcleo de arquivos
Operações de arquivo, fechamento de streams, validação de segurança. Métodos críticos:

- `IOUtil.closeQuietly(Closeable)` — fecha ignorando exceções (padrão de cleanup).
- `IOUtil.getValidFilename(String)` / `(String, int maxLength)` — sanitiza para Windows/NTFS (default 160 chars, preservando a extensão até 20 chars; **troca por espaço** `\/:;*?"<>|` e controles < 0x20; prefixa `1` em nomes reservados `CON`, `PRN`, `AUX`, `NUL`, `COMn`, `LPTn`; remove `.`/espaço finais).
- `IOUtil.isDangerousExtension(String)` — confere contra uma **lista negra** de 199 extensões executáveis/script (`EXE`, `BAT`, `COM`, `PS1`, `VBS`, `JAR`, `LNK`, `MSI`...). Usada por `isToOpenExternally` (abertura externa em `ExternalFileOpen` e nos viewers; política `ExternalOpenEnum`, default `ASK_IF_EXE`, confirmação via `JOptionPane` Swing).
- `IOUtil.copyFile(File, File)` — cópia com buffer de 1 MB.
- `IOUtil.deleteDirectory(File)` — exclusão recursiva com workaround para Windows long paths.
- `IOUtil.canWrite(File)` — teste real de escrita (mais confiável que `File.canWrite()`).
- `IOUtil.loadInputStream(InputStream)` — **CUIDADO:** carrega tudo na memória.
- `IOUtil.isDiskFull(IOException)` — detecta "disco cheio" multilíngue.
- `IOUtil.ignoreInputStream(InputStream)` — thread daemon que drena stdout/stderr de `Process`.

> ~150 chamadas em `iped-engine` e `iped-parsers` (~220 no total, incl. app, viewers e RCP). **Não altere assinaturas existentes.**

### 3.2 [`ImageUtil`](src/main/java/iped/utils/ImageUtil.java) — processamento de imagem
- Redimensionamento: `resizeImage`, `resizeImageFixed`, `getSamplingFactor`.
- Subsampling otimizado para imagens grandes: `getSubSampledImage(IItemReader, int size, String mimeType)` (+ overloads com `InputStream`/`File`; retorna `null` se nenhum `ImageReader` serve).
- Orientação EXIF: `applyOrientation(BufferedImage, int orientation)` (1–8), `rotate(img, pos)` (`pos` = 0–3 → 0°/90°/180°/270°; fora disso devolve a imagem intacta).
- Metadados JPEG: `readJpegWithMetaData`, `readJpegMetaDataComment`, `saveJpegWithMetadata`.
- Filtros: `blur`, `grayscale`, `getOpaqueImage`, `getCenteredImage`, `cloneImage`.
- Frames de vídeo (sprite): `getFrames`, `getBestFramesFit`, `getBmpFrames`.
- `updateImageIOPluginsPriority()` reordena (uma vez, `synchronized`) os `ImageReaderSpi` de cada MIME: JDK (`.sun`) primeiro, depois TwelveMonkeys, Apache, JAI e os demais.
- Casos especiais: JBIG2 (via MIME type), ICO (múltiplas imagens, seleciona maior).

### 3.3 [`ExternalImageConverter`](src/main/java/iped/utils/ExternalImageConverter.java)
Wrapper para ImageMagick (`magick convert`) ou GraphicsMagick (`gm`). Detecção automática, pool de threads, timeouts dinâmicos.

System properties (defaults): `extImgConv.enabled` (`false`), `extImgConv.useGM` (`false`), `extImgConv.lowDensity` (96), `extImgConv.highDensity` (250), `extImgConv.magickAreaLimit` (32 MP), `extImgConv.minTimeout` (20 s), `extImgConv.timeoutPerMB` (2 s), `extImgConv.winToolPathPrefix` (vazio; pasta-raiz que contém `tools/imagemagick` ou `tools/graphicsmagick`), `extImgConv.tmpDir` (`java.io.tmpdir`). No processamento quem as seta é o `ImageThumbTask.init()` (a partir do `ImageThumbTaskConfig`).

Timeout = `minTimeout + (imageSizeMB * timeoutPerMB)`, dobrado em high-res.

> ⚠️ O comando (`magick`, fallback `convert` legado, ou `gm`, com o caminho do `winToolPathPrefix`) é ajustado em campo **estático, uma única vez por JVM**, na primeira construção (`adjustCommand`). Defina as system properties **antes** de instanciar o primeiro `ExternalImageConverter` — por isso o `LifeCycle` da GUI RCP as seta no boot (§8).

### 3.4 [`HashValue`](src/main/java/iped/utils/HashValue.java)
Wrapper serializable para hashes (qualquer formato: MD5, SHA-1, SHA-256, edonkey). Estende a classe abstrata `iped.data.IHashValue` (que dá `toString()` em hex maiúsculo e `compareTo`/`equals`/`hashCode` por bytes). Construtores aceitam `byte[]` ou string hex (decodificada via Apache Commons Codec — lança `IllegalArgumentException` se inválido).

### 3.5 [`DateUtil`](src/main/java/iped/utils/DateUtil.java) + [`TimeConverter`](src/main/java/iped/utils/TimeConverter.java)
- `DateUtil`: `dateToString(Date)`/`stringToDate(String)` são thread-safe via `ThreadLocal<DateFormat>` (formato `yyyy-MM-dd'T'HH:mm:ss'Z'`, UTC); `tryToParseDate(String)` tenta 10 variantes ISO-8601 sob `synchronized` numa instância compartilhada (o método de instância `tryToParse` **não** é thread-safe).
- `TimeConverter`: conversão entre representações de timestamp:
  - `filetimeToMillis(long)`, `fileTimeToDate(long)` — NTFS (100-ns desde 1601).
  - `systemTimeToDate(long)` — **microssegundos** desde 1601 (timestamp WebKit/Chrome; apesar do nome, não é a struct `SYSTEMTIME`).
  - `unixTimeToDate(long)` — Unix epoch (segundos).
  - `PRTimeToDate(long)` — Mozilla PR_TIME (microsegundos).

### 3.6 [`UTF8Properties`](src/main/java/iped/utils/UTF8Properties.java)
Substituto de `java.util.Properties` com suporte real a UTF-8 (Java padrão usa ISO-8859-1). Só `load(File)`/`store(File)` são customizados: parsing manual de comentários (`#`), separador no primeiro `=` não escapado (suporte a `\=`), chave/valor com `trim()`, sem continuação de linha. `store(File)` grava com chaves ordenadas (`chave = valor`, CRLF).

### 3.7 [`LimitedInputStream`](src/main/java/iped/utils/LimitedInputStream.java) e [`LimitedSeekableInputStream`](src/main/java/iped/utils/LimitedSeekableInputStream.java)
Decoradores que limitam leitura a N bytes (com preservação de `mark`/`reset`). O `LimitedSeekableInputStream` adiciona `start` (offset inicial; janela `[start, start+limit)`) — usado por `Item.getSeekableInputStream()` (engine) para itens carved e itens com offset dentro do stream do pai.

### 3.8 [`SeekableFileInputStream`](src/main/java/iped/utils/SeekableFileInputStream.java)
Implementação de `iped.io.SeekableInputStream` via `FileChannel` (NIO). Preferida sobre `RandomAccessFile`.

### 3.9 [`IconUtil`](src/main/java/iped/utils/IconUtil.java)
Cache thread-safe de ícones. `getToolbarIcon(name, resPath)`, `getIcon(name, resPath, size)`, `getIconImages(name, resPath)`. Carrega PNG do classpath, gera variações redimensionadas via `ImageUtil.resizeImage`, renderiza com `QualityIcon` (antialiasing).

### 3.10 Outros
- `LocalizedFormat` — `NumberFormat` thread-safe (`ThreadLocal`; o locale do `LocaleResolver` é capturado no 1º uso de cada thread) + `getDecimalInstance(pattern)`.
- `StringUtil` — `convertCamelCaseToSpaces`, `getIgnoreCaseComparator`.
- `SimpleHTMLEncoder` — escape de `&`, `<`, `>`, `"`, `'` (origem Apache).
- `XMLUtil` — `getFirstElement(Element, tagName)`.
- `ProcessUtil` — os métodos por **porta** (`netstat`) são `@Deprecated`; `killProcess(name, arg)` (Windows `wmic` + `taskkill`, Linux `ps` + `kill -9`) segue em uso pelo `LibreOfficeViewer` para matar o `soffice.bin`. ⚠️ O `wmic` foi descontinuado e já não vem instalado em builds recentes do Windows 11 — aí o PID não é achado e o kill vira no-op silencioso.
- `EmojiUtil` — troca emojis por `<img>` com PNG base64 em HTML (usado pelos `ReportGenerator` de chats do `iped-parsers-impl` — WhatsApp, Telegram, Threema, UFED —, pelo `MetadataViewer` e pelo `ProgressFrame`).
- `LockManager<T>` — `ReentrantLock` por chave criado sob demanda (Caffeine com `weakValues`, coletado quando sem uso); usado pelo `ExportFileTask`.
- `RandomFilterInputStream` — pula blocos de 64 KB que parecem aleatórios (taxa de compressão LZ4) e expõe a taxa média em `getCompressRatio()` (`EntropyTask`, `RawStringParser`).
- `SeekableByteChannelImpl` — adapta `SeekableInputStream` para `SeekableByteChannel` (`Item.getSeekableByteChannel()`).

## 4. Dependências

```xml
<dependency> <groupId>org.slf4j</groupId>                  <artifactId>slf4j-api</artifactId>                     </dependency>
<dependency> <groupId>at.yawk.lz4</groupId>                <artifactId>lz4-java</artifactId>       <version>1.14.1</version></dependency>
<dependency> <groupId>commons-codec</groupId>              <artifactId>commons-codec</artifactId>  <version>1.15</version></dependency>
<dependency> <groupId>iped</groupId>                       <artifactId>iped-api</artifactId>       <version>${project.version}</version></dependency>
<dependency> <groupId>com.github.ben-manes.caffeine</groupId> <artifactId>caffeine</artifactId>    <version>3.2.2</version></dependency>
```

Versões: `slf4j-api` vem de `${slf4j.version}` (1.7.25, parent); as demais estão fixas aqui. Uso: `lz4-java` (fork mantido do lz4, adotado no upstream #3085; o pacote continua `net.jpountz.lz4`) → `RandomFilterInputStream`; `commons-codec` → `HashValue`; `caffeine` → `LockManager`. O build roda `maven-dependency-plugin` **3.8.1**, goal `analyze` (só avisa; subiu de 2.10 na migração para Java 21).

Indiretas (JDK): `javax.imageio.*`, `java.nio.file.*`, `java.awt.image.*`, `org.w3c.dom.*`, `javax.swing.*`.

## 5. Padrões e convenções

- **Filter/Decorator**: `LimitedInputStream extends FilterInputStream`.
- **Factory**: `FileInputStreamFactory`, `SimpleInputStreamFactory`.
- **Thread-safety**:
  - `ThreadLocal<DateFormat>` (DateUtil) — não compartilhe `SimpleDateFormat`.
  - `volatile` para flags (ex.: `IOUtil.ContainerVolatile`).
  - `synchronized` em poucos pontos: *one-time initialization* (`ExternalImageConverter.adjustCommand`, `ImageUtil.updateImageIOPluginsPriority`), instância compartilhada do `DateUtil.tryToParseDate`, cache do `IconUtil` e `UTF8Properties.load/store`.
- **Charset explícito**: `new InputStreamReader(file, "UTF-8")` ou `StandardCharsets.ISO_8859_1`. **Nunca** charset implícito.
- **Logger**: SLF4J — `LoggerFactory.getLogger(ClassName.class)`. Não use `System.out`/`err` (exceção legada: `ProcessUtil`).
- **Resource management**: prefira `try-with-resources`; `IOUtil.closeQuietly` para limpeza em `finally`.

## 6. Como contribuir

| Quero adicionar… | Onde |
|---|---|
| Função I/O genérica | `IOUtil` (estático). Documente thread-safety. |
| Operação de imagem | `ImageUtil` (estático). |
| Wrapper de stream | nova classe em `iped.utils`. |
| Conversão de data/timestamp | `DateUtil` ou `TimeConverter`. |
| Helper XML | `XMLUtil`. |
| Utilidade de string | `StringUtil`. |

Convenções:
- Métodos estáticos para utilitários sem estado.
- `get*` sem efeito colateral, `read*/write*` para I/O.
- `is*/has*` para booleans.

## 7. ⚠️ Classes sensíveis (top hits)

| Método | Razão |
|---|---|
| `IOUtil.closeQuietly` | >100 callers; mudança de assinatura quebra tudo. |
| `IOUtil.getValidFilename` | Crítico para segurança (NTFS reserved names, caracteres inválidos). |
| `ImageUtil.getSubSampledImage` | ~15 chamadas (engine, parsers, viewers, app, RCP); bottleneck de performance. |
| `HashValue(String)` | Parser hex usado em todo lookup de hash. |

Mudar essas classes exige busca cruzada (`Grep`) por todos os usos em `iped-engine`, `iped-parsers-impl`, `iped-viewers-impl`, `iped-app` e `iped-rcp/bundles`.

## 8. Consumidores principais

- **iped-engine** (~141 imports): `Item`, `IPEDSource`, `Manager`, `ImageThumbTask`, `DocThumbTask`, `VideoThumbTask`, `ExportFileTask`, `HTMLReportTask`, `IndexTask`, `ElasticSearchIndexTask`, `ParsingTask`.
- **iped-parsers-impl** (~108 imports): WhatsApp, Telegram, Discord, APKParser, OCRParser, Win10MailParser, PDF parser etc. Tipicamente para `DateUtil`, `TimeConverter`, `IOUtil`, `UTF8Properties`.
- **iped-viewers-impl** (~36 imports): `ImageViewer`, `TiffViewer`, `HexViewerPlus`, `AudioViewer`, `MetadataViewer`, `HtmlViewer`. Principalmente `ImageUtil`, `IconUtil`, `IOUtil`, `LocalizedFormat`.
- **iped-app** (~57 imports, a maioria na UI Swing `ui/`): principalmente `LocalizedFormat`, `IOUtil`, `IconUtil`, `ImageUtil`, `UiUtil`, `UTF8Properties`. Menores: `iped-carvers-impl` (só `IOUtil`) e `iped-geo`.

### Consumo pela nova GUI RCP (`iped-rcp`)

Mesmo esquema do `iped-api` ([iped-api/CLAUDE.md](../iped-api/CLAUDE.md) §9): os bundles **não** dependem do `iped-utils` diretamente — o jar vai embutido no wrapper OSGi `iped.rcp.libs` (Felix `maven-bundle-plugin`, `Embed-Dependency`/`Embed-Transitive`, `Export-Package: iped.*;x-internal:=true` — [pom](../iped-rcp/bundles/iped.rcp.libs/pom.xml)), consumido via `Require-Bundle`; o Tycho compila contra os binários do `.m2`. Mapa completo: [iped-rcp/CLAUDE.md](../iped-rcp/CLAUDE.md) §4.2.
- `iped.rcp.core`: `LocalizedFormat` (facetas `metadata/ValueCount`, `SingleValueCount`, `RangeCount`), `UTF8Properties` (`filters/SavedFiltersStore`), `IOUtil.canWrite`/`canCreateFile` (`CaseSessionService`, detecção de mídia read-only) e, desde o T122, `ImageUtil` + `ExternalImageConverter` (`awt/AwtImages`, a fronteira headless: o único pacote da RCP que chama os métodos que expõem `BufferedImage`; devolve os pixels como `iped.rcp.core.image.ArgbImage`).
- `iped.rcp.views`: `LocalizedFormat` (tabela, árvores, bookmarks, relatório) e `HashValue` (`gallery/GalleryThumbProvider`, que decodifica as miniaturas pelo `AwtImages` desde o T122).
- `iped.rcp.app`: o `LifeCycle` seta `extImgConv.winToolPathPrefix`/`extImgConv.enabled` **antes** de qualquer `ExternalImageConverter` ser construído (ver §3.3).
- `iped.rcp.progress` (plain jar na JVM de processamento): `LocalizedFormat`, direto do classpath plano.
- `iped.utils.Messages` (catálogo `iped-utils-messages`) resolve a pasta via `iped.localization.Messages`; no produto instalado depende do `iped.localization.dir` exportado pelo RCP no boot.
- ⚠️ Mudar assinatura pública aqui quebra também a GUI RCP: após o build FULL (`mvn clean install`), rode `mvn -f iped-rcp/pom.xml clean verify`.

## 9. Checklist de PR

- [ ] Não removeu ou renomeou método público existente.
- [ ] Charset explícito em qualquer I/O de texto.
- [ ] Resource cleanup garantido (`try-with-resources` ou `IOUtil.closeQuietly`).
- [ ] Logger SLF4J — sem `System.out`.
- [ ] Se mexeu em `IOUtil` ou `ImageUtil`, rodou ao menos `mvn -pl iped-engine,iped-parsers/iped-parsers-impl,iped-viewers/iped-viewers-impl test`.
- [ ] Se mexeu em classe usada pela GUI RCP (§8), rodou `mvn -f iped-rcp/pom.xml clean verify`.
