# Identidade visual e design system

Software de conciliação financeira para analistas e auditores. Tarefa principal: encontrar o que não fecha e decidir. Tom sóbrio, denso e legível.

## Símbolo e marca

O símbolo são duas barras de alturas iguais, deslocadas e ligadas por um fluxo, que lembram o razão em duas colunas. O mesmo SVG de `brand/` é usado no app (`/img/symbol-*.svg`), no favicon e nas imagens de apresentação. A imagem de compartilhamento (1280x640) é `brand/ledgerflow-social-preview.svg`. Todos os ativos são SVG originais, sem fontes nem imagens de terceiros.

## Cores

| Token | Valor | Uso | Contraste |
|---|---|---|---|
| marinho | `#142C45` | texto principal e navegação lateral | 13,23:1 sobre `#F4F7FA` |
| azul | `#245B78` | links e ações secundárias | 7,39:1 sobre branco |
| menta | `#36C9A2` | destaque somente sobre marinho, ou preenchimento sem texto | 6,8:1 sobre marinho |
| verde | `#1B7F67` | positivo ou conciliado em fundo claro | 4,91:1 sobre branco |
| âmbar | `#8A5A00` | pendente | 5,93:1 sobre branco |
| vermelho | `#B3261E` | divergência | 6,54:1 sobre branco |
| ardósia | `#5B6B7B` | texto secundário | 5,48:1 sobre branco |
| fundo | `#F4F7FA` | fundo da aplicação | |

Razões calculadas pela fórmula de luminância relativa da WCAG. O menta não atinge 4,5:1 sobre fundo claro, por isso não é usado como texto nele. Estados nunca dependem só de cor: sempre têm texto e ícone.

## Tipografia

Pilha de fontes do sistema, sem fontes externas e sem CDN. Valores monetários e datas usam `font-variant-numeric: tabular-nums` e alinhamento à direita. Escala de 12, 14 (base), 16, 20, 24 e 32 px.

## Espaço, forma e movimento

Escala de espaçamento de 4 px. Raios de 2 px em campos, tabelas e barras de status e de 6 px em diálogos. Sem sombras decorativas. Movimento apenas como resposta a ação, e `prefers-reduced-motion` desliga as animações.

## Componentes

Menu lateral por módulo (recolhível no desktop, gaveta no celular), cabeçalho compacto, indicadores, cartões, tabelas com legenda e rolagem horizontal focável, filtros, paginação, estados vazios, tags de situação, seletor de arquivo e gráficos SVG gerados no servidor com tabela alternativa. Ícones em sprite próprio (`/img/icons.svg`). Textos em pt-BR, datas `dd/MM/aaaa` e moeda `R$ 1.234,56`.

## Layout

Navegação lateral fixa a partir de 1024 px. Abaixo disso, menu recolhível com botão rotulado, e as tabelas viram listas empilhadas com rótulo por campo. Larguras verificadas: 320, 390, 768, 1024, 1440 e 1920 px, sem rolagem horizontal. Capturas em `evidence/screenshots/`.

## Acessibilidade

Verificação com axe-core (WCAG 2.0, 2.1 e 2.2, níveis A e AA) sem violações nas telas autenticadas em 390 e 1440 px e na tela de login em 390 px (`evidence/a11y-axe-6-viewports.json`). Foco visível, `aria-current` na navegação, campos com rótulo e mensagem de erro associada, tabelas com legenda. A CSP (`style-src 'self'`, `script-src 'self'`) impede estilo e script em linha. Não houve teste manual com leitor de tela.
