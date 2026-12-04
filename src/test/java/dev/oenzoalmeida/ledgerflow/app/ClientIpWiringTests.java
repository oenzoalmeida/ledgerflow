package dev.oenzoalmeida.ledgerflow.app;

import static org.junit.jupiter.api.Assertions.*;

import dev.oenzoalmeida.ledgerflow.config.ClientIp;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Garante que as propriedades de proxy chegam ao bean (o erro anterior era so de ligacao). */
@SpringBootTest
class ClientIpWiringTests {
    static EmbeddedPostgres pg;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) throws Exception {
        pg = EmbeddedPostgres.builder().start();
        r.add("spring.datasource.url", () -> pg.getJdbcUrl("postgres", "postgres"));
        r.add("spring.datasource.username", () -> "postgres");
        r.add("spring.datasource.password", () -> "postgres");
        r.add("ledgerflow.jobs.worker", () -> "false");
        r.add("ledgerflow.proxy.trusted-hops", () -> "1");
        r.add("ledgerflow.proxy.header", () -> "X-Client-IP");
    }

    @Autowired ClientIp clientIp;

    @Test void propriedadesChegamAoBean() {
        var r = new MockHttpServletRequest();
        r.setRemoteAddr("[8.8.8.8:1234]");
        r.addHeader("X-Forwarded-For", "9.9.9.9");
        r.addHeader("X-Client-IP", "7.7.7.7, 34.221.8.43");
        assertEquals("34.221.8.43", clientIp.resolve(r));
    }
}
