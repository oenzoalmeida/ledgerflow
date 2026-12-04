package dev.oenzoalmeida.ledgerflow.config;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

/**
 * IP do cliente para o limitador de login. Com 0 proxies confiaveis (padrao) vale so o endereco da conexao.
 * Com N proxies confiaveis (ex.: 1 no Azure App Service), vale a N-esima entrada contada da DIREITA no
 * cabecalho configurado (no Azure App Service, X-Client-IP; o X-Forwarded-For nao e acrescentado pelo Azure), que e a que o proxy proprio acrescentou. Entradas a esquerda sao controladas pelo
 * cliente e nunca sao usadas. Entrada invalida ou ausente cai no endereco da conexao.
 */
public class ClientIp {
    private final int trustedHops;
    private final String header;

    public ClientIp(int trustedHops) { this(trustedHops, "X-Forwarded-For"); }

    /** header: cabecalho que o proxy proprio preenche (X-Forwarded-For por padrao; X-Client-IP no Azure App Service). */
    public ClientIp(int trustedHops, String header) {
        this.trustedHops = Math.max(0, trustedHops);
        this.header = (header == null || header.isBlank()) ? "X-Forwarded-For" : header.trim();
    }

    public String resolve(HttpServletRequest req) {
        String remote = req.getRemoteAddr();
        if (trustedHops == 0) return remote;
        List<String> parts = new ArrayList<>();
        var headers = req.getHeaders(header);
        while (headers != null && headers.hasMoreElements()) {
            for (String p : headers.nextElement().split(",")) parts.add(p.trim());
        }
        if (parts.size() < trustedHops) return remote;
        String ip = literal(parts.get(parts.size() - trustedHops));
        return ip != null ? ip : remote;
    }

    /** Aceita IPv4, IPv4:porta, IPv6 e [IPv6]:porta (o Azure acrescenta a porta). Devolve o IP normalizado ou null. */
    static String literal(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String s = raw;
        if (s.startsWith("[")) {
            int end = s.indexOf(']');
            if (end < 0) return null;
            s = s.substring(1, end);
        } else if (s.indexOf(':') >= 0 && s.indexOf(':') == s.lastIndexOf(':')) {
            s = s.substring(0, s.indexOf(':'));
        }
        boolean v4 = s.matches("\\d{1,3}(\\.\\d{1,3}){3}");
        boolean v6 = s.indexOf(':') >= 0 && s.matches("[0-9a-fA-F:.]+");
        if (!v4 && !v6) return null;
        try { return InetAddress.getByName(s).getHostAddress(); } catch (Exception e) { return null; }
    }
}
