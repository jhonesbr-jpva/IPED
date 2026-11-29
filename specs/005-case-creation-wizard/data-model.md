# Data Model — Criação e Abertura de Casos na GUI RCP

**Feature**: `005-case-creation-wizard` | **Date**: 2026-06-16
**Input**: [spec.md](spec.md) · [research.md](research.md)

Entidades da camada de criação/abertura de casos e gestão de perfis. Todas vivem na
**UI/serviços headless** (`iped.rcp.core` + `iped.rcp.casecreation`); **nenhuma** é
persistida no caso forense nem altera o schema do índice (Princípio I/IV). Tipos
descritos em nível conceitual — assinaturas exatas no `contracts/`.

---

## 1. `NewCaseRequest`

Captura imutável das escolhas do wizard; entrada do `ProcessingLaunchService`.

| Campo | Tipo | Origem (CmdLineArgs) | Regras |
|---|---|---|---|
| `dataSources` | lista de `DataSourceEntry` | `-d` (repetível) | ≥ 1; cada caminho deve existir e ser legível (ou physical drive) |
| `outputDir` | caminho | `-o` | gravável; não pode ser igual nem subpasta de uma fonte (espelha `CmdLineArgsImpl:491`) |
| `profileName` | string | `-profile` | deve existir em `profiles/` (embarcado ou de usuário) |
| `mode` | enum `NEW \| APPEND \| CONTINUE \| RESTART` | `--append`/`--continue`/`--restart` | `APPEND/CONTINUE/RESTART` exigem caso existente em `outputDir/iped` |
| `timezone` | string? | `-tz` | opcional; default = TZ do sistema |
| `keywordsFile` | caminho? | `-l` | opcional; arquivo existente |
| `commonOptions` | `CommonOptions` | ver abaixo | tier B (Q4) |
| `advancedOptions` | `AdvancedOptions` | ver abaixo | tier C; campos tipados da etapa "avançado" |
| `advancedParams` | mapa `chave→valor` | `-X` + flags raras | tier C; passthrough literal |

A partição autoritativa de **todos** os parâmetros de criação do `CmdLineArgsImpl` em
tiers A (campos core acima), B, C e D (fora de escopo) vive em
[contracts/new-case-wizard.contract.md](contracts/new-case-wizard.contract.md) §"Cobertura
de opções de criação" — fonte da verdade para SC-002.

**`DataSourceEntry`**: `{ path, displayName? (-dname), password? (-p) }`. Nomes de
evidência devem ser únicos (espelha `checkDuplicateDataSources`).

**`CommonOptions`** (tier B — toggles da página *Common options*): `addOwner`
(`--addowner`), `portable` (`--portable`), `noPstAttachs` (`--nopstattachs`),
`noLinkedItems` (`--nolinkeditems`), `downloadInternetData` (`--downloadInternetData`).

**`AdvancedOptions`** (tier C — campos tipados da página *Advanced*): `blocksize`
(`-b`), `ocrSubset` (`-ocr`), `noContent` (`-nocontent`), `logFile` (`-log`),
`noLogFile` (`--nologfile`), `splashMessage` (`-splash`). Demais flags raras vão por
`advancedParams`. Parâmetros **fora de escopo** (`-remove`, `--yara-only`, `--nogui`,
`-asap`, `--help`) **não** ganham controle (tier D do contrato).

**Transições**: `NewCaseRequest` é construído incrementalmente pelas páginas do wizard
e **congelado** ao "Concluir"; cancelar descarta-o sem efeito (FR-012).

## 2. `ProcessingJobHandle`

Representa um processamento disparado pela UI (subprocesso `Bootstrap`).

| Campo | Tipo | Notas |
|---|---|---|
| `process` | handle do SO | subprocesso `Bootstrap`/`iped.jar` (R1) |
| `outputCaseDir` | caminho | `outputDir/iped` (alvo do near-live) |
| `state` | enum `STARTING \| RUNNING \| SUCCEEDED \| FAILED \| CANCELED` | derivado do exit code + sinais |
| `commandLine` | lista de string | auditável/logável (sem segredos em claro) |
| `installRoot` | caminho | instalação de onde o job foi lançado (a mesma que o wizard listou e mostrou, T032); é onde o log do run é procurado |

**Ciclo**: `STARTING → RUNNING → (SUCCEEDED \| FAILED \| CANCELED)`. A janela de
progresso SWT (módulo `iped.rcp.progress` da 004) é a superfície de acompanhamento; o
`ProcessingJobHandle` é o vínculo da UI RCP para oferecer o near-live (R7) e refletir o
resultado. A UI **não** comanda o pipeline — apenas observa o processo (`processTree()`
lista o `Bootstrap` e seus descendentes ainda vivos, para esperar que nenhum segure a
pasta do caso).

## 3. `ProfileDescriptor`

Um perfil selecionável/editável.

| Campo | Tipo | Regras |
|---|---|---|
| `name` | string | único entre todos os perfis; caracteres válidos de pasta (FR-019) |
| `kind` | enum `BUILT_IN \| USER` | `BUILT_IN` = somente leitura (forensic, pedo, triage, fastmode, blind) |
| `dir` | caminho | `profiles/<name>/` (R3) |
| `basedOn` | string? | perfil de origem ao clonar (proveniência; informativo) |

**Regras de identidade/ciclo**:
- Criar perfil → `kind=USER`, nome único; clona de um `ProfileDescriptor` base ou parte
  do default (FR-014/FR-015).
- Editar `BUILT_IN` → bloqueado; oferece "Salvar como" novo `USER` (FR-018): uma cópia
  de **todos** os arquivos do embarcado (inclusive listas como
  `conf/CategoriesToExpand.txt`, que o `ProfileConfigModel` não cobre) com as edições
  aplicadas — o mesmo resultado de clonar e editar o clone (FR-015).
- Excluir → permitido só para `USER`.
- Recém-criado/editado aparece imediatamente na lista do wizard (FR-017) —
  `ProfileService` reescaneia `profiles/`.

## 4. `ProfileConfigModel` + `ConfigOption`

Modelo dirigido pelos arquivos de config (R4) que o editor "completo" renderiza.

**`ProfileConfigModel`** = lista ordenada de `ConfigFileGroup`, um por arquivo de config
relevante (`IPEDConfig.txt`, `LocalConfig.txt`, `conf/*.txt|.properties`), mais uma
coleção `advancedFiles` (formatos `.xml`/`.json`).

**`ConfigFileGroup`**: `{ fileName, options: List<ConfigOption> }`.

**`ConfigOption`**:

| Campo | Tipo | Origem |
|---|---|---|
| `key` | string | chave `key=value` no arquivo base |
| `effectiveValue` | string | base sobrescrito pelo override do perfil em edição |
| `baseValue` | string | valor no config canônico do release |
| `overridden` | bool | true se o perfil em edição redefine a chave |
| `description` | string | comentários `#` que precedem a chave no arquivo (em inglês) |
| `type` | enum `BOOLEAN \| INT \| TEXT \| ENUM` (inferido) | heurística do valor/descrição (ex.: `true/false` → BOOLEAN) |

**Regras**:
- **Leitura**: `effectiveValue` = merge (base → override do perfil). Embarcado nunca é
  alterado; o override pertence ao perfil de usuário.
- **Gravação**: grava no `profiles/<name>/<arquivo>` **apenas** as `ConfigOption` com
  `overridden=true` (mantém perfis enxutos como os embarcados — ex.: forensic só
  sobrescreve 4 flags). Charset UTF-8 via o mecanismo `UTF8Properties` (Princípio IV).
- **Validação** (`ProfileValidation`): tipos coerentes; chaves desconhecidas avisadas;
  não corrompe arquivos base.

## 5. `RecentCasesStore`

Lista de casos abertos recentemente (FR-002 SHOULD / US2).

| Campo | Tipo | Notas |
|---|---|---|
| `entries` | lista de `{ path, lastOpened, multicase? }` | ordenada por `lastOpened` desc; cap (ex.: 10) |
| localização | `~/.iped/recent-cases.*` | **fora** do caso (imutável); área de usuário da 004 |

**Regras**: ao abrir um caso (Open/New/near-live), insere/atualiza a entrada; caminhos
inexistentes são podados na exibição.
- **Reabrir uma entrada** valida o destino **antes** de fechar o caso aberto
  (`ICaseSessionManager.resolveCaseFolders`, a mesma resolução do `open`, sem abrir nada):
  caminho inexistente ou que não contém caso **não** fecha o caso aberto.
  - Caminho inexistente (unidade desconectada, compartilhamento offline): mensagem
    "indisponível"; a entrada **fica**.
  - Caminho que existe mas não contém caso: a mensagem explica e pergunta se a entrada deve
    ser removida (**Remover**/**Manter**, padrão Manter). Só sai da lista se o usuário
    confirmar: o ponto de montagem de um disco desmontado é uma pasta vazia e parece igual.
  - As mensagens de erro de Open Case e Recent Cases são localizadas por tipo de falha
    (`CaseOpenException.Reason`); a mensagem técnica (inglês) vai para o log.
  - Imagem de evidência ausente (ex.: unidade da evidência desconectada) é
    `EVIDENCE_NOT_FOUND`, tanto quando o construtor do `IPEDSource` não consegue
    localizar nem relocalizar a imagem (falha em inglês, "Image not found: <caminho>";
    o caminho da imagem vira o `getPath()` da exceção e a mensagem usa o rótulo
    localizado `IPEDSource.ImageNotFound` do engine + o caminho) quanto na checagem
    `checkImagePaths` após o carregamento (mensagem do engine já localizada). Vale para
    caso único e para cada caso de um multicaso.
- **Clear Recent Cases** aparece sempre que a lista guardada tem entradas, mesmo que todas
  estejam ocultas (caminhos inexistentes). Sem entrada visível, o placeholder distingue
  lista vazia de lista sem caso disponível no momento.
- **Versão de formato**: um arquivo de versão **mais nova** que a deste build (gravado por
  uma UI mais nova) é lido como lista vazia e **nunca** é sobrescrito — nem por inserção,
  remoção ou "Clear" — e é logado uma vez. Cada caso carrega a UI com que foi processado
  (`<caso>/iped/ui`, aberta pelo `IPED-SearchApp`), então UIs antigas e novas compartilham
  `~/.iped`. Arquivo corrompido ou de versão mais antiga é lido como vazio e reparado na
  próxima gravação (o anterior fica em `recent-cases.json.bak`); arquivo ilegível
  (bloqueado) nunca é sobrescrito.
- **Concorrência**: gravação atômica (arquivo temporário único + rename). Duas instâncias
  da UI não se coordenam — a última gravação vence e pode descartar uma entrada gravada
  no mesmo instante pela outra —, mas o arquivo nunca fica corrompido.

---

## Relações

```text
NewCaseWizard ──monta──▶ NewCaseRequest ──entra──▶ ProcessingLaunchService
                                   │                        │
                          referencia ProfileDescriptor      └─cria─▶ ProcessingJobHandle ──near-live──▶ CaseSessionService (004)
                                   ▲
ProfileManager/Editor ──CRUD──▶ ProfileService ──lê/grava──▶ ProfileConfigModel (arquivos em profiles/<name>/)
Open Case / Recent ──────────▶ ICaseSessionManager (004) ◀──registra── RecentCasesStore
```

## Fronteiras (o que NÃO é modelado aqui)

- **Schema do índice / formato do caso** — inalterado (Princípio I/IV); criação produz
  um caso idêntico ao do CLI (FR-013).
- **Formato dos perfis** — é o formato de config existente (`Configurable`/arquivos);
  esta feature **consome**, não redefine.
- **Eventos/serviços de análise** (seleção, resultados, bookmarks) — são da 004
  (`iped.rcp.api`/`iped.rcp.core`); criação de caso não os altera.
