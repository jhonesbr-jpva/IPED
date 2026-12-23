# Contract — Eventos da Janela de Progresso do Processamento

**Feature**: `004-rcp-gui-migration` | Decisão de base: [research.md](../research.md) R10
Cobre FR-026 (paridade da janela de progresso) e US4.

## Contexto

A JVM filha de processamento (`iped.app.processing.Main`) publica eventos de
progresso via `UIPropertyListenerProvider` (event bus singleton do engine).
Hoje o consumidor é `ProgressFrame` (Swing); no cut-over passa a ser a janela
SWT standalone de `iped.rcp.progress` (sem OSGi, jar no classpath da JVM de
processamento). `ProgressConsole` (modo texto, `--nogui`) **não muda**.

## Conjunto de eventos consumidos (paridade)

A janela SWT DEVE consumir e exibir o mesmo conjunto de propriedades que o
`ProgressFrame` atual consome do `UIPropertyListenerProvider`, incluindo:

| Informação exibida | Paridade exigida |
|---|---|
| Progresso global (itens processados / total, %) | Sim |
| Progresso e status por evidência | Sim |
| Taxa de processamento (GB/h, itens/s) e gráfico de throughput | Sim |
| Fase corrente do pipeline / tasks ativas por worker | Sim |
| Contadores: itens encontrados, processados, carved, subitens, erros | Sim |
| Erros e alertas não-fatais: contadores de erros de parsing, de leitura e de timeouts, com o detalhe no log (o `ProgressFrame` não tem lista própria — correção de 2026-11-30, achado I8; PG-06) | Sim |
| Estimativa de término (ETA) | Sim |
| Ações do usuário: pausar/continuar; abortar com confirmação | Sim — abortar com confirmação e fechar sem abortar são a divergência justificada PG-08 (o `ProgressFrame` aborta ao fechar, sem confirmação), aprovada pelo usuário em 2026-12-22 |
| Abrir a UI de análise ao final (quando habilitado) | Sim — passa a lançar o produto RCP (contrato `case-launcher-packaging`) |

> O inventário item-a-item (nomes exatos das propriedades publicadas) é
> extraído de `ProgressFrame` no primeiro milestone e congelado em
> `parity-inventory.md` seção "progresso" (SC-001).
>
> Propriedades congeladas (nota do §14 do inventário): `discoverEnded`,
> `update`, `decodingDir`, `mensagem`, `workers` e, desde o upstream #3072,
> `output` (pasta do caso no título da janela — PG-14/T118).

## Regras de implementação

- **Thread de UI**: todo update via `Display.asyncExec` (eventos chegam de
  threads do engine — análogo da regra EDT, Princípio V).
- **Sem alteração no publicador**: `UIPropertyListenerProvider` e os pontos de
  publicação no engine/`Main` não mudam (FR-028); apenas o consumidor troca.
- **Ciclo de vida**: fechar a janela NÃO aborta o processamento; abortar é
  ação explícita com confirmação. É a **divergência justificada PG-08** em
  relação ao `ProgressFrame`, que aborta ao fechar (correção de 2026-11-30,
  achado I8: o texto anterior dizia "paridade"); aprovada pelo usuário
  em 2026-12-22.
- **Headless**: ausência de display (SSH/CI) não pode quebrar o processamento
  — fallback automático para `ProgressConsole` com aviso em log. A detecção é
  uma sonda SWT de display, sem AWT (T123; FR-031). A UI de análise nunca
  repassa `-Djava.awt.headless` às JVMs que lança (o `Bootstrap` repassa as
  system properties à JVM filha).
- **i18n**: mesmas chaves de `localization/` usadas hoje pelo `ProgressFrame`
  (adaptador R7).

## Critérios de aceitação do contrato

1. Processamento de evidência de referência exibe na janela SWT os mesmos
   campos/contadores registrados no inventário de paridade (US4 cenário 1).
2. Erros não-fatais aparecem sem interromper o processamento (US4 cenário 2).
3. `--nogui` produz exatamente a saída de console atual (US4 cenário 3).
4. Processamento em ambiente sem display conclui normalmente (fallback), com a
   perna real sem display registrada (T154).
