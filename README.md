# LedgerFlow

Plataforma de **livro-razão e conciliação bancária** para pequenas organizações, evoluída a partir do repositório PratoJá (a história do PratoJá continua neste repositório; o estado original está preservado no branch `preserve/pratoja-original-bb94b63`).

> **Estado honesto:** este branch é a Etapa 01 da transformação e está em **PR rascunho**. Tudo roda com dados sintéticos, sem dinheiro real. Não há deploy, não há banco de produção e nada aqui publica imagem. Limitações conhecidas estão em `docs/ledgerflow/08-revisao-de-seguranca.md`.

## O que existe

- Lançamentos de partidas dobradas em PostgreSQL, com valores em `NUMERIC(19,2)` e `Money` (escala 2, HALF_EVEN), idempotência por chave, estorno único e imutabilidade garantidas por triggers.
- Isolamento por organização com chaves estrangeiras compostas; papéis `ORG_ADMIN`, `ANALYST` e `AUDITOR`. Quem não é membro recebe 404; papel insuficiente recebe 403; o administrador da plataforma não lê razão sem vínculo.
- Login por formulário, CSRF por sessão, sem "lembrar-me", cabeçalhos de segurança com CSP, limite de 5 tentativas por 10 minutos por IP e e-mail.
- Importação de extratos CSV e OFX (sem parser XML, até 2 MB e 5.000 linhas), com prévia, deduplicação por linha e por arquivo, e confirmação em uma transação.
- Conciliação: sugestões sem ambiguidade podem ser confirmadas em lote; casos ambíguos só manualmente; divergências listadas dos dois lados.
- Trilha de auditoria somente de inclusão, balancete e exportação CSV com neutralização de fórmulas.
- Interface em pt-BR (Thymeleaf), sem JavaScript próprio.

## Como rodar

Requisitos: Java 21. Os testes sobem um PostgreSQL 17 embutido, sem banco externo.

```
./mvnw test
```

Execução local com dados fictícios (nunca em produção):

```
export LEDGERFLOW_DEMO_PASSWORD='uma-senha-local-com-12+-caracteres'
# classe de apoio em src/test: dev.oenzoalmeida.ledgerflow.dev.DevRunner (PostgreSQL embutido, porta 54329)
```

Em um ambiente real, configure `DATABASE_URL`, `DATABASE_USERNAME` e `DATABASE_PASSWORD` por variáveis de ambiente. O modo demonstração (`LEDGERFLOW_DEMO=true`) fica desligado por padrão e exige senha explícita.

## Documentação

`docs/ledgerflow/`: identidade visual, benchmarks (1k/10k/100k), revisão de segurança e procedimento de rotação de credenciais (documentado, não executado).
