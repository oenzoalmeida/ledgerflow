# Rodada 4: estabilização final

Escopo: somente estabilização. Sem novas funcionalidades e sem novo redesign.

1. **Sessões**: um filtro compara, a cada requisição, o hash de senha e o estado ativo do usuário com o banco. Troca de senha, redefinição por link e desativação encerram as sessões abertas (redirecionamento para `/login?sessaoEncerrada`). Isso substitui a limitação antiga registrada na rodada 3.
2. **Gatilhos PostgreSQL**: `PostgresTriggerTests` testa por SQL direto conta inativa (P0003), estorno (espelho, data anterior, estorno de estorno, P0004), conciliação (valor e sinal, P0006) e concorrência (estornos simultâneos, conciliações simultâneas, lançamento contra inativação). A migração `V6__ledgerflow_account_lock.sql` usa `FOR SHARE` no gatilho de conta inativa, fechando a corrida entre lançar e inativar; `setAccountActive` é transacional.
3. **Datas**: formulários usam texto `dd/mm/aaaa` (com padrão e mensagem de erro); o servidor aceita `dd/mm/aaaa` e ISO.
4. **Painel**: texto do KPI "Com sugestão" reescrito.
5. **Layout**: alinhamento de formulários e botões; gráficos com menos altura morta e barras mais largas; botões quebram linha em telas de até 480 px.
6. **Dados de demonstração**: faixa visível "Dados fictícios de demonstração" em organizações com "(demo)". Datas do seed (03/11 a 17/11/2026) e do CSV de teste ficam no passado em relação a 04/12/2026.
7. **Docker smoke**: novo passo faz login real por HTTP (CSRF, cookie) e confere o painel da organização demo. O workflow roda em runner descartável do GitHub Actions.

Limitações: o Docker não foi executado localmente, apenas no GitHub Actions; a pontuação de conciliação é heurística; a rotação das credenciais antigas continua com o proprietário.

## Acabamento pontual de fechamento (04/12/2026)

Sem funcionalidade nova: eixos dos gráficos com fonte maior no celular e unidade no título; indicadores da conciliação em 4 colunas (desktop), 2 (tablet) e 1 (celular); seletores de papel sem corte de texto; sombra lateral indicando rolagem interna das tabelas no celular. Veja `13-publicacao-runbook.md` para o procedimento de publicação, a auditoria de workflows e as credenciais a rotacionar.
