# Preparação para publicação: runbook, auditoria de workflows e pendências

Estado: PREPARADO, NADA EXECUTADO. Nenhum merge, renomeação, deploy, alteração de produção ou custo. Nenhuma credencial foi lida, usada ou reproduzida.

## 1. Credenciais a rotacionar (responsabilidade do proprietário)

Origem: o incidente de 24/11/2026, em que uma saída de agente exibiu duas senhas do PratoJá. A varredura de padrões no histórico Git e na árvore não encontrou nenhum segredo real (`docs/ledgerflow/evidence/secretscan-result.txt` e nova varredura de 04/12), o que indica que a exposição foi no log do agente, não no repositório. Isso não prova revogação.

| # | Credencial | Onde fica | Ação |
|---|---|---|---|
| 1 | Senha do PostgreSQL do PratoJá (Lightsail) | configuração da aplicação e dos containers de backup no servidor | Gerar nova senha no próprio servidor, atualizar app e backup, validar, revogar a antiga |
| 2 | Chave SMTP `pratoja-lightsail` da Brevo (conta central.homologacao) | configuração da aplicação no servidor | Gerar nova chave, atualizar, testar envio, apagar a antiga |

Fora do escopo do incidente (não foram citadas como expostas): chave `pentefino-aws` da Brevo, contas Neon e Supabase. A conta Brevo do Passaporte é separada. O token GitHub "admin-standardization" já foi removido em 09/11. O token "pratoja push (7d)" usado nesta missão expira em 11/12/2026 e vale só para este repositório; revogue-o ao encerrar.

Passo a passo seguro (uma credencial por vez, antiga só é revogada depois da nova validada): `docs/ledgerflow/06-rotacao-de-credenciais.md`. Regras: gerar a nova credencial no destino, gravar direto no cofre, nunca colar em chat ou log. Depois, conferir nos logs de acesso do banco do período da exposição, procurando conexões de origem desconhecida. A Brevo avisa que chaves SMTP não bloqueiam IPs desconhecidos; avalie restringir.

O LedgerFlow não usa nenhuma dessas credenciais.

## 2. Auditoria dos workflows do PratoJá

Em `main` (antes do PR #71) `build-image.yml` publicava `ghcr.io/oenzoalmeida/pratoja:latest` a cada push em `main` e podia acionar redeploy na Blitz se existisse o segredo `BLITZ_API_KEY`. O servidor da AWS puxa a imagem `:latest` durante a noite (registro do projeto). Ou seja, um merge com o workflow antigo agendaria um deploy.

No branch do PR #71 (verificado nos arquivos):

| Workflow | Disparo | Publica imagem | Segredos | Deploy |
|---|---|---|---|---|
| `ci.yml` | push em `feat/**` e pull_request | não | nenhum | não |
| `docker-smoke.yml` | push em `feat/**`, pull_request, manual | não (runner descartável) | nenhum | não |
| `build-image.yml` | somente manual | não (`push: false`) | nenhum | não |
| `verify-restore-doc.yml` | PR que toque o documento de restauração, manual | não | nenhum | não |

Consequência: o merge do PR #71 em `main` não dispara nenhum workflow de publicação, e a imagem `:latest` do PratoJá em produção não é substituída.

Riscos que dependem de você:
- Os PRs abertos #69 e #70 (documentação do PratoJá) apontam para `main`. Se um deles for mesclado ANTES do #71, o workflow antigo roda e publica `:latest`. Mescle o #71 primeiro ou feche/atualize os dois.
- Cerca de 50 branches antigos ainda têm o `build-image.yml` antigo. Ele só dispara em push na `main`, então não age, mas qualquer merge deles em `main` reintroduz o risco.
- Se o segredo `BLITZ_API_KEY` existe em Settings > Secrets, apague-o (a Blitz não é mais usada). Não foi possível listar segredos com o token autorizado.

## 3. Reaproveitar a infraestrutura existente (avaliação)

- Servidor Lightsail do PratoJá, 1 GB de RAM; um deploy já o travou por cerca de 7 minutos em 07/11 (swap de 1 GB foi adicionado).
- Opção sem custo: contêiner PostgreSQL próprio do LedgerFlow, com volume e senha próprios, ao lado do PratoJá, sem tocar o banco dele; JVM com limite de heap. Risco real: memória. Não recomendo subir os dois na mesma máquina de 1 GB sem aumentar o swap e limitar a heap (`-Xmx256m`).
- Alternativa: publicar o LedgerFlow só depois de decidir o destino do PratoJá. O plano gratuito da AWS termina em 30/04/2027; depois disso a conta pede upgrade pago. Nada foi contratado.
- Banco isolado e credenciais novas, nunca as do PratoJá. A decisão de hospedar, e onde, é sua.

## 4. Procedimento recomendado de publicação (nada disso foi executado)

Pré-condições: credenciais 1 e 2 rotacionadas; #69 e #70 resolvidos; auditoria final aprovada; autorização sua por escrito para cada passo abaixo.

1. Conferir no último SHA do PR #71 que CI e Docker smoke estão verdes e que o branch `preserve/pratoja-original-bb94b63` aponta para `bb94b63a3251e0cc416059ad8c6512a3e15623b5`.
2. Tirar o PR do rascunho e mesclar com merge commit (não squash, para manter o histórico). Sem force push.
3. Confirmar na aba Actions que nenhuma publicação rodou após o merge.
4. Renomear o repositório `pratoja` para `ledgerflow` em Settings. O GitHub preserva o ID (1364861683), a data de criação e redireciona a URL antiga. O nome `oenzoalmeida/ledgerflow` está livre (consulta pública da API retornou 404 em 04/12/2026). A imagem `ghcr.io/oenzoalmeida/pratoja` não é renomeada e não é afetada.
5. Atualizar descrição, topics, site e social preview (`docs/ledgerflow/brand/`). O campo "site" ainda aponta para o endereço do PratoJá; troque só quando houver URL do LedgerFlow.
6. Só depois, e só se você decidir, implantar o LedgerFlow com banco isolado, variáveis `LEDGERFLOW_*` e HTTPS no proxy atual.
7. Validar: login, painel, importar CSV fictício, conciliação, exportação, isolamento entre organizações.

Rollback:
- Antes do merge: fechar o PR; nada mudou em `main`.
- Depois do merge, antes do deploy: `git revert -m 1 <merge>` em novo PR (não reescreve histórico). O estado original continua em `preserve/pratoja-original-bb94b63`.
- Depois do deploy: reapontar o contêiner para a imagem anterior do PratoJá (`:latest` não foi sobrescrito) e remover o contêiner e o volume do LedgerFlow. O banco do PratoJá não é tocado.
- Depois da renomeação: renomear de volta em Settings. Evite criar outro repositório chamado `pratoja` enquanto o redirecionamento for necessário.

## 5. Referências ao PratoJá

Documentos do sistema original foram movidos para `docs/legado-pratoja/` com aviso de documento histórico (o histórico Git deles continua). Restam referências intencionais ao PratoJá em README (origem), documentos de auditoria/publicação (registro) e no workflow de verificação de restauração (usa dados sintéticos e nomes do PratoJá, apontando para o documento legado).
