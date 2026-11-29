# Contract — Serviço e editor de perfis

**Feature**: `005-case-creation-wizard` | Status: design (Phase 1)
**Serviço**: `iped.rcp.core.profiles.ProfileService` (headless, DS)
**UI**: `iped.rcp.casecreation.profiles.ProfileManagerDialog` / `ProfileEditorDialog`

Define a descoberta, leitura (modelo de config base+override), criação, edição e
gravação de perfis. Implementa o "editor completo" (Q2) via grid dirigido por arquivos
(R4) e a regra de storage/resolução (R3).

## Operações do `ProfileService`

| Operação | Entrada | Saída | Regras |
|---|---|---|---|
| `listProfiles()` | — | `List<ProfileDescriptor>` | varre `profiles/`; marca `BUILT_IN` os 5 embarcados |
| `loadModel(name)` | nome | `ProfileConfigModel` | merge: config canônico (base) ← overrides do perfil |
| `createProfile(name, basedOn?)` | nome único + base? | `ProfileDescriptor` (`USER`) | rejeita nome em colisão/ inválido (FR-019) |
| `saveModel(name, model)` | nome `USER` + modelo | — | grava **só** opções `overridden` no `profiles/<name>/`; recusa `BUILT_IN` |
| `saveModelAs(name, basedOn, model)` | nome `USER` novo + perfil de origem + modelo | `ProfileDescriptor` (`USER`) | "Salvar como": copia **todos** os arquivos de `basedOn` e então grava o modelo como `saveModel`; rejeita nome inválido, `BUILT_IN` ou já existente (arquivo ou pasta, FR-019); se falhar, remove o perfil novo |
| `deleteProfile(name)` | nome `USER` | — | recusa `BUILT_IN` |

## Modelo de configuração (R4)

- **Fonte das opções**: arquivos `key=value` do release —
  `IPEDConfig.txt`, `LocalConfig.txt`, `conf/*.txt|.properties`. Cada arquivo → um
  `ConfigFileGroup`; cada chave → `ConfigOption` (ver [data-model.md](../data-model.md)).
- **Descrição** de cada opção = bloco de comentários `#` que a precede no arquivo base.
- **Valor efetivo** = base sobrescrito pelo override do perfil em edição; `overridden`
  marca as chaves redefinidas pelo perfil.
- **Formatos não-`key=value`** (`conf/*.xml`, `conf/*.json`): expostos numa seção
  "arquivos avançados" com edição de texto (cópia para o perfil ao salvar) — cobertura
  "completa" sem parser visual por formato.

## Gravação (round-trip)

- `saveModel` escreve em `profiles/<name>/IPEDConfig.txt` (e/ou `conf/<arquivo>`)
  **apenas** as chaves com `overridden=true` — mantém perfis enxutos (ex.: `forensic`
  só redefine 4 flags, ver
  [profiles/forensic/IPEDConfig.txt](../../../iped-app/resources/config/profiles/forensic/IPEDConfig.txt)).
- Charset **UTF-8** via o mecanismo `UTF8Properties` do engine (Princípio IV).
- **Perfis embarcados são templates somente leitura** (FR-018): editar um `BUILT_IN`
  exige "Salvar como" novo `USER`; o serviço **recusa** `saveModel`/`deleteProfile`
  sobre `BUILT_IN`.
- **"Salvar como" = clonar + gravar** (`saveModelAs`, FR-015): o perfil novo começa como
  cópia de **todos** os arquivos do embarcado, inclusive os que o modelo não cobre —
  listas sem `chave=valor` (`conf/CategoriesToExpand.txt` do forensic/pedo,
  `conf/CategoriesToExport.txt` do blind) e overrides sem arquivo base — e só então
  recebe as edições. Sem isso a cópia cairia nas listas da raiz (ex.: o `blind-copy` não
  exportaria nada). Uma falha no meio remove o perfil novo. As cópias (Clone e "Salvar
  como") ficam graváveis pelo dono mesmo quando o embarcado é protegido com arquivos
  somente leitura (o `Files.copy` herdaria o atributo e as edições não seriam gravadas).

## Storage e resolução (R3, T032)

- Perfis de usuário em **`<install>/profiles/<name>/`** — onde `Main.java:174-179`
  resolve `-profile <name>` **sem mudança no engine**. Não há segundo local: o plano-B
  `~/.iped/profiles/` foi descartado (T032, Complexity Tracking do [plan.md](../plan.md)).
- `<install>` = `ProcessingLaunchService.lookUpInstall()`, nesta ordem:
  `-Diped.install.dir` (dev/teste; autoritativo — pasta inexistente não cai em
  fallback) → `osgi.install.area` (produto em `<install>/ui/`) →
  `~/.iped/ipedRoot.txt` (raiz gravada pelo engine a cada processamento; aceita só se
  for absoluta, contiver `iped.jar` **e** `profiles/` e for da **mesma versão do engine**
  desta janela, com um Java embarcado da mesma feature release — ver
  [processing-launch.contract.md](processing-launch.contract.md)). O último passo é o que
  permite à UI copiada para um caso (`<caso>/iped/ui`, aberta pelo `IPED-SearchApp`) achar
  uma instalação. Sem instalação utilizável, **New Case** e **Manage Profiles** mostram
  uma mensagem localizada ("nenhuma instalação do IPED encontrada", nomeando a instalação
  registrada rejeitada e a versão dela) em vez de um gerenciador vazio ou de um wizard
  sem saída; os itens do menu continuam habilitados.
- Os handlers resolvem a instalação **fora da UI thread**, uma vez por sessão do
  gerenciador/wizard (thread de trabalho + `ProgressMonitorDialog` cancelável, visível só
  após ~0,5 s), e usam essa mesma pasta `profiles/` para listar, editar e lançar.
- **Nunca** resolver a instalação nem `profiles/` para um caso, e **nunca** gravar em
  `<caso>/iped` (004 FR-004): casos não têm `iped.jar` nem `profiles/`.
- **`profiles/` somente leitura**: `ProfileService.isWritable(profilesDir)` exige que a
  primeira pasta existente do caminho aceite um arquivo novo (mesmo teste do
  `CaseSessionService` para mídia read-only). Se falhar, o `ProfileManagerDialog` avisa
  nomeando a pasta e desabilita New/Clone/Delete; Edit abre o `ProfileEditorDialog` só
  para consulta (Save/Save As desabilitados, com aviso). Perfis embarcados e existentes
  seguem selecionáveis no wizard. Os erros de E/S restantes mostram a causa.

## Invariantes

- Um perfil de usuário recém-criado/salvo aparece imediatamente em `listProfiles()` e,
  portanto, no wizard (FR-017).
- Um caso processado com um perfil de usuário é **equivalente** ao processado pela CLI
  com `-profile <name>` (FR-013) — o serviço grava exatamente os arquivos que o engine
  lê.
- O serviço é **toolkit-free** (DS) e coberto por testes headless (merge, round-trip,
  isolamento dos embarcados, colisão de nome, cópia completa do "Salvar como") — R8.
