package dev.oenzoalmeida.ledgerflow.audit;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Trilha de auditoria imutavel (triggers no banco impedem UPDATE e DELETE). */
public class AuditService {
    public record Entry(long id, OffsetDateTime at, String actor, String action, String entity, Long entityId, String details) {}
    private final JdbcClient jdbc;
    public AuditService(JdbcClient jdbc) { this.jdbc = jdbc; }

    public void record(long org, String actor, String action, String entity, Long entityId, Map<String, String> details) {
        jdbc.sql("INSERT INTO audit_log(organization_id, actor, action, entity, entity_id, details) VALUES (:o,:a,:ac,:e,:id,CAST(:d AS jsonb))")
                .param("o", org).param("a", actor).param("ac", action).param("e", entity).param("id", entityId).param("d", json(details)).update();
    }

    public List<Entry> list(long org, int page, int size) {
        return jdbc.sql("SELECT id, at, actor, action, entity, entity_id, details::text FROM audit_log WHERE organization_id=:o ORDER BY at DESC, id DESC LIMIT :l OFFSET :f")
                .param("o", org).param("l", size).param("f", (Math.max(1, page) - 1) * size)
                .query((rs, n) -> new Entry(rs.getLong(1), rs.getObject(2, OffsetDateTime.class), rs.getString(3), rs.getString(4), rs.getString(5), (Long) rs.getObject(6), rs.getString(7))).list();
    }

    public long count(long org) {
        return jdbc.sql("SELECT count(*) FROM audit_log WHERE organization_id=:o").param("o", org).query(Long.class).single();
    }

    public static String json(Map<String, String> m) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (var e : m.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(esc(e.getKey())).append("\":\"").append(esc(e.getValue())).append('"');
        }
        return sb.append('}').toString();
    }
    private static String esc(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : (s == null ? "" : s).toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> { if (c < 0x20) sb.append(String.format("\\u%04x", (int) c)); else sb.append(c); }
            }
        }
        return sb.toString();
    }
}
