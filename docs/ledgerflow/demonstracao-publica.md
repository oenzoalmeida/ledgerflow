# Demonstração pública

A demonstração roda em Azure App Service (plano F1) com banco Neon PostgreSQL (plano Free). Os dados são de exemplo, e a senha das contas de demonstração é pública.

## Limites do plano

| Item | Efeito na demonstração |
|---|---|
| Azure F1: 60 minutos de CPU por dia, 1 GB de RAM, 1 GB de disco, sem SLA | Ao passar da cota de CPU, o app é parado até o dia seguinte. |
| Azure F1: 165 MB de saída por dia | Passando disso, a demonstração pode ficar fora do ar até a cota zerar. |
| Sem "Always On" no F1 | Depois de ociosa, a instância é descarregada, e o primeiro acesso seguinte demora (partida a frio). |
| Instância única | Sem redundância. Reinício ou manutenção da plataforma tira a demonstração do ar por instantes. |
| Neon Free: computação reduzida a zero por inatividade e cota mensal de horas | A primeira consulta após a inatividade é mais lenta. Passando da cota, o banco para até o ciclo seguinte. |

Fontes: documentação do Azure App Service (limites e preços) e do Neon (planos e scale to zero).

## Comportamento do próprio app

- **Restauração dos dados de exemplo:** a cada subida do app e a cada 3 horas (`LEDGERFLOW_DEMO_RESET_HOURS`). Lançamentos e alterações de visitantes são apagados.
- **Somente leitura em partes da aplicação** (`LEDGERFLOW_DEMO_PUBLIC=true`): troca de senha, remoção de membro e redefinição de usuário respondem 403, e a área da plataforma é bloqueada. A senha de demonstração é pública e não deve ser reaproveitada em nenhum outro lugar.
- **Limitador de login:** 5 falhas por IP e e-mail em 10 minutos, em memória e de instância única. Reiniciar o app zera o contador. No Azure App Service, o endereço visto pelo Tomcat traz a porta de origem, e `X-Forwarded-For` aceita valor enviado pelo cliente, então nenhum dos dois serve de chave. Medido na demonstração: o Azure acrescenta o IP real ao final de `X-Client-IP`, e um valor forjado pelo cliente fica à esquerda. O app usa só a última entrada desse cabeçalho (`LEDGERFLOW_TRUSTED_PROXY_HOPS=1` e `LEDGERFLOW_TRUSTED_PROXY_HEADER=X-Client-IP`). Sem essas variáveis vale só o endereço da conexão. Se a hospedagem mudar, o cabeçalho e o número de proxies precisam ser medidos de novo.
- **Endpoints técnicos:** o projeto não inclui Actuator, console H2 nem documentação de API. Caminhos como `/actuator`, `/h2-console` e `/v3/api-docs` redirecionam ao login quando anônimos e respondem 404 depois de autenticar.
- **Sem e-mail, sem backup próprio e sem monitoramento:** a demonstração não envia mensagens e não guarda dado que importe. O log de aplicação do Azure está desligado, então não há trilha de acessos.

## Para que não usar

Dados reais, teste de carga, medição de desempenho (a CPU é compartilhada) ou qualquer uso que exija disponibilidade.
