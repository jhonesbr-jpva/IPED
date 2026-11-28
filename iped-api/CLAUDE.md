# Módulo `iped-api`

> Documentação destinada a agentes de IA e desenvolvedores. Mantenha esse documento atualizado ao alterar a API.

## 1. Propósito

O `iped-api` é o **módulo de contratos** do IPED (Indexador e Processador de Evidências Digitais). Quase não contém lógica — interfaces, classes abstratas (`IHashValue`, `SeekableInputStream`), exceções e constantes que os outros módulos consomem ou implementam (todos, exceto o `iped-graph-server`, que só depende do Neo4j), além de poucos helpers com comportamento (`Messages`/`LocalizedProperties`, `MediaTypes`, `URLUtil`).

- Define o contrato central da plataforma (item de evidência, fonte de dados, busca, configuração, I/O).
- É a base para plugins, extensões e isolamento de camadas (engine ↔ viewers ↔ parsers).
- Empacotamento: `jar`. Compilado para **Java 21**.
- Versão: `4.4.0-SNAPSHOT` (parent `iped:iped-parent`).

Qualquer mudança aqui propaga para todo o ecossistema. Trate como API pública: **prefira aditivo, evite breaking changes.**

## 2. Layout

```
iped-api/src/main/java/iped/
├── configuration/  # Configurable, ObjectManager, EnabledInterface, IConfigurationDirectory
├── data/           # IItem, IItemReader, IItemId, IIPEDSource, ICaseData, IBookmarks, IMultiBookmarks, IHashValue, SelectionListener
├── datasource/     # IDataSource
├── exception/      # IPEDException, ParseException, QueryNodeException, ZipBombException
├── io/             # SeekableInputStream, ISeekableInputStreamFactory, IStreamSource, URLUtil
├── localization/   # LocaleResolver, LocalizedProperties, Messages
├── properties/     # BasicProps, ExtraProperties, MediaTypes
└── search/         # IIPEDSearcher, IItemSearcher, IMultiSearchResult, SearchResult
```

## 3. Interfaces e classes principais

### 3.1 [`iped.data.IItem`](src/main/java/iped/data/IItem.java)
Interface principal — **arquivo de evidência completo** com propriedades, metadados e acesso ao conteúdo.

- Estende `IItemReader`.
- ~80 métodos declarados (vários re-declaram os de `IItemReader`). Categorias: categoria/labels, hierarquia (parent/child), metadados de arquivo, datas (`creation`, `modification`, `access`, `change`), flags (`carved`, `deleted`, `subItem`, `root`, `dir`, `timedOut`), atributos extras (`getExtraAttribute`/`setExtraAttribute`), I/O (`getBufferedInputStream`, `getSeekableInputStream`, `getTikaStream`, `getTempFile`).
- `createChildItem()` é o factory method usado pelos parsers/carvers para gerar subitens.
- `dispose()` libera temporários e handles — chame-o no fim do ciclo de vida.

**Implementação concreta:** `iped.engine.data.Item` (em `iped-engine`).

### 3.2 [`iped.data.IItemReader`](src/main/java/iped/data/IItemReader.java)
Vista somente-leitura sobre um `IItem`. Estende `IStreamSource`. Use-a em métodos que só precisam ler — não acoplar UI/Engine ao `IItem` mutável.

### 3.3 [`iped.data.IIPEDSource`](src/main/java/iped/data/IIPEDSource.java)
Acesso centralizado a uma fonte (caso) com índice Lucene, leitura de itens, bookmarks. Constantes: `INDEX_DIR = "index"`, `MODULE_DIR = "iped"`, `SLEUTH_DB = "sleuth.db"`.

### 3.4 [`iped.configuration.Configurable<T>`](src/main/java/iped/configuration/Configurable.java)
Padrão usado para todo componente que carrega configuração de arquivo (estende `Serializable`):
```java
DirectoryStream.Filter<Path> getResourceLookupFilter();
default void processConfigs(List<Path> resources) throws IOException; // chama processConfig() p/ cada recurso
void processConfig(Path resource) throws IOException;
T getConfiguration();
void setConfiguration(T config);
```
Implementações vivem em `iped-engine/config/` (ver `AbstractPropertiesConfigurable`, `AbstractTaskPropertiesConfig`, etc.).

### 3.5 [`iped.properties.BasicProps`](src/main/java/iped/properties/BasicProps.java)
36 constantes `String` de propriedades básicas indexadas no Lucene: `ID`, `PARENTID`, `NAME`, `EXT`, `TYPE`, `LENGTH`, `PATH`, `CATEGORY`, `CREATED`, `MODIFIED`, `ACCESSED`, `CHANGED`, `DELETED`, `HASH`, `ISDIR`, `ISROOT`, `HASCHILD`, `CARVED`, `SUBITEM`, `OFFSET`, `TIMEOUT`, `CONTENTTYPE`, `META_ADDRESS`, `MFT_SEQUENCE`, `FILESYSTEM_ID`, `TRACK_ID`, etc. As strings literais **são chaves de documentos Lucene** (nem sempre iguais ao nome da constante: `LENGTH = "size"`) — renomear quebra índices persistidos.

`BasicProps.SET` é um `HashSet` **mutável** com os campos "básicos" (30 das 36 constantes — ficam de fora `META_ADDRESS`, `MFT_SEQUENCE`, `FILESYSTEM_ID` e os `*TRACK_ID`); o `IndexItem` (que estende `BasicProps`) acrescenta mais 5 no init estático (`ID_IN_SOURCE`, `SOURCE_PATH`, `SOURCE_DECODER`, `HAS_PREVIEW`, `PREVIEW_EXT`). É usado para pular campos básicos ao recarregar atributos extras do documento Lucene (`IPEDReader`, `IndexItem`) e pelo `MetadataUtil` (parsers) para prefixar com `meta:` metadados de parser que colidem com esses nomes.

### 3.6 [`iped.properties.ExtraProperties`](src/main/java/iped/properties/ExtraProperties.java)
Propriedades extras agrupadas por domínio: comunicação (`CONVERSATION_*`, `COMMUNICATION_*`, `MESSAGE_*`), email, chat, UFED (`UFED_*`), usuário/contato (`USER_*`), hashes/segurança (`CSAM_HASH_HITS`, `HASHDB_*`), datas especiais, faces (`FACE_*`), transcrição de áudio, prefixos de metadados por tipo (`meta:`, `common:`, `audio:`, `image:`, `video:`, `pdf:`, `html:`, `office:`, `ufed:`, `p2p:`) e **YARA** (abaixo). Algumas constantes são `org.apache.tika.metadata.Property` tipadas (datas/inteiros/booleanos, ex.: `COMMUNICATION_DATE`) — use `.getName()` para obter a chave. Use estas chaves para campos definidos por parsers/tasks.

**Campos YARA** (adicionados neste fork pela feature 001; populados pela `YaraScanTask` — ver [iped-engine/CLAUDE.md](../iped-engine/CLAUDE.md) §22):
- `YARA_PREFIX = "yara:"` — namespace de todos os campos YARA; o `ColumnsManager` da UI Swing agrupa os campos com esse prefixo numa faceta própria.
- `YARA_TAGS = "yara:tag"` — multi-valorado: união das tags das regras que casaram.
- `YARA_MATCH_PREFIX = "yara:match:"` — um campo multi-valorado `yara:match:<namespace>/<regra>` por regra que casou, com um valor por string casada distinta (ASCII imprimível ou hex minúsculo); o `MetadataPanel` (Swing) usa os valores como termos de realce, como faz com `Regex:*`. Os antigos `yara:rule`/`yara:matches` (JSON) foram removidos (rev-5).

### 3.7 [`iped.properties.MediaTypes`](src/main/java/iped/properties/MediaTypes.java)
Tipos MIME customizados do IPED + helpers para o registro Tika:
- `DISK_IMAGE`, `RAW_IMAGE`, `EWF_IMAGE`, `ISO_IMAGE`, `VMDK`, `VHD`, `VHDX`, `VDI` (+ variantes `E01_IMAGE`/`EX01_IMAGE`/`EWF2_IMAGE`, `VMDK_DATA`/`VMDK_DESCRIPTOR`)
- `METADATA_ENTRY`, `UNALLOCATED`, `UFED_EMAIL_MIME`, `UFED_MESSAGE_MIME`, `UFED_CALL_MIME`, etc.
- `OUTLOOK_MSG`, `MS_PUBLISHER`, `CHAT_MESSAGE_MIME`
- Métodos: `getMediaTypeRegistry()`, `normalize()`, `getParentType()`, `isInstanceOf()`, `isMetadataEntryType()`, `getMimeTypeString(IItemReader)`.

### 3.8 Outras interfaces críticas
- `IItemId`, `IIPEDSearcher`, `IItemSearcher`, `IMultiSearchResult`, `SearchResult` — API de busca Lucene.
- `IBookmarks`/`IMultiBookmarks` — marcadores em caso único / multi-caso (com `SelectionListener`).
- `SeekableInputStream` / `ISeekableInputStreamFactory` / `IStreamSource` — I/O com `seek`.
- `IConfigurationDirectory`, `ObjectManager<T>`, `EnabledInterface` — sistema de plugins/configs.
- `IPEDException`, `ParseException`, `QueryNodeException`, `ZipBombException` (com `MAX_COMPRESSION = 100` e `ZIPBOMB_MIN_SIZE = 1GB`).
- `LocaleResolver` (lê system property `iped-locale`), `LocalizedProperties`, `Messages` — ver §3.9.

### 3.9 [`iped.localization`](src/main/java/iped/localization/) — `LocaleResolver`, `Messages`, `LocalizedProperties`
- `LocaleResolver`: locale global = system property `iped-locale` (`LOCALE_SYS_PROP`, language tag) ou `Locale.getDefault()`; `setLocale(Locale)` **grava** a property (a GUI RCP usa isso — §9).
- `Messages.getExternalBundle(bundleName, locale)`: carrega `.properties` em **UTF-8** da pasta externa `localization/` (não do classpath). Ordem de resolução da pasta (alterada neste fork, task T065 da feature 004): (1) `-Diped.localization.dir` (`LOCALIZATION_DIR_PROP`); (2) `localization/` irmã da pasta do jar (`<release>/lib/iped-api-*.jar` → `<release>/localization`), só se a classe vem de um jar `file:`; (3) subida limitada a partir de `user.dir` procurando `iped-app/resources/localization` (dev). Sem pasta → `MissingResourceException` clara (antes estourava com `NullPointerException`). Dentro do wrapper OSGi o passo (2) não funciona — por isso o RCP fixa o (1) no boot.
- `LocalizedProperties`: nome de campo ↔ rótulo localizado via catálogo `iped-properties` (`getLocalizedField`/`getNonLocalizedField`; carga lazy, uma vez por JVM).

## 4. Dependências

```xml
<dependency> <groupId>org.apache.lucene</groupId>    <artifactId>lucene-core</artifactId>    <version>${lucene.version}</version>    </dependency> <!-- 9.2.0 -->
<dependency> <groupId>org.apache.tika</groupId>      <artifactId>tika-core</artifactId>      <version>${tika.core.version}</version> </dependency> <!-- 2.4.0-p1 -->
```
As versões vêm das properties do parent (`pom.xml` raiz). Logging (`log4j`, `slf4j`), JUnit, Hamcrest também vêm do parent `iped:iped-parent`.

- **Lucene** é usado em `IIPEDSearcher` (`Query`) e `IIPEDSource` (`getSearcher()/getAnalyzer()/getReader()/getLeafReader()`).
- **Tika** é usado em `IItem`/`IItemReader` (`getTikaStream()`, `MediaType`, `Metadata`), `ExtraProperties` (`Property`, `TikaCoreProperties`) e `MediaTypes` (registro de tipos MIME).
- JDK `java.desktop`: `java.awt.Color` e `javax.swing.KeyStroke` em `IBookmarks`/`IMultiBookmarks`; `javax.imageio.stream.ImageInputStream` em `IItemReader`.

## 5. Convenções

- Interfaces públicas têm prefixo `I` (`IItem`, `IIPEDSource`, `IBookmarks`). Exceção histórica: `IHashValue` é **classe abstrata**.
- Implementações concretas correspondem sem o prefixo: `Item`, `IPEDSource`, `Bookmarks` (em `iped-engine`).
- Javadocs em código legado estão majoritariamente em **português brasileiro**; novos Javadocs (a partir da constituição v1.1.0) **DEVEM ser em inglês**. Ao reescrever substancialmente uma classe legada, traduzir o Javadoc do bloco afetado no mesmo PR. Edições triviais (rename, format) preservam o idioma original.
- Constantes em `UPPERCASE_WITH_UNDERSCORE`, com prefixos por domínio (`CONVERSATION_*`, `UFED_*`).
- Métodos: `get/set`, `is/has` para booleanos, `add/remove` para coleções.

## 6. Padrões de design observados

- **Factory** — `ISeekableInputStreamFactory`, `IItem.createChildItem()`.
- **Listener** — `SelectionListener`, `IMultiBookmarks.addSelectionListener`.
- **Manager/Registry** — `ObjectManager<T>`, `IConfigurationDirectory`.
- **Configurable mixin** — `Configurable<T>` com `getResourceLookupFilter()` (Strategy + Template Method).
- **Adapter** — `SeekableInputStream` adapta `InputStream` com `seek`.
- **Composite** — `IBookmarks` (single source) e `IMultiBookmarks` (multi source).

## 7. Como adicionar elementos com segurança

### 7.1 Nova propriedade num `IItem`
1. Adicione a constante em [`BasicProps`](src/main/java/iped/properties/BasicProps.java) **ou** em [`ExtraProperties`](src/main/java/iped/properties/ExtraProperties.java) (preferível para metadados de domínio).
2. Se entrar em `BasicProps`, decida se ela vai no `BasicProps.SET` (conjunto dos campos "básicos" que o engine não trata como atributo extra — ver §3.5; não contém todas as constantes).
3. Para dados de runtime (não persistentes), use `IItem.setExtraAttribute(key, value)` — não precisa alterar a API.
4. Para persistência no índice Lucene, propague em `iped-engine/task/index/IndexItem.java`.

### 7.2 Novo `Configurable<T>`
```java
public class MyConfig implements Serializable { /* getters/setters */ }

public class MyConfigurable implements Configurable<MyConfig> {
    private MyConfig config = new MyConfig();

    @Override public DirectoryStream.Filter<Path> getResourceLookupFilter() {
        return p -> p.getFileName().toString().equals("MyConfig.txt");
    }
    @Override public void processConfig(Path resource) throws IOException { /* parse arquivo */ }
    @Override public MyConfig getConfiguration() { return config; }
    @Override public void setConfiguration(MyConfig c) { this.config = c; }
}
```
Registre via `ConfigurationManager` no engine: em geral basta retorná-lo em `AbstractTask.getConfigurables()` (o `Configuration.loadConfigurables` chama `ConfigurationManager.addObject` para cada um); configs globais usam `addObject` direto.

### 7.3 Novo MIME type
- Adicione em [`MediaTypes`](src/main/java/iped/properties/MediaTypes.java) como `public static final MediaType X_MEU = MediaType.application("x-meu");`
- Se a detecção for por bytes, declare a assinatura (formato `mime-info` do Tika) em `iped-app/resources/config/conf/CustomSignatures.xml` (lido via `SignatureConfig`) ou, para lógica programática, implemente um `Detector` registrado em `iped-parsers/iped-parsers-impl/src/main/resources/META-INF/services/org.apache.tika.detect.Detector`.

## 8. ⚠️ Áreas sensíveis (não modificar sem revisão)

| Arquivo | Por quê |
|---|---|
| `IItem.java` | ~80 métodos; quebrar é quebrar engine, parsers, viewers, carvers, geo, webapi e a GUI RCP. |
| `IItemReader.java` | Estendida por `IItem`. Mesma criticidade. |
| `BasicProps.java` | As strings literais são chaves de documentos Lucene persistidos. Renomear inutiliza casos existentes. |
| `IIPEDSource.java` | Base do acesso a casos; muitos consumidores. |
| `MediaTypes.java` | Renomear MIME types invalida filtros e queries. |
| `ExtraProperties.java` | Renomear quebra parsers que populam esses campos. |
| `Configurable.java` | API base de toda configuração. |

**Regra geral:** prefira **adicionar** métodos com `default` (interfaces) ou novas constantes. **Nunca remova ou renomeie** sem migração coordenada em todos os módulos.

## 9. Onde estão as implementações?

- `IItem`, `IItemId` → `iped-engine/src/main/java/iped/engine/data/Item.java`, `ItemId.java`
- `IIPEDSource` → `iped-engine/src/main/java/iped/engine/data/IPEDSource.java`
- `IIPEDSearcher` → `iped-engine/src/main/java/iped/engine/search/IPEDSearcher.java`; `IItemSearcher` → `ItemSearcher.java`; `IMultiSearchResult` → `MultiSearchResult.java` (mesmo pacote)
- `IBookmarks`, `IMultiBookmarks` → `iped-engine/src/main/java/iped/engine/data/` (`Bookmarks`/`BitmapBookmarks`, `MultiBookmarks`/`MultiBitmapBookmarks`)
- `ICaseData`, `IDataSource` → `iped-engine/src/main/java/iped/engine/data/CaseData.java`, `DataSource.java`
- `IConfigurationDirectory`, `ObjectManager<Configurable<?>>` → `iped-engine/src/main/java/iped/engine/config/ConfigurationDirectory.java`, `ConfigurationManager.java`
- `Configurable<*>` → `iped-engine/src/main/java/iped/engine/config/` (muitas instâncias; também `iped-geo`: `MapPanelConfig`)
- `SeekableInputStream` concretas → `iped-utils/src/main/java/iped/utils/SeekableFileInputStream.java` etc.

Use `Grep` para localizar implementações ou consumidores antes de mudar a interface.

### Consumo pela nova GUI RCP (`iped-rcp`)

Os bundles RCP **não** declaram dependência direta do `iped-api`: o jar vem embutido (transitivo do `iped-engine`) no wrapper OSGi `iped.rcp.libs` — Felix `maven-bundle-plugin` com `Embed-Dependency`/`Embed-Transitive` e `Export-Package: iped.*;x-internal:=true` ([pom](../iped-rcp/bundles/iped.rcp.libs/pom.xml)) — consumido por `Require-Bundle: iped.rcp.libs`. O reactor Tycho compila contra os binários do `.m2`. Mapa completo do acoplamento: [iped-rcp/CLAUDE.md](../iped-rcp/CLAUDE.md) §4.2.
- `iped.rcp.core`: `IItem`, `IItemId`, `IIPEDSource`, `IMultiBookmarks`, `IMultiSearchResult`, `BasicProps`, `ExtraProperties`, `LocalizedProperties`, `LocaleResolver`, `QueryNodeException`/`ParseException`.
- `iped.rcp.views`: `IItem`, `IItemId`, `IMultiBookmarks`, `BasicProps`, `ExtraProperties`, `LocalizedProperties`, `QueryNodeException`/`ParseException`; `iped.rcp.viewers`: `IItem`, `IItemId`, `BasicProps`, `SeekableInputStream`, `IStreamSource`; `iped.rcp.specialized`: `IIPEDSource`, `IItemId`, `IIPEDSearcher`, `IMultiSearchResult`.
- `iped.rcp.progress` (plain jar na JVM de processamento, `iped-engine` com escopo `provided`) usa `IItem` direto do classpath plano, sem o wrapper.
- `iped.rcp.core.i18n.Messages` resolve o locale da UI (`iped-locale` > `osgi.nl` > default da JVM) e o devolve via `LocaleResolver.setLocale()`, alinhando os `Messages` legados do engine/viewers; `exportEngineLocalizationDir()` (chamado no `LifeCycle`) seta `iped.localization.dir` (§3.9).
- ⚠️ Mudar uma assinatura pública aqui quebra também a GUI RCP (não só engine/app): após o build FULL (`mvn clean install`, que republica os jars no `.m2`), rode `mvn -f iped-rcp/pom.xml clean verify` (ver [iped-rcp/CLAUDE.md](../iped-rcp/CLAUDE.md) §12).

## 10. Checklist antes de fazer PR contra esta API

- [ ] Mudança é aditiva (novo método, nova constante)? Se for breaking, há plano de migração?
- [ ] Adicionou javadoc em **inglês** (constituição v1.1.0)? Edição em classe legada com Javadoc PT-BR: trivial preserva, reescrita substancial traduz.
- [ ] Se adicionou constante em `BasicProps`, decidiu se ela entra no `BasicProps.SET` (§3.5)?
- [ ] Não renomeou strings literais que são chaves de índice Lucene?
- [ ] Verificou implementações em `iped-engine/data/Item.java`?
- [ ] Rodou `mvn -pl iped-api -am install` localmente?
- [ ] Se mexeu em tipo usado pela GUI RCP (§9), rodou `mvn -f iped-rcp/pom.xml clean verify`?
