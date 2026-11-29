# Contract — Lançamento do processamento pela UI RCP

**Feature**: `005-case-creation-wizard` | Status: design (Phase 1)
**Serviço**: `iped.rcp.core.processing.ProcessingLaunchService` (headless, DS)

Define como a UI RCP (processo Equinox) dispara o processamento **out-of-process**,
reusando o `Bootstrap`/`iped.jar` existente (R1) sem tocar o engine.

## Operações

| Operação | Entrada | Saída | Erros |
|---|---|---|---|
| `lookUpInstall()` | — | `InstallLookup` (raiz + versão do engine, ou a instalação registrada rejeitada e o motivo) | — (lê o disco: **nunca** na UI thread) |
| `launch(NewCaseRequest, installRoot)` | request congelado + a raiz resolvida pelo wizard | `ProcessingJobHandle` | `LaunchException` (sem `iped.jar`, output inválido) |
| `launch(NewCaseRequest)` | request congelado | `ProcessingJobHandle` | idem, resolvendo a instalação na hora (`lookUpInstall()`) |
| `cancel(handle)` | handle | — | encerra o subprocesso (best-effort) |

## Resolução do executável

1. **Java**: a JRE embarcada do release (`<root>/jre/bin/java` no Windows) ou o
   `java.home` do sistema (Linux) — mesma lógica que o `Bootstrap` já aplica; a UI
   prefere reexecutar **`iped.jar` via `Bootstrap`** (não reimplementa classpath).
2. **iped.jar**: `<root>/iped.jar` (entry `iped.app.bootstrap.Bootstrap`). `<root>` é a
   raiz da instalação, resolvida nesta ordem (`lookUpInstall`/`resolveInstallRoot`):
   `-Diped.install.dir` (dev/teste; autoritativo: pasta inexistente resolve para nada, sem
   fallback e sem checagem de compatibilidade; caminho relativo vira absoluto) →
   `osgi.install.area` (o produto fica em `<root>/ui/`: vale o pai ou a própria área, a
   que tiver `iped.jar`) → `~/.iped/ipedRoot.txt`, a raiz que o engine grava a cada
   processamento (T032: é assim que a UI copiada para um caso, `<caso>/iped/ui`, acha uma
   instalação). **Nunca** resolve para um caso (casos não têm `iped.jar`).
   - A raiz registrada só é aceita se for absoluta, contiver `iped.jar` e `profiles/` **e**
     esta janela puder lançar processamento a partir dela: qualquer processamento de
     qualquer instalação regrava o arquivo, e o comando abaixo é específico deste engine.
     Exige-se a **mesma versão do engine** (`lib/iped-engine-<versão>.jar` × `Version`,
     sem diferenciar maiúsculas; versão ilegível = rejeitada) e, se a instalação embarca
     um Java (`<root>/jre`, que o lançamento usa), a **mesma feature release do Java desta
     janela** (`jre/release`, `JAVA_VERSION`): o `-Djava.security.manager=allow` aborta a
     JVM no Java 11 de releases upstream (inclusive um `4.4.0-snapshot` upstream) e a
     partir do Java 24.
   - Sem instalação utilizável, o `LaunchException` descreve o que foi verificado (e a
     instalação registrada rejeitada, com a versão), e os handlers de New Case/Manage
     Profiles nem abrem o wizard/gerenciador: mensagem "nenhuma instalação do IPED
     encontrada", que nomeia a instalação rejeitada e a versão dela.
   - A UI resolve a instalação **uma vez por sessão** do wizard ou do gerenciador, **fora
     da UI thread** (a raiz registrada pode estar num compartilhamento de rede
     inacessível): o handler roda `lookUpInstall()` numa thread de trabalho atrás de um
     `ProgressMonitorDialog` cancelável que só aparece se a busca passar de ~0,5 s. O
     wizard lista os perfis, mostra a instalação no resumo e lança
     (`launch(request, installRoot)`, numa runnable forked do wizard) **essa** raiz, mesmo
     que outro processamento regrave o `ipedRoot.txt` no meio.
   - Teste/dev: `-Diped.rcp.ipedroot.file=<arquivo>` troca o arquivo lido no lugar do
     `~/.iped/ipedRoot.txt` (só a leitura da UI; o engine segue gravando o real).
3. Comando = `[ java, -Djava.security.manager=allow, -jar, <root>/iped.jar, <args do new-case-wizard.contract> ]`.
   O `-Djava.security.manager=allow` é **obrigatório no Java 21+** (o engine instala um
   `SecurityManager` em `Configuration.loadConfigurables`; `System.setSecurityManager`
   lança `UnsupportedOperationException` sem ele). É o que o `iped.bat`/`iped.exe` passam
   ao JVM do `Bootstrap` (que o repassa ao JVM filho via `getCurrentJVMArgs`); como a UI
   **bypassa** esses launchers (`java -jar iped.jar`), ela precisa passá-lo. `Bootstrap`
   cuida do resto: `-Xmx`, `--add-opens`/`--add-exports`, plugins, TSK, UNO, splash e da
   descoberta da **janela de progresso SWT** (R-004.R10 — já implementada).

## Ciclo de vida e sinais

- `ProcessingJobHandle.state`: `STARTING → RUNNING → (SUCCEEDED|FAILED|CANCELED)`,
  derivado do **exit code** do subprocesso (0 = sucesso). A janela de progresso SWT é a
  superfície de acompanhamento (FR-010/FR-026); o serviço apenas observa o processo.
- Streams stdout/stderr do filho são redirecionados/registrados (SLF4J) — o `Bootstrap`
  já emite `IpedSubProcessTempFolder:` etc.; a UI não interpreta o protocolo de
  progresso (isso é da janela SWT).
- **Log do run** (`processingLog(handle)`, para apontar o usuário quando o run falha): o
  `-log` explícito; senão o `IPED-*.log` mais novo desde o lançamento em `<root>/log` da
  instalação **do job** (`handle.installRoot()`, não uma nova busca); senão na pasta
  temporária da JVM de processamento, onde o `LogConfiguration` grava quando `<root>/log`
  não é gravável: o `java.io.tmpdir` padrão que o `Bootstrap` repassa. Nesta janela ele
  é o `java.io.basetmpdir` quando um caso já foi aberto (o `LocalConfig` move o
  `java.io.tmpdir` para uma subpasta `iped-temp<n>`), senão o próprio `java.io.tmpdir`.
- **Near-live** (R7): após `STARTING`, a UI pode chamar
  `ICaseSessionManager.openCase(outputDir/iped, nearLive=true)` (caminho da 004); a
  abertura é independente do ciclo do subprocesso.

## Concorrência (FR-024)

- O serviço **recusa** lançar um segundo processamento sobre o **mesmo `outputDir`** se
  já houver um `ProcessingJobHandle` ativo conhecido, com mensagem clara. (Conflitos por
  processos externos continuam protegidos pelos locks do engine, como hoje.)

## Invariantes / não-fazer

- **Não** instanciar `Manager`/engine in-process no Equinox (Princípio V; R1).
- **Não** duplicar a montagem de classpath/JVM do `Bootstrap`.
- **Não** passar `--nogui` no fluxo interativo (a janela de progresso é desejada).
- A UI **não** escreve na evidência nem no caso além do que o engine grava.
