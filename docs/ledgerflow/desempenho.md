# Desempenho

Medições com dados sintéticos em PostgreSQL 17 descartável. Servem para comparar volumes e não representam um ambiente de produção.

## Banco

Classe `src/test/java/dev/oenzoalmeida/ledgerflow/LedgerBenchmark.java`, fora da suíte padrão. Comando: `./mvnw -Dtest=LedgerBenchmark -Dlf.bench.n=<N> test` (para 100 mil lançamentos, acrescente `-Dlf.bench.bulk=true`).

Ambiente: 2 CPUs, 2 GB de RAM, JDK 21 e PostgreSQL 17 embutido. Uma execução por volume, repetida uma vez com resultados próximos. Tempos de consulta de `EXPLAIN (ANALYZE)` depois de `ANALYZE`.

| Lançamentos | Carga | Saldo da conta | Página do razão (50) | Filtro de 1 mês (contagem) | Conciliação em memória |
|---|---|---|---|---|---|
| 1.000 | 370 ms (JDBC linha a linha) | 0,33 ms | 0,08 ms | 0,07 ms | 49 ms |
| 10.000 | 10.250 ms (JDBC linha a linha) | 2,46 ms | 0,16 ms | 0,25 ms | 153 ms |
| 100.000 | 5.756 ms (SQL em massa) | 16,1 ms | 1,11 ms | 2,57 ms | 697 ms |

Observações:

- A carga de 100 mil usou SQL em massa e as de 1.000 e 10.000 usaram JDBC linha a linha, então os tempos de carga não são comparáveis. O custo da carga de 10.000 vem provavelmente dos triggers de balanço avaliados no commit, mas isso não foi investigado.
- Com 100 mil lançamentos, o saldo agregado usou varredura sequencial paralela, não o índice.
- A página do razão e o filtro por período usaram `ix_entries_org_date`.
- Nos dados sintéticos nenhum par foi confirmado automaticamente: com referência, valor e data iguais mas descrições diferentes, a pontuação fica abaixo do limiar de 0,9 e o par segue para revisão manual. O limiar pode ser conservador para esse caso e deve ser ajustado com dados reais.
- Não foi medida concorrência sob carga no banco nem a fila com milhares de jobs.

## Camada HTTP

`scripts/loadtest.py`: 6 s por cenário, uma sessão autenticada por thread. Resultado bruto em `evidence/load-result.txt`. O cliente de carga e o servidor rodaram na mesma máquina, com os dados de exemplo da demonstração (poucos registros), então os números mostram o custo da camada web e não a escala de dados. Com 32 conexões o cliente Python disputa CPU com o servidor e reduz a vazão medida.

| Rota | Conexões | req/s | p50 ms | p95 ms | p99 ms | Erros |
|---|---|---|---|---|---|---|
| painel | 1 | 203,7 | 3,8 | 8,5 | 20,0 | 0 |
| painel | 8 | 420,5 | 13,5 | 33,9 | 49,3 | 0 |
| painel | 32 | 163,4 | 42,6 | 127,6 | 189,6 | 0 |
| razão (busca) | 8 | 922,7 | 5,2 | 17,8 | 32,3 | 0 |
| extrato | 8 | 1455,1 | 3,7 | 10,3 | 17,2 | 0 |
| relatórios | 8 | 1574,4 | 3,6 | 8,8 | 13,8 | 0 |

Rode a carga apenas contra um ambiente local e isolado.
