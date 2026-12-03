# Arquitetura do LedgerFlow

Status: **projeto de arquitetura**. Nenhuma linha dessa arquitetura foi compilada ou testada. O que está aqui é a especificação que o código deve seguir.

## Decisões (ADRs resumidos)

| ADR | Decisão | Motivo |
|---|---|---|
| 001 | Monólito modular em um único deploy | Requisito da missão. Fronteiras por pacote, sem microsserviços. |
| 002 | Manter Spring Boot, Thymeleaf, JavaScript simples, sem React | Reaproveita a stack do repositório. Telas são formulários, tabelas e filtros, sem estado complexo no cliente. |
| 003 | PostgreSQL como único banco, também nos testes | Concorrência, isolamento e constraints precisam do banco real. H2 sai. |
| 004 | Valores em `BigDecimal` com escala 2 e `RoundingMode.HALF_EVEN`, coluna `NUMERIC(19,2)` | Evita `float`/`double`. Regra única em um tipo `Money`. |
| 005 | Livro contábil imutável: sem `UPDATE` ou `DELETE`, correção só por estorno | Trilha rastreável. Reforçado por trigger no banco. |
| 006 | Idempotência por chave única (`organization_id`, `idempotency_key`) | Proteção contra processamento duplicado. |
| 007 | Conciliação ambígua nunca confirma sozinha | Requisito de negócio. Vai para revisão manual. |
| 008 | Banco ou esquema próprio `ledgerflow`, migrações próprias | Nenhuma migração roda no banco do PratoJá. |

## Módulos (pacote base `dev.oenzoalmeida.ledgerflow`, a confirmar)

`identity` (usuários, perfis, sessão), `organization` (tenants), `accounts` (plano de contas), `ledger` (lançamentos e estornos), `transactions`, `statementimport` (CSV e OFX), `reconciliation`, `audit`, `reporting`, `batch`.
Cada módulo tem `domain`, `application`, `infrastructure` e `web`. Dependências só entram por interfaces de `application`.

## Modelo entidade-relacionamento (alvo)

```
organizations 1--N memberships N--1 users
organizations 1--N accounts (code, name, type, parent_id)
organizations 1--N journal_entries (id, posted_at, description, reversal_of_id, idempotency_key)
journal_entries 1--N journal_lines (account_id, side D|C, amount NUMERIC(19,2) > 0)
organizations 1--N bank_transactions (external_ref, booked_on, amount, description, import_id, status)
organizations 1--N statement_imports (file_name, sha256, format, status, counts)
reconciliation_matches (bank_transaction_id UNIQUE, journal_entry_id, status, score)
audit_log (organization_id, actor_id, action, entity, entity_id, at, details_json)
batch_jobs (state, attempts, last_error)
```

Constraints centrais: `CHECK (amount > 0)` em `journal_lines`; trigger que, no `COMMIT` do lançamento, exige soma de débitos igual à soma de créditos; `UNIQUE (bank_transaction_id)` em matches ativos; trigger que bloqueia `UPDATE`/`DELETE` em `journal_lines` e `audit_log`; todas as tabelas com `organization_id` e índice composto começando por ele.

## Regras de negócio

- Cada lançamento tem no mínimo duas linhas e `Σ débitos = Σ créditos`, validado na aplicação e no banco.
- Estorno cria um novo lançamento com linhas invertidas e `reversal_of_id`. Um lançamento só pode ser estornado uma vez.
- Auditor tem somente leitura. Analista cria e concilia. Administrador da organização gerencia usuários e contas. Administrador da plataforma gerencia organizações, sem ler lançamentos.
- Toda consulta recebe a organização do usuário autenticado, nunca de parâmetro da requisição.

## Algoritmo de conciliação

Entrada: transações importadas não conciliadas `B` e lançamentos candidatos `J` da mesma organização.
1. **Bloqueio por chave**: indexa `J` por `(valor absoluto, lado)`. Custo O(|J|).
2. Para cada `b` em `B`, candidatos = `J[valor(b)]` filtrados por janela de datas `±d` dias (padrão 3, configurável) e tolerância de valor `ε` (padrão 0,00).
3. **Pontuação** em [0,1]: 0,5 · referência externa igual + 0,3 · proximidade de data (linear na janela) + 0,2 · similaridade de descrição (Jaccard de tokens normalizados).
4. Se houver exatamente um candidato com pontuação ≥ 0,9 e o segundo melhor < 0,9 − margem, vira par automático. Se houver empate ou mais de um acima do limiar, vira **ambíguo** e segue para revisão manual. Abaixo de 0,5, divergência.
5. Atribuição sem reuso: processa em ordem decrescente de pontuação e marca `J` como usado; a constraint `UNIQUE` garante que dois processos concorrentes não concilem a mesma transação duas vezes (o perdedor recebe violação e reavalia).

Complexidade: indexação O(|J|); comparação O(Σ k_b), com k_b candidatos por transação; ordenação das pontuações O(m log m). No pior caso (todos com o mesmo valor) é O(|B|·|J|), por isso o filtro de data é aplicado por consulta indexada em `(organization_id, amount, booked_on)`.

## Integridade e concorrência

- Lançamento em uma transação `READ COMMITTED` com `SELECT ... FOR UPDATE` nas contas afetadas apenas para saldos materializados (se existirem). Saldos são calculados por soma, sem coluna mutável.
- Conciliação concorrente: serialização por constraint, não por lock global.
- Lote: tabela `batch_jobs` com estado persistente, no máximo 3 tentativas, reprocessamento seguro por idempotência, `FOR UPDATE SKIP LOCKED` para retirar tarefas.

## Importação segura

CSV e OFX com limite de tamanho (ex.: 2 MiB) e de linhas (ex.: 50.000), validação por linha com relatório de rejeitadas, duplicidade por hash do arquivo e por `(external_ref, amount, booked_on)`. OFX lido com parser que desabilita DTD, entidades externas e resolução de recursos. Exportação CSV prefixa com apóstrofo células iniciadas por `=`, `+`, `-`, `@`, tab ou retorno de carro.

## Modelagem de ameaças (resumo)

| Ameaça | Mitigação planejada |
|---|---|
| Vazamento entre organizações | `organization_id` obrigatório em toda consulta, teste automatizado de isolamento por endpoint |
| Escalada de perfil | Autorização por método (`@PreAuthorize`) e teste por perfil |
| Alteração de lançamentos | Triggers de imutabilidade, estorno rastreável |
| Upload malicioso | Limite de tamanho, tipo por conteúdo, parser sem entidades externas, nunca executar o arquivo |
| Injeção de fórmula em CSV | Escape na exportação |
| Duplicidade e replay | Chaves de idempotência e constraints |
| Segredos em logs | Mascaramento, sem senha ou token em `audit_log` |
| Força bruta | Rate limiting herdado do PratoJá |

## Mapa para competências acadêmicas

Estruturas de dados (índices hash e ordenação), algoritmos e complexidade (conciliação), banco de dados (constraints, triggers, isolamento), concorrência (constraint como árbitro, SKIP LOCKED), segurança (modelagem de ameaças, XXE, CSV injection) e engenharia de software (ADRs, módulos).
