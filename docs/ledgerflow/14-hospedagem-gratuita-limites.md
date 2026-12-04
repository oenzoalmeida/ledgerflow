# Limitações efetivas da hospedagem gratuita (demonstração pública)

Estado: demonstração em Azure App Service F1 (gratuito) com banco Neon (plano Free). Custo adicional: R$ 0,00. Os dados são fictícios.

## Limites do plano

| Item | Efeito na demonstração | Fonte |
| --- | --- | --- |
| Azure F1: 60 minutos de CPU por dia, 1 GB de RAM, 1 GB de disco, sem SLA | Ao passar da cota de CPU o app é parado até o dia seguinte. | Documentação do Azure App Service (limites e preços) |
| Azure F1: 165 MB de saída por dia | Passando disso a demonstração pode ficar fora do ar até a cota zerar. | Documentação do Azure App Service |
| Sem "Always On" no F1 | Depois de ociosa a instância é descarregada. O primeiro acesso seguinte demora (partida a frio). | Documentação do Azure App Service |
| Instância única | Sem redundância. Reinício ou manutenção da plataforma tira a demonstração do ar por instantes. | Plano F1 |
| Neon Free: computação reduzida a zero por inatividade, cota mensal de horas de computação | A primeira consulta após a inatividade é mais lenta. Passando da cota, o banco para até o ciclo seguinte. | Documentação do Neon (planos e scale to zero) |

## Comportamentos do próprio app

- **Restauração dos dados fictícios:** a cada subida do app e a cada 3 horas (`LEDGERFLOW_DEMO_RESET_HOURS`). Lançamentos e alterações de visitantes são apagados.
- **Somente leitura na demonstração pública** (`LEDGERFLOW_DEMO_PUBLIC=true`): troca de senha, remoção de membro e redefinição de usuário respondem 403. A senha de demonstração é pública por escolha e não deve ser reaproveitada em lugar nenhum.
- **Limitador de login:** 5 falhas por IP e e-mail em 10 minutos, em memória (instância única). Reiniciar o app zera o contador. Atrás do proxy do Azure o IP vem de `X-Forwarded-For`, e só é considerada a última entrada, a que o proxy do Azure acrescenta (`LEDGERFLOW_TRUSTED_PROXY_HOPS=1`). Entradas anteriores são do cliente e são ignoradas. Sem essa variável (padrão 0) vale só o endereço da conexão.
- **Endpoints técnicos:** o projeto não inclui Actuator, console H2 nem documentação de API. Para visitantes, caminhos como `/actuator`, `/h2-console` e `/v3/api-docs` redirecionam ao login (302) quando anônimos e respondem 404 depois de autenticar.
- **Sem e-mail, sem backup próprio, sem monitoramento:** a demonstração não envia mensagens e não guarda dado que importe.

## O que não usar a demonstração para
Dados reais, teste de carga, medição de desempenho (a CPU é compartilhada) ou qualquer coisa que exija disponibilidade.
