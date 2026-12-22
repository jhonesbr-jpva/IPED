# Módulo `iped-parsers`

> Camada de **extração estruturada** do IPED. Estende o framework Apache Tika para transformar arquivos brutos (banco de dados de WhatsApp, registry do Windows, PST, etc.) em itens com metadados indexáveis e subitens navegáveis.

## 1. Propósito

- Decodificar formatos complexos (chats, browsers, registry, P2P, etc.) e expor o conteúdo como **subitens** (`embedded documents` no léxico Tika).
- Gerar **metadados padronizados** (em `BasicProps` ou `ExtraProperties` de `iped-api`) que serão indexados pelo `iped-engine`.
- Produzir **HTML renderizável** quando aplicável (chat reports, mailbox views), usado pelos viewers.

O módulo é dividido em dois sub-projetos Maven:
- [`iped-parsers-impl/`](iped-parsers-impl) — implementações concretas (39 pacotes de 1º nível, ~63 contando subpacotes; ~430 classes).
- [`java-dbf/`](java-dbf) — fork patched de biblioteca para parsing de arquivos dBase III/IV (DBF).

## 2. Estrutura de `iped-parsers-impl`

```
iped/parsers/
├── apk/                # APK Android (manifest + assets)
├── ares/               # P2P Ares Galaxy (ShareH.dat / ShareL.dat)
├── bittorrent/         # .torrent, resume.dat, Transmission
├── browsers/           # Chrome, Firefox, Edge, Safari, IE (places, history, cache)
├── chat/               # Helpers para nomes de participantes (PartyStringBuilder)
├── compress/           # RAR, 7Z, LZFSE, Package
├── database/           # XBase/DBF, ESEDB (Extensible Storage Engine), MSAccess
├── discord/            # Cache JSON + binário Discord
├── emule/              # known.met, part.met, preferences.dat (ED2K hashes)
├── eventtranscript/    # Windows 10/11 Diagnostic Data (EventTranscript.db, SQLite)
├── evtx/               # Windows Event Log binário (BinaryXML)
├── external/           # Wrapper para executáveis CLI externos (conf/ExternalParsers.xml)
├── fork/               # ForkParser para parsing isolado
├── gdrive/             # Google Drive (snapshot, cloud)
├── image/              # TIFF multi-página
├── jdbc/               # Base para parsers via JDBC
├── lnk/                # Windows .lnk shortcuts
├── mail/               # RFC822, PST (libpst & libpff), DBX, Mbox, IncrediMail, MSG, Win10Mail
├── misc/               # OLE, OFX, OFC, genéricos
├── ocr/                # Tesseract (executável externo via ProcessBuilder)
├── plist/              # Apple Plist + NSKeyedArchiver (parsers + PListDetector)
├── python/             # Parsers escritos em Python (scripts/parsers/*.py) via JEP
├── registry/           # Windows Registry + RegRipper wrapper
├── security/           # Certificates, KeyStore, CryptoAPI blobs
├── shareaza/           # P2P Shareaza (binários MFC)
├── skype/              # Skype clássico (main.db) + v8+ (s4l-*.db), ambos SQLite
├── sqlite/             # SQLite core, detector de tipo de banco, undelete (slots deletados)
├── standard/           # StandardParser (composite + RawStringParser fallback)
├── telegram/           # Telegram Android (cache4.db, via telegram-decoder) / iOS (Postbox)
├── threema/            # Threema messenger (iOS ThreemaData.sqlite)
├── tor/                # Fragmentos de status de circuito Tor (gerados pelo TorTCCarver)
├── ufed/               # Universal Forensic Extraction Device (Cellebrite)
├── usnjrnl/            # NTFS $UsnJrnl:$J (change journal)
├── util/               # Utilitários (handlers, conversores, ItemInfo)
├── vcard/              # vCard contacts
├── video/              # FLV wrapper + MP4 custom detector
├── vlc/                # VLC ini
├── whatsapp/           # WhatsApp Android/iOS (decriptação + protobuf)
└── winx/               # Windows Timeline (10/11)
```

Recursos em `src/main/resources/`:
- `META-INF/services/org.apache.tika.detect.Detector` — registro SPI dos detectores customizados (`SQLiteContainerDetector`, `PListDetector`, `MP4Detector`).
- `iped/parsers/{common,discord,threema,util,vcard,whatsapp}/` — templates HTML, CSS, JS e imagens (avatares, ícones) usados para gerar relatórios. Os recursos de chat compartilhados por WhatsApp, Telegram e Discord ficam em `iped/parsers/util/` (`chat-html-template.txt`, `css/chat.css`, `css/tooltip.css`, `js/chat.js`, `img/*`) e são lidos pelo helper `iped.parsers.util.ChatUtil` (ex-`whatsapp/Util`); `whatsapp/` guarda só o `wa_decrypt.py`.
- `nativelibs/libesedb/{x86,x64}/` — DLLs do libesedb usadas por `EdgeWebCacheParser` e `Win10MailParser` (via `EsedbManager`).
- `AllowedRawMailHeaders.txt` — whitelist de headers de email (lida por `MetadataUtil`).

## 3. Modelo de um parser IPED

Todo parser herda de `org.apache.tika.parser.AbstractParser` (ou derivados como `SQLite3DBParser`, `AbstractDBParser`). Exceções: `StandardParser`/`CompositeExternalParser` estendem `CompositeParser`, e alguns estendem parsers do Tika (`MSGParser` → `OfficeParser`, `PDFTextParser` → `PDFParser`, `XMLParser` → `DcXMLParser`).

```java
public class MyFormatParser extends AbstractParser {
    private static final long serialVersionUID = 1L;
    public static final MediaType MY_MIME = MediaType.application("x-myformat");
    private static final Set<MediaType> SUPPORTED = Collections.singleton(MY_MIME);

    @Field public void setExtractEntries(boolean v) { this.extractEntries = v; } // configurável

    @Override public Set<MediaType> getSupportedTypes(ParseContext ctx) { return SUPPORTED; }

    @Override
    public void parse(InputStream in, ContentHandler handler, Metadata md, ParseContext ctx)
            throws IOException, SAXException, TikaException {
        XHTMLContentHandler xhtml = new XHTMLContentHandler(handler, md);
        xhtml.startDocument();
        // ... decode → escrever HTML, popular metadata, gerar subitens
        xhtml.endDocument();
    }
}
```

### Geração de subitens (embedded documents)

```java
EmbeddedDocumentExtractor extractor = context.get(EmbeddedDocumentExtractor.class,
        new ParsingEmbeddedDocumentExtractor(context));

Metadata subMeta = new Metadata();
subMeta.set(TikaCoreProperties.RESOURCE_NAME_KEY, "msg-001.txt");
subMeta.set(StandardParser.INDEXER_CONTENT_TYPE, "message/x-custom-message");
subMeta.set(ExtraProperties.DECODED_DATA, "true");

extractor.parseEmbedded(new ByteArrayInputStream(content), handler, subMeta, false);
```

### Contexto IPED disponível no `ParseContext`

- `ItemInfo` — metadados do item em processamento.
- `IItemReader` — acesso somente-leitura ao item.
- `IItemSearcher` — busca em itens já indexados (útil para resolver referências, ex.: anexos).
- `ICaseData` — dados globais do caso.
- `EmbeddedDocumentExtractor` — factory de subitens.
- `IgnoreCorruptedCarved` — presente quando `ignoreCorrupted=true` no `CarverConfig.xml` (ver [iped-carvers/CLAUDE.md](../iped-carvers/CLAUDE.md) §7): aí o `StandardParser` converte erro de parsing de item **carved** em `CorruptedCarvedException` e o engine descarta o item.

## 4. Parsers principais por categoria

### Browsers (`iped.parsers.browsers`)
Os parsers SQLite (`ChromeSqliteParser`, `FirefoxSqliteParser`, `SafariSqliteParser`) herdam de `AbstractSqliteBrowserParser` (extends `SQLite3DBParser`); `EdgeWebCacheParser`, `IndexDatParser`, `SafariPlistParser`, `CacheIndexParser` e `FirefoxSavedSessionParser` herdam direto de `AbstractParser`. Geram subitens `Visit`, `Download`, `Search`.
- `ChromeSqliteParser` → `x-chrome-history`, `x-chrome-downloads`, `x-chrome-searches`, cache via `CacheIndexParser`.
- `CacheIndexParser` — cache de disco do Chromium (Chrome, Edge antigo, apps Electron como o Discord): arquivo `index` mais os irmãos `data_0`…`data_5` (blocos) e `f_*` (externos), decodificados com as classes de `iped.parsers.discord.cache`. Os irmãos são localizados pelo `IItemSearcher` (mesma evidência e mesmo pai, não carved, sem slack, tamanho > 0, fora de `gpucache`). `CacheAddr` usa o **primeiro** irmão com o nome procurado e a ordem da busca não é determinística, por isso `preferLiveFiles` põe os não apagados na frente (ordenação estável; porte do `a5c724030` do branch `010-neo4j-optional-plugin`, T211 da 004, coberto por `CacheIndexParserTest`). Sem isso, um `data_N` apagado ao lado do vivo gerava, conforme a execução, URLs com lixo, entradas vazias e conteúdo faltando. Fica fora, como no 010 (o T095 de lá): um `index` apagado também é resolvido contra os arquivos vivos, e, entre várias gerações apagadas de um bloco, a escolha segue não determinística.
- `FirefoxSqliteParser` → `places.sqlite`.
- `EdgeWebCacheParser` → ESENT (`WebCacheV01.dat`) via libesedb nativa.
- `SafariSqliteParser` + `SafariPlistParser`.
- `IndexDatParser` → IE legacy.

### Comunicação
- `WhatsAppParser` — `msgstore.db`/`wa.db` (Android) e `ChatStorage.sqlite` (iOS); `ExtractorAndroid`, `ExtractorIOS`, `Message`, `Chat`, `WAContact`. Suporta decriptação. Renderiza HTML com `util/chat-html-template.txt` + `util/css/chat.css` e `util/js/chat.js` (via `ChatUtil`).
- `TelegramParser` — `cache4.db` (Android; objetos decodificados via `telegram-decoder-api`, com a impl `telegramdecoder.DecoderTelegram` carregada por reflexão do plugin) e banco Postbox do iOS (`PostBoxCoding`).
- `SkypeParser` — `main.db` (Skype clássico) e `s4l-*.db` (Skype v8+, `SkypeSqliteV12`), ambos SQLite.
- `DiscordParser` — JSON + cache binário (gzip/brotli/base64).
- `ThreemaParser` — `ThreemaData.sqlite` (iOS, `ExtractorIOS`).

### Email
- `RFC822Parser` — `.eml`, `message/rfc822`, `message/x-emlx`. Usa `mime4j`. Whitelist de headers em `AllowedRawMailHeaders.txt` (aplicada por `MetadataUtil`).
- `OutlookPSTParser` (java-libpst) e `LibpffPSTParser` (libpff nativa).
- `OutlookDBXParser` (delegação por reflexão para `OutlookDBXParserImpl` do plugin `java-dbx`), `MSGParser`, `MboxParser`, `IncrediMailParser`, `Win10MailParser`.

### Sistema (Windows)
- `RegistryParser` (+ plug-in `RegistryKeyParserManager`) — SYSTEM, SOFTWARE, SAM, SECURITY, NTUSER.DAT.
- `RegRipperParser` — wrapper para o tool externo.
- `EvtxParser` — Event Log binário.
- `EventTranscriptParser` — Windows 10/11 (`EventTranscript.db`, SQLite).
- `UsnJrnlParser` — `$UsnJrnl:$J` (gera timeline).
- `WinXTimelineParser` — Windows Timeline.
- `LNKShortcutParser` — atalhos.

### P2P
- eMule: `KnownMetParser`, `PartMetParser`, `PreferencesDatParser`, `EmuleCollectionParser` (hashes ED2K, detecção CSAM). `KnownMetDecoder` também é reusado pelo `KnownMetCarveTask` do engine.
- Shareaza: `ShareazaDownloadParser`, `ShareazaLibraryDatParser`, `ShareazaSearchesDatParser` (binário MFC).
- Ares: `AresParser` + `AresDecoder`.
- BitTorrent: `TorrentFileParser`, `BitTorrentResumeDatParser`, `BitTorrentResumeDatEntryParser` (entradas recuperadas pelo `ResumeDatEntryCarver`), `BitTorrentGenericDatParser`, `TransmissionResumeParser` (lib `bencode`).

### SQLite-based
Base: `SQLite3DBParser` → `AbstractDBParser`.
- Copia o banco para arquivo temporário e abre conexão JDBC via `SQLiteConfig` — propositalmente **não** read-only (#1186) —, embrulhada em `DelegatingConnection` que apaga os temporários (`-wal`/`-shm`/`-journal`) no `close()`.
- Localiza no caso (via `IItemSearcher`) os arquivos irmãos `-wal`/`-journal` e os copia ao lado do temporário, para o SQLite aplicar o conteúdo pendente.
- `SQLiteUndelete` recupera slots deletados.
- `TableReportGenerator` (pacote `jdbc`) cria relatório HTML por tabela.
- `SQLiteContainerDetector` (SPI) confere o header `SQLite format 3\0` e identifica o tipo específico do banco (WhatsApp, Skype, Chrome, Firefox, Safari, Timeline, EventTranscript, GDrive, ...) pelos nomes de tabela em `sqlite_master`.

### Carving e fallback
- `StandardParser` — Composite que detecta MIME, despacha para parser apropriado, com **fallback para `RawStringParser`** quando não há parser específico e como *error parser* em caso de exceção (contador estático `parsingErrors`).
- `RawStringParser` — extrai strings brutas por heurística de mapa de caracteres (ISO-8859-1/UTF-8/UTF-16 misturados; tamanho mínimo `minRawStringSize`, default 4); com `entropyTest` filtra trechos aleatórios/comprimidos (razão de compressão LZ4, gravada em `compressRatioLZ4`). Última linha de defesa.

### Outros
- `PythonParser` (fork): na varredura de `scripts/parsers/`, um script cujo import falha (módulo Python não instalado, `ModuleNotFoundError`, ou classe Java que este engine não tem, `ImportError`) é desligado com log ERROR (`isImportFailure`). O caso típico do `ImportError` é uma UI nova abrindo um caso antigo: o `PythonParserJabber.py` copiado nos casos antes do upstream #3002 importa `iped.parsers.whatsapp.Util`, hoje `iped.parsers.util.ChatUtil`. Qualquer outra falha ao carregar um script aborta a criação do `TikaConfig`, como no upstream (coberto por `PythonParserTest` + `BrokenImportParser.py`).
- `APKParser`, `VCardParser`, `OFXParser`, `GenericOLEParser`, `ExternalParser`, `PythonParser` (parsers Python via JEP), `OCRParser` (Tesseract, executável externo), `CertificateParser`/`KeystoreParser`/`CryptoAPIBlobParser` (`security`), `UfedChatParser`/`UfedMessageParser`/`UfedEmailParser`/`UfedAccountableParser` (`ufed`), `TorTcParser`, `TiffPageParser`, `EmptyVideoParser`, `FLVParserWrapper`, `MP4Detector`.

## 5. Dependências principais

| Lib | Versão | Para que serve |
|---|---|---|
| `tika-core`, `tika-parsers-standard-package` | 2.4.0-p1 (`${tika.core.version}` / fixo) | Framework de parsing |
| `tika-parser-sqlite3-module` | 2.4.0 (`${tika.version}`) | SQLite via Tika |
| `sqlite-jdbc` | 3.51.3.0 (`${xerial.sqlite.version}`) | SQLite JDBC driver |
| `java-libpst` | 0.9.5-20210209-p1 | Outlook PST |
| `bencode` | 1.4.1 | BitTorrent / .torrent |
| `sevenzipjbinding(-all-platforms)` | 16.02-2.01 | RAR, 7Z |
| `icepdf-core` | 7.0.0 | Extração alternativa de texto PDF (`PDFTextParser`, `@Field useIcePDF`) e render em `PDFToImage` (core PDF é PDFBox, via Tika). ⚠️ 2026-12-07: no Java 21 o IcePDF 7.0.0 não desenha o texto das páginas no viewer legado (`GlyphText.normalizeToUserSpace`; smokes do release `rel-3` da 004); o `paintPage` do `PDFToImage` (OCR com `pdfToImgLib = icepdf`, o padrão do `OCRConfig.txt` até a T205) passa pelo mesmo `Page.init` e perde o texto da página (conferido em 2026-12-22 no `rel-5`: a de `test_pdfResumes.pdf` sai em branco pelo IcePDF e inteira pelo PDFBox), então o PDFBox passa a ser o padrão da conversão, e o IcePDF fica como opção (T205, aprovada pelo usuário em 2026-12-22, a implementar); a extração com `useIcePDF` passa pelo mesmo caminho e fica a conferir — VW-07, T136 e T205 do [tasks.md da 004](../specs/004-rcp-gui-migration/tasks.md) |
| `isoparser` | 1.9.41.6 | MP4 atoms |
| `libfqlite` | 1.57.09 | SQLite undelete (traz `antlr4-runtime` 4.13.2) |
| `png-reader` | jdk11+28-p1 | Leitor PNG patchado do JDK 11 (`com.sun.imageio.plugins.png2`, registrado via SPI do ImageIO à frente do leitor do JDK). No Java 17+ exige `--add-exports java.desktop/com.sun.imageio.plugins.common` e `java.desktop/sun.awt.image` (`Bootstrap.getCustomJVMArgs()` em runtime; surefire nos testes — ver §8) |
| `dd-plist` | 1.26 | Apple Plist |
| `metadata-extractor` (`com.drewnoakes`) | 2.20.0 | Metadados de imagem/vídeo (EXIF, XMP...): dependência direta, excluída do `tika-parsers-standard-package` para que os parsers de imagem do Tika e as classes que a usam direto (`MP4Detector`, `whatsapp.LinkExtractor`) rodem na 2.20 |
| `telegram-decoder-api` / `-impl` | 1.0.16 (`${telegram.version}`) | Telegram decode (`-impl` só `test` aqui; em runtime vem como plugin em `plugins/`) |
| `java-dbx` (test) | 1.1-p6 | Impl do DBX (Outlook Express); em runtime vem como plugin e é carregada por reflexão pelo `OutlookDBXParser` |
| `RagingMoose` | commit `c92dba1` | Descompressão LZFSE (`LZFSEParser`) |
| `jna` | 5.14.0 | Native libs (libesedb) — atualizado de 5.7.0 na migração Java 21 |
| `jep` | 4.0.3 | Java Embedded Python (`PythonParser`, parsers em `scripts/parsers/`) |
| `apk-parser` | 2.6.10 | APK Android |
| `ofx4j` | 1.36 | Open Financial Exchange |
| `ez-vcard` | 0.10.6 | vCard |
| `jackson-{core,databind}`, `gson`, `openjson`, `json-simple` | – | JSON variantes |
| `commons-text`, `commons-lang`, `commons-validator` | – | utilitários |
| `reflections`, `j2html`, `guava`, `spring-expression` | – | reflexão/HTML/avaliador |
| `mockito-core` (test) | 3.8.0 | Testes |

`java-dbf` é dependência interna (submódulo) usado pelo `XBaseParser`.

## 6. Registro de parsers e MIME types

- **Parsers**: registrados explicitamente em [`iped-app/resources/config/conf/ParserConfig.xml`](../iped-app/resources/config/conf/ParserConfig.xml) (formato TikaConfig: `<parser class="...">` + `<params>` que alimentam os `@Field`; ~127 entradas ativas, 68 classes `iped.parsers.*`). `iped.engine.config.ParsersConfig` funde os overrides de profile (`profiles/{forensic,pedo,triage}/conf/ParserConfig.xml` substituem entradas pelo `class`), remove as marcadas `iped:disabled="true"` e grava um XML temporário que o `ParsingTask` aponta em `System.setProperty("tika.config", ...)`. O `StandardParser` (ponto de entrada) lê esse config via `TikaConfig.getDefaultConfig()` e agrega `getAllComponentParsers()`.
- **MIME types**: globs/magic dos tipos IPED ficam em `conf/CustomSignatures.xml`.
- **Detectores**: registrados em `META-INF/services/org.apache.tika.detect.Detector`. Para criar um detector novo, implemente `Detector` e adicione a linha no SPI.

Fluxo simplificado:
```
iped-engine → StandardParser.parse()
   1. Usa INDEXER_CONTENT_TYPE já definido pelo engine; só roda o Detector se ausente
   2. Procura parser para o MediaType (ForkParser out-of-process, se habilitado)
   3. parser.parse() → escreve XHTML + Metadata
   4. Sem parser específico: fallback RawStringParser; em exceção: errorParser
      (RawStringParser) + parsingErrors++ — ou CorruptedCarvedException p/ item carved
   5. Subitens via EmbeddedDocumentExtractor
```

## 7. Convenções para metadados

- Sempre defina `TikaCoreProperties.RESOURCE_NAME_KEY` ao gerar um subitem.
- Para subitens, use `StandardParser.INDEXER_CONTENT_TYPE` (NÃO `Metadata.CONTENT_TYPE`) — o engine usa esse campo para indexar como o tipo "lógico" do subitem.
- Marque conteúdo decodificado com `ExtraProperties.DECODED_DATA = "true"`.
- Linhas de comunicação:
  - `ExtraProperties.COMMUNICATION_FROM/TO/DATE/DIRECTION`
  - `ExtraProperties.CONVERSATION_ID/NAME/PARTICIPANTS/...`
  - `ExtraProperties.MESSAGE_SUBJECT/BODY/DATE/ATTACHMENT_COUNT`
- Anexos referenciados: `ExtraProperties.LINKED_ITEMS` + `ExtraProperties.SHARED_HASHES`.
- **Nunca sobrescreva** chaves de `BasicProps` (`NAME`, `LENGTH`, `HASH`, `MODIFIED`...) — são populadas pelo engine; mexer aí quebra indexação.

## 8. Testes

- Estrutura em `src/test/java/iped/parsers/` (61 classes `*Test`). Não há base única: cada pacote de teste tem seu `AbstractPkgTest` (`browsers`, `telegram`, `usnjrnl`, `util`, `whatsapp`) com `ParseContext` preconfigurado e rastreadores de subitens (`EmbeddedTrackingParser` no de `util`; `Embedded*Parser` específicos nos demais). Só 16 testes estendem um `AbstractPkgTest`; os demais estendem `TestCase` direto ou usam JUnit 4 (`@Test`).
- Fixtures de arquivos pequenos em `src/test/resources/test-files/`.
- **Java 21**: o `maven-surefire-plugin` 3.5.4 passa `--add-exports=java.desktop/com.sun.imageio.plugins.common=ALL-UNNAMED --add-exports=java.desktop/sun.awt.image=ALL-UNNAMED` (exigido pelo `png-reader` patchado; sem isso o `ImageIO.read` de PNG falha e o `OCRParserTest` de PSD/SVG quebra). O `@{argLine}` preserva o agente do JaCoCo, atualizado para 0.8.12 (o 0.8.8 não instrumenta class files major 65).
- Comandos:
  ```bash
  mvn -pl iped-parsers/iped-parsers-impl test                     # todos
  mvn -pl iped-parsers/iped-parsers-impl test -Dtest=WhatsAppParserTest
  mvn -pl iped-parsers/iped-parsers-impl test -Dtest='*Mail*'
  mvn -pl iped-parsers/iped-parsers-impl jacoco:report            # coverage em target/site/jacoco/
  ```
- Debug remoto: `mvn -Dmaven.surefire.debug test` (porta 5005).

## 9. Como adicionar um novo parser

1. Crie a classe em `iped.parsers.<categoria>.MyFormatParser`.
2. Defina `MediaType` público (`public static final MediaType MY_MIME = ...`).
3. Implemente `getSupportedTypes` e `parse`.
4. **Registre** o parser em `iped-app/resources/config/conf/ParserConfig.xml` (`<parser class="iped.parsers.<categoria>.MyFormatParser">`, com `<params>` para os `@Field`) — sem isso o `StandardParser` não o enxerga. Ajuste os `profiles/*/conf/ParserConfig.xml` se o profile precisar de outro comportamento.
5. Detecção: glob/magic simples vão em `conf/CustomSignatures.xml`; detecção que exige abrir o conteúdo pede um `Detector` registrado em `META-INF/services/org.apache.tika.detect.Detector`.
6. Adicione teste em `src/test/java/.../MyFormatParserTest.java` (estendendo o `AbstractPkgTest` do pacote ou `TestCase`). Anexe fixtures em `src/test/resources/test-files/`.
7. Não esqueça: parsers devem ser **stateless** (exceto os campos `@Field` injetados pelo Tika) e **serializáveis** (`serialVersionUID`).

## 10. Checklist de PR

- [ ] Parser herda de `AbstractParser` (ou `SQLite3DBParser`/`AbstractDBParser` quando aplicável).
- [ ] `getSupportedTypes()` retorna `Set<MediaType>` (use `Collections.singleton` se único).
- [ ] Subitens recebem `TikaCoreProperties.RESOURCE_NAME_KEY` e `StandardParser.INDEXER_CONTENT_TYPE`.
- [ ] Não usa charset implícito — UTF-8 ou ISO-8859-1 explícito.
- [ ] Sem APIs que saíram do JDK (Java 21): nada de `javax.xml.bind.DatatypeConverter` — use `java.util.Base64`/`HexFormat` (o `TelegramParser` migrou para `Base64.getMimeDecoder()` na feature 003).
- [ ] Streams fechados via try-with-resources (TikaInputStream geralmente gerencia).
- [ ] Teste JUnit cobrindo subitens e metadados principais.
- [ ] Parser registrado em `conf/ParserConfig.xml` (e nos profiles, se aplicável).
- [ ] Se adicionou detector, registrou em `META-INF/services/...`.
- [ ] Se adicionou recurso (HTML/CSS/JS), colocou em `iped/parsers/<categoria>/`.

## 11. Submódulo `java-dbf`

Fork patched do `javadbf` (pacote `com.linuxense.javadbf`, 7 classes; artefato `iped:java-dbf:1.0-patched`) para parsing de arquivos dBase III/IV (.dbf). Consumido por `iped.parsers.database.XBaseParser` (`DBFReader`). Mudanças aqui são raras; cuide para manter compatibilidade com testes existentes.

## 12. Consumo pela nova GUI RCP (`iped-rcp`)

Classes deste módulo importadas diretamente pela GUI RCP (features 004/005):
- `iped.rcp.viewers.text.TextParseJob` (T129, no lugar do `TextExtraction` apagado) — `StandardParser` com `setForkParserAllowed(false)` (T116: o parsing sob demanda do Texto e das Ocorrências nunca sobe processo externo, como o `UICaseDataLoader` do Swing) + `MetadataUtil.clone(...)`, lido pelo `ParsingReader` do engine.
- `iped.rcp.views.gallery.GalleryThumbProvider` — `MetadataUtil.isImageType/isImageSequence/isVideoType`.
- `iped.rcp.views.RelatedItemsQueries` — `KnownMetParser.isKnownMetMimeType(...)` (aceita `application/x-emule-known-met` e o legado `application/x-emule` de casos processados antes do #2424) e as constantes `AresParser.ARES_MIME_TYPE`, `ShareazaLibraryDatParser.LIBRARY_DAT_MIME_TYPE` para escolher o campo de hash (eDonkey/SHA-1/MD5) da consulta de `ExtraProperties.SHARED_HASHES` (itens relacionados P2P).
- `iped.rcp.progress.ProgressWindow` — lê o contador estático `StandardParser.parsingErrors` (estatísticas de progresso).

Os bundles OSGi (`iped.rcp.views`, `iped.rcp.viewers`) só alcançam este módulo via o wrapper `iped.rcp.libs` (`Require-Bundle`; Felix `maven-bundle-plugin` com `Embed-Dependency`/`Embed-Transitive` da árvore do `iped-engine` e `Export-Package: iped.*;x-internal:=true` — ver [`iped-rcp/bundles/iped.rcp.libs/pom.xml`](../iped-rcp/bundles/iped.rcp.libs/pom.xml)); o `iped.rcp.progress` é um jar comum compilado contra `iped-engine` (`provided`) que roda no classpath da JVM de processamento. Renomear/mudar assinatura dessas classes ou constantes quebra também o build da GUI RCP.
