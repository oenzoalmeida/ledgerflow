# Auditoria funcional contra a missão original

| Requisito | Situação |
|---|---|
| Administração de organizações | Criar organização (plataforma); renomear (administrador da organização) |
| Usuários e permissões | Criar usuário (plataforma); incluir, alterar papel e remover acesso (equipe); guarda do último administrador |
| Plano de contas | Listar, criar e editar nome e marca bancária; **não há** exclusão nem inativação de conta |
| Criação de lançamentos | Formulário com chave de idempotência, validação e auditoria (partida simples: um débito e um crédito) |
| Estornos | Botão na lista; um estorno por lançamento |
| Filtros e paginação | Razão, extrato, auditoria e processamentos |
| Relatórios | Balancete (com CSV) e razão por conta (com CSV) |
| Configuração da conciliação | Janela, limiar, mínimo e margem por organização |
| Processamento em lote | Fila persistente (importação e conciliação automática) |
| Importação | CSV e OFX, prévia, seletor de arquivo acessível em pt-BR |

## Lacunas conhecidas (não escondidas)

- Lançamento com várias partidas (mais de dois itens) existe no serviço, mas **não na tela**.
- Sem exclusão/inativação de conta, sem recuperação de senha, sem edição de usuário depois de criado e sem troca de senha pela interface.
- Sem relatórios de DRE e balanço patrimonial.
- Sem paginação nas listas de sugestões de conciliação e de divergências (o painel limita a contagem a 20.000 pendências).
