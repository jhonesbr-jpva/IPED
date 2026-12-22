# Módulo `iped-viewers`

> Camada de **visualização** do IPED. Renderiza o conteúdo de cada item (PDF, imagens, e-mail, hexadecimal, áudio, documentos Office, etc.) na interface principal.

## 1. Propósito

Um *viewer* é uma estratégia de renderização para um conjunto de MIME types. O módulo:

- Define a **interface base** (`AbstractViewer`) e API (`iped-viewers-api`).
- Implementa **viewers concretos** (`iped-viewers-impl`) em Swing + JavaFX (`JFXPanel` para HTML/áudio/metadados). Nenhuma classe do módulo referencia `iped.app.*`/`App.get()` (nem `iped.engine.*`): o acoplamento com a UI Swing fica nos adaptadores do host (§4, §4.1).
- Oferece o **`MultiViewer`** — um Composite/CardLayout que escolhe automaticamente o viewer apropriado a partir do MIME type.
- Integra com a busca textual (highlight de termos) e com `iped-parsers` (`AttachmentSearcher` para anexos referenciados em chats).

Empacotamento: dois sub-módulos.
- [`iped-viewers-api/`](iped-viewers-api) — contratos (28 tipos públicos: 25 em `iped.viewers.api` + `api.events`, `bookmarks`, `search`).
- [`iped-viewers-impl/`](iped-viewers-impl) — implementações (17 classes de viewer em `iped.viewers`, + `components/`, `search/`, `util/`, `localization/`).

## 2. API — `AbstractViewer`

```java
public abstract class AbstractViewer {
    // construtores: (), (LayoutManager), (Window owner), (Window owner, LayoutManager)
    public abstract String getName();
    public abstract boolean isSupportedType(String contentType);
    public boolean isSupportedType(String contentType, boolean testParentTypes); // sobe pelos pais (MediaTypes.getParentType)
    public abstract void init();                                      // fora EDT
    public abstract void dispose();                                   // EDT
    public void loadFile(IStreamSource content, String contentType, Set<String> highlightTerms); // o que os hosts chamam; default delega ↓
    public abstract void loadFile(IStreamSource content, Set<String> highlightTerms);
    public abstract void scrollToNextHit(boolean forward);
    public void scrollToNextHit(boolean forward, boolean wrap, HitsUpdater hits); // ⚠️ default chama a si mesmo (recursão infinita) — só HtmlViewer sobrescreve

    public int getHitsSupported();                                    // -1 não suporta, 0 controle externo, 1 interno
    public int getToolbarSupported();                                 // -1 nunca, 0 sem toolbar agora, 1 tem toolbar
    public boolean isSearchSupported();
    public void searchInViewer(String term, HitsUpdater hits);
    public void copyScreen();

    public JPanel getPanel();
    public Window getOwner();
}
```

**Ciclo de vida**:
1. Construtor (UI mínima).
2. `init()` em background — pode carregar libs pesadas (LibreOffice daemon, JAI).
3. `loadFile()` — **sem thread garantida**: o `iped-app` chama de dentro do `FileProcessor.doInBackground()` (`CancelableWorker`, **fora** da EDT); a GUI RCP não chama mais nenhum viewer deste módulo desde a onda 5 (o fallback legado da Pré-visualização, que o chamava no Job do pipeline, saiu dela no T136, e a part de Metadados, que o chamava **na** EDT, saiu do bridge no T131; o bridge foi apagado no T143; §4.1). O viewer faz o I/O onde for chamado e marshala a UI (`SwingUtilities.invokeLater` / `Platform.runLater`).
4. `scrollToNextHit()` na EDT.
5. `dispose()` na EDT — liberar recursos nativos.

Convenção: `loadFile(null, ...)` significa **limpar a visualização**.

Outros contratos importantes em `iped-viewers-api`:
- `CancelableWorker<T,V>` — extensão de `SwingWorker` com cancelamento (`doCancel`).
- `GUIProvider` — recursos GUI do host: `createFileDialog(title, mode)`, `getColumnsManager()` (`IColumnsManager.getLoadedCols()`), `getSelectedBookmarks()`/`getSelectedCategories()`.
- `IMultiSearchResultProvider` — resultado ativo + `JTable` de resultados, ordenação, `IIPEDSource` e `createNewSearch(...)` (implementado pelo `App`; consumido pelo `iped-geo`).
- `IItemRef` — objeto que referencia um item (`getItemRef()`/`getItemRefId()`); hoje, os filtros de similaridade do `App`.
- `IMiniaturizable` — fornece miniatura (`getThumb()`); usado pelos filtros de similaridade no `FiltersPanel`, não por viewers.
- `AttachmentSearcher` — resolve anexos mencionados em chats/e-mails por query Lucene (impl. no host: `AttachmentSearcherImpl` no iped-app, `RcpAttachmentSearcher` na RCP).
- `ResultSetViewer` / `ResultSetViewerConfiguration` — abas dockable que processam o conjunto de resultados de busca (ex.: `MapViewer` em `iped-geo`); listadas em `conf/ResultSetViewersConf.xml` (`XMLResultSetViewerConfiguration` no iped-app) e presas a DockingFrames por `setDockableContainer(DefaultSingleCDockable)`.
- API de filtros — `IFilter`, `IQueryFilter`, `IResultSetFilter`, `IBitmapFilter`, `IMutableFilter`, `IQuantifiableFilter`, `IFilterer`/`IQueryFilterer`/`IResultSetFilterer`, `IFilterChangeListener`, `ClearFilterListener` (implementada no `iped-app` e em `iped.rcp.core.filters`).
- `ITextParser`/`IProgressMonitor`/`IFileProcessor` (parser de texto e `FileProcessor` do host), `events.RowSorterTableDataChange` (`TableModelEvent` com sort keys), `Messages` (bundle `iped-desktop-messages`).
- `iped.viewers.search.HitsUpdater` — callback para atualizar contador de hits.
- `iped.viewers.bookmarks.IBookmarksController` — registro estático (`registerBookmarksController`/`get()`) que só expõe `set/isMultiSetting`; o host precisa registrar um (o `MapViewer` chama `get()` sem null-check).

## 3. Viewers concretos (`iped-viewers-impl`)

| Viewer | MIME types | Tecnologia | Observações |
|---|---|---|---|
| [`HexViewerPlus`](iped-viewers-impl/src/main/java/iped/viewers/HexViewerPlus.java) | qualquer (fallback) | DeltaHex 0.1.3-p3 (Swing) | Hex/ASCII **somente leitura**; lazy loading (`ByteArraySeekData`, cache FIFO). Busca injetada via `HexViewerPlus.HexSearcher` (`HexSearcherImpl` no iped-app). A GUI RCP não o usa desde o T130: tem o hex SWT próprio (`iped.rcp.viewers.hex`). |
| [`ATextViewer`](iped-viewers-impl/src/main/java/iped/viewers/ATextViewer.java) | qualquer (texto extraído) | JTable monoespacial | **Abstrato** — o concreto é `iped.app.ui.viewers.TextViewer` (iped-app, via `TextParser`). Limite: 100.000 linhas / 100 chars por linha (`MAX_LINES`, `MAX_LINE_SIZE`). |
| [`HtmlViewer`](iped-viewers-impl/src/main/java/iped/viewers/HtmlViewer.java) | `text/html`, `application/xhtml+xml`, `text/asp`, `text/aspdotnet` | JavaFX `WebView` em `JFXPanel` | Limite 10 MB (`MAX_SIZE`). Highlight via JS injection. JavaScript desligado (`enableJavascript=false`). |
| `HtmlLinkViewer` | chats WhatsApp/Telegram/Threema/Skype/Discord, Win10 Mail, Shareaza, `application/x-ufed-html-report`, `application/x-preview-with-links` | extends `HtmlViewer` | Bridge JS-Java (`window.app` = `AttachmentHandler`, §6) para abrir/marcar anexos do caso via `AttachmentSearcher`. Sem limite de tamanho. |
| `EmailViewer` | `message/rfc822`, `message/x-emlx` | mime4j + `HtmlLinkViewer` | Parsing MIME + integração com anexos. |
| `MsgViewer` | `application/vnd.ms-outlook` (`MediaTypes.OUTLOOK_MSG`) | POI HSMF + RTF→HTML | Converte RTF, extrai anexos. |
| `AudioViewer` | `audio/*` | HTML gerado num `HtmlLinkViewer` interno (`WebView`) | Mostra duração, confiança e transcrição (`ExtraProperties.TRANSCRIPT_ATTR`). Sem player embutido: o botão play chama `app.open('hash:…')` (abre externamente). |
| [`IcePDFViewer`](iped-viewers-impl/src/main/java/iped/viewers/IcePDFViewer.java) | `application/pdf` | IcePDF 7.0.0 | Highlight de termos via `DocumentSearchController`; callback de anotações/links (`MyAnnotationCallback`); toolbars de anotação/busca ocultas. |
| `PDFBoxViewer` | `application/pdf` (alternativa) | PDFBox 2.0.27 + Graphics2D | Mais leve. CMYK puro Java. **Não registrado** por nenhum host. |
| `ImageViewer` | `image/*` | ImageIO + TwelveMonkeys + JAI + `ExternalImageConverter` | Zoom, rotação, brilho, blur, grayscale, destaque de faces/idade a partir de `ExtraProperties.FACE_LOCATIONS`/`FACE_AGE_LABELS` (calculados no processamento). |
| `TiffViewer` | `image/tiff` | TwelveMonkeys imageio-tiff | `extends ImageViewer` (registrado depois dele → vence p/ `image/tiff`, §4). Navegação multi-página + orientação. |
| `LibreOfficeViewer` | DOCX/XLSX/PPT/ODF/RTF | LibreOffice UNO + NOA-Libre | Daemon LO out-of-process, busca via `XSearchable`, profile em `$SYSUSERCONFIG/.iped/libreoffice6/profile-<usuário>`. Adicionado assíncrono, por último. |
| `MetadataViewer` | qualquer (abas) | JavaFX TabPane + 3× `HtmlViewer` | Abas Basic Properties / Advanced Properties / Metadata. **Abstrato** (`isNumeric(field)`; `isFixed()` opcional). |
| `CADViewer` | DWG (`application/acad`, `image/vnd.dwg`, …) | Ferramenta externa CaffViewer | Apenas botão "Open External Viewer". |
| `ReferencedFileViewer` | MIME types customizados de parsers (`WhatsAppParser.WHATSAPP_ATTACHMENT`, `TelegramParser.TELEGRAM_ATTACHMENT`, etc.) | `AttachmentSearcher` + `MultiViewer` | Resolve referência → delega para viewer apropriado. |
| `MultiViewer` | composite | Swing `CardLayout` + `SearchPanel` | **É o seletor que orquestra os viewers de formato** (§4). |
| `NoJavaFXViewer` | mesmas do HtmlViewer (+ e-mail) | JLabel fallback | Mensagem "visualização não suportada". **Não registrado** por nenhum host — não há fallback automático sem JavaFX. |

## 4. Como o IPED escolhe um viewer

`MultiViewer.getSupportedViewer(contentType)` (privado) itera sobre `viewerList` e seleciona o **último** que retorna `isSupportedType(contentType, true) == true`. Logo, **o registrado por último vence**: genéricos primeiro, especializados depois (ex.: `TiffViewer` depois do `ImageViewer`, que aceita qualquer `image*`; o `LibreOfficeViewer`, adicionado assíncrono ao fim, vence tipos sobrepostos como `image/x-pcx`). `ViewerController.getBestViewer` aplica a mesma regra aos viewers de topo (`HexViewerPlus` primeiro, `MultiViewer` por último; o `MetadataViewer` só é escolhido para `isMetadataEntry`).

Registro é feito **em código** (não há SPI), no construtor de [`ViewerController`](../iped-app/src/main/java/iped/app/ui/ViewerController.java) (iped-app): 4 viewers de topo, cada um no seu dock — `HexViewerPlus(App.get(), new HexSearcherImpl())`, `TextViewer`, `MetadataViewer` (anônimo) e `MultiViewer` — e, dentro do `MultiViewer`: `ImageViewer`, `CADViewer`, `HtmlViewer`, `EmailViewer`, `MsgViewer`, `HtmlLinkViewer`, `IcePDFViewer`, `TiffViewer`, `AudioViewer`, `ReferencedFileViewer` (+ `LibreOfficeViewer`, se o LO for encontrado). Na GUI RCP, ver §4.1.

Fluxo de carregamento (UI Swing legada):
```
User seleciona item → FileProcessor (CancelableWorker; doInBackground, fora da EDT) monta item + viewItem + MIME
   → ViewerController.loadFile(item, viewItem, contentType, highlightTerms)
   → cada viewer de topo visível: viewer.loadFile(...)   (os demais recebem loadFile(null))
        └─ MultiViewer recebe o viewItem + tipo detectado por Tika → getSupportedViewer
           → CardLayout.show (invokeLater) → viewer.loadFile(content, contentType, terms)
```

### 4.1 Hospedagem na nova GUI RCP (`iped-rcp`)

Desde a onda 5 (integração de 2026-12-16) a GUI RCP **não hospeda mais** nenhum viewer deste módulo: as quatro parts de viewer do bundle [`iped.rcp.viewers`](../iped-rcp/bundles/iped.rcp.viewers/src/main/java/iped/rcp/viewers) são SWT/JFace (FR-031), com os viewers reescritos em `iped-rcp/` sem mudar este módulo (FR-028; ver [iped-rcp/CLAUDE.md](../iped-rcp/CLAUDE.md) §8):
- O bridge `SWT_AWT` que os hospedava foi apagado no T143 (2026-12-20), sem uso desde a onda 5: **um** `Composite` `SWT_AWT` por part, criado uma vez e nunca reparentado (`Frame > Panel > JRootPane`), a base das parts bridgeadas, sem subclasse desde o T131 (criava o viewer na EDT e chamava `loadFile` **na EDT**, só na aba visível), e o fallback da Pré-visualização, que ela não registrava desde o T136 (o `MultiViewer` legado, chamado no Job do pipeline com o `viewItem` e o tipo do T094, que teve o `HtmlViewer` até o T133, o `EmailViewer` até o T135 e o `IcePDFViewer`, o último, até o T136).
- Quatro parts de topo, como os docks do `ViewerController`: `PreviewViewerPart` — viewers SWT de imagem e TIFF (T132), HTML (T133), e-mail e MSG (T135), chats, prévias com links e áudio (T134) e PDF pelo pdf.js 6.5.438 (T136), com o `Browser` do SWT para o conteúdo web, Office (o LibreOffice embutido pelo UNO, DS-02 (a); T095, passos 2/4 e 3/4) e, desde o passo 4/4 do T095 (2026-12-20), CAD (o botão do CaffViewer) e arquivo referenciado (o conteúdo referenciado pelo viewer do tipo dele), registrados na ordem do `ViewerController` legado; `TextViewerPart` — SWT desde o T129 (`StyledText` sobre o texto parseado, com a part Ocorrências), com o `TextParser` e o `TextHighlighter` do iped-app portados para `iped.rcp.viewers.text`; `MetadataViewerPart` — tabelas JFace desde o T131 (`iped.rcp.viewers.meta`, DS-10 (b)); `HexViewerPart` — hex SWT próprio desde o T130 (`iped.rcp.viewers.hex`).
- Outros usos da API na RCP: filtros (`IFilter`/`IQueryFilter`/`IResultSetFilter` em `iped.rcp.core.filters` e `FiltersPanelPart`), `iped.viewers.util.ImageMetadataUtil` (só na fronteira headless `iped.rcp.core.awt.AwtImages` desde o T122; a galeria a usa por ela), o `AttachmentSearcher` (anexos das páginas de e-mail, `RcpAttachmentSearcher`); `GUIProvider`/`IMultiSearchResultProvider`/`IColumnsManager`/`IBookmarksController`, que o `iped.rcp.specialized` implementava para o mapa bridgeado e que ficaram sem uso desde o T137 (2/2), saíram da RCP com o bridge no T143 (ver [iped-geo/CLAUDE.md](../iped-geo/CLAUDE.md) §4.1).
- ⚠️ A RCP só enxerga este módulo pelo wrapper `iped.rcp.libs` (embute o `iped-engine` e sua árvore, que inclui `iped-viewers-*`, sem os jars só-Swing deste módulo — `icepdf-viewer`, `deltahex-swing` e `deltahex-highlight-swing` —, o SWT 4.527 e o `officebean`, que saíram dele no T144; `Export-Package: iped.*;x-internal:=true`; o `org.exbin.deltahex.*`, que aparecia na assinatura de `HexViewerPlus.HexSearcher`, usada pela RCP até o T130, não é mais exportado desde o T143). Mudança de assinatura pública aqui quebra o build RCP → rode também `mvn -f iped-rcp/pom.xml clean verify`. Ver [iped-rcp/CLAUDE.md](../iped-rcp/CLAUDE.md) §4 e §8.

## 5. Threading

- **EDT do Swing**: toda manipulação de componente Swing deve estar lá.
- `init()`: **fora** da EDT (o `ViewerController` usa uma thread própria). `dispose`, `scrollToNextHit`: **na** EDT.
- `loadFile`: **thread do chamador** — o `iped-app` chama fora da EDT; a GUI RCP não chama nenhum viewer deste módulo desde a onda 5 (antes, no Job do pipeline, pela Pré-visualização até o T136, ou na EDT, pela `MetadataViewerPart` até o T131). O viewer faz o I/O ali e marshala a UI: `ImageViewer.updatePanel` → `SwingUtilities.invokeLater`; `HtmlViewer`/`MetadataViewer`/`AudioViewer` → `Platform.runLater`; `IcePDFViewer` abre o documento numa thread própria; o `MultiViewer` troca o card via `invokeLater`.
- O chamador legado é o `FileProcessor extends CancelableWorker<Void, Void>` (iped-app):
  ```java
  protected Void doInBackground() {   // fora da EDT
      ... // resolve item/viewItem/MIME, abre a evidência
      App.get().getViewerController().loadFile(item, viewItem, contentType, highlights);
      return null;
  }
  ```
- **JavaFX** tem sua própria thread. Tudo dentro de `JFXPanel` deve usar `Platform.runLater(...)`. `Platform.setImplicitExit(false)` (não encerrar o toolkit ao fechar a última janela FX) hoje é chamado **só** no construtor do `HtmlViewer` — e vale para o processo inteiro. Na GUI RCP nenhuma part sobe o JavaFX desde a onda 5 (o mapa SWT do T137 (2/2) tirou o último consumidor), e nada ali depende dessa chamada.
- **LibreOfficeViewer** serializa o (re)start do LO via `synchronized (startLOLock)` e tem um monitor de bloqueio da EDT (`monitorEventThreadBlocking`) que reinicia o LO.
- `HitsUpdater.updateHits` atualiza o `SearchPanel` (Swing) do `MultiViewer`; atenção: o `HtmlViewer` o invoca da thread JavaFX e o `SearchPanel.setHits` não marshala para a EDT.

## 6. Bridge JavaScript ↔ Java (HtmlViewer e subclasses)

Com JavaScript habilitado (`enableJavascript`: `false` no `HtmlViewer`; `true` em `HtmlLinkViewer`, `EmailViewer` e `MsgViewer`), `HtmlViewer.addJavascriptListener` injeta o `fileHandler` do viewer em `window.app`:
```java
JSObject window = (JSObject) webEngine.executeScript("window");
window.setMember("app", fileHandler);
```
`fileHandler` é um `HtmlViewer.FileHandler` (`openExternal()`), trocado pelas subclasses: `HtmlLinkViewer.AttachmentHandler` (`open(luceneQuery)`, `check(luceneQuery, checked)`, `isChecked(hash)` — resolvidos via `AttachmentSearcher`), `EmailViewer.AttachmentOpen` (`open(external, item)`) e `MsgViewer.AttachmentOpen` (`open(attNum)`).
HTML (relatórios de chat dos parsers, `AudioViewer`) usa:
```html
<a onclick="app.open('hash:<md5>')">Anexo</a>
<input type="checkbox" class="check" name="<hash>" onclick="app.check('hash:<hash>', this.checked)">
```
O `HtmlLinkViewer` também implementa `SelectionListener` e mantém esses checkboxes (`class="check"`) sincronizados com os itens marcados do caso. Esse padrão é base do `EmailViewer`, `MsgViewer` e `AudioViewer` (botão play = `app.open('hash:…')`; não há `<audio>` embutido).

## 7. Dependências principais

```xml
<!-- API -->
<dependency> <groupId>org.dockingframes</groupId>  <artifactId>docking-frames-common</artifactId> <version>1.1.2</version> </dependency>
<dependency> <groupId>org.roaringbitmap</groupId>  <artifactId>RoaringBitmap</artifactId>         <version>0.9.39</version></dependency>
<dependency> <groupId>iped</groupId>               <artifactId>iped-api</artifactId>              <version>${project.version}</version></dependency>

<!-- Impl -->
<dependency> <groupId>iped</groupId>                        <artifactId>iped-viewers-api, iped-parsers-impl</artifactId> <version>${project.version}</version></dependency>
<dependency> <groupId>org.exbin.deltahex</groupId>          <artifactId>deltahex-{core,delta}</artifactId> <version>0.1.3</version></dependency>
<dependency> <groupId>org.exbin.deltahex</groupId>          <artifactId>deltahex-swing</artifactId> <version>0.1.3-p3</version></dependency>
<dependency> <groupId>org.exbin.deltahex</groupId>          <artifactId>deltahex-highlight-swing</artifactId> <version>0.1.3-p2</version></dependency>
<dependency> <groupId>org.exbin.utils</groupId>             <artifactId>exbin-binary_data</artifactId> <version>0.1.3</version></dependency>
<dependency> <groupId>com.github.pcorless.icepdf</groupId>  <artifactId>icepdf-viewer</artifactId>   <version>7.0.0</version>   </dependency>
<dependency> <groupId>com.twelvemonkeys.imageio</groupId>   <artifactId>imageio-{psd,webp,tiff,bmp}</artifactId> <version>3.15.0</version></dependency>
<dependency> <groupId>org.libreoffice</groupId>             <artifactId>libreoffice</artifactId>     <version>7.2.2</version>   </dependency>
<dependency> <groupId>org.libreoffice</groupId>             <artifactId>officebean</artifactId>      <version>7.2.2</version>   </dependency>
<dependency> <groupId>libre-office</groupId>                <artifactId>noa-libre</artifactId>       <version>3.0-20190212</version></dependency>
<dependency> <groupId>com.github.bbottema</groupId>         <artifactId>rtf-to-html</artifactId>     <version>1.0.1</version>   </dependency>
<dependency> <groupId>org.apache.lucene</groupId>           <artifactId>lucene-{core,highlighter,analysis-common}</artifactId> <version>9.2.0</version></dependency>
<!-- sem uso direto no código do módulo: exigidas em runtime pela NOA-Libre (LibreOfficeViewer);
     o swt-4.527.jar saiu do iped.rcp.libs da RCP no T144 (a GUI RCP embute o LibreOffice pelo UNO,
     sem o NOA — T095); o registry fica lá, com o noa-libre, para o LibreOfficeFinder (no Linux) -->
<dependency> <groupId>org.eclipse</groupId>                 <artifactId>swt</artifactId>             <version>4.527</version>   </dependency>
<dependency> <groupId>com.ice</groupId>                     <artifactId>registry</artifactId>        <version>3.1.3</version>   </dependency>
```

Versões `1.1.2`, `7.0.0`, `3.15.0`, `7.2.2` e `9.2.0` vêm das propriedades `dockingframes.version`, `icepdf.version`, `twelvemonkeys.version`, `libreoffice.version` e `lucene.version` do [pom raiz](../pom.xml). JavaFX não é dependência Maven (não há `org.openjfx`): vem do JDK (Liberica Full 21).

## 8. Dependências nativas

- **LibreOffice**: `LibreOfficeFinder` (ou `-DlibreOfficePath`). Windows: extrai o `tools/libreoffice.zip` do release para `~/.iped/libreoffice6` (ou `~/AppData/Local/iped/libreoffice6`); Linux/macOS: usa o LO instalado (detectado pela NOA). Profile customizado em `$SYSUSERCONFIG/.iped/libreoffice6/profile-<usuário>`; libs nativas da NOA em `lib/nativeview`. A GUI RCP acha o LibreOffice pelo mesmo `LibreOfficeFinder.getLOPath(true)` (sem o diálogo Swing da extração; o `-DlibreOfficePath` primeiro) e embute a janela dele num `Composite` SWT só pelo UNO — sem NOA, `nativeview` nem `officebean` —, lançando e encerrando o `soffice` com perfil próprio, de cada processo da UI, na pasta da sessão (T095, decisão DS-02 (a) do usuário, 2026-12-08; DV-84; ver [iped-rcp/CLAUDE.md](../iped-rcp/CLAUDE.md) §8).
- **JavaFX**: necessário para `HtmlViewer` (+ `HtmlLinkViewer`/`EmailViewer`/`MsgViewer`), `AudioViewer`, `MetadataViewer`. O `NoJavaFXViewer` existe, mas nenhum host o registra — sem JavaFX/display não há fallback automático.
- **CaffViewer** (CAD): externo, em `tools/caffviewer/caffviewer.jar` (lançado com `java -jar`; na UI Swing, o `java` do PATH; na GUI RCP, desde o T095, o `jre/bin/java` da instalação, senão o `java` da JVM da UI, sobre uma cópia `.dwg` na pasta da sessão — DV-20).
- **Flags de JVM (Java 21)**: o leitor PNG patchado (`png-reader`, pacote `com.sun.imageio.plugins.png2`, via `iped-parsers-impl`) exige `--add-exports=java.desktop/com.sun.imageio.plugins.common=ALL-UNNAMED` e `--add-exports=java.desktop/sun.awt.image=ALL-UNNAMED` — sem elas o `ImageIO.read` de PNG (ícones de toolbar via `IconUtil`, `ImageViewer`/`TiffViewer`) falha com `IllegalAccessError`. O bloqueio de rede dos viewers HTML (§11) exige `-Djava.security.manager=allow`. Ambos já vão em `Bootstrap.getCustomJVMArgs()` e nos `vmArgs` do `iped-ui.product`.

## 9. Como criar um novo viewer

```java
package iped.viewers;

import iped.io.IStreamSource;
import iped.viewers.api.AbstractViewer;
import java.util.Set;
import javax.swing.JPanel;
import java.awt.BorderLayout;

public class MyCustomViewer extends AbstractViewer {

    public MyCustomViewer() {
        super(new BorderLayout());
    }

    @Override public String getName() { return "MyViewer"; }
    @Override public boolean isSupportedType(String contentType) {
        return contentType.equals("application/x-myformat");
    }
    @Override public void init() { /* libs pesadas */ }
    @Override public void dispose() { /* limpeza */ }

    @Override public void loadFile(IStreamSource content, Set<String> highlightTerms) {
        if (content == null) { getPanel().removeAll(); return; }
        // ... renderizar
    }
    @Override public void scrollToNextHit(boolean forward) { /* opcional */ }
}
```

Registro: no construtor do `ViewerController` (iped-app); a GUI RCP não registra viewer deste módulo desde o T136 (o fallback legado saiu da Pré-visualização no T136 e foi apagado com o bridge no T143; um viewer novo da RCP é um viewer SWT do pipeline, [iped-rcp/CLAUDE.md](../iped-rcp/CLAUDE.md) §8, sem mudar este módulo) — lembre que o **último** registrado que aceita o tipo vence (§4):
```java
multiViewer.addViewer(new MyCustomViewer());
```

Ícones em `iped-viewers-impl/src/main/resources/iped/viewers/res/`. Path constante: `protected static final String resPath = "/iped/viewers/res/";`.

## 10. Convenções

- Localização: `iped.viewers.localization.Messages.getString("MyViewer.Label")` (bundle externo `iped-viewer-messages*.properties` em `iped-app/resources/localization/`, carregado via `iped.localization.Messages.getExternalBundle`).
- Logging: SLF4J. Sem `System.out`.
- Charset: sempre explícito.
- Não armazenar referência a `IStreamSource` além do escopo do `loadFile`; chamar `getTempFile()` apenas se necessário.
- Sempre suporte chamada `loadFile(null, ...)` para limpar a UI.

## 11. Limitações conhecidas

- `HtmlViewer`: requer display; máx 10 MB (o `HtmlLinkViewer` não tem limite); JavaScript desligado (só as subclasses o ligam); acesso à rede bloqueado por `iped.viewers.util.DefaultPolicy` + `SecurityManager`, instalados em `iped.engine.config.Configuration.loadConfigurables` (exceção: host do MinIO). Exige `-Djava.security.manager=allow` no Java 21; o SecurityManager deixa de existir no Java 24+ (JEP 486).
- `LibreOfficeViewer`: memory leak; restart periódico. Hangs em arquivos enormes. DDE no Windows pode interferir.
- `IcePDFViewer`: pode crashar com PDFs malformados. Sem suporte a formulários interativos. No Java 21 o IcePDF 7.0.0 não desenha o texto das páginas (`SEVERE: Error parsing text block`, `ClassCastException` de `Rectangle2D$Double` para `Rectangle2D$Float` em `GlyphText.normalizeToUserSpace`; smokes do release `rel-3` da 004, 2026-12-07): na GUI RCP o T136 tira o IcePDF; na UI Swing o defeito fica até o cut-over, sem cópia corrigida nem troca de versão do IcePDF (decisão do usuário de 2026-12-22); o render do `PDFToImage` do OCR, que usa o mesmo `icepdf-core`, também perde o texto (conferido na mesma data), e a T205 faz do PDFBox o padrão dele, com o IcePDF como opção (VW-07 do inventário e T205 do [tasks.md da 004](../specs/004-rcp-gui-migration/tasks.md)).
- `ImageViewer`: dimensão máxima 2400×2400; blur até 512×512.
- Múltiplos viewers pesados podem bloquear UI.

## 12. Checklist de PR

- [ ] `init` fora da EDT; `dispose` na EDT; `loadFile` funciona chamado fora **ou** dentro da EDT (marshala a UI).
- [ ] Se `isSearchSupported()` retorna `true`, sobrescreveu `scrollToNextHit(forward, wrap, hitsUpdater)` (o default é recursivo).
- [ ] `isSupportedType(null)` não quebra.
- [ ] `loadFile(null, ...)` limpa a UI.
- [ ] Recursos liberados em `dispose()` (incluindo threads, temp files, daemons).
- [ ] Locale aplicado via `Messages`.
- [ ] Sem dependência implícita de JavaFX se não for necessário (ou fallback definido).
- [ ] Testou abrir item, navegar entre itens, fechar a aba do dockable, reabrir — na UI Swing (a GUI RCP não usa os viewers deste módulo desde a onda 5: um comportamento novo aqui que ela deva ter é porte do viewer SWT dela, [iped-rcp/CLAUDE.md](../iped-rcp/CLAUDE.md) §8).
- [ ] Mudou API pública (`iped-viewers-api`, construtores, `HexViewerPlus.HexSearcher`)? Rodou também `mvn -f iped-rcp/pom.xml clean verify` (§4.1).
