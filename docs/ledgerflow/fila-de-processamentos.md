# Fila de processamentos

A fila é a tabela `jobs` do PostgreSQL (`V3__ledgerflow_jobs_settings.sql`), processada por um worker dentro da aplicação. Não usa serviço externo.

| Requisito | Como é atendido |
|---|---|
| Estados persistentes | `QUEUED`, `RUNNING`, `SUCCEEDED` e `FAILED` em `jobs`; histórico de tentativas em `job_attempts` |
| Idempotência | `UNIQUE (organization_id, idempotency_key)`; a importação usa o SHA-256 do arquivo e o lote usa a chave do formulário |
| Tentativas limitadas | 3 por padrão, com espera crescente (5 s, 10 s, 20 s, até 300 s); ao esgotar, o job fica `FAILED` com o erro registrado |
| Concorrência | Reserva com `FOR UPDATE SKIP LOCKED`; a finalização só vale se `locked_by` e `attempts` ainda conferem |
| Recuperação | Reserva de 120 s; reservas vencidas voltam à fila (ou falham, se as tentativas acabaram) e a tentativa é marcada como `ABANDONED` |
| Sem duplicidade | A importação também é deduplicada por linha e por arquivo; reprocessar é seguro |
| Registro de erros | `jobs.last_error`, `job_attempts.error` e a tela Processamentos |
| Repetição manual | Botão "Repetir" para jobs `FAILED`, disponível para papéis com escrita e auditado |

Usada pela confirmação de importação e pela conciliação em lote. Lançamento manual, estorno e conciliação par a par são síncronos, por serem operações curtas.

Limites: o worker consulta a fila a cada 2 s, sem agendamento fino nem prioridade entre organizações. O teste `JobQueueTests` cobre 6 workers concorrentes sobre 60 jobs sem processamento duplicado.
