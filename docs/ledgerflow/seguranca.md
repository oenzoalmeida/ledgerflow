# Segurança

Este documento descreve os controles implementados e o que não foi coberto.

## Controles

| Área | Implementação | Verificação |
|---|---|---|
| Valores monetários | `Money`: escala 2, `HALF_EVEN`, rateio sem perder centavos | `MoneyTests` |
| Integridade do razão | Triggers exigem lançamento balanceado com no mínimo duas linhas, bloqueiam alteração e exclusão e impedem segundo estorno | `LedgerPostgresTests`, `PostgresTriggerTests` em PostgreSQL 17 |
| Isolamento entre organizações | `organization_id` em todas as tabelas, chaves compostas e consultas sempre filtradas. Quem não é membro recebe 404 | Testes de isolamento nas telas e no banco |
| Papéis | Leitura, escrita e administração por organização. Auditor não escreve (403). Administrador da plataforma não lê lançamentos | `AppFlowTests` |
| Autenticação | Formulário com BCrypt (custo 12), sem "manter conectado", sessão de 30 minutos, cookie `HttpOnly` e `SameSite=Lax`, migração da sessão no login | `AppFlowTests` |
| Sessões | Troca ou redefinição de senha e inativação do usuário encerram as sessões abertas. Redefinição por link de uso único | `ContabilidadeESessoesTests` |
| Limitador de login | 5 falhas por IP e e-mail em 10 minutos, em memória. O IP vem da última entrada do cabeçalho do proxy confiável configurado | Testes do limitador e de ligação do cabeçalho |
| CSRF | Token em sessão, enviado em campo oculto. POST sem token recebe 403 | `AppFlowTests` |
| Cabeçalhos | CSP com `script-src 'self'` e `style-src 'self'`, `frame-ancestors 'none'`, `Referrer-Policy: no-referrer`, `X-Frame-Options: DENY` | Revisão de código e configuração |
| Entrada hostil | Parâmetros nomeados em SQL, curingas de busca escapados, upload limitado a 2 MB e 5.000 linhas, CSV exportado com neutralização de fórmulas, OFX sem parser XML | Testes automatizados de entrada inválida |
| Último administrador | Não pode ser rebaixado nem removido | `AppFlowTests` |
| Logs | O worker registra o nome da exceção; erros de job guardam no máximo 500 caracteres; não há corpo de arquivo nem senha em log | Revisão de código |
| Endpoints técnicos | O projeto não inclui Actuator, console H2 nem documentação de API; esses caminhos respondem 404 a usuários autenticados | Verificação na demonstração |
| Dependências | 66 dependências de runtime consultadas no osv.dev em 03/12/2026: nenhuma vulnerabilidade conhecida para as versões usadas (`evidence/deps-runtime.txt`) | Fotografia do dia; repita periodicamente |
| Segredos | `scripts/secretscan.py` varre o histórico Git por padrões de chaves, tokens e senhas e imprime apenas arquivo e contagem | Execute antes de publicar |

## Configuração em produção

- Credenciais vêm do ambiente (`DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD`), nunca do repositório.
- Atrás de um proxy, defina `LEDGERFLOW_TRUSTED_PROXY_HOPS` e `LEDGERFLOW_TRUSTED_PROXY_HEADER` conforme o que a hospedagem acrescenta ao cabeçalho. Sem isso vale só o endereço da conexão.
- O modo de demonstração (`LEDGERFLOW_DEMO`) vem desligado e exige uma senha definida no ambiente.

## Limites conhecidos

- O limitador de login é em memória e de instância única.
- Não houve teste de penetração externo nem fuzzing do OFX além dos casos de teste.
- Não há limite de taxa geral por usuário fora do login.
- A revisão de acessibilidade usou axe-core nas telas autenticadas e verificação de rolagem horizontal entre 320 e 1920 px. Não houve teste manual com leitor de tela.
