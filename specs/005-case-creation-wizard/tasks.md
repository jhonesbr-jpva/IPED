---

description: "Task list for Criação e Abertura de Casos na GUI RCP"
---

# Tasks: Criação e Abertura de Casos na GUI RCP

**Input**: Design documents from `/specs/005-case-creation-wizard/`

**Prerequisites**: [plan.md](plan.md) (required), [spec.md](spec.md) (user stories),
[research.md](research.md) (R1–R8), [data-model.md](data-model.md),
[contracts/](contracts/)

**Tests**: INCLUDED — research R8 + success criteria SC-003/SC-004 require headless +
SWTBot + equivalence tests. Headless service tests gate the engine-equivalence
invariant (FR-013).

**Organization**: tasks grouped by user story (P1→P3) for independent implementation/
testing. Builds on the feature 004 RCP platform (e4/SWT/Tycho), reusing
`CaseSessionService`/`CommitMonitor` and the `iped.rcp.progress` window.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: can run in parallel (different files, no dependency on incomplete tasks)
- **[Story]**: US1 / US2 / US3 (Setup & Foundational & Polish have no story label)
- Exact file paths included. Repo-relative paths under `iped-rcp/`.

## Path Conventions

- Headless services: `iped-rcp/bundles/iped.rcp.core/src/main/java/iped/rcp/core/`
- New UI bundle: `iped-rcp/bundles/iped.rcp.casecreation/src/main/java/iped/rcp/casecreation/`
- App model/menu/lifecycle: `iped-rcp/bundles/iped.rcp.app/`
- i18n catalogs: `iped-app/resources/localization/*.properties` (6 locales; single source, R-004.R7)
- SWTBot: `iped-rcp/tests/iped.rcp.tests.swtbot/`; parity/headless: `iped-rcp/tests/iped.rcp.tests.parity/`

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: criar e registrar o novo bundle de UI da feature.

- [x] T001 Create the new bundle skeleton `iped-rcp/bundles/iped.rcp.casecreation/` (`META-INF/MANIFEST.MF`, `build.properties`, `pom.xml` packaging `eclipse-plugin`, `plugin.xml`) matching the Tycho conventions of the other `iped.rcp.*` bundles
- [x] T002 Register `iped.rcp.casecreation` in `iped-rcp/features/iped.rcp.feature/feature.xml` and as a reactor module in `iped-rcp/pom.xml` (the `iped-ui.product` is feature-based — `useFeatures="true"` — so it needs no per-bundle edit)
- [x] T003 [P] Declare bundle dependencies in `iped-rcp/bundles/iped.rcp.casecreation/META-INF/MANIFEST.MF` (Require-Bundle/Import-Package: `iped.rcp.core`, `iped.rcp.api`, `org.eclipse.jface`, `org.eclipse.e4.ui.*`, `org.eclipse.swt`) and enable `tycho-ds-plugin` in its `pom.xml` if DS is used

**Checkpoint**: bundle compiles empty and is part of the product.

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: scaffolding compartilhado por todas as user stories — menu "File" e a
capacidade de subir sem caso (a porta de entrada do menu).

**⚠️ CRITICAL**: nenhuma user story fica testável de ponta a ponta antes destas.

- [x] T004 Add the **File** main-menu container (first child of `mainMenu`) with command-service wiring in `iped-rcp/bundles/iped.rcp.app/Application.e4xmi`, per [contracts/case-menu-commands.contract.md](contracts/case-menu-commands.contract.md) (items are added by each story)
- [x] T005 Modify `iped-rcp/bundles/iped.rcp.app/src/main/java/iped/rcp/app/LifeCycle.java` to allow starting **without a case** (empty perspective driven by the File menu) instead of forcing a `DirectoryDialog` at boot (research R6 / Complexity Tracking)
- [x] T006 [P] Add base i18n keys for the File menu (`Menu.File`, separators labels if any) to all 6 `iped-app/resources/localization/iped-app*.properties` bundles

**Checkpoint**: app boots to an empty workbench with an (empty) File menu; ready for stories.

---

## Phase 3: User Story 1 - Criar um caso pelo assistente de Novo Caso (Priority: P1) 🎯 MVP

**Goal**: menu **New Case** → wizard JFace (fontes, saída, perfil, opções) → lança o
`Bootstrap` out-of-process com a janela de progresso da 004 → oferece abrir o caso em
modo quase-ao-vivo. Substitui o lançador `iped.exe` para criação interativa.

**Independent Test**: em release limpo, sem terminal, criar um caso a partir de uma
evidência de referência pelo wizard, acompanhar o progresso e abri-lo; comparar o caso
com um criado pela CLI (mesmo perfil/evidência) — devem ser equivalentes (quickstart V1).

### Headless services & tests for User Story 1

- [x] T007 [P] [US1] Create `NewCaseRequest`, `DataSourceEntry`, `CommonOptions`, `AdvancedOptions`, `ProcessingMode` (NEW/APPEND/CONTINUE/RESTART) in `iped-rcp/bundles/iped.rcp.core/src/main/java/iped/rcp/core/processing/` per [data-model.md](data-model.md) §1
- [x] T008 [P] [US1] Create `ProfileDescriptor` (built-in/user) + `ProfileService.listProfiles()` discovery (scan `profiles/`) in `iped-rcp/bundles/iped.rcp.core/src/main/java/iped/rcp/core/profiles/` (mutating ops come in US3)
- [x] T009 [US1] Implement `BootstrapCommandBuilder` (`NewCaseRequest` → Bootstrap arg list) in `iped-rcp/bundles/iped.rcp.core/src/main/java/iped/rcp/core/processing/BootstrapCommandBuilder.java` per [contracts/new-case-wizard.contract.md](contracts/new-case-wizard.contract.md) (depends on T007)
- [x] T010 [US1] Implement `ProcessingLaunchService` (OSGi DS) + `ProcessingJobHandle` in `iped-rcp/bundles/iped.rcp.core/src/main/java/iped/rcp/core/processing/` — resolve java/`iped.jar`, spawn `Bootstrap` subprocess, lifecycle, FR-024 same-output conflict guard — per [contracts/processing-launch.contract.md](contracts/processing-launch.contract.md) (depends on T009)
- [x] T011 [P] [US1] Headless test: `BootstrapCommandBuilder` arg mapping + FR-008 validations (source exists, output writable/not-subfolder, mode/case rules) in `iped-rcp/tests/iped.rcp.tests.parity/` (covers SC-003)
- [X] T012 [P] [US1] Headless **equivalence** test: case created via `BootstrapCommandBuilder` launch vs direct CLI with same profile/evidence → same item/category/index-field universe (FR-013/SC-004) in `iped-rcp/tests/iped.rcp.tests.parity/` — **DONE 2026-11-29** (`4fd6e9af9` + `42073f996`): `CaseCreationEquivalenceTest` processes a generated deterministic evidence folder twice with the built-in `forensic` profile, once through the wizard launch path (`NewCaseRequest` → `BootstrapCommandBuilder` → `ProcessingLaunchService.prepareProcess`, the exact process the UI starts) and once with the direct CLI command line, then compares both Lucene indexes: document and item counts, index schema, category counts, items keyed by evidence-relative path + hash with every stored value, parent relation, timeline and content terms. Only nondeterministic values are excluded, each with its reason (sequence ids, the random data-source UUID and its globalId, the live last-access time). Opt-in: runs only with `-Diped.install.dir=<release>` (skipped in CI); a timed-out run kills `Bootstrap` before its descendants. Green in the 2026-11-29 final run (142 s)

### UI for User Story 1

- [x] T013 [US1] Implement `NewCaseWizard` + pages (`SourcesPage`, `OutputPage`, `ProfilePage`, `OptionsPage` [common+tz+keywords], `SummaryPage`; full per-source name/password and the tier-C Advanced page are a follow-up refinement — the model/builder already support them) with per-page validation and native file/dir dialogs in `iped-rcp/bundles/iped.rcp.casecreation/src/main/java/iped/rcp/casecreation/wizard/` (FR-004…FR-009; depends on T007, T008)
- [x] T014 [US1] Implement `NewCaseHandler` in `iped-rcp/bundles/iped.rcp.casecreation/src/main/java/iped/rcp/casecreation/handlers/NewCaseHandler.java` and add command `iped.rcp.command.newcase` + menuitem to `iped-rcp/bundles/iped.rcp.app/Application.e4xmi` (depends on T004, T013)
- [X] T015 [US1] On wizard finish: launch via `ProcessingLaunchService` and inform the user; offer the near-live open (FR-011) through the Open Case path (`ICaseSessionManager`) — **DONE 2026-11-29** (`3ae656c21`; review fixes `d86dd0f4a`, `fa201372f`, `00c127012`): after Finish, `NearLiveOpenOffer` asks whether to open the case now. On yes it waits off the UI thread, behind a cancelable `ProgressMonitorDialog` (at most 10 min), until `CaseReadiness` reports the case openable (case skeleton copied, a first index commit, a processing status that lists the unfinished evidence), then opens it through `CaseOpener`, which checks the target before closing the open case (`resolveCaseFolders`) and parents its dialogs to the window shell. Processing that ends first, an index built in the temp folder (`indexTempOnSSD`), cancel and timeout are explained; declining keeps the "processing started" message. The processing log is looked for in the job's own install and, for a read-only install, in the temp folder of the processing JVM. Tests, green in the final run: `NewCaseWizardTest.b_` (SWTBot, T017), `NearLiveProcessingTest` (its opt-in processing leg, plus two headless tests of the work-folder sweep: folders are named `iped-rcp-nearlive-it-<pid>-<n>` and deleted only once that JVM has ended or after a day, so runs in parallel worktrees are safe), `CaseReadinessTest`, `ProcessingJobHandleTest`, `NewCaseNearLiveCatalogTest`
- [x] T016 [P] [US1] Add i18n keys for the wizard pages + New Case menu to `iped-desktop-messages` EN base + pt_BR (FR-023). The de_DE/es_AR/fr_FR/it_IT translations followed in `7875b2189` (T032) and every later wizard key went into all 6 catalogs, so these keys are translated in all 6 locales (no raw keys, SC-007)
- [X] T017 [US1] SWTBot test: full New Case flow + cancel-leaves-no-artifact (FR-012) in `iped-rcp/tests/iped.rcp.tests.swtbot/` (covers quickstart V1/V2; depends on T013–T015) — **DONE 2026-11-29** (`3ae656c21`; review fixes `29774f2c7`, `1ca96eb6a`): `NewCaseWizardTest.a_cancelLeavesNoArtifact` (FR-008/FR-012; runs on every desktop, on a throw-away install when none resolves) and `b_fullFlowOpensTheCaseNearLive` (opt-in `-Diped.install.dir`). Since `29774f2c7`, `b_` requires the case to open in near-live mode while processing runs: a static open after the run ended fails the leg. Since `1ca96eb6a` it also waits for the forked Summary validation and checks that the trees rebuilt by the near-live reload show their roots expanded. Legs `c_`/`d_` belong to T032. The U10 change of the Sources page (a typed source path is checked off the UI thread by `SourcePathCheck`; the page waits at most 200 ms, then shows "checking", applies the late answer and gives up after 60 s; `22b4b0327` + `d55a531bf`) is covered by `NewCaseSourcesTest.anUnreachableShareKeepsTheSourcesPageResponsive` (Windows only, UNC path to TEST-NET-1, ~43 s; assumption-skipped when no installation resolves, which with a blank `-Diped.install.dir` depends on `~/.iped/ipedRoot.txt`, or when the network answers at once). All green in the final run. Caveat: `b_` needs the near-live window of its 3-file evidence (~8–11 s measured) and fails on a machine too slow to open the case inside it

**Checkpoint**: User Story 1 = MVP — criação de caso pela UI funciona ponta a ponta.

---

## Phase 4: User Story 2 - Abrir um caso existente pelo menu (Priority: P2)

**Goal**: menu **Open Case** abre um caso processado (reaproveita `CaseSessionService`);
submenu **Recent Cases** para reabertura rápida.

**Independent Test**: com um caso de referência processado, usar Open Case para abri-lo
(paridade com a abertura da 004) e confirmar que aparece em Recent Cases (quickstart V3).

- [X] T018 [P] [US2] Implement `RecentCasesStore` (`~/.iped/recent-cases.*`, add/update/prune, cap) in `iped-rcp/bundles/iped.rcp.core/src/main/java/iped/rcp/core/processing/RecentCasesStore.java` per [data-model.md](data-model.md) §5 — **DONE 2026-11-29** (`79a8c98e3`; review fixes `6a9cf4e2e`, `9f9377e58`): file `~/.iped/recent-cases.json` (override `-Diped.rcp.recentcases.file`), versioned UTF-8 JSON, newest first, capped at 10, deduplicated by normalized absolute path (case-insensitive on Windows). Missing paths are hidden for display but kept. A corrupt or older-format file reads as empty and is repaired on the next write (copy in `.bak`); a newer-format file reads as empty and is never overwritten (logged once per JVM); a locked file is never overwritten. Writes are atomic (unique temp file, then rename); across processes the last writer wins and the file is never torn. Green in the final run (`RecentCasesStoreTest`, T023)
- [X] T019 [US2] `OpenCaseHandler` (native `DirectoryDialog` → `CaseOpener` → `ICaseSessionManager.open` in a forked `ProgressMonitorDialog` worker) + `OpenRecentHandler` — **DONE 2026-11-29** (`e823e0a5e`; review fixes `d86dd0f4a`, `35b8394ec`): `CaseOpener` resolves the target first (`ICaseSessionManager.resolveCaseFolders`, the resolution of `open()` without opening anything), so a missing path or a folder without a case never closes the open case. Failures are explained in the UI language by `CaseOpenException.Reason` (`CaseOpenMessages`; an evidence image the engine cannot find is `EVIDENCE_NOT_FOUND`), and the technical message goes to the log. A recent entry whose path is missing is reported unavailable and kept; one that exists but holds no case asks Remove/Keep (default Keep). The dialogs are parented to the window shell the handler resolved when clicked. Covered by T023
- [X] T020 [US2] Open Case command + menuitem added to `Application.e4xmi` (+ `RcpMenu.OpenCase` label in `LifeCycle`) and the dynamic **Recent Cases** submenu — **DONE 2026-11-29** (`e823e0a5e`; review fix `d86dd0f4a`): menu `iped.rcp.app.menu.recentcases` holding only an `MDynamicMenuContribution` (`RecentCasesMenu`, `@AboutToShow`), between separators after Open Case; `LAYOUT_VERSION` 6 → 7. Each opening re-reads the store; existence checks run on background threads within a 200 ms budget; a disabled placeholder tells an empty list from a list with no available entry; Clear Recent Cases is offered whenever entries are stored, even when all are hidden. `LifeCycle` drops generated items restored from `workbench.xmi` before the menu renders. Covered by T023
- [X] T021 [US2] Update `RecentCasesStore` on every case open (Open/New/near-live) — wire into the session-open path in `iped-rcp/bundles/iped.rcp.casecreation/` / handlers (depends on T018) — **DONE 2026-11-29** (`e823e0a5e`): `CaseOpener` records every successful open (Open Case, Open Recent, the near-live open after New Case) in its forked worker once the session is READY, keeping what the user chose (case folder, multicase folder or case list); `LifeCycle` records the case given on the command line; near-live reloads never rewrite the list. Asserted by `OpenRecentCasesTest.referenceCaseReopensFromRecentCases` (Open Recent path; Open Case and the near-live open share that `CaseOpener` code); the startup recording has no dedicated assertion
- [X] T022 [P] [US2] Open Case + Recent Cases i18n keys in `iped-desktop-messages`, all 6 catalogs — **DONE 2026-11-29**: Recent Cases keys (`e823e0a5e`); the per-reason `OpenCase.error.*`, `OpenCase.recent.{notACase,remove,keep}` and `RcpMenu.RecentCases.NoneAvailable` (`d86dd0f4a`); de_DE/es_AR/fr_FR/it_IT translations of the earlier Open Case keys (`7875b2189`). `OpenCaseCatalogTest` checks that the `d86dd0f4a` keys are translated and MessageFormat-safe in all 6 catalogs (green in the final run)
- [X] T023 [P] [US2] Headless test for `RecentCasesStore` (add/update/prune/cap) + SWTBot test for Open Case valid/invalid + recent reopen in `iped-rcp/tests/iped.rcp.tests.parity/` and `iped-rcp/tests/iped.rcp.tests.swtbot/` — **DONE 2026-11-29** (`79a8c98e3`, `e823e0a5e`; review fixes `6a9cf4e2e`, `9f9377e58`, `d86dd0f4a`). Headless: `RecentCasesStoreTest` (20 tests, among them `writersInSeveralProcessesNeverCorruptTheFile`, three writer JVMs (`RecentCasesWriterProcess`) next to a writer and a reader in the test JVM, and `newerVersionReadsAsEmptyAndIsNeverOverwritten`), `CaseSessionHeadlessTest` (the `resolveCaseFolders` probe fails like `open()` and never touches the session; the leg with an open case needs `-Dcase.dir`), `CaseOpenMessagesTest`, `OpenCaseCatalogTest`. SWTBot: `OpenRecentCasesTest`, 5 legs (empty list and Clear; Clear offered when every entry is hidden; an entry gone when picked is reported unavailable and kept; a stale entry keeps the open case, then Keep and Remove; the reference case reopens and is recorded on top; the open-session checks and the reopen leg need `-Dcase.dir`), and `CaseSwitchTest` (needs `-Dcase.dir`; runtime switch: results emptied, evidence tree reloaded, title follows the case; a close right after an open leaves the tree empty, and a roots load held on the UI thread until the close never installs its model, `f6a70836f`). The Open Case path is driven through Recent Cases, which runs the same `CaseOpener` (SWTBot cannot drive the native `DirectoryDialog`). All green in the final run. Caveat: the multi-process test catches its mutation (a fixed temp-file name) in ~90 % of runs

**Checkpoint**: User Stories 1 e 2 funcionam independentemente.

---

## Phase 5: User Story 3 - Criar e editar perfis de processamento (Priority: P3)

**Goal**: tela de gestão de perfis + **editor completo** (todas as opções de config do
pipeline, dirigido pelos arquivos de config), com clonar, salvar-como e perfis
embarcados somente leitura. Novos perfis aparecem no wizard.

**Independent Test**: criar/clonar um perfil, alterar uma opção, salvar; confirmar que
grava só o override em `profiles/<nome>/` e que aparece no wizard; tentar editar um
embarcado → "Salvar como" (quickstart V4 / SC-005).

- [x] T024 [P] [US3] Create `ProfileConfigModel`, `ConfigFileGroup`, `ConfigOption` (+ `AdvancedFile`), `ProfileValidation` in `iped-rcp/bundles/iped.rcp.core/src/main/java/iped/rcp/core/profiles/` per [data-model.md](data-model.md) §4
- [x] T025 [US3] Extend `ProfileService` with `loadModel` (base+override merge from `IPEDConfig.txt`/`LocalConfig.txt`/`conf/*` + `#` comments as descriptions), `createProfile`, `saveModel` (write overridden keys only, UTF-8, prune stale), `deleteProfile` — built-in read-only — in `iped-rcp/bundles/iped.rcp.core/src/main/java/iped/rcp/core/profiles/ProfileService.java` per [contracts/profile-editor.contract.md](contracts/profile-editor.contract.md) (depends on T008, T024)
- [x] T026 [US3] Implement `ProfileManagerDialog` (list/create/clone/delete; JFace `TitleAreaDialog` + `TableViewer`; built-in delete disabled, FR-018) + `ManageProfilesHandler` and add `iped.rcp.command.manageprofiles` + File-menu item (`_miManageProfiles` after a separator) to `iped-rcp/bundles/iped.rcp.app/Application.e4xmi` (+ `RcpMenu.ManageProfiles` label in `LifeCycle`, EN+pt_BR i18n) in `iped-rcp/bundles/iped.rcp.casecreation/src/main/java/iped/rcp/casecreation/profiles/` + `.../handlers/` (depends on T004, T025). Edit button → ProfileEditorDialog comes in T027
- [x] T027 [US3] Implement `ProfileEditorDialog` + `ConfigOptionGrid` (file list → grid per key=value group with override-checkbox + editable value + base/default column + `#`-comment tooltip; raw-text editor for advanced `.xml`/`.json`; built-in → "Save As…" new user profile per FR-018; validation gate via `ProfileValidation`) in `iped-rcp/bundles/iped.rcp.casecreation/src/main/java/iped/rcp/casecreation/profiles/`. Wired into `ProfileManagerDialog` (Edit button + double-click → refresh/select on save) + EN/pt_BR i18n (depends on T025). **Reworked to the Eclipse-Preferences idiom** (user request): `ProfileEditorDialog` now extends `PreferenceDialog` (category tree: root files / `conf/` modules / advanced files) with typed pages — `ConfigFilePreferencePage` (checkbox for BOOLEAN, field for INT/TEXT, `#`-comment tooltip, per-page **Restore Defaults** = drop that file's overrides) + `AdvancedFilePreferencePage` (raw text). `ConfigOptionGrid` retired
- [x] T028 [US3] Wire a "Manage Profiles…" shortcut into the wizard `ProfilePage` (now takes `ProfileService`+`profilesDir`) and re-scan/refresh the combo after edits keeping the selection (FR-017) in `iped-rcp/bundles/iped.rcp.casecreation/src/main/java/iped/rcp/casecreation/wizard/ProfilePage.java` (depends on T013, T026)
- [X] T029 [P] [US3] Profile manager/editor i18n added to `iped-desktop-messages` EN + pt_BR; the de_DE/es_AR/fr_FR/it_IT translations followed in `7875b2189` (T032), so all 6 catalogs hold every `ProfileManager.*`/`ProfileEditor.*` key (no raw keys, SC-007). Checked by comparing the 6 catalogs on 2026-11-29; no catalog test covers these keys (`NewCaseNearLiveCatalogTest`, `OpenCaseCatalogTest` and `InstallLookupCatalogTest` cover only the sources/near-live, Open Case error and install-lookup keys). The only keys still in EN + pt_BR only are feature 004's `RcpAbout.*`, `RcpMenu.Exit/Help/About` and `RcpGallery.ZoomIn/ZoomOut`
- [x] T030 [P] [US3] Headless tests for `ProfileService`: base+override merge, save round-trip (overrides only + stale prune), advanced-file round-trip, built-in isolation, name collision/validation (FR-018/FR-019) in `iped-rcp/tests/iped.rcp.tests.parity/` (`ProfileServiceTest`, 6 tests green)
- [X] T031 [US3] SWTBot test: create/clone/edit profile, built-in "Save as", new profile appears in wizard (SC-005) in `iped-rcp/tests/iped.rcp.tests.swtbot/` (depends on T026–T028) — **DONE 2026-11-29** (`732ea6419`; review fix `94cf1ccd1`): `ManageProfilesTest.createCloneEditSaveAsAndPickInWizard` — Clone of a built-in starts as a byte copy of its overrides and can be cloned again; invalid and colliding names are rejected; saving an edit writes lean overrides only; a built-in only offers Save As and every built-in stays byte-for-byte unchanged; the new profiles are listed in the wizard and its Manage Profiles… shortcut re-scans them keeping the choice. Since `94cf1ccd1` (review finding U5) the Save-As copy of `forensic` must keep every list file byte for byte (`ProfileService.saveModelAs` copies every file of the source, `conf/CategoriesToExpand.txt` included, then saves the edits), and the test checks that `forensic` has one; the copies made by Clone and Save As are owner-writable. `readOnlyProfilesFolderIsBrowseOnly` (T032) joined the class in `7875b2189`. Opt-in `-Diped.install.dir`; both legs green in the final run
- [X] T032 [US3] RE-SCOPED 2026-11-28 — plan-B REJECTED (no engine change, no `~/.iped/profiles/`; see [plan.md](plan.md) Complexity Tracking). UI-only guard for an unusable `profiles/` folder: (1) read-only install — `ProfileService` probes `profilesDir` with `IOUtil.canCreateFile` (same probe as `CaseSessionService.isBookmarkAreaWritable`); `ProfileManagerDialog` shows a localized warning and disables New/Clone/Delete, `ProfileEditorDialog` opens browse-only (no Save/Save As), built-in and existing profiles stay selectable in the wizard, and remaining I/O errors show their cause; (2) case-embedded UI (`<case>/iped/ui`, the case has no `iped.jar`) — `ProcessingLaunchService.resolveInstallRoot()` falls back to the engine-written `~/.iped/ipedRoot.txt` when it holds `iped.jar` + `profiles/`, otherwise `NewCaseHandler`/`ManageProfilesHandler` show a localized "no IPED installation found" dialog and `ProfilePage` an error instead of a silent empty combo; never resolve to, or write under, a case folder (004 FR-004). No `Application.e4xmi` change; new keys in all 6 locales; headless tests in `ProcessingLaunchServiceTest`/`ProfileServiceTest` in `iped-rcp/tests/iped.rcp.tests.parity/`. **DONE 2026-11-29** (`7875b2189` + `b71d656a7`; review fixes `fa201372f` + `29774f2c7`): as specified, plus the installation shown on the wizard Summary page (warning when its `lib/iped-engine-<version>.jar` differs from this UI's engine) and de_DE/es_AR/fr_FR/it_IT translations of the wizard, profile manager/editor, File-menu and Open Case keys (8 new keys in all 6 catalogs). Review fixes (findings V1, V2, V6, V7, V8, U15): the recorded install is used only when it has this UI's engine version and, when it bundles a `jre/`, the Java feature release this JVM runs (V6), so the Summary version warning can now only appear with `-Diped.install.dir`; the "no IPED installation" notice names a rejected install and its version; New Case and Manage Profiles look the install up once, in a worker thread behind a cancelable progress dialog shown after 0.5 s (`InstallationLookup`, V8), and the wizard lists, names and launches that one install (`launch(request, installRoot)`, V7); the processing log is looked for in the job's own install and in the temp folder of the processing JVM (U15); a relative `-Diped.install.dir` is made absolute; test hook `-Diped.rcp.ipedroot.file`; 4 more keys in all 6 catalogs (`CaseCreation.noInstall.incompatibleEngine`, `CaseCreation.noInstall.incompatibleJava`, `CaseCreation.noInstall.versionUnknown`, `CaseCreation.lookup.task`; checked by `InstallLookupCatalogTest`). Tests: `ProcessingLaunchServiceTest` +5 (case-embedded fallback; records naming a case, a non-install, a relative or an empty path rejected; release-UI and `-Diped.install.dir` precedence; `LaunchException` text; install engine version) and `ProfileServiceTest` +3 (`isWritable` on a writable folder leaves nothing behind, under a regular file, on a read-only folder via POSIX permissions or a Windows deny ACL, always restored); `mvn -f iped-rcp/pom.xml clean verify` green on the T032 worktree before the cherry-pick (61 headless tests, 3 opt-in skips; the bundles and headless tests of its last run are identical to `7875b2189`), and with `-Diped.install.dir=<release>` the processing-launch tests passed there too. The review fixes add `ProcessingLaunchServiceTest` legs (another engine version, another bundled Java, the `jre/release` parse, an explicit root, a relative record that names a real install, the override message, the record hook; V2, V6, V7) and `ProcessingJobHandleTest` legs (the job's own log folder, the processing temp folder, the process tree). SWTBot, green in the 2026-11-29 final run: `ManageProfilesTest.readOnlyProfilesFolderIsBrowseOnly`; `NewCaseWizardTest.c_withoutUsableInstallationTheCommandsExplainWhy`, which runs on every desktop (V1) and forces both no-install states for New Case and Manage Profiles: a `-Diped.install.dir` that does not exist, and a recorded install of another engine version, which the notice must name (V6); and `NewCaseWizardTest.d_finishLaunchesTheInstallationTheWizardShowed` (V7, added in `1ca96eb6a`): the recorded install changes while the wizard is open, and the wizard still lists, names and launches the one it looked up. `a_cancelLeavesNoArtifact` no longer has a no-install branch: it always runs its checks, on a throw-away install when none resolves

**Checkpoint**: todas as três user stories funcionam independentemente.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: documentação, transição e validação final.

- [x] T033 [P] Update `iped-rcp/CLAUDE.md`: 005 in the header, `iped.rcp.casecreation` in the §2 reactor structure (9 bundles), `processing/`+`profiles/` core services in §6, LifeCycle start-without-case in §11, new §11.1 (File menu + wizard + profile editor + i18n/PreferenceManager gotchas), 005 refs in §17 (`ProfileService`/`ProcessingLaunchService` documented; `RecentCasesStore` still deferred with Recent Cases). Recent Cases and the 2026-11-29 review fixes were documented there on 2026-11-29
- [x] T034 [P] Transition (FR-020/FR-021): RCP app is the promoted interactive case-creation entry (menu File ▸ New/Open Case + Manage Profiles already ship; docs updated — root `CLAUDE.md` §6 + `iped-app/CLAUDE.md` §3 + `iped-rcp/CLAUDE.md` §11.1 — present `ui/iped-ui` as the interactive entry and `iped.exe`/Bootstrap CLI as the unchanged headless entry, removal future/out-of-scope per I1). **SC-006 verified**: the only `iped.exe` token in the interactive-creation code is a comment; the wizard launches `<java.exe> -jar iped.jar` (ProcessingLaunchService), no `iped.exe`, no terminal
- [x] T035 Threading/concurrency review — **PASS, no code changes**. Widget access only on the UI thread: every `getActiveShell()` is in an `@Execute` handler / `CaseOpener`; no `asyncExec`/`new Thread`/`Job.schedule` (none needed — nothing touches widgets off-thread). The only blocking op (case open / index load) runs in a forked `ProgressMonitorDialog` worker that touches no widgets; `case/OPENED` is marshaled to the UI thread by the event broker. `ProcessingLaunchService.launch` is non-blocking (`ProcessBuilder.start()` returns immediately, `DISCARD` streams) and its `onExit` callback (background thread) only mutates a `ConcurrentHashMap` set. Core `processing/`+`profiles/` are toolkit-free. `ProfileService` load/save run synchronously on the UI thread inside the modal dialogs — bounded small-file IO, the Eclipse-Preferences idiom (not a "long job"); intentional, not a Princípio V violation
- [x] T036 Ran [quickstart.md](quickstart.md) V1–V5, all ✅ PASS — recorded in [quickstart-results.md](quickstart-results.md). V1 New Case→process→open; V2 wizard validations (6/6 block); V3 Open Case + invalid-folder; V4 profile create/clone/edit/save + built-in Save As + collision; V5 i18n pt_BR/en (menu+wizard+editor). Found+fixed 4 real issues: SecurityManager launch flag (`4b95f3088`), stale-engine release (rebuild), main-menu i18n scope (`691e1c383`), DS Service-Component header stripping (`6ec9ca55a`). Recent Cases stays deferred (T018/T021). Processing-log review: only benign pre-existing engine noise. The Recent Cases steps of V3 (deferred then) and the steps added later (the unreachable-share check in V2, the unavailable and stale entries in V3, the Save-As list files in V4, the new V6) were not re-run by hand: the SWTBot and headless suites of the 2026-11-29 final run cover them (T017, T023, T031, T032), except V6 step 3 (the cancelable lookup dialog with `ipedRoot.txt` on an unreachable share) and the real case-embedded launch of V6 step 2 (a case opened through `IPED-SearchApp`; the suites only simulate the recorded install with `-Diped.rcp.ipedroot.file`), which still need a manual run

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: no dependencies — start immediately.
- **Foundational (Phase 2)**: depends on Setup — **BLOCKS** all user stories (File menu + start-without-case).
- **User Stories (Phase 3–5)**: all depend on Foundational. After that they are independently completable; US3 has a small in-wizard tie (T028) but is otherwise standalone.
- **Polish (Phase 6)**: depends on the desired user stories being complete.

### User Story Dependencies

- **US1 (P1)**: after Foundational. No dependency on US2/US3. Introduces `ProfileService.listProfiles()` (T008) reused by US3.
- **US2 (P2)**: after Foundational. Independent of US1/US3 (reuses 004 `CaseSessionService`).
- **US3 (P3)**: after Foundational. Extends `ProfileService` from US1's T008; the only cross-story touch is T028 (adds a shortcut into US1's `ProfilePage`) — US3 is still independently testable via Manage Profiles.

### Within Each User Story

- Models/records before services; services before handlers/UI; UI before its SWTBot test.
- e4xmi menu edits are sequential (same file): T004 (container) → T014 (New Case) → T020 (Open/Recent) → T026 (Manage Profiles).

### Parallel Opportunities

- Setup: T003 [P] alongside T001/T002 finalization.
- Foundational: T006 [P] (i18n) alongside T004/T005.
- US1: T007 + T008 [P] (different files); T011 + T012 [P] (tests); T016 [P] (i18n).
- US2: T018 [P]; T022 [P]; T023 [P].
- US3: T024 [P]; T029 [P]; T030 [P].
- Polish: T033 + T034 [P].
- Across stories: once Foundational is done, US1/US2/US3 can be staffed in parallel (mind the shared e4xmi/i18n files — coordinate those edits).

---

## Parallel Example: User Story 1

```bash
# Headless model records (different files):
Task: "T007 Create NewCaseRequest/DataSourceEntry/CommonOptions/ProcessingMode"
Task: "T008 Create ProfileDescriptor + ProfileService.listProfiles()"

# Headless tests (after T009/T010):
Task: "T011 BootstrapCommandBuilder mapping + validation test"
Task: "T012 Engine-equivalence test (wizard vs CLI)"
```

---

## Implementation Strategy

### MVP First (User Story 1 only)

1. Phase 1 Setup → Phase 2 Foundational (File menu + start-without-case).
2. Phase 3 US1 (wizard + launch service + near-live).
3. **STOP and VALIDATE**: quickstart V1/V2 — criar caso pela UI e comparar com a CLI.
4. Demo: o `iped.exe` deixa de ser necessário para criar um caso interativamente.

### Incremental Delivery

1. Setup + Foundational → fundação pronta.
2. US1 → criação de caso (MVP) → validar → demo.
3. US2 → Open Case + recentes → validar → demo.
4. US3 → editor de perfis completo → validar → demo.

### Parallel Team Strategy

After Foundational: Dev A → US1; Dev B → US2; Dev C → US3 (begins headless
`ProfileConfigModel`/`ProfileService` independently). Coordinate the shared
`Application.e4xmi` and `localization/*.properties` edits.

---

## Notes

- [P] = different files, no dependency on incomplete tasks.
- Build FULL first (`mvn clean install`) then `mvn -f iped-rcp/pom.xml clean verify`; run SWTBot per `-pl` from `.m2` (project memory).
- Headless services in `iped.rcp.core` are OSGi DS and toolkit-free — testable by the parity harness (R8); UI lives in `iped.rcp.casecreation`.
- **Zero engine changes** (FR-028): the conditional engine touch of T032 (plan-B) was rejected, and T032 shipped as a UI-only guard (read-only `profiles/` → browse-only profile manager/editor; case-embedded UI → install from `~/.iped/ipedRoot.txt`, or a clear "no IPED installation found" message).
- New strings in **all 6 locales** via `iped.rcp.core.i18n.Messages` (R-004.R7).
- Processing always runs out-of-process via `Bootstrap` (Princípio V); never embed the engine in the Equinox process.
- **2026-11-29 — two review/fix rounds**, all committed on this branch: round 1 reviewed the leftovers and T032 (`fbb30814c..b71d656a7`), round 2 the round-1 fixes (`b71d656a7..a903d1bc3`). Final full run at `f6a70836f`, green: `mvn -B -f iped-rcp/pom.xml clean verify -DskipUiTests=false -Dcase.dir=<disposable copy of the reference case> -Diped.install.dir=<release> -Dui.log4j=<log4j2 config>`, ~9 min; parity 127 run, 0 failures, 4 environmental skips; SWTBot 29 run, 0 failures, 2 opt-in skips (`DropinExtensionTest`); no ERROR line in the captured RCP log.
  - Round 1 (findings U1–U24, V1–V9): U2/U12 `52ac0faea`; U2/U3/U4 `18b97f33b`; U8 `a231d8661`; `CaseSwitchTest` `31d6685d3`; U16/U23 `6a9cf4e2e`; U23 `9f9377e58`; U1/U6/U9/U14/U17/U22 `d86dd0f4a`; U5 `94cf1ccd1`; U10 `22b4b0327` + `d55a531bf`; U15/U21/V2/V6/V7/V8 `fa201372f`; U7/U21/V1 `29774f2c7`; U19 `71c2dbbc3` + `94fd4a7cd`; U18 `94fd4a7cd`; U20 `e308256b7`; U24 `00c127012`; integration fix `a903d1bc3`. U11 (de/es/fr/it translations) was already done by `7875b2189` for the 005 keys (File menu, wizard, Open Case, profile manager/editor); its About part (`RcpAbout.*`, `RcpMenu.About/Exit/Help`) is still EN + pt_BR only (see Still open); U13, V3, V4 and V5 are fixed in these docs; V9 was skipped (JFace already shows a clipped dialog message in full on hover).
  - Round 2 (review of the fixes): F1, near-live tree roots left collapsed, `f87a1f946` (tested in `1ca96eb6a`); F2, a missing evidence image opens as `EVIDENCE_NOT_FOUND`, `35b8394ec`; F3, Summary/Finish validation off the UI thread, `1ca96eb6a`; T1, deterministic late-install check in `CaseSwitchTest`, `f6a70836f`; T2, `NewCaseWizardTest.d_`, `1ca96eb6a`; T3 fixed in these docs (T032 line). UI-runner issues (opt-in harness log `-Dui.log4j`, order-safe `FiltersGalleryTest` search, `WorkspacePersistenceTest` temp folders): `f6a70836f`.
  - T035 (threading review, 2026-06) predates these changes: the wizard, the install lookup and the Recent Cases menu now keep possibly slow file-system work off the UI thread (bounded waits, worker threads, runnables forked by the wizard container); the UI-thread I/O that is left is listed below.
  - Still open (no task; also in `iped-rcp/CLAUDE.md` §4.3):
    - Near-live: `BookmarkFilters.selection` and `ValueCountFilter`/`MetadataAggregator` keep the source (and ords) they were built on, so after a reload they read a replaced source, closed one reload later; this can surface as ERROR "Filtered search failed".
    - Near-live: `LegacyApp.bind` does not rebind `App.appCase` on `case/RELOADED`, so the bridged graph/timeline can keep reading the replaced source.
    - UI-thread file-system I/O: `ProfileManagerDialog`/`ProfileEditorDialog` (the `isWritable` probe, listing and loading `profiles/`); `NearLiveOpenOffer.processingEndedMessage` (`processingLog`, failure path only).
    - `SessionClosedException` logged as an error: the timeline filter Job (`TimelinePart`) and `SimilarityActions` call `searchService.refresh()` and treat every failure as one (ERROR log + `Status.error`), so a case closed or switched while they run is reported as a failure, not as a cancellation.
    - Not localized: the `LifeCycle` startup error for a case given on the command line (English `CaseOpenException` message; `CaseOpenMessages.describe` could localize it); the ERROR outcome of `NearLiveOpenOffer` shows `String.valueOf(waitError)`.
    - Missing translations (the rest of U11): 19 keys of feature 004 are still EN + pt_BR only (`RcpAbout.*`, `RcpMenu.About/Exit/Help`, `RcpGallery.ZoomIn/ZoomOut`), so the About dialog, File ▸ Exit, the Help menu and the gallery zoom tooltips show English in de/es/fr/it. Fixed in the 004 on 2026-11-30 by T157 (`1863d60b1`): the 19 keys are in the six catalogs; the English fallback rule for new keys was then the pending user decision G10, taken on 2026-12-22: a new key may stay in English only in a language in which the Swing UI also lacks the text (FR-020 of the 004; inventory WS-05).
    - Failures that only `open()` detects (missing evidence, index or engine load errors, a path vanishing between the probe and the open) still happen after the open case was closed (one session per process); the probe's scan of a non-case folder tree cannot be canceled.
    - Test strength: U9 (dialogs parented to the window shell) has no automated test; V8 (the install lookup in a worker thread, behind a cancelable dialog shown after 0.5 s) has no test of a slow lookup, since the SWTBot legs only run local lookups, which end before the dialog opens; the multi-process mutation detection of `RecentCasesStoreTest` is probabilistic (~90 % per run); `NewCaseWizardTest.b_` fails on a machine that misses the near-live window (~8–11 s measured).
    - Product code writes into the opened case during the SWTBot run (timeline `iped/data/timecache` through the legacy `CachePersistance`, the Neo4j store through the graph tab): run the suite on a disposable copy of the case.
    - Engine temp folders are never deleted: every JVM that opens a case (the product, the SWTBot harness, the parity JVMs) creates an `iped-temp<random>` folder through `LocalConfig`, under the case's `indexTemp` or under `java.io.basetmpdir`. Nothing in the RCP deletes it: in the legacy UI the `Bootstrap` parent deleted its child's folder (`cleanTempFolder`), and the Equinox launcher has no such parent.
    - The tests are not isolated from the desktop profile: the SWTBot harness reads the developer's `~/.iped` state (saved filters, theme, scale and, with a blank `-Diped.install.dir`, the `ipedRoot.txt` of the install lookup), and the processing legs (`NewCaseWizardTest.b_`, the one of `NearLiveProcessingTest`) rewrite `~/.iped/ipedRoot.txt` with the test release; only `CaseCreationEquivalenceTest` restores it.
    - V9 residue: the `TitleAreaDialog` message is cut without an ellipsis; the full text shows on hover.
    - Initial listing: nothing is listed until a search runs; US1 acceptance scenario 1 and parity-inventory BU-04 are to be judged at the 004 T058 gate. Fixed in the 004 on 2026-11-30 by T150 (`6b7a8095b`): opening or switching a case lists every item with no search, and a status line shows the count (BU-04 in `paridade`).
