# Limitações e impedimentos desta entrega

Esta entrega contém **auditoria estática, projeto, identidade visual e plano**. Não contém aplicação LedgerFlow funcionando.

| Requisito da missão | Situação | Causa |
|---|---|---|
| Linha de base de testes do PratoJá | Impedimento técnico | Execução de código de projeto (Maven, testes) está suspensa até haver isolamento comprovado. |
| Código do LedgerFlow (módulos, telas, migrações) | Não iniciado | Sem como compilar ou testar, não há como afirmar que o código funciona. Escrever centenas de arquivos sem nenhuma validação e apresentá-los como entrega violaria "não apresentar funcionalidades incompletas como concluídas". |
| Testes unitários, de integração, PostgreSQL real, segurança | Impedimento técnico | Mesma causa. Dependem de executar código. |
| Playwright, capturas reais, auditoria visual | Impedimento técnico | Dependem da aplicação e de executar código. Nenhuma imagem gerada é apresentada como captura de tela. |
| Benchmarks e `EXPLAIN ANALYZE` | Impedimento técnico | Dependem da aplicação e de PostgreSQL. Nenhum número foi inventado. |
| CI revisado e verde | Pendente de decisão | O CI do PratoJá está desativado no GitHub. Reativá-lo, ou usar o runner descartável do GitHub Actions nesta branch, depende de autorização específica do Enzo (também por causa do build-image em PRs). |
| Publicação, renomeação, mudanças públicas | Não feito por ordem | Só após auditoria independente e aprovação. |
| Tag de preservação | Substituída por branch | A interface web não cria tag sem publicar uma release. Foi usada a branch `preserve/pratoja-original-bb94b63`. |

## O que foi entregue e é verificável por leitura

`00-auditoria-inicial.md`, `01-arquitetura.md`, `02-design-system.md`, `03-publicacao-e-ecossistema.md`, `05-skills.md` e os ativos em `brand/`.

## Pendências que dependem do Enzo

Autorização para CI/runner descartável nesta branch (ou outro ambiente isolado comprovado); rotação das credenciais do PratoJá expostas anteriormente; aprovação para as etapas públicas depois da auditoria independente.
