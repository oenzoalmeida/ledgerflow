# Revisao de seguranca (estado real em 03/12/2026)

Cada linha diz o que foi feito, o que foi comprovado e o que continua aberto.

| Achado da auditoria | Estado | Evidencia |
|---|---|---|
| Politica de precisao e arredondamento monetario | Feito para o nucleo novo | `Money`: escala 2, HALF_EVEN, `allocate` sem perder centavos; `MoneyTests` executados. O codigo antigo do PratoJa (BigDecimal solto) nao foi migrado. |
| Integridade transacional | Feito para o nucleo novo | Triggers deferidos no PostgreSQL exigem lancamento balanceado e no minimo duas linhas; imutabilidade de linhas; `LedgerPostgresTests` em PostgreSQL 17 real. |
| Isolamento entre organizacoes | Feito para o nucleo novo e telas Painel/Razao | FKs compostas (organization_id) e consultas sempre filtradas; testes de isolamento em PG real e nas telas. |
| Concorrencia | Feito para lancamento e conciliacao | Corrida de idempotencia e confirmacao concorrente de match decididas por UNIQUE; testes executados. Sem teste de carga concorrente. |
| Remember-me | Removido | `SecurityConfig`, telas de login, propriedades e teste removidos. A tabela `persistent_logins` da migration V13 continua existindo (migration antiga nao foi reescrita). |
| devtools e console H2 | Removidos do pom | `spring-boot-devtools` e `spring-boot-h2console` removidos. O H2 continua como dependencia de runtime e dos testes do codigo antigo. |
| Postgres-first, migrations duplicadas | ABERTO | O app antigo ainda tem `db/migration`, `db/migration-h2` e `db/migration-postgres`. A linha unica so existe para o nucleo novo (`db/ledgerflow`). |
| CSRF | Revisado, sem mudanca | O token e `CookieCsrfTokenRepository.withHttpOnlyFalse()`. As telas de formulario enviam `_csrf` em campo oculto e o JS (`app.js`, `cart.js`) usa o campo e, como alternativa, le o cookie `XSRF-TOKEN`. O cookie legivel por JS e o padrao do double-submit e so ajuda um atacante que ja tenha XSS. Decisao pendente: trocar para repositorio em sessao (HttpOnly) exige ajustar o JS do carrinho e testar; nao foi feito. O webhook do Mercado Pago e isento de CSRF e depende de assinatura HMAC. |
| Autenticacao e papeis do LedgerFlow | ABERTO | As rotas `/app/{org}/**` nao estao ligadas ao Spring Security nem a papeis; o controller esta fora do escaneamento da aplicacao. Nao ha ainda mapeamento usuario-organizacao. |
| Credenciais expostas | Procedimento escrito, nao executado | Ver `06-rotacao-de-credenciais.md`. |
| Workflows | Revisados | `build-image.yml`: so disparo manual, sem login, sem push de imagem, sem redeploy. `ci.yml`: permissao `contents: read`, sem segredos, so testes, roda em `feat/**` e PRs. `verify-restore-doc.yml` continua desativado e nao foi revisado. |
| Limite de taxa | Mantido | Os limitadores existentes do PratoJa continuam; nada novo para as rotas do LedgerFlow. |
