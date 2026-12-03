package dev.oenzoalmeida.ledgerflow.imports;

import dev.oenzoalmeida.ledgerflow.audit.AuditService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** Importacao de extratos: previa (sem gravar) e confirmacao (grava uma vez, com deduplicacao por linha). */
public class ImportService {
    public record Preview(String format, String sha256, boolean alreadyImported, int fresh, int duplicates, int invalid,
                          List<StatementParser.Row> sample, List<StatementParser.Error> errors, int total) {}
    public record Outcome(long importId, int accepted, int duplicates, int rejected) {}
    public record ImportRow(long id, String fileName, String format, int accepted, int duplicates, int rejected, java.time.OffsetDateTime at) {}

    private final JdbcClient jdbc;
    private final AuditService audit;
    public ImportService(JdbcClient jdbc, AuditService audit) { this.jdbc = jdbc; this.audit = audit; }

    public Preview preview(long org, String fileName, byte[] bytes) {
        var res = StatementParser.parse(fileName, bytes);
        String sha = sha256(bytes);
        boolean already = jdbc.sql("SELECT count(*) FROM statement_imports WHERE organization_id=:o AND sha256=:s").param("o", org).param("s", sha).query(Long.class).single() > 0;
        Set<String> existing = existingHashes(org, res);
        int dup = 0, fresh = 0;
        for (String h : hashes(org, res)) { if (existing.contains(h)) dup++; else fresh++; }
        return new Preview(res.format(), sha, already, fresh, dup, res.errors().size(),
                res.rows().stream().limit(30).toList(), res.errors().stream().limit(30).toList(), res.rows().size() + res.errors().size());
    }

    /** Grava tudo ou nada, em uma transacao. Arquivo ja importado (mesmo SHA-256) e recusado. */
    public Outcome confirm(long org, String actor, String fileName, byte[] bytes, TransactionTemplate tx) {
        var res = StatementParser.parse(fileName, bytes);
        String sha = sha256(bytes);
        List<String> hs = hashes(org, res);
        return tx.execute(st -> {
            Long importId;
            try {
                importId = jdbc.sql("INSERT INTO statement_imports(organization_id, file_name, sha256, format) VALUES (:o,:f,:s,:fmt) RETURNING id")
                        .param("o", org).param("f", clip(fileName, 255)).param("s", sha).param("fmt", res.format()).query(Long.class).single();
            } catch (org.springframework.dao.DuplicateKeyException e) {
                throw new IllegalStateException("este arquivo ja foi importado");
            }
            int accepted = 0, dup = 0;
            for (int i = 0; i < res.rows().size(); i++) {
                var r = res.rows().get(i);
                int n = jdbc.sql("INSERT INTO bank_transactions(organization_id, import_id, external_ref, booked_on, amount, description, dedupe_hash) VALUES (:o,:i,:ref,:d,:a,:desc,:h) ON CONFLICT (organization_id, dedupe_hash) DO NOTHING")
                        .param("o", org).param("i", importId).param("ref", r.ref()).param("d", r.date()).param("a", r.amount().value()).param("desc", r.description()).param("h", hs.get(i)).update();
                if (n == 1) accepted++; else dup++;
            }
            jdbc.sql("UPDATE statement_imports SET accepted=:a, duplicates=:d, rejected=:r WHERE id=:id").param("a", accepted).param("d", dup).param("r", res.errors().size()).param("id", importId).update();
            audit.record(org, actor, "IMPORTAR", "statement_import", importId, Map.of("arquivo", clip(fileName, 80), "formato", res.format(), "aceitas", String.valueOf(accepted), "duplicadas", String.valueOf(dup), "rejeitadas", String.valueOf(res.errors().size())));
            return new Outcome(importId, accepted, dup, res.errors().size());
        });
    }

    public List<ImportRow> history(long org) {
        return jdbc.sql("SELECT id, file_name, format, accepted, rejected, duplicates, created_at FROM statement_imports WHERE organization_id=:o ORDER BY id DESC LIMIT 20")
                .param("o", org).query((rs, n) -> new ImportRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getInt(6), rs.getInt(5), rs.getObject(7, java.time.OffsetDateTime.class))).list();
    }

    /** Hash por linha; linhas identicas dentro do mesmo arquivo recebem sequencia, e reimportar o mesmo conteudo gera os mesmos hashes. */
    static List<String> hashes(long org, StatementParser.Result res) {
        Map<String, Integer> seen = new HashMap<>();
        List<String> out = new ArrayList<>();
        for (var r : res.rows()) {
            String key = r.date() + "|" + r.amount() + "|" + (r.ref() == null ? "" : r.ref()) + "|" + r.description().trim().toLowerCase(Locale.ROOT);
            int n = seen.merge(key, 1, Integer::sum);
            out.add(sha256((org + "|" + key + "|" + n).getBytes(StandardCharsets.UTF_8)));
        }
        return out;
    }

    private Set<String> existingHashes(long org, StatementParser.Result res) {
        List<String> hs = hashes(org, res);
        if (hs.isEmpty()) return Set.of();
        return new HashSet<>(jdbc.sql("SELECT dedupe_hash FROM bank_transactions WHERE organization_id=:o AND dedupe_hash IN (:h)").param("o", org).param("h", hs).query(String.class).list());
    }

    static String sha256(byte[] b) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : d) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
    private static String clip(String s, int n) { return s == null ? "" : (s.length() > n ? s.substring(0, n) : s); }
}
