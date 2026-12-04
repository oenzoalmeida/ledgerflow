# LedgerFlow

Plataforma de **livro-razão e conciliação bancária** para pequenas organizações, evoluída a partir do repositório PratoJá (o repositório se chamava `pratoja` e foi renomeado para `ledgerflow`; a URL antiga redireciona). A história do PratoJá continua neste repositório. O estado original está preservado no branch `preserve/pratoja-original-bb94b63` (commit `bb94b63`).

> **Estado honesto:** a Etapa 01 da transformação foi integrada à `main` por merge commit, com o histórico preservado. Tudo roda com dados sintéticos, sem dinheiro real. Há uma demonstração online gratuita em https://ledgerflow-demo-oe-ecbweqg6engeg4hx.brazilsouth-01.azurewebsites.net (Azure App Service F1 e Neon PostgreSQL, sem cartão e sem custo), com dados fictícios. Login: `admin@demo.test`, senha de demonstração pública `Demo-LedgerFlow-2026`. No plano gratuito o primeiro acesso pode demorar, há cota diária de CPU (60 min) e de saída (165 MB) e o banco suspende por inatividade; detalhes em `docs/ledgerflow/14-hospedagem-gratuita-limites.md`. A demonstração é restaurada periodicamente (a cada subida do app e a cada 3 horas): lançamentos e alterações feitos por visitantes são apagados, e troca de senha, equipe e área da plataforma ficam somente leitura (`LEDGERFLOW_DEMO_PUBLIC=true`). Não há banco de produção nem publicação de imagem; para rodar localmente, use o Docker Compose e as instruções abaixo. Limitações em `docs/ledgerflow/04-limitacoes-e-impedimentos.md` e `08-revisao-de-seguranca.md`.

![Painel](docs/ledgerflow/evidence/screenshots/painel-1440.png)

## O que existe

- **Razão**: lançamentos de partidas dobradas em PostgreSQL (`NUMERIC(19,2)`), idempotência por chave, estorno único, imutabilidade por triggers. Filtros (texto, período, conta, tipo) e paginação.
- **Plano de contas** por organização (criação e edição por administrador, marcação de conta bancária).
- **Importação** de extratos CSV e OFX com prévia e deduplicação; a gravação roda na **fila persistente** (PostgreSQL).
- **Conciliação** com critérios explicados na tela, parâmetros por organização, confirmação manual e em lote (fila). A pontuação é uma heurística de similaridade, **não** uma probabilidade.
- **Divergências**, **relatórios** (balancete, razão por conta, CSV com neutralização de fórmulas) e **auditoria** somente de inclusão, com filtros.
- **Organizações, equipe e papéis** (`ORG_ADMIN`, `ANALYST`, `AUDITOR`), configurações, painel da plataforma. Quem não é membro recebe 404; papel insuficiente, 403.
- **Painel** com indicadores e gráficos calculados no banco (SVG gerado no servidor, sem biblioteca de gráficos).
- Interface em pt-BR, Thymeleaf, CSS e JS próprios (sem CDN, sem fontes externas), CSP restritiva (`script-src 'self'`, `style-src 'self'`).

## Como rodar

Requisitos: Java 21. Os testes e o modo de desenvolvimento sobem um PostgreSQL 17 embutido, sem instalar nada.

### Compilar e testar

```
./mvnw -B verify          # 51 testes, incluindo PostgreSQL real, concorrência e fila
./mvnw -B -DskipTests package   # gera target/ledgerflow-0.1.0-SNAPSHOT.jar
```

### Execução local com dados fictícios (PostgreSQL embutido, sem Docker)

```
./mvnw -q -DskipTests test-compile dependency:build-classpath -Dmdep.outputFile=/tmp/cp.txt -Dmdep.includeScope=test
export LEDGERFLOW_DEMO_PASSWORD='uma-senha-local-com-12-ou-mais-caracteres'
java -cp target/test-classes:target/classes:$(cat /tmp/cp.txt) dev.oenzoalmeida.ledgerflow.dev.DevRunner --server.port=8080
```

Abra http://localhost:8080. Usuários de demonstração (todos com a senha definida acima): `admin@demo.test` (administrador), `analista@demo.test`, `auditor@demo.test`, `plataforma@demo.test` (administrador da plataforma, sem acesso ao razão).

### Com um PostgreSQL próprio (as migrações Flyway rodam sozinhas na inicialização)

```
createdb ledgerflow     # ou use o container: docker run -e POSTGRES_PASSWORD=... -p 5432:5432 postgres:17
export DATABASE_URL=jdbc:postgresql://localhost:5432/ledgerflow DATABASE_USERNAME=... DATABASE_PASSWORD=...
export LEDGERFLOW_DEMO=true LEDGERFLOW_DEMO_PASSWORD='...'    # opcional; desligado por padrão
java -jar target/ledgerflow-0.1.0-SNAPSHOT.jar
```

### Docker

```
export LEDGERFLOW_DB_PASSWORD='...' LEDGERFLOW_DEMO=true LEDGERFLOW_DEMO_PASSWORD='...'
docker compose up --build
```

`Dockerfile` e `docker-compose.yml` não são executados localmente (sem Docker no ambiente de desenvolvimento); o workflow `docker-smoke.yml` os valida em runner descartável do GitHub. A imagem usa usuário sem privilégios e healthcheck em `/login`.

### Benchmarks e teste de carga

```
./mvnw -Dtest=LedgerBenchmark -Dlf.bench.n=10000 test          # volume no banco (ver docs/ledgerflow/07-benchmarks.md)
LEDGERFLOW_PASSWORD='...' python3 scripts/loadtest.py http://localhost:8080 8   # carga HTTP, somente biblioteca padrão
```

Rode a carga apenas contra um ambiente local e isolado.

### Varreduras de segurança

```
python3 scripts/secretscan.py          # padrões de segredo no histórico Git; imprime arquivo e contagem, nunca o valor
./mvnw -q dependency:list -DincludeScope=runtime -DoutputFile=deps.txt   # lista para consulta no osv.dev (ver docs/ledgerflow/08)
```

## Documentação

`docs/ledgerflow/`: auditoria inicial, arquitetura, design system, publicação, limitações, skills aplicadas, rotação de credenciais (documentada, não executada), runbook de publicação e rollback, benchmarks, revisão de segurança, fila de processamentos, auditoria funcional, correções das rodadas 3 e 4 (gatilhos PostgreSQL testados, migração V6, sessões encerradas na troca de senha) e `evidence/` (capturas de tela reais, resultados de acessibilidade, carga e varreduras).

`docs/legado-pratoja/`: documentos do sistema original (PratoJá), mantidos apenas como registro histórico.

## Arquitetura (resumo)

```
Navegador ── Spring MVC + Thymeleaf ── serviços (razão, conciliação, importação, painel)
                                          │
                                          ├── PostgreSQL (dados, triggers de integridade, auditoria imutável)
                                          └── fila `jobs` (FOR UPDATE SKIP LOCKED) ◄── worker interno (a cada 2 s)
```
