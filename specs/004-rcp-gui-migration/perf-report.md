# Relatório de desempenho — feature 004 (GUI Eclipse RCP)

Este relatório reúne as medições da 004. As medições do gate de desempenho — SC-002, SC-003,
SC-004, a leitura concorrente do FR-030 e a imutabilidade da evidência do FR-004 — são do
**T056**, que completa este arquivo nos casos das decisões A1 e T057, do usuário, de
2026-12-22 — a cópia descartável do caso criado em 2026-12-12 pelo File ▸ New Case do
`rel-4`, no SC-003, e a do caso de referência, nas demais — e no mesmo hardware da UI
Swing ([tasks.md](tasks.md), linha T056). Antes dele, entram aqui as medições que outras
tarefas registram, cada uma na sua seção.

## T144 — tamanho do `ui/plugins` antes e depois da poda do wrapper `iped.rcp.libs`

Tarefa T144 (achado C2; FR-031; decisões do usuário de 2026-12-08: PRJ-2 (a), INT-9 (a),
DS-02 (a) e DS-08). O `iped.rcp.libs` passou a depender de `iped-engine`, `iped-geo` e
`iped-bfac` no lugar do jar `classes` do `iped-app`, e as `<exclusions>` do `pom.xml` dele tiram
os jars que só a UI Swing legada, o NOA ou o processamento usam. A conferência automática é o
`WrapperPruneProductTest`, e a dos jars do grafo é o `RcpGraphFreeProductTest`
([iped-rcp/CLAUDE.md](../../iped-rcp/CLAUDE.md), §4 e §12).

**Como foi medido** (2026-12-20, onda 6, lane B, passo 4): soma do tamanho de todos os arquivos
de cada pasta, em bytes (Python, `os.walk`/`os.path.getsize`), no Windows.

- **Antes**: o `ui/plugins` do release `rel-5` (build `-P rcp` da raiz no `w5/main` em
  `86564c44a`, o release dos testes de UI da onda 6).
- **Depois**: a pasta `plugins` do produto win32 que o reactor materializa
  (`iped-rcp/products/iped.rcp.product/target/products/iped.rcp.product/win32/win32/x86_64/plugins`),
  no `w6/main` com a poda (`817db7727`). É a pasta que a build raiz copia para a `ui/` do release.
  Os produtos Linux e macOS têm o mesmo wrapper (323 jars aninhados).

| Pasta | Antes (`rel-5`) | Depois (T144) | Diferença |
|---|---|---|---|
| `ui/plugins` | 451.732.748 bytes (430,8 MiB), 615 arquivos, 98 entradas | 255.801.989 bytes (244,0 MiB), 585 arquivos, 98 entradas | −195.930.759 bytes (−43,4%) |
| `ui/plugins/iped.rcp.libs_4.4.0.SNAPSHOT/` | 418.877.420 bytes (399,5 MiB), 356 arquivos, 353 jars aninhados | 222.843.913 bytes (212,5 MiB), 326 arquivos, 323 jars aninhados | −196.033.507 bytes (−46,8%) |
| os outros bundles do `ui/plugins` | 32.855.328 bytes | 32.958.076 bytes | +102.748 bytes (os passos anteriores da onda 6) |
| a `ui/` inteira | 455.852.706 bytes (434,7 MiB), 655 arquivos | 257.176.915 bytes (245,3 MiB), 623 arquivos | −198.675.791 bytes |

O que saiu do wrapper (34 arquivos, 196.579.112 bytes; entraram 4, 554.709 bytes):

| Jars | Arquivos | Bytes |
|---|---|---|
| zip do servidor do Neo4j (`iped-graph-server-4.4.0-SNAPSHOT-neo4j.zip`, com o `iped-app:classes`) | 1 | 121.569.545 |
| FFmpeg do JavaCPP com os nativos Windows e Linux, e o JavaCPP | 4 | 58.189.755 |
| cliente Bolt do Neo4j (`neo4j-java-driver`), os 8 jars do Netty, o Reactor e o Reactive Streams | 11 | 5.295.387 |
| DockingFrames (`common` e `core`) | 2 | 3.328.289 |
| jar `classes` do `iped-app` | 1 | 2.131.890 |
| SWT 4.527 do NOA (`org.eclipse:swt`) | 1 | 1.948.978 |
| JFreeChart e `jfreechartextensions` (com o `iped-app:classes`) | 2 | 1.632.072 |
| viewer do IcePDF (`icepdf-viewer`) | 1 | 1.237.673 |
| JUnit 4.10 e Hamcrest 1.1 (o `json-simple` os declara em compile) | 2 | 329.803 |
| jcalendar (com o `iped-app:classes`) | 1 | 165.052 |
| Kharon (com o `iped-app:classes`) | 1 | 117.607 |
| DeltaHex Swing (`deltahex-swing`, `deltahex-highlight-swing`) | 2 | 67.140 |
| `officebean` do NOA | 1 | 34.265 |
| versões trocadas: `RoaringBitmap` e `shims` 0.9.39, `error_prone_annotations` 2.52.0, `jcommander` 1.72 | 4 | 531.656 |

As quatro versões novas — `RoaringBitmap` e `shims` 0.9.45 e `error_prone_annotations` 2.38.0,
as mesmas do `lib/` do release, e `jcommander` 1.82, o do zxing `javase` — vêm de o `iped-geo` e
o `iped-bfac` estarem agora um nível acima na árvore de dependências do wrapper.

**Integração (`rel-6`, 2026-12-22)**: o `ui/plugins` do release `rel-6` (build `-P rcp` da raiz no
`w6/main` em `7ed8eca3d`), medido da mesma forma, contra o do `rel-5`:

| Pasta | Antes (`rel-5`) | `rel-6` | Diferença |
|---|---|---|---|
| `ui/plugins` | 451.732.748 bytes (430,8 MiB), 615 arquivos, 98 entradas | 255.924.222 bytes (244,1 MiB), 585 arquivos, 98 entradas | −195.808.526 bytes (−43,3%) |
| `ui/plugins/iped.rcp.libs_4.4.0.SNAPSHOT/` | 418.877.420 bytes (399,5 MiB), 356 arquivos, 353 jars aninhados | 222.844.174 bytes (212,5 MiB), 326 arquivos, 323 jars aninhados | −196.033.246 bytes (−46,8%) |
| os outros bundles do `ui/plugins` | 32.855.328 bytes | 33.080.048 bytes | +224.720 bytes (os passos da onda 6 e a integração dela) |
| a `ui/` inteira | 455.852.706 bytes (434,7 MiB), 655 arquivos | 260.043.797 bytes (248,0 MiB), 625 arquivos | −195.808.909 bytes (−43,0%) |
| o release inteiro | 1.863.167.149 bytes (1.776,9 MiB), 3.717 arquivos | 1.667.317.398 bytes (1.590,1 MiB), 3.679 arquivos | −195.849.751 bytes (−10,5%) |

O `ui/plugins` do `rel-6` tem os mesmos arquivos e tamanhos da pasta do produto win32 que o
reactor materializou no mesmo build; os dois arquivos a mais da `ui/` são os jars da janela de
progresso (`ui/progress`). Oito dos arquivos que só o `rel-5` tem são `.pyc` que os processamentos
dele gravaram depois da cópia.

O `Bundle-ClassPath` do `ui/plugins/iped.rcp.libs_4.4.0.SNAPSHOT/META-INF/MANIFEST.MF` do `rel-6`
tem a raiz do bundle e os 323 jars: nenhum dos 34 arquivos que saíram e nenhum
`iped-app-*-classes.jar`. Desses jars, 322 são iguais, byte a byte, aos do `lib/` do release; o
outro é o `jcommander` 1.82, que o `lib/` não tem. A ordem mudou: 210 dos 319 jars comuns aos dois
releases estão noutra posição do class path. Nenhuma classe nem recurso que esteja em mais de um
jar passou a vir com outro conteúdo, fora os das quatro trocas de versão acima.
