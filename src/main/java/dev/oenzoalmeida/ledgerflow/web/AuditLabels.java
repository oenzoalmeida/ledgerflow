package dev.oenzoalmeida.ledgerflow.web;

import java.util.Map;

/** Rotulos em portugues para a trilha de auditoria. Os codigos continuam no banco e nos filtros. */
public final class AuditLabels {
    private AuditLabels() {}
    private static final Map<String, String> ACTIONS = Map.ofEntries(
        Map.entry("LANCAR", "Lançamento registrado"), Map.entry("ESTORNAR", "Lançamento estornado"),
        Map.entry("IMPORTAR", "Extrato importado"), Map.entry("CONCILIAR_AUTO", "Conciliação automática"),
        Map.entry("CONCILIAR_MANUAL", "Conciliação manual"), Map.entry("CONFIG_CONCILIACAO", "Critérios de conciliação alterados"),
        Map.entry("CRIAR_CONTA", "Conta criada"), Map.entry("EDITAR_CONTA", "Conta editada"),
        Map.entry("INATIVAR_CONTA", "Conta inativada"), Map.entry("REATIVAR_CONTA", "Conta reativada"),
        Map.entry("EQUIPE_PAPEL", "Papel de membro definido"), Map.entry("EQUIPE_REMOVER", "Acesso removido"),
        Map.entry("EQUIPE_NOME", "Nome de membro alterado"), Map.entry("SENHA_LINK", "Link de nova senha gerado"),
        Map.entry("EXPORTAR", "Relatório exportado"), Map.entry("RENOMEAR_ORGANIZACAO", "Organização renomeada"),
        Map.entry("REPETIR_PROCESSAMENTO", "Processamento repetido"));
    private static final Map<String, String> ENTITIES = Map.of("journal_entry", "Lançamento", "account", "Conta", "membership", "Membro",
        "relatorio", "Relatório", "bank_transaction", "Linha de extrato", "import", "Importação", "organization", "Organização", "job", "Processamento");
    private static final Map<String, String> KEYS = Map.of("valor", "valor", "linhas", "linhas", "papel", "papel", "usuario", "usuário",
        "relatorio", "relatório", "periodo", "período", "ate", "até");

    public static String action(String code) { return ACTIONS.getOrDefault(code, code); }
    public static String entity(String e) { return ENTITIES.getOrDefault(e, e); }
    /** Transforma o JSON simples dos detalhes em texto como "valor: 100.00; linhas: 3". */
    public static String details(String json) {
        if (json == null || json.isBlank() || "{}".equals(json.trim())) return "";
        String t = json.trim().replaceAll("^\\{|\\}$", "");
        StringBuilder sb = new StringBuilder();
        for (String part : t.split(",\\s*(?=\"[^\"]+\"\\s*:)")) {
            int i = part.indexOf(':');
            if (i < 0) continue;
            String k = part.substring(0, i).replace("\"", "").trim(), v = part.substring(i + 1).replace("\"", "").trim();
            if (sb.length() > 0) sb.append("; ");
            sb.append(KEYS.getOrDefault(k, k)).append(": ").append(v);
        }
        return sb.toString();
    }
}
