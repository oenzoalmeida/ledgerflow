# Skills consideradas

Verificadas na fonte oficial em 2026-12-03 via API pública do GitHub.

| Skill | Fonte | Commit do repositório | Licença | Situação |
|---|---|---|---|---|
| frontend-design | https://github.com/anthropics/skills/tree/main/skills/frontend-design | `6e83444ffacecd38b93d1be8381967de84a427f6` | Apache 2.0 (`LICENSE.txt` da skill) | Lida por inteiro e **aplicada manualmente**: plano de design, descarte de padrões genéricos, tipografia, redação de interface. Contém só `SKILL.md` e licença, sem scripts. Não instalada no ambiente. |
| web-design-guidelines | https://github.com/vercel-labs/agent-skills/tree/main/skills/web-design-guidelines | `5a37a6329fbad3666c3207392a6a7c0110e92efb` | O repositório não declara licença na API; a skill remete às regras em `vercel-labs/web-interface-guidelines` (commit `434b7f91364665f2f733b310ec54809bf8f37937`) | Leitura do `SKILL.md`. Auditoria de UI **ainda não aplicada**, pois não há UI. Não instalada. |
| webapp-testing | https://github.com/anthropics/skills/tree/main/skills/webapp-testing | `6e83444ffacecd38b93d1be8381967de84a427f6` | Apache 2.0 (`LICENSE.txt` da skill) | Inclui `scripts/` e `examples/` que executam Playwright. **Não instalada nem executada**: depende de executar código, hoje suspenso. |

Nenhum script de skill foi executado. Nada foi instalado globalmente. Nenhuma skill específica de outra tecnologia foi considerada.

## Aplicação real na rodada 2

- **frontend-design**: direção visual própria (marinho/menta, símbolo do livro-razão), hierarquia tipográfica, layout de painel e login com identidade, sem estética genérica.
- **web-design-guidelines**: revisão de foco visível, alvos de toque, `aria-current`, rótulos, estados de carregamento e erro, `prefers-reduced-motion`, tabelas com legenda, contraste.
- **webapp-testing**: Playwright com Chrome real contra o app em execução, 6 larguras (320, 390, 768, 1024, 1440, 1920), captura de tela de todas as telas, axe-core (WCAG 2.0/2.1/2.2 A e AA) e checagem de rolagem horizontal. Resultado em `evidence/a11y-axe-6-viewports.json`.
