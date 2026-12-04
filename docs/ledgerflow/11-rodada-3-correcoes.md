# Rodada 3: correções da auditoria independente

Este documento resume o que mudou na rodada 3 e o que continua limitado. LedgerFlow é um projeto **acadêmico e de demonstração**. Os dados são fictícios (organização "Nexo Serviços Ltda (demo)"). Os relatórios não substituem contabilidade oficial.

## Convenções contábeis adotadas

- Partidas dobradas: todo lançamento tem ao menos duas linhas, ao menos um débito e um crédito, em contas distintas, e a soma dos débitos é igual à dos créditos. A regra vale na aplicação e é reforçada no banco (gatilhos adiados até o commit).
- Valores em `NUMERIC(19,2)` e `BigDecimal`; sem ponto flutuante. Máximo de 50 linhas por lançamento.
- Saldo de conta = débitos menos créditos ("débito positivo"). Por isso contas de passivo, patrimônio líquido e receita aparecem com sinal negativo no plano de contas e no balancete. Nas demonstrações (DRE e balanço) elas são apresentadas com valor natural positivo.
- Lançamentos são imutáveis. Correção é feita por estorno: espelho exato, uma vez só, sem estornar estorno e sem data anterior à do original (gatilhos no banco).
- Conta inativa preserva o histórico e não aceita novas linhas (estornos de lançamentos antigos continuam permitidos). Só é possível inativar conta com saldo zero.
- DRE: receitas menos despesas no período, pela data do lançamento. Regime simplificado, sem tributos, depreciação ou provisões.
- Balanço: posição acumulada até a data. O resultado acumulado (receitas menos despesas) entra no patrimônio líquido, sem lançamento de encerramento. A tela mostra a diferença entre ativo e passivo mais PL e avisa se não fechar.
- Balancete: saldo anterior, débitos, créditos e saldo final por conta no período.
- Filtros de período (`de`, `ate`) são validados de forma estrita. Tela e CSV usam o mesmo serviço e os mesmos parâmetros. Período inválido mostra aviso na tela e responde 400 no CSV.
- Isolamento: todas as consultas e rotas são por organização. Quem não é membro recebe 404.

## Fila de processamentos (item 1)

Renovação de reserva por batimento, fencing pelo número da tentativa, efeito de negócio e confirmação na mesma transação, conflito de conteúdo para a mesma chave de idempotência, retentativa manual sem zerar o contador (`UNIQUE(job_id, attempt)`, histórico preservado), mensagens de erro sanitizadas, retenção do arquivo importado (purga do payload após o prazo) e parada graciosa do worker. Detalhes em `09-fila-de-processamentos.md`. Testes: `JobQueueTests` e `JobQueueHardeningTests`.

## Indicadores (item 4)

O painel separa: pendentes, com sugestão, em revisão manual e divergentes. Acima de 20.000 pendências o cálculo detalhado é desligado e o painel mostra "Indisponível" (nunca zero); o total de pendentes continua exato por SQL. Conciliação e divergências são paginadas (15 por página).

## Senha e usuários (itens 3)

Sem serviço pago e sem envio de e-mail. Troca de senha exige a senha atual (mínimo de 12 caracteres). Redefinição: um administrador (da organização, para membros; da plataforma, para qualquer usuário) gera um link de uso único, válido por 30 minutos, mostrado uma única vez; só o hash SHA-256 do token fica no banco; gerar outro link invalida o anterior; a página pública tem limite de tentativas. Administrador de organização não gera link nem edita contas de administradores da plataforma.

## Segurança: o que foi e o que não foi verificado (item 7)

- A varredura automatizada de segredos do repositório não encontrou achados (`evidence/secretscan-result.txt`). Isso **não** confirma que as credenciais expostas do incidente antigo (PratoJá, Lightsail e Brevo) foram revogadas.
- A rotação dessas credenciais continua **pendente**. Nenhuma credencial antiga foi lida ou usada, e nada em produção foi alterado. O procedimento escrito está em `06-rotacao-de-credenciais.md`.

## Docker e infraestrutura (item 6)

Não há Docker no ambiente de desenvolvimento, então Dockerfile, Compose, init do Postgres, migrações, health check, persistência e SIGTERM **não foram executados localmente**. O workflow `.github/workflows/docker-smoke.yml` os valida em um runner descartável e gratuito do GitHub, sem publicar imagem, sem segredos e sem deploy. O resultado é a execução desse workflow no commit final.

## Limitações restantes

- Troca ou redefinição de senha não encerra sessões já abertas em outros aparelhos; elas expiram em 30 minutos de inatividade.
- Link de redefinição depende de o administrador entregá-lo por um canal seguro.
- Estado de gráficos em telas muito estreitas usa texto pequeno (o gráfico escala com a largura).
- Reconciliação continua heurística (pesos 0,5/0,3/0,2), nunca probabilidade.
- Sem encerramento de exercício, sem tributos, sem multimoeda e sem anexos em lançamentos.
- Teste de carga é local, de um único processo, e não representa produção.
