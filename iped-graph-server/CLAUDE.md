# Módulo `iped-graph-server`

> **Servidor Neo4j out-of-process.** Empacota o Neo4j 5.26.0 embarcado completo (engine Cypher + conector Bolt + `neo4j-admin`) num classpath isolado (`lib/neo4j/`) usado só por **JVMs filhas**: o `GraphServer` serve o banco do caso via Bolt em `127.0.0.1` e o `GraphPostImport` roda as operações pós-import. O processo principal (engine/UI) nunca carrega o engine Cypher — fala com ele pelo `neo4j-java-driver`. Criado na migração Java 21 (feature 003, commits 9196ad87c e 3153a891a).

## 1. Propósito

- **Isolar o classpath do Neo4j 5.** O Cypher do Neo4j 5.26 exige `antlr4-runtime` 4.13.x, cuja serialização de ATN é incompatível (nos dois sentidos) com o antlr 4.9.2 fixado pelo `libfqlite` 1.57.05 (undelete de SQLite, em `iped-parsers-impl`). As duas versões não convivem num `lib/` plano; este módulo **não** depende de `libfqlite`, então aqui o antlr 4.13.x resolve naturalmente.
- **Fronteira de serviço**: o engine só vê `GraphService` + o driver Bolt — o mesmo idioma out-of-process já usado para Sleuthkit/parsing (segundo o commit 9196ad87c, também prepara uma futura migração OSGi).
- Rodar na JVM isolada tudo que exige o engine embarcado: subir o banco com Bolt (`GraphServer`) e os statements Cypher pós-import + agrupamento de contatos (`GraphPostImport`, lógica movida do `GraphGenerator`).

## 2. Estrutura

```
iped-graph-server/
├── pom.xml                         # depende só de org.neo4j:neo4j 5.26.0, sem o neo4j-udc (T247) (+ deps herdadas do parent)
├── src/assembly/neo4j.xml          # assembly "neo4j": zip com este jar + todas as deps runtime sob neo4j/
├── src/main/java/iped/engine/graph/server/
│   ├── GraphServer.java            # main: banco embarcado + conector Bolt; controle por stdio
│   └── GraphPostImport.java        # main: post-generation statements + agrupamento de contatos (sem Bolt)
└── src/test/java/iped/engine/graph/server/
    └── UsageReportsOffTest.java    # T247: estatísticas de uso desligadas nos dois builders; neo4j-udc fora do class path
```

O único teste, `UsageReportsOffTest` (T247 da 004, integração da onda 5, 2026-12-19), confere o desligamento das estatísticas de uso do Neo4j nos dois builders e que o `neo4j-udc` não está no class path de runtime do módulo, de onde sai o zip `neo4j` (JUnit 4.13.2 e Hamcrest 3.0 vêm do parent, nos `<dependencies>` de escopo `test`: nada a declarar no `pom.xml`). O pacote `iped.engine.graph.server` é só um nome: o módulo **não** depende do `iped-engine`, nem o engine dele.

## 3. Como o engine o lança

Todos os filhos usam `Neo4jChildLauncher.baseCommand()` (`iped-engine`): `<java.home>/bin/java -XX:+IgnoreUnrecognizedVMOptions --add-opens=java.base/{java.lang,java.util,java.util.concurrent,java.nio,java.io,sun.nio.ch}=ALL-UNNAMED -cp <lib/neo4j>/*` — sem `-Xmx` (heap default da JVM). O `lib/neo4j/` vem da system property `iped.neo4j.lib.dir` ou, sem ela, de `<diretório do jar do iped-engine>/neo4j` (ver [iped-engine/CLAUDE.md §23](../iped-engine/CLAUDE.md)).

| Filho | Quem lança | Main class + args | Fim |
|---|---|---|---|
| Bulk import | `GraphImportRunner.run()`, via `GraphGenerator` (no `GraphTask.finish()` ou no import multicaso da UI) | `org.neo4j.cli.AdminTool database import full --input-encoding=utf-8 --bad-tolerance=0 [--high-parallel-io=on] --ignore-empty-strings=true --skip-duplicate-nodes=true <linhas dos arquivos import-tool-args-<sufixo>.txt> -- graph.db`; env `NEO4J_HOME=<home>`, `NEO4J_CONF=<java.io.tmpdir>` (onde cria um `neo4j.conf` vazio); cwd `<home>/csv`; antes de lançar o filho, o `GraphImportRunner` completa no lugar as linhas dos CSV mais curtas que o cabeçalho (`padShortRows`, [iped-engine/CLAUDE.md §23](../iped-engine/CLAUDE.md)) | ao terminar; exit ≠ 0 → `RuntimeException`, logada pelo `GraphGenerator` (sem post-import) |
| Post-import | `GraphGenerator.runPostImportOps()`, só se o import deu certo | `iped.engine.graph.server.GraphPostImport <home> graph.db <defaultRelationship> <arquivo temp com os statements>` | ao terminar; exit ≠ 0 só é logado |
| Servidor Bolt | `GraphServiceImpl.start(dbHome)` | `iped.engine.graph.server.GraphServer <home> graph.db [porta]` (o engine não passa porta) | `STOP` ou EOF no stdin |

- `--high-parallel-io=on` quando `LocalConfig.isOutputOnSSD()`.
- `<home>` = `<caso>/iped/neo4j` (`GraphTask.DB_HOME_DIR`; o multicaso da UI usa um diretório próprio `iped-multicases/multicase-<md5>/graph`): `csv/` (entrada do import, gerada pelo `GraphFileWriter`) e `data/` (store em `data/databases/graph.db`).
- Statements do post-import = `post-generation-statements` do `conf/GraphConfig.json`, um por linha no arquivo temp.
- A saída dos filhos (stdout+stderr, `redirectErrorStream(true)`) vai para o log do engine: import/post-import em INFO; servidor em DEBUG (`[graph-server] ...`, logger `GraphServiceImpl`).

## 4. Protocolo

**Controle (stdio do `GraphServer`)**:
- Args `<dbHome> <dbName> [port]`; porta omitida ou `0` → porta livre efêmera (`new ServerSocket(0)`).
- Sobe um `DatabaseManagementService` em `dbHome` com `initial_default_database=<dbName>` (o Community sobe um único banco de usuário: o store importado), `auth_enabled=false`, Bolt habilitado em `127.0.0.1:<porta>` e `dbms.usage_report.enabled=false` (sem estatísticas de uso ao Neo4j, T247), tudo no `GraphServer.configure`; espera `db.isAvailable(30000)`.
- Imprime `BOLT_PORT=<porta>` e `GRAPH_SERVER_READY` no stdout; depois lê o stdin até `STOP` ou EOF (pai encerrado) e chama `dms.shutdown()` (há também um shutdown hook).
- O engine lê o stdout até `GRAPH_SERVER_READY` (outras linhas viram DEBUG) e deixa uma thread daemon `graph-server-output` drenando o resto. Sem porta → `IOException("Could not start neo4j graph server (no Bolt port reported).")`.

**Dados (Bolt)**: `GraphDatabase.driver("bolt://127.0.0.1:<porta>", AuthTokens.none())` + `verifyConnectivity()`; uma `Session` por chamada do `GraphService`.
- Ida: Cypher como string + parâmetros simples (`Long`, `String`, listas, maps — ex.: `id(n) IN $param`). As queries de vínculos vêm dos `.cypher` do `iped-engine` (`links/`, via `searchPaths`).
- Volta: `Record`s com nós, relacionamentos, paths e valores. O `GraphServiceImpl` converte para `BoltNode`/`BoltRelationship`/`BoltPath` (snapshots read-only das interfaces `org.neo4j.graphdb`, no `iped-engine`), então a UI do grafo não muda. O grau do nó viaja como coluna (`COUNT { (n)--() } as deg`); queries de aresta devolvem também `startNode(r)`/`endNode(r)` (`sn`/`en`).
- Escrita explícita só em `deleteRelationshipsFromDatasource` (`executeWrite`, usado pelo `-remove`); `advancedSearch` executa como está o Cypher digitado pelo usuário.
- O `GraphPostImport` não abre Bolt: executa Cypher embarcado direto, num DBMS com `initial_default_database=<dbName>`, `auth_enabled=false` e `dbms.usage_report.enabled=false` (`GraphPostImport.configure`, T247).

## 5. Build e empacotamento

1. `mvn package` deste módulo gera `iped-graph-server-<versão>.jar` e, via `maven-assembly-plugin` (execution `neo4j-dist`, descriptor `src/assembly/neo4j.xml`, `appendAssemblyId=true`), o `iped-graph-server-<versão>-neo4j.zip`: formato zip, sem base dir, um `dependencySet` com `useProjectArtifact=true`, `scope=runtime`, `unpack=false` e `outputDirectory=neo4j` — isto é, `neo4j/*.jar` (o próprio jar + a stack Neo4j completa).
2. No reactor (`pom.xml` raiz) o módulo fica depois de `iped-engine` e antes de `iped-app`.
3. `iped-app/pom.xml`:
   - dependência `iped:iped-graph-server:${project.version}`, `classifier=neo4j`, `type=zip`, com exclusão `*:*` — só para ordenar o reactor e resolver o zip, sem vazar a stack para o `lib/` plano;
   - execution `unpack-graph-server` (`maven-dependency-plugin` 3.8.1, fase `package`) descompacta o zip em `${lib.dir}` → `lib/neo4j/`;
   - `copy-dependencies` com `excludeTypes=zip`.
4. `Manager.prepareOutputFolder()` copia o `lib/` do release (com `lib/neo4j/`) para `<caso>/iped/lib/`: o caso autocontido abre o próprio grafo na UI Swing, que acha esse `lib/neo4j/` ao lado do jar do engine do caso (`<caso>/iped/lib/`). A GUI RCP deste release não abre o grafo nem sobe o servidor (T206, decisão DS-08), e o hook `iped.neo4j.lib.dir` do T082 (`LoadGraphDatabaseWorker.ensureNeo4jLibDir`) saiu com ela; a property segue no `Neo4jChildLauncher`, sem quem a defina na produção, como gancho dos testes do T210 e de IDE (decisão do usuário de 2026-12-13, opção (a) do item (5) do T206).

O jar não tem `Main-Class`: os filhos sobem com `-cp lib/neo4j/* <classe>`.

## 6. Dependências

| Lib | Versão | Observação |
|---|---|---|
| `org.neo4j:neo4j` | 5.26.0 | Engine embarcado completo (Cypher + antlr4-runtime 4.13.x, kernel, Bolt, `neo4j-admin`/import tool). Exclusões: `org.slf4j:slf4j-nop`, `javax.xml.bind:jaxb-api`, `commons-logging:commons-logging` e, desde a T247 da 004 (2026-12-19), `org.neo4j:neo4j-udc`, o coletor de estatísticas de uso (a exclusão vale para a árvore inteira do `org.neo4j:neo4j`, a única dependência própria do módulo; as dependências do `neo4j-udc` seguem por outros caminhos, e nenhum outro jar nomeia o pacote `org.neo4j.udc`). |
| Herdadas do parent | log4j 2.26.1 (`log4j-api`, `log4j-core`, `log4j-web`, `log4j-slf4j-impl`), slf4j 1.7.25 (`slf4j-api`, `jul-to-slf4j`); junit 4.13.2 / hamcrest 3.0 em `test` | Como dependências diretas, vencem (nearest-wins) as versões transitivas do Neo4j e entram no zip. |

Lado do engine: `org.neo4j:neo4j-graphdb-api` 5.26.0 + `org.neo4j.driver:neo4j-java-driver` 5.26.0 em `iped-engine/pom.xml`. Nenhuma das três versões vem de property — estão fixas nos dois POMs.

## 7. Threading e ciclo de vida

- `GraphServer`: a thread `main` fica bloqueada lendo o stdin; o resto são threads internas do Neo4j. Um processo por `GraphServiceImpl.start()`; `GraphServiceFactoryImpl` mantém um único `GraphServiceImpl` por JVM (`start`/`stop` são `synchronized`; `start` repetido é no-op).
- Encerramento pedido pelo engine: `stop()` fecha o driver, escreve `STOP`, espera 30 s e então faz `destroyForcibly()`.
- Na UI Swing ninguém chama `stop()`: o servidor termina por EOF no stdin quando a JVM da UI sai. A GUI RCP deste release não sobe o servidor (T206, DS-08; a parada na saída que o T221 pôs para a part do grafo saiu com ela).
- No processamento só rodam filhos de vida curta (import + post-import, no `GraphTask.finish()`); o servidor Bolt só sobe em `-remove` (`Manager.removeEvidence`: `start` → delete → `stop`).
- `GraphPostImport`: cada statement em transação própria, com catch-and-continue (o Neo4j 5 proíbe misturar schema e dados na mesma transação); o agrupamento de contatos (`TELEFONE`, `EMAIL`, `FACEBOOK` → nós `CONTACT_GROUP`) tem try/catch por label.

## 8. ⚠️ Cuidados

| Item | Risco |
|---|---|
| Classpath | Nunca adicione `iped-graph-server` (ou `org.neo4j:neo4j`) como dependência jar do `iped-engine`/`iped-app`: o antlr 4.13.x cai no `lib/` plano e quebra o `libfqlite` (antlr 4.9.2). Mantenha a exclusão `*:*` e o `excludeTypes=zip` no `iped-app`. |
| Literais duplicados | `iped.engine.graph.server.GraphServer`/`GraphPostImport`, `org.neo4j.cli.AdminTool`, `BOLT_PORT=`, `GRAPH_SERVER_READY` e `STOP` estão repetidos como strings em `GraphServiceImpl`/`GraphGenerator`/`GraphImportRunner`. Renomear de um lado só quebra em runtime, não na compilação. |
| stdout do `GraphServer` | É canal de protocolo: nada fora do handshake pode começar com `BOLT_PORT=` ou ser a linha `GRAPH_SERVER_READY`. |
| Segurança | Bolt **sem autenticação**, preso a `127.0.0.1`. Não mude o `listen_address` sem ligar `auth_enabled`. |
| Porta | `findFreePort()` fecha o `ServerSocket` antes do bind do Neo4j: há uma pequena janela de corrida. |
| Versões | `neo4j` (aqui), `neo4j-graphdb-api` e `neo4j-java-driver` (engine) estão fixos em 5.26.0: atualize juntos e revalide as flags do CLI no `GraphImportRunner` e as queries Cypher (inclusive os `post-generation-statements` do `GraphConfig.json`, que precisam ser Cypher 5). |
| Logging | O parent força log4j 2.26.1 (desde o merge do upstream de 2026-11-29; antes 2.17.1) no zip, mas jars de logging que só o Neo4j traz ficam na versão dele — confira o conteúdo do zip ao mexer em logging. |
| Nomes parecidos | `lib/neo4j/` (jars, classpath) ≠ `<caso>/iped/neo4j/` (home do banco: `csv/` + `data/`). |
| Estatísticas de uso do Neo4j (2026-12-14; desligadas em 2026-12-19) | Desligadas desde a T247 da 004 (aprovada pelo usuário em 2026-12-14 como exceção ao FR-028 e ao alcance da DS-08; feita na integração da onda 5, como o upstream no PR #3036): `GraphDatabaseSettings.udc_enabled` (`dbms.usage_report.enabled`, `true` por padrão) em `false` nos builders do `GraphServer` e do `GraphPostImport` — os métodos `configure`, que recebem a interface `Neo4jDatabaseManagementServiceBuilder` (a classe `DatabaseManagementServiceBuilder` é final) — e o `org.neo4j:neo4j-udc` excluído do `org.neo4j:neo4j` no `pom.xml`, então o `lib/neo4j/` do release fica sem o `neo4j-udc-5.26.0.jar`. Antes, a extensão dele se registrava pelo `META-INF/services/org.neo4j.kernel.extension.ExtensionFactory` e mandava por POST a `https://udc.neo4j.com/server`, 10 minutos depois da subida do DBMS e depois uma vez por dia, a versão, a edição, o empacotamento, o número de processadores, a memória total, o heap, o tamanho do cluster, um id da instalação (o id externo do store do banco `system`), um contador de envios e, somados sobre todos os bancos (o do grafo do caso inclusive), as estimativas de nós, relações e rótulos e o tamanho do store, e o número de bancos de usuário (`UserDataCollector.ping` e `getDatabaseEntityCount`, lidos com `javap` em 2026-12-14), e o `debug.log` do banco (`<home>/logs/debug.log`) registrava `Anonymous Usage Data is being sent to Neo4j` a cada subida do coletor. A setting é declarada no `neo4j-configuration`, e não no jar excluído: segue válida sem ele. O `UsageReportsOffTest` confere os dois builders e o class path; numa atualização do Neo4j, confira que o coletor (o `neo4j-udc` ou o que o substituir) segue fora do zip e a setting segue desligada. |

## 9. Checklist de PR

- [ ] Mudou args ou protocolo do `GraphServer`/`GraphPostImport`? Atualize as strings em `GraphServiceImpl`/`GraphGenerator` no mesmo PR.
- [ ] Bump do Neo4j feito nos dois POMs (`iped-graph-server` + `iped-engine`), com CLI de import e Cypher revalidados.
- [ ] Mudou o builder do `GraphServer`/`GraphPostImport` ou a versão do Neo4j? O `dbms.usage_report.enabled` segue em `false` nos dois `configure` e o `neo4j-udc` segue excluído (o `UsageReportsOffTest` confere; no release, o `lib/neo4j/` sem jar `neo4j-udc`) — T247 da 004.
- [ ] O `lib/` do release continua sem `antlr4-runtime` 4.13.x nem `neo4j-cypher*`; o `lib/neo4j/` contém o jar deste módulo.
- [ ] Testado ponta a ponta: processar um caso com `enableGraphGeneration = true` e abrir a aba de grafo da UI Swing (a GUI RCP deste release não tem grafo, DS-08).
- [ ] Docs atualizadas: este arquivo, [iped-engine/CLAUDE.md §23](../iped-engine/CLAUDE.md) e [iped-app/CLAUDE.md](../iped-app/CLAUDE.md) (empacotamento).
