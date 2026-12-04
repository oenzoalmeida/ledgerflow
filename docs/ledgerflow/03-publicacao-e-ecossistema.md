# Publicação futura e atualização do ecossistema (preparado, nada executado)

Veja `13-publicacao-runbook.md` para o procedimento atualizado. Nada aqui foi executado. Deploy, renomeação do repositório e alterações públicas só ocorrem após a auditoria independente e a aprovação.

## Estratégia de publicação

1. **Banco**: novo banco/esquema `ledgerflow` na mesma instância PostgreSQL do Lightsail, com papel de banco próprio (sem acesso ao esquema do PratoJá). Alternativa mais isolada, sem custo: contêiner PostgreSQL separado no mesmo host, volume próprio. A escolha exige olhar a instância, o que não foi feito (sem acesso ao servidor nesta etapa).
2. **Variáveis de ambiente** com prefixo `LEDGERFLOW_`: URL do banco, usuário, senha, chave de sessão, limites de importação. Sem valores no repositório; arquivo `.env.example` só com nomes.
3. **Docker**: reaproveitar o Dockerfile em dois estágios, usuário não-root e HEALTHCHECK. Nome de contêiner `ledgerflow`.
4. **HTTPS**: manter o proxy atual do host; o endereço público atual é provisório (`sslip.io`) e o domínio próprio segue adiado.
5. **Health checks**: `/actuator/health` restrito ou rota própria `/saude` sem dados.
6. **Backup**: dump diário do esquema `ledgerflow`, cópia fora do servidor, restauração testada em banco descartável antes da primeira publicação (procedimento já documentado em `docs/legado-pratoja/restauracao-backup.md` do PratoJá, a adaptar).
7. **Rollback**: manter a imagem do PratoJá e a referência `preserve/pratoja-original-bb94b63`; reversão = reapontar a tag da imagem anterior. O banco do PratoJá não é tocado.
8. **Validação após deploy**: login, painel, importação de arquivo fictício, conciliação, exportação CSV, isolamento entre duas organizações de teste.
9. **CI** (já reescrito no PR #71, veja o runbook 13): o workflow `build-image.yml` antigo publica imagem e pode acionar redeploy ao push na `main`. Antes do merge, reescrever para: publicar imagem só por `workflow_dispatch` com confirmação, nunca com o nome da imagem do PratoJá, e sem gatilho de redeploy automático. Custo: usar apenas minutos gratuitos de repositório público.

## Plano de atualização do GitHub (após aprovação)

Renomear `pratoja` para `ledgerflow` (o GitHub preserva ID, data de criação e redireciona a URL antiga); descrição; topics; site; social preview com o PNG 1280x640 gerado de `brand/ledgerflow-social-preview.svg`; README; fixados do perfil; README do perfil `oenzoalmeida/oenzoalmeida` (seção "PratoJá", linhas 42 a 52 da versão lida, com imagem `docs/screenshots/cardapio.png` e link de demonstração antigos); referências cruzadas em outros projetos. Depois: confirmar ID 1364861683 e criação 2026-09-10T20:09:02Z inalterados.

## Plano de atualização do portfólio (após aprovação)

Repositório `oenzoalmeida/portfolio-enzo-almeida` (HEAD lido: `a7c92342e58b4ebdffe259f4e4ee4a739440eaa1`). Há 73 ocorrências de "pratoja" em 29 arquivos, entre eles `content/projects.mjs`, `index.html`, `en/index.html`, `projetos/pratoja/index.html`, `en/projetos/pratoja/index.html`, `acesso/pratoja/index.html`, `en/acesso/pratoja/index.html`, `assets/search-index.json`, `assets/site.js`, `sitemap.xml`, `404.html`, `llms.txt`, `llms-full.txt` e vários testes (`tests/*.spec.mjs`, `tests/unit/*.test.mjs`). O PratoJá é hoje um dos seis projetos "principais" (categoria dos projetos principais). Trocar nome, descrição, categoria, tecnologias, competências, logotipo, capturas, links e filtros; criar `projetos/ledgerflow/`; tratar a página `acesso/pratoja` (acesso de avaliação do PratoJá) e redirecionar a URL antiga. Distinguir "repositório criado em 10/09/2026" de "transformado em LedgerFlow em dez/2026". Padrão visual do portfólio preservado, sem redesign.

## Plano da pulseira NFC e OurTech (após aprovação)

Perfil público `https://app.ourtech.com.br/Enzo-Almeida` (painel "OurLink page"); a pulseira (link `band-231442`, conforme registro interno, fisicamente não verificado) tem redirecionamento próprio. Não regravar a pulseira: o endereço do redirecionamento deve ser mantido. Se o cartão listar o PratoJá, trocar manualmente no painel:
- Nome: `LedgerFlow`
- Descrição: `Plataforma de conciliação financeira e livro contábil em partidas dobradas, com dados fictícios. Java 21, Spring Boot, PostgreSQL.`
- Link: `https://github.com/oenzoalmeida/ledgerflow` (depois da renomeação)
- Imagem: PNG 1280x640 gerado de `docs/ledgerflow/brand/ledgerflow-social-preview.svg`
Credenciais não são pedidas nem expostas. Não verificado nesta etapa se o cartão cita o PratoJá (sem acesso ao painel).

## Conteúdo preparado para o LinkedIn (não publicar sem autorização)

- **Nome**: LedgerFlow
- **Descrição**: Plataforma full stack de conciliação financeira e livro contábil em partidas dobradas, desenvolvida como projeto acadêmico, com dados totalmente fictícios. Importa extratos CSV e OFX, concilia lançamentos com regras de correspondência e revisão manual, registra auditoria e exporta relatórios.
- **Tecnologias**: Java 21, Spring Boot, Spring Security, Spring Data JPA, PostgreSQL, Flyway, Thymeleaf, Docker, GitHub Actions.
- **Competências**: engenharia de software, modelagem de banco de dados, algoritmos e estruturas de dados, concorrência, segurança da informação, testes automatizados.
- **Link**: GitHub `https://github.com/oenzoalmeida/ledgerflow` após a renomeação. Demonstração: não existe.
- **Imagem**: o PNG gerado de `brand/ledgerflow-social-preview.svg`.
Esse texto descreve o projeto-alvo. **Só deve ser publicado quando as funcionalidades existirem e passarem nos testes.** Não há clientes, usuários nem resultados comerciais.

## Verificação de consistência (depois das atualizações)

Links quebrados, nomes antigos, imagens, descrições, tecnologias, datas, responsividade e ortografia em GitHub, portfólio, OurTech e LinkedIn.
