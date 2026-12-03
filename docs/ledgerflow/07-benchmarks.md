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
