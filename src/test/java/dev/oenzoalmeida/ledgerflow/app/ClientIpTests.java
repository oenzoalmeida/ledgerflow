package dev.oenzoalmeida.ledgerflow.app;

import static org.junit.jupiter.api.Assertions.*;

import dev.oenzoalmeida.ledgerflow.config.ClientIp;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ClientIpTests {
    MockHttpServletRequest req(String remote, String... xff) {
        var r = new MockHttpServletRequest();
        r.setRemoteAddr(remote);
        for (String h : xff) r.addHeader("X-Forwarded-For", h);
        return r;
    }

    @Test void semProxyConfiavelIgnoraCabecalho() {
        assertEquals("10.0.0.1", new ClientIp(0).resolve(req("10.0.0.1", "1.2.3.4")));
    }
    @Test void umProxyUsaUltimaEntradaEIgnoraAPorta() {
        assertEquals("203.0.113.9", new ClientIp(1).resolve(req("169.254.1.1", "203.0.113.9:51234")));
    }
    @Test void entradasForjadasPeloClienteNaEsquerdaSaoIgnoradas() {
        assertEquals("203.0.113.9", new ClientIp(1).resolve(req("169.254.1.1", "6.6.6.6, 7.7.7.7, 203.0.113.9:4000")));
        assertEquals("203.0.113.9", new ClientIp(1).resolve(req("169.254.1.1", "6.6.6.6", "203.0.113.9:4000")));
    }
    @Test void ipv6ComEPortaSemColchetes() {
        assertEquals("2001:db8:0:0:0:0:0:1", new ClientIp(1).resolve(req("169.254.1.1", "[2001:db8::1]:5555")));
        assertEquals("2001:db8:0:0:0:0:0:1", new ClientIp(1).resolve(req("169.254.1.1", "2001:db8::1")));
    }
    @Test void ausenteOuInvalidoCaiNoEnderecoDaConexao() {
        assertEquals("169.254.1.1", new ClientIp(1).resolve(req("169.254.1.1")));
        assertEquals("169.254.1.1", new ClientIp(1).resolve(req("169.254.1.1", "lixo, <script>")));
        assertEquals("169.254.1.1", new ClientIp(2).resolve(req("169.254.1.1", "203.0.113.9")));
    }

    @Test void cabecalhoConfiguravelComoXClientIpDoAzure() {
        var r = new MockHttpServletRequest();
        r.setRemoteAddr("[8.8.8.8:1234]");
        r.addHeader("X-Forwarded-For", "9.9.9.9");
        r.addHeader("X-Client-IP", "7.7.7.7, 34.221.8.43");
        assertEquals("34.221.8.43", new ClientIp(1, "X-Client-IP").resolve(r));
        assertEquals("34.221.8.43", new ClientIp(1, "x-client-ip").resolve(r));
    }
}
