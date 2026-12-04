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


## Atualização: aplicação reescrita (login, papéis, importação)

Executado em 03/12/2026 neste branch, com dados sintéticos:

- Suite completa (`mvn test`, limpa): 36 testes, 0 falhas. Os 115 testes do PratoJá original saíram junto com o código de restaurante removido; o baseline original na `main` continua em 115 testes verdes.
- `AppFlowTests` cobre: anônimo redirecionado ao login, POST sem CSRF recusado (403), senha errada, auditor sem escrita (403), não membro e administrador da plataforma sem vínculo (404), membro fora da plataforma (403), prévia e confirmação de CSV com deduplicação do mesmo arquivo, neutralização de fórmula no CSV do balancete, conciliação automática e limite de tentativas.
- Acessibilidade: axe-core (wcag2a, wcag2aa, wcag21a, wcag21aa, wcag22aa) com 0 violações nas 9 telas autenticadas em 390 e 1440 px e na tela de login em 390 px. Verificação de rolagem horizontal: nenhuma em 320, 390, 768, 1024, 1440 e 1920 px. Isso não substitui revisão manual com leitor de tela, que não foi feita.
- Limites conhecidos: fonte IBM Plex Sans não está embutida (arquivos binários não foram enviados pela rota web); a interface usa a pilha de fontes do sistema. O lote de importação não tem fila persistente nem novas tentativas; a confirmação é uma única transação. Sem teste de carga HTTP.

## Rodada 2: verificações executadas

- **Dependências**: 66 dependências de runtime (`evidence/deps-runtime.txt`) consultadas no osv.dev em 2026-12-03 (a consulta foi validada com um pacote sabidamente vulnerável, log4j-core 2.14.1, que retornou achados). Resultado: **0 vulnerabilidades conhecidas** para as versões usadas. É uma fotografia do dia; repita periodicamente.
- **Segredos no histórico Git**: `scripts/secretscan.py` varreu os 373 commits de todos os branches com padrões de chaves privadas, tokens (AWS, GitHub, Slack, Brevo), URLs com credencial, senhas em propriedades e chaves YAML. 9 achados, todos em fixtures de teste do PratoJá original (bancos H2 em memória, senhas de teste) ou em documentação com exemplo. Nenhuma credencial real foi identificada por esses padrões. Resultado sem valores: `evidence/secretscan-result.txt`. **Limite**: é varredura por padrões, não prova ausência. O incidente de credenciais em arquivos de configuração (DB e SMTP) registrado fora do repositório **continua pendente de rotação por Enzo**; nenhuma credencial de produção foi tocada e o histórico não foi reescrito.
- **Isolamento e permissões** (testes em `AppFlowTests`): outra organização recebe 404 em todas as telas e no POST de contas; papel insuficiente, 403; POST sem CSRF, 403; último administrador não pode ser rebaixado nem removido.
- **Integridade**: idempotência de lançamento, estorno único, soma de débitos igual à de créditos, concorrência de lançamentos (`LedgerPostgresTests`).
- **Entrada hostil**: busca com curingas LIKE, aspas e tentativa de injeção de SQL (parâmetros nomeados, curingas escapados); upload com nome de caminho, vazio, acima de 2 MB e com fórmulas; nada é gravado e nenhuma resposta é 5xx. CSV de relatório neutraliza fórmulas.
- **Fila**: `JobQueueTests` (PostgreSQL real): chave de idempotência, 6 workers concorrentes sem processamento duplicado em 60 jobs, tentativas limitadas, recuperação de reserva vencida.
- **Logs**: o worker registra apenas o nome da classe da exceção; erros de job guardam no máximo 500 caracteres de mensagem; nenhum corpo de arquivo ou senha é registrado.
- **Abuso**: limite de tentativas de login por IP e e-mail (teste existente); upload limitado a 2 MB e 5.000 linhas; relatório de razão por conta limitado a 2.000 linhas.
- **Não feito**: teste de penetração externo, análise de fuzzing da camada OFX além dos casos acima, limite de taxa geral por usuário fora do login.
