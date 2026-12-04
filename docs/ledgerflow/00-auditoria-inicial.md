# Auditoria inicial (estática) do PratoJá para o LedgerFlow

Base: `main` em `bb94b63a3251e0cc416059ad8c6512a3e15623b5` (2026-11-23). Repositório ID 1364861683, criado em 2026-09-10T20:09:02Z, licença MIT.
Referência de preservação: branch `preserve/pratoja-original-bb94b63` (mesmo SHA).

## Método e limite

Auditoria por leitura do código de um clone do repositório público. Nenhum código foi executado: nem compilação, nem testes, nem Maven, nem CI. Isso segue a restrição vigente de execução de código de projeto sem isolamento comprovado. Por isso **a linha de base de testes não foi estabelecida** (ver `04-limitacoes-e-impedimentos.md`). Tudo abaixo é observação estática.

## Panorama

- 177 commits na `main`, 47 branches, 2 PRs abertos no momento da leitura.
- Java 21, Spring Boot 4.1.2, Spring MVC, Spring Security, Spring Data JPA, Thymeleaf, Flyway, PostgreSQL (H2 em desenvolvimento), Lombok, Maven Wrapper.
- Código principal: 3.743 linhas Java em `src/main`; 1.150 linhas de CSS/JS; 24 arquivos de teste em `src/test`.
- Pacotes (`br.com.pratoja.pratoja`): `cart` (4 arquivos), `config` (9), `domain` (17), `mail` (7), `payments` (9), `repository` (14), `service` (7), `web` (15).
- Migrações Flyway: `db/migration` V1 a V6 e V13; `db/migration-h2` e `db/migration-postgres` V7 a V12.
- Dockerfile em dois estágios (temurin 21), usuário sem privilégios UID 10001, HEALTHCHECK em `/login`.
- Workflows: `ci.yml` (dispara em todo push e PR), `build-image.yml` (push na `main`, PR para `main`, manual), `verify-restore-doc.yml`. No GitHub, `ci.yml` e `verify-restore-doc.yml` estão `disabled_manually` e `build-image.yml` está `active`.

## Classificação de componentes

| Componente | Classe | Observação |
|---|---|---|
| Multitenancy por loja (`Store`, `store_id` nas consultas, `StoreAdvice`, `StoreService`) | Adaptável | Vira organização. A ideia de isolar por tenant em servidor e consulta serve; o modelo (slug, marca, contato, endereço) é do domínio alimentício e será substituído. |
| `SecurityConfig` (CSRF por cookie, `migrateSession`, remember-me) | Adaptável | CSRF e fixação de sessão servem. O cookie CSRF é legível por JS (`withHttpOnlyFalse`): reavaliar. Remember-me não é adequado para um produto financeiro; remover ou exigir reautenticação em operações sensíveis. |
| Rate limiters (`AuthRateLimiter`, `LoginRateLimitFilter`, `RecoveryRateLimiter`, `OrderRateLimiter`, `ClientIpResolver`) | Reaproveitável | Padrão de limitação por IP e por chave. Revisar a confiança em `X-Forwarded-For` (já há `XffTrustTests`). |
| Recuperação de senha, troca forçada de senha, outbox de e-mail (`mail`, `PasswordRecoveryService`, `MustChangePasswordInterceptor`) | Reaproveitável | Mantém-se com textos novos. |
| `User`, `AccountService`, `CurrentUserService` | Adaptável | Passam a ter 4 perfis (administrador da plataforma, da organização, analista, auditor somente leitura). |
| `payments` (Mercado Pago, webhook com assinatura, segredos de pagamento) | Exclusivo do domínio | Não há pagamento real no LedgerFlow. O padrão de verificação de assinatura e de evento processado (`ProcessedWebhookEvent`) inspira a idempotência. |
| `domain` de cardápio (`Product`, `Category`, `OptionGroup`, `ProductOption`, `Order*`, `Review`, `Address`), `cart`, `RealtimeHub`, templates de cardápio e checkout, fotos | Exclusivo do domínio | Substituídos integralmente. |
| `DataSeeder` | Adaptável | Passa a gerar dados fictícios determinísticos e rotulados como fictícios. |
| Dockerfile, `docs/legado-pratoja/deploy-imagem-nao-root.md`, `docs/legado-pratoja/restauracao-backup.md` | Reaproveitável | Ajustar nomes, variáveis e volume. |
| Testes de isolamento multitenant e de segurança | Adaptável | Padrão mantido, casos reescritos. |

## Achados

1. **Valores monetários**: o PratoJá usa `BigDecimal` (56 ocorrências em `src/main`). Bom ponto de partida. Falta política explícita de escala e arredondamento, necessária para o livro contábil.
2. **Dependências de desenvolvimento no runtime**: `spring-boot-devtools` e `h2console` estão no `pom.xml`. Confirmar escopo `runtime/optional` e que o console H2 não fica acessível em produção. Verificação estática pendente, não provada.
3. **Cookie CSRF legível por JavaScript**: aceitável com o padrão Thymeleaf atual, mas deve ser avaliado.
4. **`ddl-auto=validate` e `open-in-view=false`**: corretos. Manter.
5. **Dois conjuntos de migrações** (`migration-h2` e `migration-postgres`): duplicação de manutenção. O LedgerFlow usará somente PostgreSQL, incluindo nos testes, e uma única linha de migrações.
6. **Build-image no CI**: o workflow publica imagem e pode acionar redeploy ao push na `main`. Por isso o LedgerFlow não deve ser mesclado na `main` antes da auditoria independente, e o workflow precisa ser reescrito para nunca publicar sobre o PratoJá (ver `03-publicacao-e-ecossistema.md`).
7. **Referências externas ao PratoJá** a serem atualizadas só após aprovação: README, descrição, topics, URL do site, portfólio, cartão digital/NFC, LinkedIn e README do perfil.
8. **Credenciais do PratoJá**: há registro, fora deste repositório, de credenciais que foram expostas em uma captura e continuam sem rotação. Isso não está resolvido por esta transformação e continua como pendência do Enzo.

## Não verificado nesta auditoria

Resultado dos 24 arquivos de teste, cobertura, vulnerabilidades de dependências (sem executar `mvn` ou scanner), desempenho, consultas com `EXPLAIN`, comportamento visual das telas existentes.
