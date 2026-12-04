# Identidade visual e design system do LedgerFlow

Aplicação das diretrizes de *Frontend Design* (Anthropic) e *Web Design Guidelines* (Vercel). Fontes e versões em `05-skills.md`.

## Plano de design (revisado contra o briefing)

Assunto: software de conciliação financeira para analistas e auditores. Tarefa principal: encontrar o que não fecha e decidir. Tom: sóbrio, denso e legível, sem marketing.

Escolhas feitas para este produto, e o que foi descartado por ser padrão genérico:
- **Descartado**: fundo creme com serifada e terracota (era a identidade antiga do PratoJá, e é um padrão genérico), fundo preto com acento neon, cartões idênticos com sombra, degradês, rótulos em caixa alta com marcadores numerados, hero com número grande e degradê.
- **Elemento memorável**: o *razão em duas colunas*. Débito à esquerda, crédito à direita, uma régua vertical central, e o saldo da diferença sempre visível. É também a ideia do símbolo: duas barras de alturas iguais deslocadas, ligadas por um fluxo.
- **Estrutura como informação**: bordas e linhas existem para separar colunas contábeis e totais, não para decorar.

## Cores

| Token | Valor | Uso | Contraste |
|---|---|---|---|
| `--lf-navy-900` | `#142C45` | texto principal, navegação lateral | 13,23:1 sobre `#F4F7FA` |
| `--lf-blue-700` | `#245B78` | links, ações secundárias | 7,39:1 sobre branco; 6,87:1 sobre `#F4F7FA` |
| `--lf-green-500` | `#36C9A2` | destaque **somente sobre azul escuro** ou como preenchimento sem texto | 6,8:1 sobre `#142C45`; 2,09:1 sobre branco (não usar como texto sobre claro) |
| `--lf-green-700` | `#1B7F67` | positivo/conciliado em fundo claro | 4,91:1 sobre branco; 4,57:1 sobre `#F4F7FA` |
| `--lf-amber-700` | `#8A5A00` | pendente | 5,93:1 sobre branco |
| `--lf-red-700` | `#B3261E` | divergência | 6,54:1 sobre branco |
| `--lf-slate-600` | `#5B6B7B` | texto secundário | 5,48:1 sobre branco; 5,09:1 sobre `#F4F7FA` |
| `--lf-bg` | `#F4F7FA` | fundo | |
| `--lf-surface` | `#FFFFFF` | superfícies | |

Razões de contraste calculadas pela fórmula de luminância relativa da WCAG. A paleta sugerida pelo Enzo foi mantida; foram acrescentados verde, âmbar e vermelho escuros para estados em fundo claro, porque `#36C9A2` não atinge 4,5:1 sobre claro. Estados nunca dependem só de cor: sempre têm texto e ícone (conciliado, pendente, divergente).

## Tipografia

Uma família: **IBM Plex Sans** (licença OFL, auto-hospedada, sem CDN). Valores monetários e datas usam `font-variant-numeric: tabular-nums` e alinhamento à direita, para as casas decimais alinharem. Escala: 12, 14 (base), 16, 20, 24, 32 px. Comprimento de linha máximo de 72 caracteres em texto corrido.

## Espaço, forma e movimento

Escala de espaçamento de 4 px (4, 8, 12, 16, 24, 32, 48). Raios: 2 px em campos, tabelas e barras de status; 6 px em diálogos. Sem sombras decorativas; elevação só em diálogos e menus. Movimento apenas como resposta a ação (abrir diálogo, confirmar conciliação, 150 ms) e `prefers-reduced-motion` desliga tudo.

## Componentes

Botão (primário, secundário, perigoso), campo com rótulo visível e mensagem de erro associada por `aria-describedby`, tabela com cabeçalho fixo e coluna de valor à direita, badge de status com texto e ícone, diálogo modal com foco preso e retorno de foco, alerta (`role="status"` ou `role="alert"`), dica (`tooltip` acessível por teclado), paginação, indicador (número, rótulo, variação), gráfico (SVG gerado no servidor a partir de dados reais), estados de carregamento, vazio (diz o que fazer a seguir), erro (diz o que houve e como corrigir) e sucesso. Textos de interface: pt-BR, frase com inicial maiúscula, verbo na ação ("Salvar lançamento", e a confirmação diz "Lançamento salvo"). Datas `dd/MM/aaaa`, moeda `R$ 1.234,56`.

## Layout

Navegação lateral fixa em telas ≥ 1024 px; em telas menores, menu recolhível com botão rotulado. Tabelas em 320 e 390 px viram lista de linhas empilhadas com rótulo por campo. Pontos de teste: 320, 390, 768, 1024, 1440 e 1920 px (**testes ainda não executados**, ver limitações).

## Ativos de marca (`brand/`)

Símbolo, versão horizontal para fundo claro e escuro, símbolo para fundo claro e escuro, `favicon.svg` e imagem de apresentação 1280x640 (`ledgerflow-social-preview.svg`, com versão PNG 1280x640 entregue à parte, fora do repositório, porque o envio pela interface web renomeou o arquivo). Todos em SVG original, sem fontes ou imagens de terceiros. O PNG foi gerado do SVG com uma fonte sem serifa de reserva, porque a IBM Plex Sans não estava instalada no ambiente de geração. O logotipo em texto usa `IBM Plex Sans, Arial, sans-serif`. **Não são capturas de tela da aplicação**, que ainda não existe.

## Revisão contra as diretrizes da Vercel (apenas os ativos e este documento)

Verificado por inspeção: SVGs com `role="img"` e `<title>`; contraste calculado; sem dependência de cor isolada. Não aplicável ainda: foco visível, formulários, navegação por teclado, `prefers-reduced-motion`, que dependem das telas e estão registrados como requisitos.

## Rodada 2: identidade e sistema de design (atual)

- **Símbolo único**: o mesmo SVG de `brand/` é usado no app (`/img/symbol-*.svg`), no favicon e nas imagens institucionais. Não há mais o monograma "LF".
- **Tipografia**: pilha de fontes do sistema (sem fontes externas e sem arquivo de fonte embutido). IBM Plex não foi embutida.
- **Paleta**: marinho `#142C45`, azul `#245B78`, menta `#36C9A2` (somente sobre marinho), verde `#1B7F67` para estados positivos em fundo claro, âmbar `#8A5A00`, vermelho `#B3261E`, ardósia `#5B6B7B`, fundo `#F4F7FA`. Estados sempre com texto, nunca só cor.
- **Componentes**: menu lateral por módulo (recolhível no desktop, gaveta acessível no celular), cabeçalho compacto, KPIs, cartões, tabelas com legenda e rolagem horizontal focável, filtros, paginação, estados vazios, tags de situação, seletor de arquivo, gráficos SVG com tabela alternativa.
- **Ícones**: sprite próprio (`/img/icons.svg`), desenhado neste projeto.
- **Referências estudadas** (padrões, sem copiar identidades): Carbon Design System, diretrizes de tabela de dados (https://www.carbondesignsystem.com/building-blocks/core/components/data-table/guidelines); padrões de tela de conciliação (https://appmaster.io/blog/reconciliation-screen-ui-patterns); guias de painel administrativo (https://tessera-ds.ch/guides/admin-dashboard-design).
- **CSP**: `style-src 'self'` e `script-src 'self'`: não há estilo nem script em linha; larguras vêm de atributos SVG e classes.
