package models;

import database.Sql;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Public verification of issued documents. Each prescription, certificate, referral or exam report
 * gets a random 12-character code (about 60 bits, no ambiguous characters) the first time it is
 * shown. Anyone holding the paper checks the code (or its QR) on the public page, which shows only
 * what is needed to trust it: type, date, status, issuer and the patient's initials. No clinical
 * content (CID, medicines, report text) is ever exposed.
 */
public class DocumentVerification {

    public static final List<String> TYPES = List.of("receita", "atestado", "encaminhamento", "laudo");
    static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    static final int LENGTH = 12;
    private static final SecureRandom RANDOM = new SecureRandom();

    static String newCode() {
        StringBuilder sb = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) {
            sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }

    /** "ABCD2345EFGH" -> "ABCD-2345-EFGH". */
    public static String format(String code) {
        return code == null || code.length() != LENGTH ? code : code.substring(0, 4) + "-" + code.substring(4, 8) + "-" + code.substring(8);
    }

    /** Accepts the code as typed or read from the QR: case and separators do not matter. */
    static String normalize(String raw) {
        return raw == null ? "" : raw.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    /** Code of a document, created on first use. Safe under concurrency (unique keys + re-read). */
    public static String codeFor(String type, long id) {
        if (!TYPES.contains(type) || id <= 0) {
            throw new IllegalArgumentException("Documento inválido: " + type + " " + id);
        }
        Map<String, Object> row = Sql.one("SELECT codigo FROM documentos_verificacao WHERE tipo = ? AND id_referencia = ?", type, id);
        for (int attempt = 0; (row == null) && attempt < 5; attempt++) {
            Sql.execute("INSERT IGNORE INTO documentos_verificacao (codigo, tipo, id_referencia) VALUES (?, ?, ?)", newCode(), type, id);
            row = Sql.one("SELECT codigo FROM documentos_verificacao WHERE tipo = ? AND id_referencia = ?", type, id);
        }
        if (row == null) {
            throw new IllegalStateException("Falha ao gerar o código de verificação");
        }
        return format(String.valueOf(row.get("codigo")));
    }

    /** "Maria da Silva Souza" -> "M. S. S." (particles like "da", "de" are skipped). */
    static String initials(Object name) {
        StringBuilder sb = new StringBuilder();
        for (String part : String.valueOf(name == null ? "" : name).trim().split("\\s+")) {
            if (part.isEmpty() || List.of("da", "de", "do", "das", "dos", "e").contains(part.toLowerCase(Locale.ROOT))) {
                continue;
            }
            sb.append(sb.length() > 0 ? " " : "").append(Character.toUpperCase(part.charAt(0))).append('.');
        }
        return sb.toString();
    }

    private static Map<String, Object> detail(String label, Object value) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("rotulo", label);
        m.put("valor", value);
        return m;
    }

    /** Public result of a code, or empty when it does not exist. */
    public Optional<Map<String, Object>> verify(String raw) {
        String code = normalize(raw);
        if (code.length() != LENGTH) {
            return Optional.empty();
        }
        Map<String, Object> v = Sql.one("SELECT tipo, id_referencia, consultas FROM documentos_verificacao WHERE codigo = ?", code);
        if (v == null) {
            return Optional.empty();
        }
        String type = String.valueOf(v.get("tipo"));
        long id = ((Number) v.get("id_referencia")).longValue();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("codigo", format(code));
        out.put("tipo", type);
        List<Map<String, Object>> details = new ArrayList<>();
        Map<String, Object> d;
        switch (type) {
            case "receita" -> {
                d = Sql.one("SELECT r.status, r.emitida_em AS emitido_em, r.cancelada_em AS cancelado_em, pr.nome AS emissor, m.crm, m.crm_uf, pa.nome AS paciente, "
                        + "(SELECT COUNT(*) FROM receita_itens i WHERE i.id_receita = r.id_receita) AS itens FROM receitas r "
                        + "JOIN consultas c ON c.id_consulta = r.id_consulta JOIN pacientes pa ON pa.id_paciente = c.id_paciente "
                        + "JOIN profissionais pr ON pr.id_profissional = r.id_medico JOIN medicos m ON m.id_profissional = r.id_medico WHERE r.id_receita = ?", id);
                if (d != null) {
                    out.put("rotulo", "Receita médica");
                    out.put("valido", "emitida".equals(d.get("status")));
                    details.add(detail("Itens prescritos", d.get("itens")));
                }
            }
            case "atestado" -> {
                d = Sql.one("SELECT a.status, a.tipo AS tipo_atestado, a.data_inicio, a.dias, a.hora_inicio, a.hora_fim, a.emitido_em, a.cancelado_em, "
                        + "pr.nome AS emissor, m.crm, m.crm_uf, pa.nome AS paciente FROM atestados a JOIN consultas c ON c.id_consulta = a.id_consulta "
                        + "JOIN pacientes pa ON pa.id_paciente = c.id_paciente JOIN profissionais pr ON pr.id_profissional = a.id_medico "
                        + "JOIN medicos m ON m.id_profissional = a.id_medico WHERE a.id_atestado = ?", id);
                if (d != null) {
                    String kind = String.valueOf(d.get("tipo_atestado"));
                    out.put("rotulo", switch (kind) {
                        case "comparecimento" -> "Declaração de comparecimento";
                        case "acompanhante" -> "Atestado de acompanhante";
                        default -> "Atestado médico";
                    });
                    out.put("valido", "emitido".equals(d.get("status")));
                    details.add(detail("Início", d.get("data_inicio")));
                    if (d.get("dias") != null && ((Number) d.get("dias")).intValue() > 0) {
                        details.add(detail("Dias de afastamento", d.get("dias")));
                    }
                    if (d.get("hora_inicio") != null) {
                        details.add(detail("Horário", String.valueOf(d.get("hora_inicio")).substring(0, 5)
                                + (d.get("hora_fim") == null ? "" : " às " + String.valueOf(d.get("hora_fim")).substring(0, 5))));
                    }
                }
            }
            case "encaminhamento" -> {
                d = Sql.one("SELECT e.status, e.prioridade, e.emitido_em, e.cancelado_em, es.nome AS especialidade, pr.nome AS emissor, m.crm, m.crm_uf, "
                        + "pa.nome AS paciente FROM encaminhamentos e JOIN consultas c ON c.id_consulta = e.id_consulta "
                        + "JOIN pacientes pa ON pa.id_paciente = c.id_paciente JOIN profissionais pr ON pr.id_profissional = e.id_medico "
                        + "JOIN medicos m ON m.id_profissional = e.id_medico LEFT JOIN especialidades es ON es.id_especialidade = e.id_especialidade "
                        + "WHERE e.id_encaminhamento = ?", id);
                if (d != null) {
                    out.put("rotulo", "Encaminhamento");
                    out.put("valido", !"cancelado".equals(d.get("status")));
                    details.add(detail("Especialidade", d.get("especialidade")));
                    details.add(detail("Prioridade", d.get("prioridade")));
                }
            }
            default -> {
                d = Sql.one("SELECT r.nome_exame, r.realizado_em, r.liberado_em AS emitido_em, NULL AS cancelado_em, pr.nome AS emissor, pa.nome AS paciente, "
                        + "(SELECT COUNT(*) FROM anexos_exame x WHERE x.id_resultado = r.id_resultado) AS anexos "
                        + "FROM resultados_exame r JOIN pacientes pa ON pa.id_paciente = r.id_paciente "
                        + "LEFT JOIN profissionais pr ON pr.id_profissional = r.id_executante WHERE r.id_resultado = ? AND r.liberado_portal = 1", id);
                if (d != null) {
                    out.put("rotulo", "Laudo de exame");
                    out.put("valido", true);
                    details.add(detail("Exame", d.get("nome_exame")));
                    details.add(detail("Realizado em", d.get("realizado_em")));
                    details.add(detail("Arquivos anexos", d.get("anexos")));
                }
            }
        }
        if (d == null) {
            return Optional.empty();
        }
        out.put("emitido_em", d.get("emitido_em"));
        out.put("cancelado_em", d.get("cancelado_em"));
        out.put("emissor", d.get("emissor"));
        out.put("registro", d.get("crm") == null ? null : "CRM " + d.get("crm") + "/" + d.get("crm_uf"));
        out.put("paciente", initials(d.get("paciente")));
        out.put("detalhes", details);
        out.put("consultas_anteriores", v.get("consultas"));
        Sql.execute("UPDATE documentos_verificacao SET consultas = consultas + 1, ultima_consulta = NOW() WHERE codigo = ?", code);
        return Optional.of(out);
    }
}
