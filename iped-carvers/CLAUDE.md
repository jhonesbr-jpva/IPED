# Módulo `iped-carvers`

> **Data carving** — recuperação de arquivos por reconhecimento de assinatura (magic bytes), inclusive em espaço não alocado e dentro de outros arquivos. Núcleo do que faz o IPED encontrar evidências apagadas.

## 1. O que é "carving" aqui

- Percorrer o conteúdo de um item byte a byte procurando **headers** (e opcionalmente **footers**) de formatos conhecidos.
- Quando uma assinatura é encontrada, **calcular o tamanho** do arquivo recuperado (via campo no header, footer ou stop-on-next-header) e **criar um subitem** (`IItem.createChildItem()`) com o offset/tamanho.
- Funciona em espaço não alocado (`application/x-unallocated`) e também em outros tipos selecionáveis (configuráveis). No `CarverConfig.xml` padrão o `typesToProcess` está comentado, então **todo** item é varrido, exceto os tipos listados em `typesToNotProcess`.
- Só roda com `enableCarving = true` no `IPEDConfig.txt` (default `false`; `true` nos profiles `forensic`, `pedo` e `blind`); para varrer o não alocado também é preciso `addUnallocated`.

A implementação usa o algoritmo **Aho-Corasick** para procurar dezenas de padrões em uma única passagem `O(n + m + z)`.

## 2. Sub-módulos

```
iped-carvers/
├── iped-ahocorasick/   # org.arabidopsis.ahocorasick — algoritmo Aho-Corasick (artefato versão 1.1)
├── iped-carvers-api/   # iped.carvers.api — Carver, CarverType, Signature, Hit, CarverConfiguration, CarvedItemListener,
│                       #   InvalidCarvedObjectException, CarverConfigurationException
└── iped-carvers-impl/  # iped.carvers.standard (AbstractCarver, DefaultCarver, FromFarthestHeaderCarver, JSCarver)
                        #   + iped.carvers.custom (carvers por formato)
```

`XMLCarverConfiguration` (leitor do `CarverConfig.xml`) **não** está neste módulo: vive no engine, em `iped.engine.task.carver` (ver §6).

## 3. Aho-Corasick (`iped-ahocorasick`)

Implementação em Java do algoritmo de Aho & Corasick (1975) para busca simultânea de múltiplos padrões. Adaptado da implementação de Danny Yoo (BSD). Pacote `org.arabidopsis.ahocorasick`.

Classes principais:
- `AhoCorasick` — constrói a máquina de estados.
  - `add(byte[] keyword, Object output)` — adiciona padrão.
  - `prepare()` — constrói a tabela de falhas (`failure function`).
  - `search(byte[] bytes)` — devolve `Iterator<SearchResult>`.
  - `continueSearch(SearchResult)` — retoma a partir do último estado; o `CarverTask` usa isso para não perder matches na fronteira entre chunks.
- `State` — nó da árvore; `edgeList`, `fail` (link de falha), `outputs` (`List<Object>` de matches). No IPED cada output é `Object[]{Signature, índice da subsequência}`.
- `Searcher` — iterator que avança por `continueSearch()`.
- `SearchResult` — encapsula `lastMatchedState`, `lastIndex`, `getOutputs()`.

Na versão do IPED **todo** `State` usa `DenseEdgeList` (array de 256 posições, acesso direto em `continueSearch`): `THRESHOLD_TO_USE_SPARSE = Integer.MAX_VALUE` e o uso de `SparseEdgeList` está comentado — a classe existe, mas não é usada.

**Por que importa**: sem Aho-Corasick, buscar N padrões custaria `O(n × m × p)`. Com ele, é `O(n + z)` independentemente do número de padrões — viabiliza centenas de assinaturas em gigabytes de dados.

## 4. API (`iped-carvers-api`)

### `Carver`
```java
public interface Carver {
    void notifyHit(IItem parent, Hit hit) throws IOException;
    void notifyEnd(IItem parent) throws IOException;
    IItem carveFromHeader(IItem parent, Hit header) throws IOException;
    IItem carveFromFooter(IItem parent, Hit footer) throws IOException;
    long getLengthFromHit(IItem parent, Hit hit) throws IOException;
    CarverType[] getCarverTypes();
    void registerCarvedItemListener(CarvedItemListener listener);
    void removeCarvedItemListener(CarvedItemListener listener);
    void setIgnoreCorrupted(boolean ignore);
}
```

### `Signature` + `SignatureType`
```java
enum SignatureType { HEADER, FOOTER, ESCAPEFOOTER, LENGTHREF, CONTROL }  // aninhado: Signature.SignatureType
```
Suporta **wildcards** (`?` = qualquer byte) e **escapes hex** (`\xx`). Ex.: `RIFF????AVI LIST` ou `\ff\d8\ff`. Internamente uma assinatura com `?` é dividida em subsequências (`seqs`/`seqEndPos`), e o `CarverTask` só emite o `Hit` quando todas aparecem em ordem nos offsets esperados. `CONTROL` é lido do XML (`controlSignature`) e entra na árvore, mas nenhum carver atual o trata.

### `Hit`
Imutável: `(Signature sig, long off)`.

### `CarverType`
Define um formato: nome (base de `equals`/`hashCode` — obrigatório), MIME type, max/min length, assinaturas (`addHeader`, `addFooter`, `addSignature(String, SignatureType)` para escape-footer/length-ref/control), info do campo de tamanho (`sizePos`, `sizeBytes`, `bigendian`), `carverClass`/`carverScript` e flags (`stopOnNextHeader`).

### `CarverConfiguration`
Implementação principal: `XMLCarverConfiguration` (em `iped-engine`, pacote `iped.engine.task.carver`). Lê `CarverConfig.xml`:
- `getCarverTypes()` — todos os tipos configurados.
- `isToProcess(MediaType)` / `isToNotProcess(MediaType)` / `isToCarve(MediaType)` — filtros por MIME.
- `configListener(CarvedItemListener)` — monta (uma vez, em campo `static`) a árvore Aho-Corasick com todas as subsequências.
- `getPopulatedTree()` — `AhoCorasick` carregada com todos os padrões.
- `createCarverFromJSName(File scriptFile)` — factory para carvers JS.
- `isToIgnoreCorrupted()`; `getRegisteredCarvers()` existe na interface mas retorna `null` na implementação XML.

### `CarvedItemListener`
Callback `processCarvedItem(parent, carvedEvidence, offset)` — invocado pelo carver para cada arquivo recuperado. No engine, isso é tratado pelo `BaseCarveTask` para adicionar o subitem ao caso.

## 5. Implementação (`iped-carvers-impl`)

### `AbstractCarver` (`iped.carvers.standard`)
Base com a máquina de estados de matching de header/footer.
- Fila `ArrayDeque<Hit> headersWaitingFooters` — headers esperando footer.
- `LinkedList<Hit> headersWithStopOnNext` — para carvers com flag `stopOnNextHeader` (sem footer, cortam ao próximo header do mesmo tipo ou em `maxLength`).
- `maxWaitingHeaders = 1000` evita crescimento ilimitado (`FromFarthestHeaderCarver`: 100000; `ZIPCarver`: 65535).

Algoritmo `notifyHit()`:
1. Header sem footer:
   - Com `lengthRef`: enfileira até ver `LENGTHREF`.
   - Com `stopOnNextHeader` **e** `maxLength` definido: lista especial.
   - Caso contrário: `carveFromHeader()` imediato.
2. `LENGTHREF`: usa header mais recente, `carveFromLengthRef()`.
3. Header com footer: enfileira.
4. Footer: testa escape-footer; se válido, `carveFromFooter()` pareando com o header **mais recente** da fila (`pollLast()`); o `FromFarthestHeaderCarver` pega o mais distante dentro de `maxLength`.
5. `ESCAPEFOOTER`: o footer que termina no mesmo offset do escape-footer imediatamente anterior é ignorado (ex.: JPEG `\ff\ff\d9` escapa o footer `\ff\d9`).

Item gerado: `parent.createChildItem()` com nome `Carved-<offset>` (prefixo/sufixo sobrescrevíveis por `getCarvedNamePrefix/Suffix()`), `mediaType` do `CarverType` e metadados `ExtraProperties.CARVEDBY_METADATA_NAME`/`CARVEDOFFSET_METADATA_NAME`.

Validação:
```java
public boolean isValid(IItem parent, Hit header, long length) {
    try { validateCarvedObject(parent, header, length); return true; }
    catch (InvalidCarvedObjectException e) { return false; }
}
```
Subclasses sobrescrevem `validateCarvedObject` (ou `isValid`) para parsing/validação específica. **Atenção**: a validação só é consultada quando `ignoreCorrupted=true` (global, do `CarverConfig.xml`) ou quando o carver sobrescreve `isSpecificIgnoreCorrupted()` → `true` (`TorrentCarver` e, por herança, `ResumeDatCarver`; `TorTCCarver`; `ResumeDatEntryCarver`). Com `ignoreCorrupted=false` (override dos profiles `forensic`/`pedo`) os demais itens são criados sem validar.

### `DefaultCarver`
Pega tamanho de um **campo no header** (configurado por XML). RIFF é especial (soma 8 ao tamanho). Quando `sizePos == -1`, usa `maxLength` (o `AbstractCarver` trunca ao fim do parent, exceto quando o parent é não alocado).

### `FromFarthestHeaderCarver`
Quando há múltiplos headers antes de um footer, pareia com o mais distante dentro de `maxLength` (usado por MPG/MPG2 no `CarverConfig.xml`; base do `ZIPCarver`).

### Carvers especializados (`iped.carvers.custom`)
- `PDFCarver` — procura `startxref` antes do footer, valida `xref`.
- `ZIPCarver` — usa a contagem de entradas do End of Central Directory para achar o header inicial (zip64 cai no comportamento do `FromFarthestHeaderCarver`).
- `EMLCarver` — boundaries MIME `--\r\n`, `carveFromLastFooter` espera próximo header.
- `TorrentCarver` — usa `BencodeInputStream` (`com.dampcake.bencode`) para ler o dicionário e exige `info` com `files` ou `name`; `ResumeDatCarver` (estende `TorrentCarver`) e `ResumeDatEntryCarver` tratam `resume.dat` do µTorrent/BitTorrent e suas entradas.
- `SQLiteCarver` — valida page size (potência de 2), versões, encoding.
- `TorTCCarver` — fragmentos de status de circuito Tor (`BUILT`/`EXTENDED` … `\r\n`), validados por `BUILD_FLAGS`/`SOCKS`/`HS_STATE`.
- `DERCarver` — certificados X.509 DER (desativado/comentado no `CarverConfig.xml`).
- `MOVCarver`, `MatroskaCarver`, `OpusCarver`, `SevenZipCarver`, `OLECarver` — herdam (direta ou indiretamente) de `AbstractCarver` e calculam o tamanho pela estrutura do formato.
- `JSCarver` (`iped.carvers.standard`) — carvers em script (engine escolhida pela extensão do arquivo; Nashorn 15.4 para `.js`) configurados por `carverScriptFile`; funções ausentes no script caem no comportamento do `DefaultCarver`.

## 6. Pipeline no engine

```
iped.engine.task.carver.CarverTask  (extends BaseCarveTask; nova instância por item)
  ├─ enableCarving? + isToProcess(IItem)  (não carved, não fragmento, carverConfig.isToProcess)
  ├─ percorre a hierarquia MIME: isToNotProcess → aborta; isToCarve → pula 1 byte (não recupera o próprio item)
  ├─ getBufferedInputStream() do parent
  ├─ findSig(InputStream):
  │   ├─ Lê em chunks de 1 MB
  │   ├─ AhoCorasick.continueSearch(...) (estado preservado entre chunks) → para cada Hit
  │   │   └─ Carver.notifyHit() → carveFromHeader / carveFromFooter
  │   │        └─ CarvedItemListener.processCarvedItem()
  │   └─ Carver.notifyEnd()
  └─ BaseCarveTask.addCarvedEvidence() → worker.processNewItem() (adiciona ao caso)
```

Carvers especializados relacionados estão em `iped-engine/src/main/java/iped/engine/task/carver/`:
- `BaseCarveTask`, `CarverTask`, `CarverTaskConfig` (`enableCarving` + `CarverConfig.xml`)
- `KnownMetCarveTask` (eMule, `enableKnownMetCarving`; reusa `KnownMetDecoder` do `iped-parsers`), `LedCarveTask` (`enableLedCarving`; recupera arquivos conhecidos da base LED pelos primeiros 64 KB) — ambos estendem `BaseCarveTask`, mas não usam a API/Aho-Corasick deste módulo
- `XMLCarverConfiguration`

## 7. Configuração — `conf/CarverConfig.xml`

```xml
<carverconfig>
    <!-- <typesToProcess>application/x-unallocated;</typesToProcess>  (comentado no padrão) -->
    <typesToNotProcess>application/x-raw-image; application/x-ewf-image; ...</typesToNotProcess>
    <typesToNotProcess>application/x-tika-msoffice; audio; video; text/html; application/pdf; image; ...</typesToNotProcess>
    <ignoreCorrupted>true</ignoreCorrupted>

    <carverTypes>
        <carverType>
            <name>JPG</name>
            <signatures>
                <headerSignature>\ff\d8\ff\DB</headerSignature>
                <headerSignature>\ff\d8\ff\E0</headerSignature>  <!-- ... -->
                <footerSignature>\ff\d9</footerSignature>
                <escapeFooterSignature>\ff\ff\d9</escapeFooterSignature>
            </signatures>
            <minLength>1000</minLength>
            <maxLength>20000000</maxLength>
            <mediaType>image/jpeg</mediaType>
        </carverType>

        <!-- sem <signatures>: as assinaturas vêm de getCarverTypes() da classe -->
        <carverType>
            <name>SQLITE</name>
            <mediaType>application/x-sqlite3</mediaType>
            <carverClass>iped.carvers.custom.SQLiteCarver</carverClass>
            <minLength>10000</minLength>
            <maxLength>100000000</maxLength>
        </carverType>

        <!-- carver em script: <signatures> é obrigatório -->
        <carverType>
            <name>MY_FMT</name>
            <signatures><headerSignature>MYFT</headerSignature></signatures>
            <carverScriptFile>MyFormat.js</carverScriptFile>
            <mediaType>application/x-myformat</mediaType>
        </carverType>
    </carverTypes>
</carverconfig>
```

Elementos por `carverType`:

| Elemento | Tipo | Descrição |
|---|---|---|
| `name` | String | Identificador. |
| `mediaType` | MIME | Tipo atribuído ao subitem. |
| `carverClass` | FQN | Implementação Java (opcional; padrão `DefaultCarver`). Sem `<signatures>`, a classe é instanciada e seu `getCarverTypes()` define o tipo (ex.: `SQLiteCarver`, `OLECarver`, `MOVCarver`); com `<signatures>`, o XML define o tipo e a classe só implementa o carving. |
| `carverScriptFile` | path | Arquivo de script (opcional), resolvido em `<caso>/iped/conf/carvers/` (o `conf/` do release é copiado para o caso). Exige `<signatures>` no XML. |
| `signatures` | bloco | `headerSignature`, `footerSignature`, `escapeFooterSignature`, `lengthRefSignature`, `controlSignature`. |
| `minLength`, `maxLength` | long | Faixa de tamanho válido. |
| `lengthOffset`, `lengthSizeBytes`, `lengthBigEndian` | int/bool | Para `DefaultCarver`. |
| `stopOnNextHeader` | bool | Sem footer; corta ao próximo header do mesmo tipo (só vale com `maxLength` definido). |

Wildcards/escape em assinaturas: `?` (qualquer byte — sempre curinga, mesmo escrito como `\3f`) e `\xx` (hex, 2 dígitos). Não existe escape `\\`: barra literal é `\5c`. No XML, `<` vira `&lt;` (ex.: `Message-ID:\20&lt;`).

Outras regras:
- `typesToNotProcess` casa o MIME completo **ou** só o tipo primário (`image`, `audio`, `video`) e é checado em toda a hierarquia MIME do item; se `typesToProcess` existir, só os tipos listados (match exato) são varridos.
- Overrides: `profiles/{forensic,pedo}/conf/CarverConfig.xml` só redefinem `<ignoreCorrupted>false</ignoreCorrupted>` (os arquivos são somados ao padrão). Todo `CarverConfig.xml` carregado precisa ter `<ignoreCorrupted>` — o loader lê `item(0)` sem checar.
- `ignoreCorrupted=true` também injeta `IgnoreCorruptedCarved` no `ParseContext`: item carved que falha no parsing é descartado (ver [iped-parsers/CLAUDE.md](../iped-parsers/CLAUDE.md) §3).

## 8. Como adicionar um novo formato

### A. Carver "puro" (XML, sem código)
Para formatos com tamanho derivável (campo fixo ou header/footer simples). Edite `CarverConfig.xml`:
```xml
<carverType>
    <name>MYFORMAT</name>
    <signatures><headerSignature>MYFT</headerSignature></signatures>
    <minLength>100</minLength>
    <maxLength>10485760</maxLength>
    <lengthOffset>4</lengthOffset>
    <lengthSizeBytes>4</lengthSizeBytes>
    <lengthBigEndian>false</lengthBigEndian>
    <mediaType>application/x-myformat</mediaType>
</carverType>
```

### B. Carver com validação Java
```java
public class MyFormatCarver extends DefaultCarver {
    public MyFormatCarver() throws DecoderException {
        carverTypes = new CarverType[1];
        carverTypes[0] = new CarverType();
        carverTypes[0].setName("MYFORMAT"); // obrigatório: equals/hashCode do CarverType usam o nome
        carverTypes[0].addHeader("MYFT");
        carverTypes[0].setMimeType(MediaType.parse("application/x-myformat"));
        carverTypes[0].setMaxLength(10_485_760);
        carverTypes[0].setMinLength(100);
    }

    @Override
    public long getLengthFromHit(IItem parent, Hit header) throws IOException {
        try (SeekableInputStream is = parent.getSeekableInputStream()) {
            is.seek(header.getOffset() + 4);
            // ... ler, decodificar little-endian
        }
        return ...;
    }

    @Override // só consultado com ignoreCorrupted=true ou isSpecificIgnoreCorrupted()=true (§5)
    public void validateCarvedObject(IItem parent, Hit header, long length)
            throws InvalidCarvedObjectException {
        if (!verificaEstrutura(...)) throw new InvalidCarvedObjectException("Invalid");
    }
}
```
Aponte no XML: `<carverClass>iped.carvers.custom.MyFormatCarver</carverClass>` (sem `<signatures>` → usa os tipos do construtor, como o `SQLiteCarver`). A classe precisa estar no classpath do processamento (é carregada por `loadClass` + construtor sem argumentos).

### C. Carver em JavaScript
Crie `iped-app/resources/config/conf/carvers/MyFormat.js` (vai para `conf/carvers/` do release e para `<caso>/iped/conf/carvers/`):
```javascript
// Avaliado pelo JSCarver (ScriptEngine escolhido pela extensão; Nashorn 15.4).
function getLengthFromHeader(parent, header) { /* retorna o tamanho; ausente → DefaultCarver */ }
function validateCarvedObject(parent, header, length) { /* lance exceção para invalidar */ }
// Opcionais (ausentes → comportamento do DefaultCarver): carveFromHeader, carveFromFooter, notifyHit, notifyEnd.
```
Configure com `<carverScriptFile>MyFormat.js</carverScriptFile>` **e** `<signatures>` no mesmo `carverType` (ver exemplo `MY_FMT` no §7): o tipo e as assinaturas vêm do XML — um `getCarverTypes()` no script não é usado pelo loader.

## 9. Dependências

```xml
<!-- iped-ahocorasick: SEM dependências próprias (código só usa o JDK; herda apenas as deps globais de log/teste do parent) -->

<!-- iped-carvers-api -->
<dependency> <groupId>iped</groupId>               <artifactId>iped-utils</artifactId>      <version>${project.version}</version></dependency>
<dependency> <groupId>iped</groupId>               <artifactId>iped-api</artifactId>        <version>${project.version}</version> <scope>provided</scope></dependency>
<dependency> <groupId>org.apache.tika</groupId>    <artifactId>tika-core</artifactId>        <version>${tika.core.version}</version><!-- 2.4.0-p1 --></dependency>
<dependency> <groupId>com.dampcake</groupId>       <artifactId>bencode</artifactId>          <version>${bencode.version}</version><!-- 1.4.1 --></dependency>
<dependency> <groupId>iped</groupId>               <artifactId>iped-ahocorasick</artifactId> <version>1.1</version>              </dependency>

<!-- iped-carvers-impl -->
<dependency> <groupId>iped</groupId>               <artifactId>iped-carvers-api</artifactId> <version>${project.version}</version></dependency>
<dependency> <groupId>junit</groupId>              <artifactId>junit</artifactId>            <!-- versão/scope test via dependencyManagement de iped-carvers/pom.xml --></dependency>
```

Build: o `iped-carvers/pom.xml` fixa em `pluginManagement` `maven-compiler-plugin` 3.13.0 e `maven-surefire-plugin` 3.5.4 (atualizados de 3.7.0/2.20.1 na migração Java 21, feature 003); `maven.compiler.release=21` vem do parent pom.

## 10. Threads e concorrência

- IPED cria **um carver por item** (dentro de `CarverTask`) — `AbstractCarver` **não é** thread-safe; cada thread tem sua instância.
- Já a árvore Aho-Corasick e o `carverConfig` são `static` (montados uma vez em `CarverTask.init()`/`configListener`) e compartilhados, só leitura, entre todos os workers.
- `BaseCarveTask` mantém contador global `itensCarved` em `synchronized static` para thread-safety.
- `CarvedItemListener.processCarvedItem()` é chamado da thread do worker — listeners devem ser thread-safe ou sincronizar internamente.

## 11. ⚠️ Cuidados

| Item | Risco |
|---|---|
| `AhoCorasick` | NÃO modifique sem teste de regressão; afeta toda detecção. |
| `AbstractCarver.headersWaitingFooters` (ArrayDeque) | Não thread-safe propositalmente; preserve. |
| `maxWaitingHeaders` | Subir demais aumenta memória; cair demais perde matches válidos. |
| Renomear `name` ou `mediaType` em `CarverConfig.xml` | Quebra estatísticas históricas e filtros. |
| `getLengthFromHit` | `seek`/`read` corretos; cuidado com offsets negativos ou maiores que `parent.getLength()`. |

## 12. Performance

- Buffer 1 MB equilibra cache hit rate e overhead de leitura.
- Aho-Corasick *single-pass*.
- Wildcards são divididos em subsequências; o `CarverTask` mantém, por `CarverType`, um `TreeMap<offset, nº de subsequências já casadas>` limitado a 100 entradas (`largestPatternLen`).
- `clearOldHeaders()` evita memória descontrolada.

## 13. Checklist de PR

- [ ] Tipo novo definido em `CarverConfig.xml` (e o script em `iped-app/resources/config/conf/carvers/` se for JS).
- [ ] Para validação Java: classe estende `DefaultCarver` ou `AbstractCarver`; estados de instância são por-thread.
- [ ] `MediaType` do item carved existe no Tika ou em `conf/CustomSignatures.xml` (constante em `MediaTypes` do `iped-api` se o código o referencia) e há parser que o suporte, se o item deve ser expandido.
- [ ] Adicionou testes JUnit em `iped-carvers-impl/src/test/java/...` (hoje o módulo não tem testes — o diretório precisa ser criado; o `junit` já está declarado).
- [ ] Testou contra arquivo grande para garantir que `headersWaitingFooters` não explode.
- [ ] Validou que filtros `typesToProcess`/`typesToNotProcess` não excluem indevidamente o novo tipo.

## 14. Consumo pela nova GUI RCP (`iped-rcp`)

Nenhum código RCP importa `iped.carvers.*` ou `org.arabidopsis.ahocorasick` diretamente. O único acoplamento é indireto: `iped.rcp.progress.ProgressWindow` (jar comum que roda na JVM de processamento, compilado contra `iped-engine` `provided`) lê o contador estático do engine `iped.engine.task.carver.BaseCarveTask.getItensCarved()` para a estatística "carved". Os jars deste módulo entram no wrapper OSGi `iped.rcp.libs` só transitivamente, via `iped-engine` (`Embed-Dependency`/`Embed-Transitive`; pacotes `iped.*` reexportados com `x-internal:=true` — ver [`iped-rcp/bundles/iped.rcp.libs/pom.xml`](../iped-rcp/bundles/iped.rcp.libs/pom.xml)).
