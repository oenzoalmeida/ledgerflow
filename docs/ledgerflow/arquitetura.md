# Arquitetura

LedgerFlow é um monólito modular em Java 21 e Spring Boot, com renderização no servidor (Thymeleaf) e PostgreSQL como único banco. As regras que protegem o razão ficam no banco (constraints e triggers) e na aplicação, e os testes rodam contra um PostgreSQL 17 real.

## Decisões

| Decisão | Motivo |
|---|---|
| Monólito modular em um único deploy, com fronteiras por pacote | Um sistema contábil pequeno não precisa de serviços separados. |
| Spring MVC, Thymeleaf e JavaScript simples, sem framework de front-end | As telas são formulários, tabelas e filtros, sem estado complexo no cliente. |
| PostgreSQL como único banco, inclusive nos testes | Concorrência, isolamento e constraints precisam do banco real. |
| Valores em `BigDecimal` com escala 2 e `HALF_EVEN`, coluna `NUMERIC(19,2)` | Evita `float` e `double`. A regra fica em um único tipo, `Money`. |
| Razão imutável: sem `UPDATE` nem `DELETE`, correção só por estorno | Trilha rastreável, reforçada por triggers no banco. |
| Idempotência por chave única (`organization_id`, `idempotency_key`) | Proteção contra processamento duplicado. |
| Conciliação ambígua nunca é confirmada automaticamente | Casos duvidosos seguem para revisão manual. |
| Fila de processamentos na tabela `jobs` do PostgreSQL | Dispensa um serviço de mensageria para o volume do sistema. |

## Pacotes

Pacote base `dev.oenzoalmeida.ledgerflow`:

| Pacote | Responsabilidade |
|---|---|
| `ledger` | Lançamentos de partidas dobradas e estornos |
| `money` | Tipo `Money` (escala 2, `HALF_EVEN`, rateio sem perder centavos) |
| `imports` | Leitura de CSV e OFX, prévia e deduplicação |
| `reconciliation` | Pontuação, sugestões, confirmação e armazenamento dos pares |
| `jobs` | Fila persistente e worker interno |
| `reporting` | Neutralização de fórmulas na exportação CSV |
| `audit` | Trilha de auditoria somente de inclusão |
| `auth` | Usuários, papéis e acesso por organização |
| `config` | Segurança, limitador de login, modo de demonstração |
| `web` | Controladores, consultas de leitura, relatórios, painel e gráficos |

## Modelo de dados

Migrações Flyway em `src/main/resources/db/ledgerflow` (V1 a V6). Tabelas principais:

```
organizations 1--N memberships N--1 app_users
organizations 1--N accounts (código, nome, tipo, conta bancária, ativa)
organizations 1--N journal_entries 1--N journal_lines (lado D ou C, valor > 0)
organizations 1--N statement_imports 1--N bank_transactions
reconciliation_matches (uma transação bancária por par ativo)
reconciliation_settings (parâmetros por organização)
jobs 1--N job_attempts
audit_log, password_resets
```

Garantias no banco:

- soma dos débitos igual à soma dos créditos e mínimo de duas linhas por lançamento, verificadas no commit;
- `UPDATE` e `DELETE` bloqueados em lançamentos, linhas e auditoria;
- um lançamento só pode ser estornado uma vez;
- conta inativa não recebe novas linhas;
- limites de data e de valor;
- valores de um par de conciliação conferidos por trigger;
- `organization_id` em todas as tabelas de negócio, com chaves compostas.

## Regras de negócio

- Cada lançamento tem no mínimo duas linhas e débitos iguais a créditos.
- O estorno cria um novo lançamento com linhas invertidas, ligado ao original.
- Papéis por organização: administrador da organização, analista (lança, estorna, importa e concilia) e auditor (somente leitura). O administrador da plataforma cria organizações e usuários, mas não lê lançamentos.
- Toda consulta usa a organização do usuário autenticado. Quem não é membro recebe 404, e papel insuficiente recebe 403.

## Conciliação

Entrada: transações do extrato ainda sem par e lançamentos candidatos da mesma organização.

1. Os candidatos são buscados pelo valor absoluto e pelo sentido, dentro de uma janela de datas (padrão de 3 dias) e de uma tolerância de valor, ambas configuráveis por organização.
2. Cada candidato recebe uma pontuação de 0 a 1: 0,5 para referência externa igual, 0,3 para proximidade de data e 0,2 para similaridade da descrição. A pontuação é uma heurística de similaridade, não uma probabilidade.
3. Se existe um único candidato com pontuação a partir do limiar (padrão 0,9) e o segundo colocado fica abaixo dele por uma margem (padrão 0,05), o par pode ser confirmado em lote. Abaixo da pontuação mínima (padrão 0,5), a transação fica como divergência. Empates e mais de um candidato acima do limiar são ambíguos e só são confirmados manualmente.
4. Uma constraint única impede que duas confirmações concorrentes usem a mesma transação.

Complexidade: a busca por candidatos usa o índice `(organization_id, amount, booked_on)`. No pior caso, com todos os valores iguais, a comparação é O(|B|·|J|) para |B| transações e |J| lançamentos. Os tempos medidos estão em `desempenho.md`.

## Importação

CSV (data, valor, descrição e referência opcional) e OFX, até 2 MB e 5.000 linhas. A prévia mostra linhas aceitas e rejeitadas, e nada é gravado antes da confirmação. A confirmação roda na fila persistente. Duplicidade é detectada pelo hash do arquivo e por linha. O OFX é lido como texto, sem parser XML, o que elimina entidades externas e DTD.

## Segurança

Resumo no `seguranca.md`: sessão com CSRF por token, CSP restritiva, BCrypt, limitador de login, sessões encerradas na troca de senha e isolamento por organização verificado por testes.
