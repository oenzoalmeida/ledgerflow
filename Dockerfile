FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B dependency:go-offline
COPY src ./src
RUN ./mvnw -B clean package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app

# curl apenas para o HEALTHCHECK (o endpoint público /login responde 200 sem auth).
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

# Usuário sem privilégios (menor privilégio). O LedgerFlow não grava arquivos em disco:
# extratos são processados em memória e o estado fica no PostgreSQL.
RUN groupadd --system --gid 10001 app && useradd --system --uid 10001 --gid app --home-dir /app app \
    && chown -R app:app /app
USER app

COPY --from=build --chown=app:app /app/target/ledgerflow-0.1.0-SNAPSHOT.jar app.jar

EXPOSE 8080

# JVM ciente de container: respeita os limites de memória do cgroup do contêiner
# em vez de enxergar a RAM total do host — a instância AWS divide a máquina com
# PostgreSQL e Caddy. 70/40 deixa margem para metaspace, threads e off-heap.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:InitialRAMPercentage=40"

# Health real: HTTP no endpoint público /login (permitAll, 200 sem autenticação).
HEALTHCHECK --interval=30s --timeout=5s --start-period=120s --retries=5 \
  CMD curl -fsS http://127.0.0.1:8080/login >/dev/null || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
