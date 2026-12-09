# Roteiro: golden Swing das exportações (T152)

**Tarefa**: T152 da feature 004 (inventário de paridade EX-01, EX-02, EX-03, EX-07..EX-10 e IB-03; FR-015; US1-AS5).
**Teste que consome o golden**: `ExportParityTest` (`iped-rcp/tests/iped.rcp.tests.parity`), com o comparador `ExportGoldenDiff`.
**Conjunto fixo**: `iped-rcp/tests/iped.rcp.tests.parity/src/test/resources/iped/rcp/tests/parity/export-fixed-set.properties`. Mudar um valor de lá invalida todo golden capturado antes.

A saída da UI Swing (o *golden*) não sai de um teste headless: ela é capturada à mão, uma vez, com este roteiro. Depois o `ExportParityTest` roda as mesmas exportações com o código da RCP (os exportadores de `iped.rcp.core.export`, os mesmos dos Jobs da UI) e compara saída por saída. Sem `-Diped.rcp.test.export.golden` as pernas do golden são puladas, com a mensagem de *assumption* apontando para este roteiro.

## 0. Regras

- **Nunca** use o caso de referência `F:/test_yara_java21` (somente leitura). Capture numa cópia descartável do caso — de preferência a mesma em que o teste vai rodar (`-Dcase.dir`, ex.: `F:/test_yara_java21_uitest`).
- Não rode testes de UI nem de paridade sobre a cópia enquanto captura.
- O golden vai para uma pasta nova fora do caso, ex.: `%TEMP%\t152-golden`. Depois de capturado, **não copie** o golden para outro volume: o comparador separa um arquivo sem data (gravado na hora da exportação) de um arquivo datado pelo item pela data de criação do arquivo, que a cópia troca. Mover no mesmo volume preserva.
- UI Swing: a do próprio caso, `IPED-SearchApp.bat` na raiz da cópia (JRE 21 e `iped/lib/iped-search-app.jar` do caso). O idioma é o do `iped/LocalConfig.txt` da cópia (`pt-BR` no caso de referência); os textos abaixo são os do pt-BR.

## 1. Preparar a cópia (com a UI fechada)

Guarde fora do caso, para devolver no passo 8:

1. `iped/bookmarks.iped`, `iped/bookmarks.iped.tmp` (se existir) e a pasta `iped/bkp/` — marcar itens e criar o marcador do relatório os reescrevem.
2. `iped/data/selectedProps.dat` — guarde e **apague**: sem ele, "Escolher propriedades" abre com a escolha padrão do legado, que é a do teste.
3. `%USERPROFILE%\.iped\reportProps.dat` — guarde e apague: sem ele, os dois relatórios (Swing e RCP) usam as propriedades padrão.

Crie a pasta do golden e, nela, `capture.properties` (UTF-8). Só `locale` é lida pelo teste; o resto é registro:

```properties
locale=pt-BR
case=F:/test_yara_java21_uitest
swing=IPED-SearchApp.bat da cópia (iped/lib/iped-search-app.jar de <data do jar>)
captured=<data e hora>
```

## 2. Estado inicial na UI Swing

1. Abra `IPED-SearchApp.bat` e espere a listagem inicial.
2. Nenhum item marcado: o contador "Itens Marcados" deve mostrar 0. Se não mostrar, pesquise `*:*`, Ctrl+A, botão direito ▸ "Desmarcar itens destacados".
3. Na árvore de evidências deixe selecionada a raiz "Evidências" (nenhuma pasta filtrando) e "Listagem recursiva de diretórios" marcada.

## 3. Itens destacados (EX-01, EX-08, EX-10)

1. Pesquise `ext:crt` (132 certificados, nomes distintos). Clique no cabeçalho "Nome" até a ordem ficar **crescente** (o teste ordena a RCP do mesmo jeito: nome, crescente).
2. Ctrl+A.
3. Botão direito ▸ "Exportar itens..." ▸ "Exportar itens destacados" → pasta vazia `<golden>\highlighted`. Espere terminar.
4. Botão direito ▸ "Exportar propriedades dos itens destacados" → em "Escolher propriedades" só **OK** (a escolha padrão) → salve como `<golden>\props-highlighted.csv`.

## 4. Itens marcados (EX-01, EX-02, EX-07, EX-08)

1. Pesquise `ext:pem` (135 arquivos; quatro se chamam `cacert.pem`), Ctrl+A, botão direito ▸ "Marcar itens destacados". O contador "Itens Marcados" deve mostrar 135.
2. "Exportar itens..." ▸ "Exportar itens marcados" → pasta vazia `<golden>\checked`.
3. "Exportar itens..." ▸ "Exportar itens marcados para ZIP" → arquivo `<golden>\checked.zip`.
4. "Exportar propriedades dos itens marcados" → **OK** → `<golden>\props-checked.csv`.
5. "Exportar itens..." ▸ "Exportar árvore de diretórios (itens marcados)" → pasta vazia `<golden>\tree-checked`.
6. "Exportar itens..." ▸ "Exportar árvore de diretórios para ZIP (itens marcados)" → `<golden>\tree-checked.zip`.

"Exportar árvore de diretórios" (sem marcação) do menu da tabela exporta o caso inteiro (imagem de 7,98 GB) e fica fora do golden; o código é o mesmo das exportações de árvore com base, que estão nele.

## 5. Árvore de evidências (EX-02)

Mantenha os 135 itens marcados.

1. Na árvore de evidências, expanda `Evidências ▸ RockPi4.E01 ▸ vol_vol5 ▸ home ▸ radxa ▸ .config ▸ chromium` e selecione **só** `Default` (238 itens, com subitens do `History`, apagados e recuperados). Botão direito ▸ "Exportar árvore de diretórios" → pasta vazia `<golden>\tree-node`.
2. Selecione **só** `Evidências ▸ RockPi4.E01 ▸ vol_vol5 ▸ etc ▸ ssl`. Botão direito ▸ "Exportar árvore de diretórios (itens marcados)" → pasta vazia `<golden>\tree-node-checked`; depois "Exportar árvore de diretórios para ZIP (itens marcados)" → `<golden>\tree-node-checked.zip`.
3. Aviso (não grava nada no golden): selecione dois nós (Ctrl+clique) e peça qualquer uma das três exportações. O legado avisa "Selecione 01 (um) nó na árvore de diretórios como base de exportação!" e não exporta. A RCP faz o mesmo, com o texto do item como título da janela (DV-62).

## 6. Termos indexados (EX-09)

Botão direito na tabela ▸ "Exportar lista de termos indexados" → `<golden>\indexed-words.txt`. É o caso inteiro: leva alguns minutos e o arquivo é grande.

## 7. Relatório HTML (EX-03, IB-03)

1. Desmarque os 135 (pesquise `ext:pem`, Ctrl+A, "Desmarcar itens destacados").
2. Pesquise `ext:crt`, Ctrl+A, "Gerenciar Marcadores": crie o marcador `T152 relatorio` e inclua nele os itens destacados.
3. Botão direito ▸ "Gerar Relatório Indexado": só o marcador `T152 relatorio`, opções padrão, saída `<golden>\report` (pasta nova). Espere o processamento do relatório terminar.
4. Feche a UI Swing.

## 8. Devolver a cópia

Devolva os arquivos guardados no passo 1 (`bookmarks.iped`, `.tmp`, `bkp/`, `data/selectedProps.dat` e `~/.iped/reportProps.dat`), apagando os que não existiam antes.

## 9. Relatório da RCP

Na RCP (`ui/iped-ui` do release, a mesma cópia, o mesmo idioma), com `~/.iped/reportProps.dat` ausente: crie o marcador `T152 relatorio` com os itens de `ext:crt` e gere o relatório ("Gerar Relatório Indexado") com só esse marcador e as opções padrão, na pasta nova `%TEMP%\t152-rcp-report`, sem abrir "Propriedades" (desde o T190 o wizard tem o botão, e o OK do diálogo dele grava o `~/.iped/reportProps.dat`). Devolva os arquivos de marcadores como no passo 8.

## 10. Comparar

Com o lock global de build, como toda execução Maven:

```bash
mvn -B -f iped-rcp/pom.xml clean verify -Dcase.dir=F:/test_yara_java21_uitest \
    -Diped.rcp.test.export.golden=<golden> \
    -Diped.rcp.test.export.report=<pasta do relatório da RCP> \
    -Dtest=ExportParityTest -Dsurefire.failIfNoSpecifiedTests=false
```

O teste roda as exportações da RCP sobre o conjunto fixo numa JVM filha (no idioma do `capture.properties`), com os itens marcados só em memória e os arquivos de marcadores do caso devolvidos ao fim, e compara cada saída que o golden tem:

| Saída | Comparação |
|---|---|
| pastas (`highlighted`, `checked`, `tree-node`, `tree-node-checked`, `tree-checked`) | mesmos caminhos (pastas e arquivos), mesmos bytes (MD5); arquivo datado pelo item com a mesma data; arquivo sem data nos dois; datas de pasta não (gravar um arquivo numa pasta muda a data dela) |
| ZIP (`checked.zip`, `tree-node-checked.zip`, `tree-checked.zip`) | mesmas entradas na mesma ordem: nome, pasta ou arquivo, tamanho, CRC e as datas dos campos extras (timestamp estendido e NTFS); a hora DOS (hora local da máquina) e o MD5 do arquivo inteiro, que depende dela, não |
| CSV e termos (`props-*.csv`, `indexed-words.txt`) | byte a byte; a diferença mostra a primeira linha diferente |
| relatório (`report` × `-Diped.rcp.test.export.report`) | estrutura: mesmos arquivos, fora a pasta `iped/` do relatório (o caso portátil: índice, cópia da aplicação, logs); em cada página, os mesmos links e fontes (`href`, `src`) na mesma ordem, o mesmo número de linhas de tabela e, desde o T190, os mesmos nomes das propriedades dos itens, na mesma ordem; a lista de arquivos em CSV (`Lista de Arquivos.csv`, que os workers do processamento escrevem na ordem em que processam os itens) com o mesmo cabeçalho e as mesmas linhas, em qualquer ordem, as datas sem o nome do fuso (o processamento escreve o mesmo fuso como abreviação numas linhas e como deslocamento noutras: `BRT` e `GMT-03:00`); os demais arquivos byte a byte; os textos das páginas (data do relatório, informações do caso, valores das propriedades) não; páginas lidas como UTF-8 sem recusar bytes (a ajuda `relatorio/ajuda.htm` do modelo pt-BR é ISO-8859-1) |

Saídas que o golden não tem são puladas e listadas na evidência do teste (`T152 export parity: ...` no relatório do surefire).

Sem golden, `rcpExportsOfTheFixedSetAreConsistent` (só `-Dcase.dir`) confere a RCP contra ela mesma: a pasta, o ZIP e as duas árvores marcadas do caso inteiro guardam os mesmos conteúdos; a árvore marcada de `etc/ssl`, os dos itens marcados sob ela, na pasta e no ZIP; todo item foi exportado; o MD5 de cada ZIP é o que a exportação deu. E a comparação acima, rodada sobre duas exportações da RCP feitas em momentos diferentes (a primeira no lugar do golden), não acha diferença: o que muda entre duas exportações dos mesmos itens (a hora de gravação de um item sem data, a hora DOS de uma entrada de ZIP) não conta como diferença, então uma diferença contra o golden é das saídas.
