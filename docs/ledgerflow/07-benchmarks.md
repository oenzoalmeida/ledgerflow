# Benchmarks (dados sinteticos, executados)

Classe: `src/test/java/dev/oenzoalmeida/ledgerflow/LedgerBenchmark.java`
(fora da suite padrao). Comando: `mvn -Dtest=LedgerBenchmark -Dlf.bench.n=<N> test`
(para 100k: `-Dlf.bench.bulk=true`).

Ambiente: sandbox de 2 CPUs e 2 GB de RAM, JDK 21, PostgreSQL 17 embutido e
descartavel (zonky), sem rede e sem producao. Medidas de uma unica execucao por
volume (repetidas uma vez, com resultados proximos). Nao sao numeros de producao.
Os tempos de consulta vem de `EXPLAIN (ANALYZE)` depois de `ANALYZE`.

| Registros (lancamentos) | Carga | Saldo da conta | Pagina do razao (50) | Filtro de 1 mes (contagem) | Conciliacao em memoria |
|---|---|---|---|---|---|
| 1.000 | 370 ms (JDBC linha a linha) | 0,33 ms | 0,08 ms | 0,07 ms | 49 ms |
| 10.000 | 10.250 ms (JDBC linha a linha) | 2,46 ms | 0,16 ms | 0,25 ms | 153 ms |
| 100.000 | 5.756 ms (SQL em massa) | 16,1 ms | 1,11 ms | 2,57 ms | 697 ms |

Leituras honestas:

- A carga de 100k usou SQL em massa e a de 1k/10k usou JDBC linha a linha. Os tempos
  de carga nao sao comparaveis entre si. A carga de 10k foi 27x mais lenta que a de 1k
  (10x os dados): o custo vem dos triggers de balanco avaliados no commit, e nao foi investigado.
- Em 100k o saldo agregado usou varredura sequencial paralela (16 ms), nao o indice.
- A pagina do razao e o filtro por periodo usaram `ix_entries_org_date`.
- Nao foi medida concorrencia sob carga, nem consulta pela interface web (ainda nao existe tela).
- Conciliacao: nos dados sinteticos, **nenhum par foi confirmado automaticamente**
  (auto=0). Com referencia igual, valor igual e mesma data, mas descricoes diferentes, a nota
  fica abaixo do limite automatico de 0,9, e o par vai para revisao manual (ambiguo).
  Isso respeita a regra "nunca confirmar ambiguidade", mas o limite pode ser conservador
  demais para o caso referencia+valor+data exatos. Fica como ajuste pendente, a decidir
  com base em dados mais realistas.
- Nao foi testado OFX nem CSV real, pois a importacao ainda nao foi implementada.

## Teste de carga HTTP (rodada 2)

`scripts/loadtest.py`, 6 s por cenário, uma sessão autenticada por thread. Resultado bruto: `evidence/load-result.json`.
Ambiente: 2 vCPU, JDK 21, PostgreSQL 17 embutido, **cliente de carga e servidor na mesma máquina**, dados da demonstração (5 lançamentos, 6 transações). Os números mostram o custo da camada web, não a escala de dados (para volume, veja a tabela acima). Em concorrência 32 o cliente Python disputa CPU com o servidor, o que reduz a vazão medida.

| Rota | Conc. | req/s | p50 ms | p95 ms | p99 ms | Erros |
|---|---|---|---|---|---|---|
| painel | 1 | 203,7 | 3,8 | 8,5 | 20,0 | 0 |
| painel | 8 | 420,5 | 13,5 | 33,9 | 49,3 | 0 |
| painel | 32 | 163,4 | 42,6 | 127,6 | 189,6 | 0 |
| razão (busca) | 8 | 922,7 | 5,2 | 17,8 | 32,3 | 0 |
| extrato | 8 | 1455,1 | 3,7 | 10,3 | 17,2 | 0 |
| relatórios | 8 | 1574,4 | 3,6 | 8,8 | 13,8 | 0 |

Não foi medida carga com volume grande na camada web, nem a fila sob milhares de jobs.
