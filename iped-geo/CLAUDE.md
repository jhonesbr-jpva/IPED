# Módulo `iped-geo`

> **Georreferenciamento e visualização cartográfica** das evidências. Aba "Map" da interface do IPED. Extrai coordenadas (EXIF, KML/GPX, metadados de apps), renderiza em mapa interativo (Leaflet/OpenStreetMap ou Google Maps) e mantém sincronização bidirecional com a tabela de resultados.

## 1. Propósito

- Ler as coordenadas dos itens (campo `ExtraProperties.LOCATIONS` = `common:geo:locations`, valor `"lat;lon"`), populadas no processamento — p.ex. o `MetadataUtil` (iped-parsers) normaliza `geo:lat`/`geo:long` de EXIF/apps nesse formato.
- Renderizar marcadores em mapa via JavaFX `WebView` (Leaflet por padrão).
- Suportar clustering, seleção retangular/circular, exportação para KML.
- Bridge bidirecional Java ↔ JavaScript: clique em marcador → seleção na tabela, e vice-versa.
- Parsear arquivos geoespaciais (KML, GPX) como itens da evidência via `GeofileParser`.

## 2. Estrutura de pacotes

```
iped/geo/
├── (raiz)
│   ├── AbstractMapCanvas.java          # API abstrata para qualquer canvas de mapa
│   ├── MapSelectionListener.java        # listener de seleção retangular/circular
│   ├── MarkerEventListener.java         # listener de clique/duplo-clique em marcador
│   └── MarkerCheckBoxListener.java      # listener de checkbox dos marcadores
├── impl/                                # Implementação Swing
│   ├── MapViewer.java                  # implementa ResultSetViewer (aba IPED)
│   ├── AppMapPanel.java                # JPanel host do canvas
│   ├── MapCanvasFactory.java
│   ├── AppMapSelectionListener.java
│   ├── AppMapMarkerEventListener.java
│   ├── AppMarkerCheckBoxListener.java
│   ├── JMapOptionsPane.java             # diálogo de tiles/Google API key
│   └── MapPanelConfig.java              # Configurable de conf/GEOConfig.txt
├── webkit/                              # Bridge JavaFX WebView
│   ├── AbstractWebkitMapCanvas.java     # sem subclasses hoje (MapCanvasOpenStreet estende AbstractMapCanvas direto)
│   └── JSInterfaceFunctions.java        # contrato JS → Java
├── openstreet/                          # Implementação Leaflet (única)
│   ├── MapCanvasOpenStreet.java
│   └── JSInterfaceFunctionsOpenStreet.java
├── kml/
│   ├── KMLResult.java                   # holder (string KML + itens c/ GPS) + saveKML()
│   ├── GetResultsKMLWorker.java         # CancelableWorker → KML completo p/ export
│   └── PlaceMark.java                   # vazia (placeholder)
├── js/
│   └── GetResultsJSWorker.java          # CancelableWorker → placemarks em lotes JS + RoaringBitmap[]
├── parsers/                             # Parsing de arquivos geoespaciais
│   ├── GeofileParser.java               # Apache Tika parser (KML/GPX)
│   └── kmlstore/
│       ├── KMLParser.java               # JDOM
│       ├── KMLFeatureListFactory.java
│       ├── GPXFeatureListFactory.java
│       ├── FeatureListFactory.java
│       ├── FeatureListFactoryRegister.java
│       └── Folder.java
└── localization/
    └── Messages.java                    # bundle externo iped-geo-messages
```

Fora de `iped/geo/`: `iped/webkit/utils/` — `KMLURLStreamHandlerFactory`, `KMLURLStreamHandler`, `KMLURLConnection` (protocolo `ipedgeo:`), sem uso no código atual.

Recursos em `src/main/resources/`:
- `iped/geo/openstreet/` — `main.html` (template Leaflet), `L.KML.js` (parser KML customizado; o `main.html` instancia `track = new L.KML()`), `leaflet.markercluster.js`, `leaflet.geometryutil.js`, `leaflet-arrowheads.js`, CSS, ícones `marcador_*.png`/`layers.png`.
- `iped/geo/googlemaps/` — legado: `main.html`, `geoxmlfull_v3.js`, `ext_geoxml3.js`, `keydragzoom.js`, `extensions.js`. **Nenhuma classe Java os carrega**; o Google Maps hoje entra via `Leaflet.GoogleMutant` no `MapCanvasOpenStreet`.
- `iped/geo/toolbar.html` — barra de ferramentas embutida.
- `iped/geo/parsers/gpxtokml.xsl` — XSLT GPX → KML; `org/apache/tika/mime/custom-mimetypes.xml` — declara `application/gpx`.
- `carvers/GEOCarver.js` + `carver-geo.xml` — carvers GPX/KML, **inativos na prática**: o `CarverConfig.xml` padrão não os inclui e o lookup `carver-*.xml` do `CarverTaskConfig` (via `Path.startsWith`) não casa nomes de arquivo.

## 3. API de canvas

### `AbstractMapCanvas` (extends `Canvas`)
Abstração que separa **lógica de mapa** da **tecnologia de renderização** (o componente exibido de fato é `getContainer()` — o `JFXPanel`). Métodos abstratos:
- `connect()` / `disconnect()` / `isConnected()` — ciclo de vida do WebView.
- `setText(String html)` — injeta HTML.
- `setKML(String kml)` — injeta KML para o parser JS (`loadKml`).
- `createPlacemarks(List<StringBuffer>)` — cria marcadores em lotes (uma chamada JS por entrada); `drawJSONFeature(String)` — desenha GeoJSON.
- `update()` — aplica no JS as seleções/checks/lead pendentes.
- `selectCheckbox(String mid, boolean b)` — sincroniza checkbox JS.
- `addSaveKmlFunction(Runnable)`, `getContainer()`.

Concretos: `sendSelection(HashMap<String,Boolean>)`, `clearSelection()`, `sendCheck`/`clearCheck`, `sendLeadSelection(gid)` só acumulam estado para o próximo `update()`; `load()`, `viewAll(...)`, `updateView(...)`, `drawPolyline(...)`, `setTileServerUrl(url)` têm default vazio.

Listeners: `MapSelectionListener`, `MarkerEventListener`, `MarkerCheckBoxListener`. `onLoadRunnables` é a fila de callbacks executados após o load do WebEngine.

### `MapCanvasOpenStreet` (Leaflet)
Implementação **única** (estende `AbstractMapCanvas` direto; o `MapCanvasFactory` sempre devolve a mesma instância e só repassa a URL de tiles):
- Carrega `main.html` da pasta `resources/iped/geo/openstreet/`.
- Substitui placeholders `{{L.KML}}`, `{{markerclusterjs}}`, `{{leafletgeometryutil}}`, `{{leafletarrowheads}}`, `{{toolbar}}`, `{{tilelayer_script}}`, `{{googlemaps_scripts}}`, `{{applyTheme}}`, `{{layers_img}}`.
- Estabelece a ponte (em `State.SUCCEEDED`): `window.app` = `JSInterfaceFunctionsOpenStreet(this)`.
- Provedores de tiles, escolhidos no `JMapOptionsPane`: lista de `conf/GEOConfig.txt` (`MapPanelConfig`: Bing — o `tileServerUrlPattern` default —, Open Street Maps, Esri World Imagery), URL arbitrária (ex.: tile server local) ou Google Maps (API key + `Leaflet.GoogleMutant` carregado do unpkg).
- Tema: lê `Viewer.background`, mas o tema escuro está **desabilitado** (issue #1443) — aplica sempre `applyLightTheme()`.

### `JSInterfaceFunctionsOpenStreet`
Bridge JS → Java. Métodos chamados pelo JavaScript:
- `markerMouseClickedBF(mid, button, modifiers)`
- `markerMouseDblClickedBF(mid, button)`
- `checkMarkerBF(mid, checked)`
- `selectMarkerBF(JSObject markers)`
- `exportKmlBF()`
- também: `alert(msg)` (→ `System.out`), `markerMouse{Pressed,Released,Entered,Exited}BF(mid)`.

## 4. Integração com o IPED

`MapViewer` implementa `iped.viewers.api.ResultSetViewer`. Registrado como aba dockable via `conf/ResultSetViewersConf.xml` (o `App` chama `init(resultsTable, this, this)`, `setDockableContainer(...)` e `redraw()` quando a aba fica visível). Sequência típica:

```
User executa busca → JTable atualiza
   → MapViewer.tableChanged()                (aba oculta: guarda o evento p/ o próximo redraw())
   → AppMapPanel.updateMap()
   → GetResultsJSWorker  (CancelableWorker, fora da EDT)
        ├─ 1ª carga: canvas.load() (main.html + estilos) + busca "<LOCATIONS>:*" sem os filtros da UI
        │     ├─ lê ExtraProperties.LOCATIONS ("lat;lon"; vários valores = vários marcadores)
        │     ├─ monta lotes JS ['<src>_<id>[_<sub>]', linha, nome, desc, lat, lon, checked, selected]
        │     └─ canvas.createPlacemarks() → JS track.createMarkers(...) + viewAll(...)
        ├─ recargas: mesma busca com os filtros da UI → canvas.updateView() → JS track.showMarkers(...)
        └─ mantém RoaringBitmap[] dos itens com GPS
   → AppMapPanel.accept([KMLResult, RoaringBitmap[]])
        (o KML vem vazio → setKML/loadKml não renderiza nada; o KML completo só é gerado no export, GetResultsKMLWorker)
```

IDs dos marcadores: `marker_<sourceId>_<itemId>` (com `_<subitemId>` opcional; o JS prefixa `marker_` ao criar).

Sincronização bidirecional:
- Tabela → Mapa: `MapViewer.valueChanged()` → `browserCanvas.sendSelection(...)` + `update()` → JS `track.selecionaMarcador(...)`.
- Mapa → Tabela: clique no marker → `window.app.markerMouseClickedBF()` → `AppMapMarkerEventListener.onClicked()` → `JTable.setRowSelectionInterval()`; checkbox → `checkMarkerBF` → `AppMarkerCheckBoxListener` → `JTable.setValueAt(checked, linha, coluna 1)`; seleção por área → `selectMarkerBF` → `AppMapSelectionListener`.

### 4.1 Hospedagem na nova GUI RCP (`iped-rcp`)

- Desde o T137 (2/2, 2026-12-15; integração da onda 5, 2026-12-16) a GUI RCP **não hospeda mais** o `MapViewer` nem o `WebView` JavaFX do `MapCanvasOpenStreet`: a [`parts/MapPart`](../iped-rcp/bundles/iped.rcp.specialized/src/main/java/iped/rcp/specialized/parts/MapPart.java) (bundle `iped.rcp.specialized`) mostra a página Leaflet deste módulo no `Browser` do SWT, sem JavaFX e sem classe de UI deste módulo (FR-028, FR-031; ver [iped-rcp/CLAUDE.md](../iped-rcp/CLAUDE.md) §9).
- O que a RCP lê daqui → quem lê (sem mudar este módulo):
  - os recursos de `resources/iped/geo/` (`openstreet/main.html`, `toolbar.html`, `L.KML.js`, `leaflet.markercluster.js`, `leaflet.geometryutil.js`, `leaflet-arrowheads.js`, os CSS do markercluster, o `layers.png` e os ícones dos marcadores), pela âncora sem toolkit `iped.geo.localization.Messages` → `iped.rcp.specialized.map.MapPage`, que monta o `main.html` como o `MapCanvasOpenStreet.getMainHtml` (os placeholders `{{…}}`; os `<link>`/`<script src>` do unpkg trocados pelo Leaflet 1.9.4 embutido em `vendor/`; a Maps JavaScript API com o GoogleMutant 0.15.0 embutido só no modo Google) e o entrega por `Browser.setText`;
  - os tiles das fontes de modelo de URL → a entrega local `MapTileServer` do mapa (em `127.0.0.1`, a exceção de rede sob o proxy morto do T128 (c) da RCP; nunca serve uma fonte do Google); o modo Google, desde o passo "T137 (b)" da 004 (2026-12-18), alcança direto os hosts da Maps JavaScript API e dos tiles dela: pela decisão do usuário de 2026-12-16 (opção (b) da linha "T137 (rede do modo Google)" do `tasks.md` da 004), eles estão na lista de desvio dos `EdgeArgs` fixos da RCP (`BrowserDataFolder.GOOGLE_MAPS_HOSTS`, sem mudar este módulo);
  - as regras do `GEOConfig.txt` (a fonte de tiles e o `tileServerUrlPattern`) → `iped.rcp.core.geo.MapTileSettings`, com as regras legadas, sem a classe deste módulo; o diálogo das fontes é o `TileSourceDialog` (JFace, porte do `JMapOptionsPane`);
  - o `GeofileParser` (as features KML/GPX do item líder) → `iped.rcp.core.geo.GeoLeadInfo`; o KML exportado é o do `iped.rcp.core.geo.KmlExporter`, conferido contra o worker legado numa JVM filha do harness de paridade.
- JavaFX: nenhum na RCP desde o T137 (2/2), e o `Platform.setImplicitExit(false)`, que só o construtor do `HtmlViewer` (iped-viewers) chama, não faz falta; a `bootdelegation` do [`iped-ui.product`](../iped-rcp/products/iped.rcp.product/iped-ui.product) não tem mais `javafx.*` desde o T143 (2026-12-20), que apagou também as classes do bridge que hospedavam o `MapViewer` (a base das parts bridgeadas e o pacote `bridge/` do `iped.rcp.specialized`), sem uso desde o T137 (2/2).
- ⚠️ O `iped-geo` chega à RCP só pelo wrapper `iped.rcp.libs` (dependência direta dele desde o T144, com a árvore do módulo, o geotools incluído, e sem o DockingFrames; antes, via `iped-app`, classifier `classes`; `Export-Package: iped.*;x-internal:=true`; o `bibliothek.*` do contrato `ResultSetViewer`, sem uso desde o T137 (2/2), não é mais exportado desde o T143). Mudou os recursos acima, o `GeofileParser` ou as regras do `GEOConfig.txt`? Rode também `mvn -f iped-rcp/pom.xml clean verify` (o `MapPageTest` e o `MapPartTest`). Ver [iped-rcp/CLAUDE.md](../iped-rcp/CLAUDE.md) §4.2 e §9.

## 5. Parsing de KML/GPX (`GeofileParser`)

`GeofileParser` é um `org.apache.tika.parser.AbstractParser`:
- Tipos: `application/vnd.google-earth.kml+xml` e `application/gpx`. Registrado em `conf/ParserConfig.xml` (comentado no profile `triage`).
- Lê o KML com `kmlstore/KMLParser` (JDOM2 → `SimpleFeature` do **GeoTools**/JTS); GPX é antes convertido em KML via XSLT (`gpxtokml.xsl`, `GPXFeatureListFactory`). GeoJSON via `FeatureJSON` (`gt-geojson`).
- Cria itens virtuais:
  - Pastas KML → item com `HASCHILD=true`.
  - Placemarks → subitens com `PARENT_VIRTUAL_ID`.
  - Tracks → pastas marcadas com `geo:isTrack=1` (`GeofileParser.ISTRACK`).
- Geometrias armazenadas como **GeoJSON** em `geo:featureString` (`GeofileParser.FEATURE_STRING`) para re-renderização.

## 6. Dependências principais

```xml
<dependency> <groupId>org.geotools</groupId>        <artifactId>gt-main</artifactId>    <version>19.2</version></dependency>
<dependency> <groupId>org.geotools</groupId>        <artifactId>gt-opengis</artifactId> <version>19.2</version></dependency>
<dependency> <groupId>org.geotools</groupId>        <artifactId>gt-geojson</artifactId> <version>19.2</version></dependency>
<dependency> <groupId>org.roaringbitmap</groupId>   <artifactId>RoaringBitmap</artifactId>     <version>0.9.45</version></dependency>
<dependency> <groupId>org.dockingframes</groupId>   <artifactId>docking-frames-common</artifactId> <version>1.1.2</version></dependency> <!-- ${dockingframes.version}; contrato ResultSetViewer -->
<!-- Internas -->
<dependency> <groupId>iped</groupId> <artifactId>iped-api</artifactId>           <version>${project.version}</version></dependency>
<dependency> <groupId>iped</groupId> <artifactId>iped-utils</artifactId>         <version>${project.version}</version></dependency>
<dependency> <groupId>iped</groupId> <artifactId>iped-engine</artifactId>        <version>${project.version}</version></dependency>
<dependency> <groupId>iped</groupId> <artifactId>iped-viewers-api</artifactId>   <version>${project.version}</version></dependency>
<dependency> <groupId>iped</groupId> <artifactId>iped-parsers-impl</artifactId>  <version>${project.version}</version></dependency>
```

GeoTools vem dos repositórios `osgeo`/`osgeo2` declarados no pom do módulo.

Tecnologia de renderização: **JavaFX WebView** (módulos do JDK Liberica Full 21 — não há dependência Maven `org.openjfx`). Não usa Selenium nem Chromium.

## 7. Bridge Java ↔ JavaScript

**Java → JS** (chamadas reais do `MapCanvasOpenStreet`):
```java
webEngine.executeScript("track.createMarkers(" + lote + ");");                         // createPlacemarks
webEngine.executeScript("track.selecionaMarcador([\"marker_1_123\"],'true', false);"); // update()
webEngine.executeScript("track.marca(\"marker_1_123\",'true');");                      // selectCheckbox
webEngine.executeScript("setTileServerUrl('" + url + "');");
webEngine.executeScript("loadKml('" + kml + "')");                                      // setKML
```

**JS → Java**:
```javascript
window.app.markerMouseClickedBF("marker_1_123", 1, "ctrl");
window.app.checkMarkerBF("marker_1_123", true);
```

A ponte é estabelecida após `WebEngine` atingir `State.SUCCEEDED`. Threading: **toda manipulação do WebView precisa estar em `Platform.runLater(...)`**.

## 8. Configuração e formato de coordenadas

- `ExtraProperties.LOCATIONS` (`common:geo:locations`) — string `"latitude;longitude"`; só os 2 primeiros componentes são usados. Múltiplas localizações = campo multivalorado. A altitude vem de outro campo (`common:` + `Metadata.ALTITUDE`, via `resolveAltitude`).
- Validação: `-90 ≤ lat ≤ 90`, `-180 ≤ lon ≤ 180` — feita na indexação (`IndexItem.addExtraAttributeToDoc`, engine); fora da faixa o valor não é indexado.
- Conversão DMS → decimal (só nesse sentido): `KMLResult.converteCoordFormat()`.
- `MapPanelConfig` lê `conf/GEOConfig.txt` (`tileServerUrlPattern` + linhas `Nome=URL` das opções). A API key do Google Maps (se usar) é digitada no `JMapOptionsPane` e salva em `~/.iped/googleApi.key`; a última URL de tiles vai para `~/.iped/last_tileserver.txt`.

## 9. Como adicionar um novo provedor de mapas

> Para apenas mais um servidor de tiles XYZ (`{z}/{x}/{y}`) basta uma linha `Nome=URL` em `conf/GEOConfig.txt` — não precisa de canvas novo.

1. Crie classe `MapCanvasMapbox extends AbstractWebkitMapCanvas` (ou `AbstractMapCanvas`, como o `MapCanvasOpenStreet`, que duplica o setup do WebView em vez de herdar do `AbstractWebkitMapCanvas`):
   ```java
   public class MapCanvasMapbox extends AbstractWebkitMapCanvas {
       @Override public void connect()       { /* init WebEngine */ }
       @Override public void setKML(String k){ webEngine.executeScript("loadKml(" + esc(k) + ")"); }
       // ... outros métodos
   }
   ```
2. Crie a bridge correspondente:
   ```java
   public class JSInterfaceFunctionsMapbox implements JSInterfaceFunctions { /* ... */ }
   ```
3. Adicione o template HTML em `src/main/resources/iped/geo/mapbox/main.html`.
4. Modifique `MapCanvasFactory` (hoje sempre devolve o `MapCanvasOpenStreet` cacheado) para escolher pelo URL/provedor:
   ```java
   if (provider.contains("mapbox")) return new MapCanvasMapbox();
   ```

## 10. Customização de marcadores

- **Ícones padrão**: `marcador_{normal,selecionado,selecionado_m,marcado}.png` em `resources/iped/geo/openstreet/`, injetados como estilos KML (`item`, `itemSelecionado`, `itemSelecionadoMarcado`, `itemMarcado`) por `MapCanvasOpenStreet.load()` (`track.parseStylesFromXmlString`).
- **Via KML** (no `GetResultsKMLWorker`, ou seja, no KML exportado): adicione `<Style><IconStyle><Icon><href>data:image/png;base64,...</href></Icon></IconStyle></Style>`.
- **Via Leaflet** (no template HTML):
  ```javascript
  var customIcon = L.icon({ iconUrl: 'data:image/png;base64,...', iconSize: [32, 32] });
  marker.setIcon(customIcon);
  ```
- **Popup personalizado**: use `<description><![CDATA[...HTML...]]></description>` no KML.

## 11. Performance e limitações

- ~10k marcadores funcionam sem clustering; com `leaflet.markercluster` o limite sobe.
- `RoaringBitmap` evita queries Lucene redundantes para itens sem GPS.
- Google Maps requer **API key + internet**; Leaflet com OSM funciona se tiles estiverem em cache (ou TileServer local).
- `JavaFX WebView` é baseado em WebKit; alguns recursos modernos podem não estar disponíveis.

## 12. Convenções

- Localização: `iped.geo.localization.Messages` (separado de `iped.viewers.localization.Messages`; bundle externo `iped-geo-messages*.properties` em `iped-app/resources/localization/`).
- IDs de marcadores: `marker_{sourceId}_{itemId}` (use `GetResultsKMLWorker.getBaseGID(...)` para parsing).
- Geração de KML: validar contra schema do Google Earth 2.2.
- Adicione campos extras via `<ExtendedData><Data name="...">...</Data></ExtendedData>`.

## 13. Debug

- O canvas já instala `setOnAlert`/`setOnError` no `WebEngine`: `alert(...)` do JS sai como `Alert:` e erros como `Error:` no `System.out`; `window.app.alert(msg)` (bridge) imprime `App.Alert:`. O IPED não captura `console.log` — depure com `alert(...)`.
- Para testar KML manualmente: exportar via "Export KML" e abrir no Google Earth.

## 14. Checklist de PR

- [ ] Sempre executar manipulação do WebView dentro de `Platform.runLater`.
- [ ] Strings injetadas em `executeScript` devem ser **escapadas** (aspas, quebras de linha).
- [ ] Novos handlers JS → Java vão em `JSInterfaceFunctions` (e na implementação concreta).
- [ ] KML gerado é válido (passou em parser KML de referência).
- [ ] Recursos HTML/JS/CSS adicionados em `resources/iped/geo/<provider>/`.
- [ ] Não bloquear EDT — workers (`CancelableWorker`) para parsing/geração.
- [ ] Mudou `MapViewer`/`AppMapPanel` ou o contrato `ResultSetViewer`/`IMultiSearchResultProvider`? A GUI RCP não os usa desde o T137 (2/2) (§4.1): um comportamento novo aqui que o mapa dela deva ter é porte, em `iped.rcp.specialized.map`/`iped.rcp.core.geo`; mudou o `GEOConfig.txt` ou o `GeofileParser`, rode também `mvn -f iped-rcp/pom.xml clean verify` (§4.1).
- [ ] Mudou a versão do Leaflet, do markercluster ou do GoogleMutant no `main.html` ou no `MapCanvasOpenStreet.java`? Troque também as cópias embutidas na GUI RCP, pasta `vendor/` do `iped.rcp.specialized` (`iped-rcp/bundles/iped.rcp.specialized/src/main/resources/iped/rcp/specialized/map/vendor/`, com os SHA-256 fixados no `MapPageTest` e os textos de `licenses/` no `specs/004-rcp-gui-migration/tools/t159_check_license_paths.py`), e as entradas do `ThirdParty.txt`. Desde o T137 a GUI RCP monta a página do mapa a partir deste `main.html` (`iped.rcp.specialized.map.MapPage`: os placeholders `{{…}}` e os `<link>`/`<script src>` do unpkg trocados pelo conteúdo embutido) e do `toolbar.html`, e chama as funções da página (`track.*`, `setTileServerUrl`, `applyDarkTheme`/`applyLightTheme`): mudou essa estrutura, rode também o `MapPageTest` e o `MapPartTest` do `iped-rcp`.
