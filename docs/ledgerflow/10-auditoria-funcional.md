# Auditoria funcional contra a missão original

| Requisito | Situação |
|---|---|
| Administração de organizações | Criar organização (plataforma); renomear (administrador da organização) |
| Usuários e permissões | Criar usuário (plataforma); incluir, alterar papel, editar nome e remover acesso (equipe); troca de senha; link de redefinição de uso único; guarda do último administrador |
| Plano de contas | Listar, criar, editar e inativar/reativar (só com saldo zero; histórico preservado; sem exclusão) |
| Criação de lançamentos | Formulário com chave de idempotência, validação e auditoria (partida simples: um débito e um crédito) |
| Estornos | Botão na lista; um estorno por lançamento |
| Filtros e paginação | Razão, extrato, auditoria e processamentos |
| Relatórios | Balancete (com CSV) e razão por conta (com CSV) |
| Configuração da conciliação | Janela, limiar, mínimo e margem por organização |
| Processamento em lote | Fila persistente (importação e conciliação automática) |
| Importação | CSV e OFX, prévia, seletor de arquivo acessível em pt-BR |

## Lacunas conhecidas (não escondidas)

Veja `11-rodada-3-correcoes.md` para o que foi corrigido na rodada 3 e as limitações restantes.

Veja também `12-rodada-4-estabilizacao.md`.
