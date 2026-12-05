# LedgerFlow

Plataforma multiorganização de livro-razão em partidas dobradas e conciliação bancária, para pequenas organizações. Java 21, Spring Boot, PostgreSQL e Flyway.

**Demonstração:** https://ledgerflow-demo-oe-ecbweqg6engeg4hx.brazilsouth-01.azurewebsites.net

Acesso à demonstração: `admin@demo.test`, senha `Demo-LedgerFlow-2026`. A senha é pública, e a demonstração restaura os dados de exemplo a cada reinício e a cada 3 horas. Lançamentos feitos por visitantes são apagados, e troca de senha, equipe e área da plataforma ficam somente leitura. A hospedagem tem cota diária de CPU e de saída de dados, e o primeiro acesso após um período parado pode demorar. Detalhes em [docs/ledgerflow/demonstracao-publica.md](docs/ledgerflow/demonstracao-publica.md).

![Painel](docs/ledgerflow/evidence/screenshots/painel-1440.png)

## Funcionalidades

- **Razão:** lançamentos de partidas dobradas em `NUMERIC(19,2)`, idempotência por chave, estorno único e imutabilidade garantida por triggers. Filtros por texto, período, conta e tipo, com paginação.
- **Plano de contas** por organização: criação, edição, inativação (só com saldo zero) e marcação de conta bancária.
- **Importação** de extratos CSV e OFX, com prévia e deduplicação. A gravação roda numa fila persistente no PostgreSQL.
- **Conciliação** com critérios explicados na tela, parâmetros por organização e confirmação manual ou em lote. A pontuação é uma heurística de similaridade, não uma probabilidade.
- **Divergências**, **relatórios** (balancete, DRE, balanço e razão por conta, com exportação CSV que neutraliza fórmulas) e **auditoria** somente de inclusão, com filtros.
- **Organizações, equipe e papéis** (`ORG_ADMIN`, `ANALYST`, `AUDITOR`), configurações e área da plataforma. Quem não é membro de uma organização recebe 404, e papel insuficiente recebe 403.
- **Painel** com indicadores e gráficos calculados no banco, com SVG gerado no servidor.
- Interface em português do Brasil, Thymeleaf, CSS e JavaScript próprios, sem CDN nem fontes externas, e CSP restritiva (`script-src 'self'`, `style-src 'self'`).

## Arquitetura

```
Navegador ── Spring MVC + Thymeleaf ── serviços (razão, conciliação, importação, painel)
                                          │
                                          ├── PostgreSQL (dados, triggers de integridade, auditoria imutável)
                                          └── fila `jobs` (FOR UPDATE SKIP LOCKED) ◄── worker interno (a cada 2 s)
```

Detalhes em [docs/ledgerflow/arquitetura.md](docs/ledgerflow/arquitetura.md).

## Tecnologias

Java 21, Spring Boot, Spring MVC, Spring Security, Thymeleaf, JDBC, Flyway, PostgreSQL 17, Maven, JUnit 5, Docker e GitHub Actions.

## Como rodar

Requisito: Java 21. Os testes e o modo de desenvolvimento sobem um PostgreSQL 17 embutido, sem instalar nada.

### Compilar e testar

```
./mvnw -B verify                  # 102 testes, incluindo PostgreSQL real, concorrência e fila
./mvnw -B -DskipTests package     # gera target/ledgerflow-0.1.0-SNAPSHOT.jar
```

### Execução local com dados de exemplo (PostgreSQL embutido, sem Docker)

```
./mvnw -q -DskipTests test-compile dependency:build-classpath -Dmdep.outputFile=/tmp/cp.txt -Dmdep.includeScope=test
export LEDGERFLOW_DEMO_PASSWORD='uma-senha-local-com-12-ou-mais-caracteres'
java -cp target/test-classes:target/classes:$(cat /tmp/cp.txt) dev.oenzoalmeida.ledgerflow.dev.DevRunner --server.port=8080
```

Abra http://localhost:8080. Usuários de exemplo, todos com a senha definida acima: `admin@demo.test` (administrador), `analista@demo.test`, `auditor@demo.test` e `plataforma@demo.test` (administrador da plataforma, sem acesso ao razão).

### Com um PostgreSQL próprio

As migrações Flyway rodam sozinhas na inicialização.

```
createdb ledgerflow     # ou: docker run -e POSTGRES_PASSWORD=... -p 5432:5432 postgres:17
export DATABASE_URL=jdbc:postgresql://localhost:5432/ledgerflow DATABASE_USERNAME=... DATABASE_PASSWORD=...
export LEDGERFLOW_DEMO=true LEDGERFLOW_DEMO_PASSWORD='...'    # opcional; desligado por padrão
java -jar target/ledgerflow-0.1.0-SNAPSHOT.jar
```

### Docker

```
export LEDGERFLOW_DB_PASSWORD='...' LEDGERFLOW_DEMO=true LEDGERFLOW_DEMO_PASSWORD='...'
docker compose up --build
```

A imagem usa usuário sem privilégios e healthcheck em `/login`. O workflow `docker-smoke.yml` valida Dockerfile, Compose, migrações, login, persistência e encerramento em um runner descartável do GitHub.

### Variáveis de ambiente

| Variável | Função | Padrão |
|---|---|---|
| `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD` | Conexão com o PostgreSQL | banco local `ledgerflow` |
| `LEDGERFLOW_DEMO`, `LEDGERFLOW_DEMO_PASSWORD` | Cria as organizações e usuários de exemplo (senha com 12 caracteres ou mais) | desligado |
| `LEDGERFLOW_DEMO_PUBLIC`, `LEDGERFLOW_DEMO_RESET_HOURS` | Modo de demonstração pública: restaura os dados e bloqueia troca de senha, equipe e plataforma | desligado, 3 horas |
| `LEDGERFLOW_TRUSTED_PROXY_HOPS`, `LEDGERFLOW_TRUSTED_PROXY_HEADER` | Proxies confiáveis à frente da aplicação, usados pelo limitador de login | 0, `X-Forwarded-For` |

## Testes

- 102 testes automatizados (JUnit 5) em PostgreSQL 17 real: integridade do razão e triggers, estorno único, idempotência, concorrência, conciliação, importação CSV e OFX, fila de processamentos, papéis e isolamento entre organizações, sessões, limitador de login, relatórios e exportação CSV, e texto público.
- Integração contínua: `ci.yml` (suíte completa e testes dependentes de PostgreSQL) e `docker-smoke.yml`.
- Verificação de acessibilidade com axe-core e de rolagem horizontal entre 320 e 1920 px, em `docs/ledgerflow/evidence/`.

### Benchmarks, carga e varreduras

```
./mvnw -Dtest=LedgerBenchmark -Dlf.bench.n=10000 test                         # volume no banco
LEDGERFLOW_PASSWORD='...' python3 scripts/loadtest.py http://localhost:8080 8   # carga HTTP
python3 scripts/secretscan.py                                                    # padrões de segredo no histórico Git
```

Rode a carga apenas contra um ambiente local e isolado. Resultados em [docs/ledgerflow/desempenho.md](docs/ledgerflow/desempenho.md).

## Documentação

Em `docs/ledgerflow/`: [arquitetura](docs/ledgerflow/arquitetura.md), [design system](docs/ledgerflow/design-system.md), [convenções contábeis dos relatórios](docs/ledgerflow/convencoes-contabeis.md), [fila de processamentos](docs/ledgerflow/fila-de-processamentos.md), [segurança](docs/ledgerflow/seguranca.md), [desempenho](docs/ledgerflow/desempenho.md), [demonstração pública](docs/ledgerflow/demonstracao-publica.md), mais `brand/` (identidade visual) e `evidence/` (capturas de tela, acessibilidade, carga e dependências).

## Limitações

- Não há banco de produção próprio nem publicação de imagem: o projeto roda localmente ou na demonstração.
- Os relatórios usam convenções simplificadas e não substituem a contabilidade oficial.
- O limitador de login é em memória e de instância única.
- Não há envio de e-mail: a redefinição de senha usa um link de uso único gerado por um administrador.
- A pontuação de conciliação é uma heurística e depende dos parâmetros de cada organização.

## Licença

MIT. Veja [LICENSE](LICENSE).
