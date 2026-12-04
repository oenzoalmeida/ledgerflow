# Fila persistente de processamentos

Sem infraestrutura paga ou externa: a fila é a tabela `jobs` do próprio PostgreSQL (`V3__ledgerflow_jobs_settings.sql`).

| Requisito | Como é atendido |
|---|---|
| Estados persistentes | `QUEUED`, `RUNNING`, `SUCCEEDED`, `FAILED` em `jobs`; histórico de tentativas em `job_attempts` |
| Idempotência | `UNIQUE (organization_id, idempotency_key)`; importação usa o SHA-256 do arquivo, lote usa chave do formulário |
| Tentativas limitadas | `max_attempts` (3); espera crescente 5 s, 10 s, 20 s... até 300 s; ao esgotar, `FAILED` com erro registrado |
| Concorrência | reserva com `FOR UPDATE SKIP LOCKED`; finalização só se `locked_by` e `attempts` ainda conferem |
| Recuperação | reserva de 120 s; `recoverExpired()` devolve à fila (ou falha, se esgotou tentativas) e marca a tentativa como `ABANDONED` |
| Sem duplicidade | importação também é deduplicada por linha e arquivo no próprio serviço; reprocessar é seguro |
| Log de erros | `jobs.last_error`, `job_attempts.error`, tela Processamentos |
| Repetição manual | botão "Repetir" para jobs `FAILED` (papel com escrita), auditado |

Usada por: confirmação de importação e conciliação em lote. Continuam **síncronos**, por serem operações curtas de uma linha: lançamento manual, estorno e conciliação par a par.
Limite conhecido: o worker roda dentro da aplicação (consulta a cada 2 s). Não há agendamento fino nem prioridade entre organizações.
