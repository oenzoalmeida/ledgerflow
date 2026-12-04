# Procedimento de rotacao de credenciais (PratoJa original)

Status: PROCEDIMENTO ESCRITO, NAO EXECUTADO. Nenhuma credencial foi lida, usada,
alterada ou rotacionada ao preparar este documento. Nenhum valor aparece aqui.
A execucao exige autorizacao especifica do Enzo para cada passo que toque
producao. O LedgerFlow nao usa nenhuma credencial do PratoJa.

## Servicos afetados (segundo o registro da auditoria, incidente #217)

| Servico | Credencial envolvida | Onde esta configurada |
|---|---|---|
| PostgreSQL do PratoJa (servidor na Lightsail) | usuario e senha do banco, URL de conexao | arquivos de configuracao do servidor (tres arquivos com DB e e-mail, acesso restrito a administrador) |
| Brevo (SMTP) | usuario SMTP e chave/senha SMTP | mesmos arquivos de configuracao |
| Containers de backup que dependem do banco | a mesma senha do banco | variaveis dos containers de backup |

Pontos ainda nao comprovados: se ha copias em segredos do GitHub Actions, se outras
chaves apareceram na mesma captura e qual a origem exata de cada valor. Isso so
se confirma com leitura autorizada da configuracao em execucao.

## Principios

1. Nunca imprimir, colar ou registrar valores. Gerar a nova credencial no proprio
   destino e grava-la direto no cofre.
2. Uma credencial por vez, com ponto de retorno, e janela curta.
3. A credencial antiga so e revogada depois que a nova foi validada.
4. Nada de custo novo, nada de novos servicos, nada de deploy fora do que o Enzo autorizar.

## Passos (cada um exige autorizacao antes de ser executado)

### A. Preparacao sem tocar producao
1. Autorizar uma sessao de acesso ao servidor (o Enzo escolhe a rota; sem chave de deploy do cofre sem ordem expressa).
2. Inventariar, sem exibir valores, quais arquivos e variaveis consomem cada credencial (so nomes de chaves, tamanho e permissoes).
3. Listar dependentes: aplicacao, containers de backup, rotinas agendadas.
4. Fazer backup logico do banco, cifrado, e conferir o hash antes de qualquer mudanca.

### B. Banco de dados
1. Criar um novo usuario (ou nova senha) com a mesma permissao minima, senha gerada no servidor.
2. Gravar a nova senha no cofre e na configuracao da aplicacao.
3. Reiniciar a aplicacao em janela curta e validar: login, uma leitura, uma escrita de teste.
4. Atualizar os containers de backup e rodar um backup de verificacao.
5. Revogar a senha antiga e conferir que a conexao com ela falha.

### C. Brevo SMTP
1. No painel da Brevo, gerar uma nova chave SMTP e revogar a antiga depois do teste.
2. Atualizar a configuracao, reiniciar e enviar um e-mail de teste para um endereco proprio.
3. Revogar a chave antiga e conferir a falha de envio com ela.

### D. Depois
1. Conferir nos historicos do Git e do GitHub Actions que nenhum valor foi gravado (varrer por padroes, sem imprimir resultado completo).
2. Revisar logs de acesso do banco do periodo exposto, procurando conexoes de origem desconhecida.
3. Registrar data, quem autorizou e o resultado, sem valores.

## Validacao em dados simulados (pendente)

Antes de tocar producao, ensaiar B e C contra um PostgreSQL descartavel e um
servidor SMTP falso, com dados sinteticos, para validar a ordem dos passos e o
tempo de indisponibilidade. Ainda nao executado.

## Limites desta etapa

- Nao foi acessado servidor, banco, Brevo, AWS ou qualquer producao.
- Nao foi usada nenhuma credencial exposta.
- A rotacao em si continua dependendo de autorizacao especifica.
