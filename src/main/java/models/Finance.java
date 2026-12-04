package models;

import dao.FinancialEntryDAO;
import dao.InsurerDAO;
import dao.MaterialDAO;
import dao.PayrollDAO;
import config.ConnectionFactory;
import database.Sql;
import domain.FinancialEntry;
import domain.Insurer;
import domain.Material;
import domain.PayrollItem;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Financeiro: prices (particular and per convênio, with co-payment), billing of the care that was
 * delivered, receivables and payables, material costs and payroll (CLT salary and PJ doctor share).
 * Reads only names and amounts: no clinical data reaches this profile.
 */
public class Finance {

    public static final List<String> PRICE_TYPES = List.of("consulta", "exame", "vacina");

    public record Result(long id, Map<String, String> errors, String error) {
        public boolean ok() {
            return errors.isEmpty() && error == null;
        }

        static Result fail(String error) {
            return new Result(0, Map.of(), error);
        }

        static Result invalid(Map<String, String> errors) {
            return new Result(0, errors, "Revise os campos destacados.");
        }

        static Result done(long id) {
            return new Result(id, Map.of(), null);
        }
    }

    // ---- helpers -------------------------------------------------------------------------

    public static String month(String raw) {
        if (raw != null && raw.matches("\\d{4}-(0[1-9]|1[0-2])")) {
            return raw;
        }
        return YearMonth.from(Patient.today()).toString();
    }

    static BigDecimal dec(Object v) {
        if (v == null || v.toString().isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(v.toString().trim().replace(",", ".")).setScale(2, RoundingMode.HALF_UP);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static BigDecimal money(Object v) {
        BigDecimal d = dec(v);
        return d == null ? BigDecimal.ZERO.setScale(2) : d;
    }

    static Long lng(Object v) {
        if (v == null || v.toString().isBlank()) {
            return null;
        }
        try {
            return (long) Double.parseDouble(v.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static String str(Object v) {
        return v == null ? "" : v.toString().trim();
    }

    static LocalDate date(Object v) {
        try {
            return v == null || v.toString().isBlank() ? null : LocalDate.parse(v.toString().substring(0, 10));
        } catch (DateTimeParseException | StringIndexOutOfBoundsException e) {
            return null;
        }
    }

    static boolean bool(Object v, boolean fallback) {
        if (v == null) {
            return fallback;
        }
        return v instanceof Boolean b ? b : List.of("1", "true", "sim", "on").contains(v.toString().toLowerCase());
    }

    // ---- dashboard -----------------------------------------------------------------------

    public Map<String, Object> dashboard(String competence) {
        String m = month(competence);
        YearMonth ym = YearMonth.parse(m);
        LocalDate from = ym.atDay(1);
        LocalDate to = ym.plusMonths(1).atDay(1);
        LocalDate today = Patient.today();
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("competencia", m);

        BigDecimal billed = money(Sql.one("SELECT COALESCE(SUM(valor), 0) AS v FROM lancamentos WHERE tipo = 'receber' AND status <> 'cancelado' AND competencia = ?", m).get("v"));
        BigDecimal received = money(Sql.one("SELECT COALESCE(SUM(valor_pago), 0) AS v FROM lancamentos WHERE tipo = 'receber' AND status = 'pago' AND pago_em >= ? AND pago_em < ?", from, to).get("v"));
        BigDecimal expenses = money(Sql.one("SELECT COALESCE(SUM(valor), 0) AS v FROM lancamentos WHERE tipo = 'pagar' AND status <> 'cancelado' AND competencia = ?", m).get("v"));
        BigDecimal paid = money(Sql.one("SELECT COALESCE(SUM(valor_pago), 0) AS v FROM lancamentos WHERE tipo = 'pagar' AND status = 'pago' AND pago_em >= ? AND pago_em < ?", from, to).get("v"));
        d.put("faturado", billed);
        d.put("recebido", received);
        d.put("despesas", expenses);
        d.put("pago", paid);
        d.put("resultado", billed.subtract(expenses));
        d.put("saldo_caixa", received.subtract(paid));
        d.put("margem_pct", billed.signum() == 0 ? BigDecimal.ZERO
                : billed.subtract(expenses).multiply(BigDecimal.valueOf(100)).divide(billed, 1, RoundingMode.HALF_UP));

        d.put("receber_vencido", Sql.one("SELECT COUNT(*) AS qtd, COALESCE(SUM(valor), 0) AS total FROM lancamentos WHERE tipo = 'receber' AND status = 'aberto' AND vencimento < ?", today));
        d.put("pagar_vencido", Sql.one("SELECT COUNT(*) AS qtd, COALESCE(SUM(valor), 0) AS total FROM lancamentos WHERE tipo = 'pagar' AND status = 'aberto' AND vencimento < ?", today));
        d.put("pagar_7_dias", Sql.one("SELECT COUNT(*) AS qtd, COALESCE(SUM(valor), 0) AS total FROM lancamentos WHERE tipo = 'pagar' AND status = 'aberto' AND vencimento BETWEEN ? AND ?", today, today.plusDays(7)));
        d.put("receber_convenios", Sql.one("SELECT COUNT(*) AS qtd, COALESCE(SUM(valor), 0) AS total FROM lancamentos WHERE tipo = 'receber' AND parte = 'convenio' AND status = 'aberto'"));

        d.put("por_fonte", Sql.list("SELECT COALESCE(cv.nome, 'Pacientes (particular e coparticipação)') AS fonte, l.id_convenio, COUNT(*) AS qtd, SUM(l.valor) AS total, "
                + "SUM(CASE WHEN l.status = 'pago' THEN l.valor_pago ELSE 0 END) AS recebido FROM lancamentos l LEFT JOIN convenios cv ON cv.id_convenio = l.id_convenio "
                + "WHERE l.tipo = 'receber' AND l.status <> 'cancelado' AND l.competencia = ? GROUP BY l.id_convenio, cv.nome ORDER BY total DESC", m));
        d.put("receita_por_categoria", Sql.list("SELECT IF(categoria = 'convenio', origem, categoria) AS categoria, SUM(valor) AS total FROM lancamentos "
                + "WHERE tipo = 'receber' AND status <> 'cancelado' AND competencia = ? GROUP BY 1 ORDER BY total DESC", m));
        d.put("despesa_por_categoria", Sql.list("SELECT categoria, SUM(valor) AS total FROM lancamentos WHERE tipo = 'pagar' AND status <> 'cancelado' AND competencia = ? "
                + "GROUP BY categoria ORDER BY total DESC", m));
        d.put("producao_medicos", Sql.list("SELECT p.id_profissional, p.nome, p.vinculo, COUNT(DISTINCT c.id_consulta) AS consultas, SUM(l.valor) AS faturado "
                + "FROM lancamentos l JOIN consultas c ON l.origem = 'consulta' AND c.id_consulta = l.id_origem JOIN profissionais p ON p.id_profissional = c.id_medico "
                + "WHERE l.tipo = 'receber' AND l.status <> 'cancelado' AND l.competencia = ? GROUP BY p.id_profissional, p.nome, p.vinculo ORDER BY faturado DESC LIMIT 8", m));
        d.put("custo_materiais", money(Sql.one("SELECT COALESCE(SUM(quantidade * custo_unitario), 0) AS v FROM consumo_materiais WHERE registrado_em >= ? AND registrado_em < ?",
                from.atStartOfDay(), to.atStartOfDay()).get("v")));
        d.put("folha", Sql.one("SELECT COUNT(*) AS qtd, COALESCE(SUM(liquido), 0) AS total, COALESCE(SUM(status = 'paga'), 0) AS pagas FROM folha_pagamento WHERE competencia = ?", m));
        d.put("a_faturar", unbilled(m));

        List<Map<String, Object>> series = new ArrayList<>();
        for (int i = 5; i >= 0; i--) {
            String c = ym.minusMonths(i).toString();
            Map<String, Object> row = Sql.one("SELECT ? AS competencia, "
                    + "COALESCE(SUM(CASE WHEN tipo = 'receber' THEN valor END), 0) AS receita, COALESCE(SUM(CASE WHEN tipo = 'pagar' THEN valor END), 0) AS despesa "
                    + "FROM lancamentos WHERE status <> 'cancelado' AND competencia = ?", c, c);
            series.add(row);
        }
        d.put("serie", series);
        return d;
    }

    /** Care delivered in the month that has no receivable yet (billing not run). */
    long unbilled(String m) {
        return Sql.number("SELECT (SELECT COUNT(*) FROM consultas c WHERE c.status = 'realizada' AND DATE_FORMAT(c.data_hora, '%Y-%m') = ? "
                + "AND NOT EXISTS (SELECT 1 FROM lancamentos l WHERE l.origem = 'consulta' AND l.id_origem = c.id_consulta)) "
                + "+ (SELECT COUNT(*) FROM exames_agendados x WHERE x.status = 'realizado' AND DATE_FORMAT(x.data_hora, '%Y-%m') = ? "
                + "AND NOT EXISTS (SELECT 1 FROM lancamentos l WHERE l.origem = 'exame' AND l.id_origem = x.id_exame_agendado)) "
                + "+ (SELECT COUNT(*) FROM vacinas_aplicadas a WHERE DATE_FORMAT(a.aplicada_em, '%Y-%m') = ? "
                + "AND NOT EXISTS (SELECT 1 FROM lancamentos l WHERE l.origem = 'vacina' AND l.id_origem = a.id_aplicacao))", m, m, m);
    }

    // ---- billing -------------------------------------------------------------------------

    private static final String CONSULTA_PACIENTE = "INSERT IGNORE INTO lancamentos (tipo, categoria, descricao, valor, vencimento, id_paciente, origem, id_origem, parte, competencia, criado_por) "
            + "SELECT 'receber', 'consulta', CONCAT('Consulta · ', e.nome, IF(pc.id_preco IS NULL, ' (particular)', ' (coparticipação)')), "
            + "ROUND(IF(pc.id_preco IS NULL, pp.valor, pc.valor * pc.coparticipacao_pct / 100), 2), DATE(c.data_hora), c.id_paciente, 'consulta', c.id_consulta, 'paciente', "
            + "DATE_FORMAT(c.data_hora, '%Y-%m'), ? FROM consultas c JOIN especialidades e ON e.id_especialidade = c.id_especialidade JOIN pacientes pa ON pa.id_paciente = c.id_paciente "
            + "LEFT JOIN precos pp ON pp.tipo = 'consulta' AND pp.id_referencia = c.id_especialidade AND pp.id_convenio IS NULL "
            + "LEFT JOIN precos pc ON pc.tipo = 'consulta' AND pc.id_referencia = c.id_especialidade AND pc.id_convenio = pa.id_convenio "
            + "WHERE c.status = 'realizada' AND DATE_FORMAT(c.data_hora, '%Y-%m') = ? AND ROUND(IF(pc.id_preco IS NULL, pp.valor, pc.valor * pc.coparticipacao_pct / 100), 2) > 0";
    private static final String CONSULTA_CONVENIO = "INSERT IGNORE INTO lancamentos (tipo, categoria, descricao, valor, vencimento, id_convenio, id_paciente, origem, id_origem, parte, competencia, criado_por) "
            + "SELECT 'receber', 'convenio', CONCAT('Consulta · ', e.nome, ' · ', cv.nome), ROUND(pc.valor * (1 - pc.coparticipacao_pct / 100), 2), "
            + "DATE_ADD(DATE(c.data_hora), INTERVAL cv.prazo_pagamento_dias DAY), cv.id_convenio, c.id_paciente, 'consulta', c.id_consulta, 'convenio', DATE_FORMAT(c.data_hora, '%Y-%m'), ? "
            + "FROM consultas c JOIN especialidades e ON e.id_especialidade = c.id_especialidade JOIN pacientes pa ON pa.id_paciente = c.id_paciente "
            + "JOIN precos pc ON pc.tipo = 'consulta' AND pc.id_referencia = c.id_especialidade AND pc.id_convenio = pa.id_convenio "
            + "JOIN convenios cv ON cv.id_convenio = pa.id_convenio WHERE c.status = 'realizada' AND DATE_FORMAT(c.data_hora, '%Y-%m') = ? AND pc.coparticipacao_pct < 100";
    private static final String EXAME_PACIENTE = "INSERT IGNORE INTO lancamentos (tipo, categoria, descricao, valor, vencimento, id_paciente, origem, id_origem, parte, competencia, criado_por) "
            + "SELECT 'receber', 'exame', CONCAT('Exame · ', t.nome, IF(pc.id_preco IS NULL, ' (particular)', ' (coparticipação)')), "
            + "ROUND(IF(pc.id_preco IS NULL, pp.valor, pc.valor * pc.coparticipacao_pct / 100), 2), DATE(x.data_hora), x.id_paciente, 'exame', x.id_exame_agendado, 'paciente', "
            + "DATE_FORMAT(x.data_hora, '%Y-%m'), ? FROM exames_agendados x JOIN tipos_exame t ON t.id_tipo_exame = x.id_tipo_exame JOIN pacientes pa ON pa.id_paciente = x.id_paciente "
            + "LEFT JOIN precos pp ON pp.tipo = 'exame' AND pp.id_referencia = x.id_tipo_exame AND pp.id_convenio IS NULL "
            + "LEFT JOIN precos pc ON pc.tipo = 'exame' AND pc.id_referencia = x.id_tipo_exame AND pc.id_convenio = pa.id_convenio "
            + "WHERE x.status = 'realizado' AND DATE_FORMAT(x.data_hora, '%Y-%m') = ? AND ROUND(IF(pc.id_preco IS NULL, pp.valor, pc.valor * pc.coparticipacao_pct / 100), 2) > 0";
    private static final String EXAME_CONVENIO = "INSERT IGNORE INTO lancamentos (tipo, categoria, descricao, valor, vencimento, id_convenio, id_paciente, origem, id_origem, parte, competencia, criado_por) "
            + "SELECT 'receber', 'convenio', CONCAT('Exame · ', t.nome, ' · ', cv.nome), ROUND(pc.valor * (1 - pc.coparticipacao_pct / 100), 2), "
            + "DATE_ADD(DATE(x.data_hora), INTERVAL cv.prazo_pagamento_dias DAY), cv.id_convenio, x.id_paciente, 'exame', x.id_exame_agendado, 'convenio', DATE_FORMAT(x.data_hora, '%Y-%m'), ? "
            + "FROM exames_agendados x JOIN tipos_exame t ON t.id_tipo_exame = x.id_tipo_exame JOIN pacientes pa ON pa.id_paciente = x.id_paciente "
            + "JOIN precos pc ON pc.tipo = 'exame' AND pc.id_referencia = x.id_tipo_exame AND pc.id_convenio = pa.id_convenio "
            + "JOIN convenios cv ON cv.id_convenio = pa.id_convenio WHERE x.status = 'realizado' AND DATE_FORMAT(x.data_hora, '%Y-%m') = ? AND pc.coparticipacao_pct < 100";
    private static final String VACINA = "INSERT IGNORE INTO lancamentos (tipo, categoria, descricao, valor, vencimento, id_paciente, origem, id_origem, parte, competencia, criado_por) "
            + "SELECT 'receber', 'vacina', CONCAT('Vacina · ', v.nome), pp.valor, DATE(a.aplicada_em), a.id_paciente, 'vacina', a.id_aplicacao, 'paciente', DATE_FORMAT(a.aplicada_em, '%Y-%m'), ? "
            + "FROM vacinas_aplicadas a JOIN vacinas v ON v.id_vacina = a.id_vacina "
            + "JOIN precos pp ON pp.tipo = 'vacina' AND pp.id_referencia = a.id_vacina AND pp.id_convenio IS NULL WHERE DATE_FORMAT(a.aplicada_em, '%Y-%m') = ?";

    /**
     * Creates the receivables of the month for realized consultations, exams and applied vaccines:
     * the patient's part (particular price or co-payment) and the convênio's part. Running it twice
     * creates nothing new (unique origin + id + part).
     */
    public int bill(String competence, Integer userId) {
        String m = month(competence);
        int created = 0;
        try (Connection conn = ConnectionFactory.getConnection()) {
            conn.setAutoCommit(false);
            try {
                for (String sql : List.of(CONSULTA_PACIENTE, CONSULTA_CONVENIO, EXAME_PACIENTE, EXAME_CONVENIO, VACINA)) {
                    created += Sql.execute(conn, sql, userId, m);
                }
                AuditLog.record(conn, userId, "financeiro.faturamento", "lancamentos", null, null, "competencia=" + m + " criados=" + created, null);
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Falha ao faturar a competência " + m, e);
        }
        return created;
    }

    // ---- prices --------------------------------------------------------------------------

    /** Price table: one row per item (specialty, exam type, vaccine) with the particular price and each convênio. */
    public Map<String, Object> prices() {
        List<Map<String, Object>> items = Sql.list("SELECT 'consulta' AS tipo, id_especialidade AS id_referencia, nome, 'Consulta' AS grupo FROM especialidades "
                + "UNION ALL SELECT 'exame', id_tipo_exame, nome, categoria FROM tipos_exame WHERE ativo = 1 "
                + "UNION ALL SELECT 'vacina', id_vacina, nome, 'Vacina' FROM vacinas WHERE ativo = 1 ORDER BY 1, 4, 3");
        List<Map<String, Object>> prices = Sql.list("SELECT tipo, id_referencia, convenio_chave, valor, coparticipacao_pct, atualizado_em FROM precos");
        Map<String, Map<String, Object>> byItem = new LinkedHashMap<>();
        for (Map<String, Object> it : items) {
            it.put("precos", new LinkedHashMap<String, Object>());
            byItem.put(it.get("tipo") + ":" + it.get("id_referencia"), it);
        }
        for (Map<String, Object> p : prices) {
            Map<String, Object> it = byItem.get(p.get("tipo") + ":" + p.get("id_referencia"));
            if (it != null) {
                @SuppressWarnings("unchecked")
                Map<String, Object> slot = (Map<String, Object>) it.get("precos");
                slot.put(String.valueOf(p.get("convenio_chave")), Map.of("valor", p.get("valor"), "coparticipacao_pct", p.get("coparticipacao_pct")));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("itens", items);
        out.put("convenios", new InsurerDAO().findAll().stream().map(Insurer::toMap).toList());
        return out;
    }

    /**
     * Sets one price. {@code id_convenio} empty = particular. For a convênio, an empty value removes
     * the price: the procedure is then not covered and the patient pays the particular price.
     */
    public Result savePrice(Map<String, Object> p, Integer userId) {
        Map<String, String> e = new LinkedHashMap<>();
        String type = str(p.get("tipo"));
        Long ref = lng(p.get("id_referencia"));
        Long insurer = lng(p.get("id_convenio"));
        if (insurer != null && insurer <= 0) {
            insurer = null;
        }
        BigDecimal value = dec(p.get("valor"));
        BigDecimal copay = p.get("coparticipacao_pct") == null ? BigDecimal.ZERO : dec(p.get("coparticipacao_pct"));
        if (!PRICE_TYPES.contains(type)) {
            e.put("tipo", "Tipo inválido.");
        }
        if (ref == null || !referenceExists(type, ref)) {
            e.put("id_referencia", "Item não encontrado.");
        }
        if (insurer != null && new InsurerDAO().findById(insurer).isEmpty()) {
            e.put("id_convenio", "Convênio não encontrado.");
        }
        if (value == null && insurer == null) {
            e.put("valor", "O preço particular é obrigatório.");
        } else if (value != null && (value.signum() < 0 || value.compareTo(new BigDecimal("999999")) > 0)) {
            e.put("valor", "Valor entre 0 e 999.999.");
        }
        if (copay == null || copay.signum() < 0 || copay.compareTo(BigDecimal.valueOf(100)) > 0) {
            e.put("coparticipacao_pct", "Coparticipação entre 0% e 100%.");
        } else if (insurer == null && copay.signum() != 0) {
            e.put("coparticipacao_pct", "Coparticipação só existe em preço de convênio.");
        }
        if (!e.isEmpty()) {
            return Result.invalid(e);
        }
        String detail = type + ":" + ref + " convenio=" + (insurer == null ? "particular" : insurer) + " valor=" + (value == null ? "removido" : value)
                + " copart=" + copay;
        if (value == null) {
            Sql.execute("DELETE FROM precos WHERE tipo = ? AND id_referencia = ? AND id_convenio = ?", type, ref, insurer);
        } else {
            Sql.execute("INSERT INTO precos (tipo, id_referencia, id_convenio, valor, coparticipacao_pct, atualizado_por) VALUES (?, ?, ?, ?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE valor = VALUES(valor), coparticipacao_pct = VALUES(coparticipacao_pct), atualizado_por = VALUES(atualizado_por)",
                    type, ref, insurer, value, copay, userId);
        }
        AuditLog.record(userId, "financeiro.preco", "precos", ref, null, detail, null);
        return Result.done(ref);
    }

    private static boolean referenceExists(String type, long ref) {
        String sql = switch (type) {
            case "consulta" -> "SELECT COUNT(*) FROM especialidades WHERE id_especialidade = ?";
            case "exame" -> "SELECT COUNT(*) FROM tipos_exame WHERE id_tipo_exame = ?";
            default -> "SELECT COUNT(*) FROM vacinas WHERE id_vacina = ?";
        };
        return Sql.number(sql, ref) > 0;
    }

    // ---- insurers ------------------------------------------------------------------------

    public List<Map<String, Object>> insurers() {
        Map<Long, Map<String, Object>> stats = new LinkedHashMap<>();
        for (Map<String, Object> r : Sql.list("SELECT cv.id_convenio, (SELECT COUNT(*) FROM pacientes p WHERE p.id_convenio = cv.id_convenio) AS pacientes, "
                + "(SELECT COUNT(*) FROM precos pr WHERE pr.id_convenio = cv.id_convenio) AS precos, "
                + "(SELECT COALESCE(SUM(valor), 0) FROM lancamentos l WHERE l.id_convenio = cv.id_convenio AND l.parte = 'convenio' AND l.status = 'aberto') AS a_receber "
                + "FROM convenios cv")) {
            stats.put(((Number) r.get("id_convenio")).longValue(), r);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Insurer i : new InsurerDAO().findAll()) {
            Map<String, Object> m = i.toMap();
            Map<String, Object> s = stats.getOrDefault(i.getId(), Map.of());
            m.put("pacientes", s.getOrDefault("pacientes", 0));
            m.put("precos", s.getOrDefault("precos", 0));
            m.put("a_receber", s.getOrDefault("a_receber", 0));
            out.add(m);
        }
        return out;
    }

    public Result saveInsurer(Long id, Map<String, Object> p, Integer userId) {
        InsurerDAO dao = new InsurerDAO();
        Insurer i;
        if (id != null) {
            Optional<Insurer> found = dao.findById(id);
            if (found.isEmpty()) {
                return Result.fail("Convênio não encontrado.");
            }
            i = found.get();
        } else {
            i = new Insurer();
            i.setActive(true);
        }
        if (p.containsKey("nome")) {
            i.setName(str(p.get("nome")));
        }
        if (p.containsKey("registro_ans")) {
            i.setAnsCode(str(p.get("registro_ans")).replaceAll("\\D", ""));
        }
        if (p.containsKey("cnpj")) {
            i.setCnpj(str(p.get("cnpj")).replaceAll("\\D", ""));
        }
        if (p.containsKey("prazo_pagamento_dias")) {
            Long days = lng(p.get("prazo_pagamento_dias"));
            i.setPaymentDays(days == null ? -1 : days.intValue());
        }
        if (p.containsKey("ativo")) {
            i.setActive(bool(p.get("ativo"), true));
        }
        Map<String, String> e = i.validate();
        if (e.isEmpty() && dao.nameTaken(i.getName(), i.getId())) {
            e.put("nome", "Já existe um convênio com esse nome.");
        }
        if (!e.isEmpty()) {
            return Result.invalid(e);
        }
        if (id == null) {
            dao.insert(i);
        } else {
            dao.update(i);
        }
        AuditLog.record(userId, id == null ? "financeiro.convenio.criado" : "financeiro.convenio.alterado", "convenios", i.getId(), null, i.getName(), null);
        return Result.done(i.getId());
    }

    // ---- entries -------------------------------------------------------------------------

    /** Paged entries with the totals of the whole filter (not only the page). */
    public Map<String, Object> entries(String type, String status, String competence, Long insurerId, String text, utils.Page page) {
        LocalDate today = Patient.today();
        String c = competence == null || competence.isBlank() ? null : month(competence);
        FinancialEntryDAO dao = new FinancialEntryDAO();
        FinancialEntryDAO.Totals t = dao.totals(type, status, c, insurerId, text, today);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (FinancialEntry e : dao.search(type, status, c, insurerId, text, today, page)) {
            Map<String, Object> m = e.toMap();
            m.put("vencido", e.isOverdue(today));
            rows.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("lista", page.reply(rows, t.count()));
        out.put("totais", Map.of("receber", t.receivable(), "pagar", t.payable(), "saldo_aberto", t.open()));
        return out;
    }

    public Result createEntry(Map<String, Object> p, Integer userId) {
        FinancialEntry e = new FinancialEntry();
        e.setType(str(p.get("tipo")));
        e.setCategory(str(p.get("categoria")));
        e.setDescription(str(p.get("descricao")));
        e.setAmount(dec(p.get("valor")));
        e.setDueDate(date(p.get("vencimento")));
        Long insurer = lng(p.get("id_convenio"));
        e.setInsurerId(insurer != null && insurer > 0 ? insurer : null);
        e.setCompetence(e.getDueDate() == null ? null : YearMonth.from(e.getDueDate()).toString());
        e.setCreatedBy(userId);
        Map<String, String> errors = e.validate();
        if (e.getInsurerId() != null && new InsurerDAO().findById(e.getInsurerId()).isEmpty()) {
            errors.put("id_convenio", "Convênio não encontrado.");
        }
        if (!errors.isEmpty()) {
            return Result.invalid(errors);
        }
        new FinancialEntryDAO().insert(e);
        AuditLog.record(userId, "financeiro.lancamento.criado", "lancamentos", e.getId(), null, e.getType() + " " + e.getAmount() + " " + e.getDescription(), null);
        return Result.done(e.getId());
    }

    /** Settles an open entry. Default date is today and default amount is the full value. */
    public Result pay(long id, Map<String, Object> p, Integer userId) {
        FinancialEntryDAO dao = new FinancialEntryDAO();
        Optional<FinancialEntry> found = dao.findById(id);
        if (found.isEmpty()) {
            return Result.fail("Lançamento não encontrado.");
        }
        FinancialEntry e = found.get();
        if (!"aberto".equals(e.getStatus())) {
            return Result.fail("Só lançamentos em aberto podem ser baixados.");
        }
        LocalDate on = p.get("pago_em") == null || str(p.get("pago_em")).isEmpty() ? Patient.today() : date(p.get("pago_em"));
        BigDecimal amount = p.get("valor_pago") == null || str(p.get("valor_pago")).isEmpty() ? e.getAmount() : dec(p.get("valor_pago"));
        String method = str(p.get("forma_pagamento"));
        Map<String, String> errors = new LinkedHashMap<>();
        if (on == null || on.isAfter(Patient.today())) {
            errors.put("pago_em", "Data de pagamento inválida (não pode ser futura).");
        }
        if (amount == null || amount.signum() <= 0) {
            errors.put("valor_pago", "Informe o valor pago.");
        }
        if (!FinancialEntry.PAYMENT_METHODS.contains(method)) {
            errors.put("forma_pagamento", "Escolha a forma de pagamento.");
        }
        if (!errors.isEmpty()) {
            return Result.invalid(errors);
        }
        if ("folha".equals(e.getOrigin())) {
            return payPayrollEntry(e, on, userId);
        }
        BigDecimal rest = e.getAmount().subtract(amount);
        try (Connection conn = ConnectionFactory.getConnection()) {
            conn.setAutoCommit(false);
            try {
                if (Sql.execute(conn, "UPDATE lancamentos SET status = 'pago', pago_em = ?, valor_pago = ?, forma_pagamento = ? WHERE id_lancamento = ? AND status = 'aberto'",
                        on, amount, method, id) != 1) {
                    conn.rollback();
                    return Result.fail("O lançamento mudou enquanto você editava. Atualize a lista.");
                }
                long remainder = 0;
                if (rest.signum() > 0) {
                    // Partial payment: the rest stays open as a new entry linked to this one, so nothing is lost.
                    remainder = Sql.insert(conn, "INSERT INTO lancamentos (tipo, categoria, descricao, valor, vencimento, id_convenio, id_paciente, origem, id_origem, "
                            + "parte, competencia, criado_por) SELECT tipo, categoria, LEFT(CONCAT('Saldo · ', descricao), 200), ?, vencimento, id_convenio, id_paciente, "
                            + "'saldo', id_lancamento, 'unico', competencia, ? FROM lancamentos WHERE id_lancamento = ?", rest, userId, id);
                }
                AuditLog.record(conn, userId, "financeiro.lancamento.baixa", "lancamentos", id, null,
                        amount + " " + method + " em " + on + (remainder > 0 ? " parcial; saldo " + rest + " no lançamento " + remainder : ""), null);
                conn.commit();
                return Result.done(id);
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Falha ao baixar o lançamento " + id, ex);
        }
    }

    /** Open remainder left by a partial payment of {@code id}, if any. */
    public Optional<Map<String, Object>> remainderOf(long id) {
        Map<String, Object> r = Sql.one("SELECT id_lancamento, valor FROM lancamentos WHERE origem = 'saldo' AND id_origem = ?", id);
        return r == null || r.isEmpty() ? Optional.empty() : Optional.of(r);
    }

    public Result cancel(long id, String reason, Integer userId) {
        String r = reason == null ? "" : reason.trim();
        if (r.length() < 5 || r.length() > 255) {
            return Result.invalid(Map.of("motivo", "Explique o cancelamento (5 a 255 caracteres)."));
        }
        Optional<FinancialEntry> found = new FinancialEntryDAO().findById(id);
        if (found.isEmpty()) {
            return Result.fail("Lançamento não encontrado.");
        }
        if (!"aberto".equals(found.get().getStatus())) {
            return Result.fail("Lançamento pago ou já cancelado não pode ser cancelado.");
        }
        if ("folha".equals(found.get().getOrigin())) {
            return Result.fail("Lançamentos da folha são ajustados na aba Folha.");
        }
        if (!new FinancialEntryDAO().cancel(id, r)) {
            return Result.fail("O lançamento mudou enquanto você editava. Atualize a lista.");
        }
        AuditLog.record(userId, "financeiro.lancamento.cancelado", "lancamentos", id, null, r, null);
        return Result.done(id);
    }

    // ---- materials -----------------------------------------------------------------------

    /** Stock and forecast screen (see {@link Stock#overview}). */
    public Map<String, Object> materials(String competence, Map<String, String> filters, utils.Page page) {
        return new Stock().overview(competence, filters, page);
    }

    /** Every material of the month, no paging (kept for reports and tests). */
    public List<Map<String, Object>> materialsOfMonth(String competence) {
        YearMonth ym = YearMonth.parse(month(competence));
        return new MaterialDAO().withUsage(ym.atDay(1), ym.plusMonths(1).atDay(1)).stream().map(Material::toMap).toList();
    }

    public Result saveMaterial(Long id, Map<String, Object> p, Integer userId) {
        MaterialDAO dao = new MaterialDAO();
        Material m;
        if (id != null) {
            Optional<Material> found = dao.findById(id);
            if (found.isEmpty()) {
                return Result.fail("Material não encontrado.");
            }
            m = found.get();
        } else {
            m = new Material();
            m.setActive(true);
            m.setCategory("Consumo");
            m.setUnit("un");
        }
        if (p.containsKey("nome")) {
            m.setName(str(p.get("nome")));
        }
        if (p.containsKey("categoria")) {
            m.setCategory(str(p.get("categoria")));
        }
        if (p.containsKey("unidade")) {
            m.setUnit(str(p.get("unidade")));
        }
        if (p.containsKey("custo_unitario")) {
            m.setUnitCost(dec(p.get("custo_unitario")));
        }
        if (p.containsKey("ativo")) {
            m.setActive(bool(p.get("ativo"), true));
        }
        if (p.containsKey("estoque_minimo")) {
            BigDecimal min = str(p.get("estoque_minimo")).isEmpty() ? BigDecimal.ZERO : dec(p.get("estoque_minimo"));
            m.setMinStock(min == null ? BigDecimal.valueOf(-1) : min);
        }
        if (p.containsKey("prazo_reposicao_dias")) {
            Long days = lng(p.get("prazo_reposicao_dias"));
            m.setLeadTimeDays(days == null ? -1 : days.intValue());
        }
        if (p.containsKey("cobertura_alvo_dias")) {
            Long days = lng(p.get("cobertura_alvo_dias"));
            m.setTargetCoverageDays(days == null ? -1 : days.intValue());
        }
        Map<String, String> e = m.validate();
        if (e.isEmpty() && dao.nameTaken(m.getName(), m.getId())) {
            e.put("nome", "Já existe um material com esse nome.");
        }
        if (!e.isEmpty()) {
            return Result.invalid(e);
        }
        if (id == null) {
            dao.insert(m);
        } else {
            dao.update(m);
        }
        AuditLog.record(userId, id == null ? "financeiro.material.criado" : "financeiro.material.alterado", "materiais", m.getId(), null,
                m.getName() + " " + m.getUnitCost(), null);
        return Result.done(m.getId());
    }

    /** Records material used and lowers the stock (cost frozen at today's unit cost). */
    public Result recordUsage(Map<String, Object> p, Integer userId) {
        return new Stock().usage(p, userId);
    }

    // ---- staff pay and payroll -----------------------------------------------------------

    public List<Map<String, Object>> staff() {
        return Sql.list("SELECT id_profissional, nome, tipo, vinculo, salario_base, repasse_pct, ativo FROM profissionais ORDER BY ativo DESC, tipo, nome");
    }

    public Result saveCompensation(long professionalId, Map<String, Object> p, Integer userId) {
        Map<String, Object> pro = Sql.one("SELECT id_profissional, nome, tipo FROM profissionais WHERE id_profissional = ?", professionalId);
        if (pro == null || pro.isEmpty()) {
            return Result.fail("Profissional não encontrado.");
        }
        String contract = str(p.get("vinculo"));
        BigDecimal salary = p.get("salario_base") == null ? BigDecimal.ZERO : dec(p.get("salario_base"));
        BigDecimal share = p.get("repasse_pct") == null ? BigDecimal.ZERO : dec(p.get("repasse_pct"));
        Map<String, String> e = new LinkedHashMap<>();
        if (!List.of("clt", "pj").contains(contract)) {
            e.put("vinculo", "Escolha CLT ou PJ.");
        }
        if (salary == null || salary.signum() < 0 || salary.compareTo(new BigDecimal("500000")) > 0) {
            e.put("salario_base", "Salário entre 0 e 500.000.");
        }
        if (share == null || share.signum() < 0 || share.compareTo(BigDecimal.valueOf(100)) > 0) {
            e.put("repasse_pct", "Repasse entre 0% e 100%.");
        } else if (share.signum() > 0 && !"medico".equals(pro.get("tipo"))) {
            e.put("repasse_pct", "Repasse por produção só para médicos.");
        }
        if (e.isEmpty() && salary.signum() == 0 && share.signum() == 0) {
            e.put("salario_base", "Informe salário ou repasse.");
        }
        if (!e.isEmpty()) {
            return Result.invalid(e);
        }
        Sql.execute("UPDATE profissionais SET vinculo = ?, salario_base = ?, repasse_pct = ? WHERE id_profissional = ?", contract, salary, share, professionalId);
        AuditLog.record(userId, "financeiro.remuneracao", "profissionais", professionalId, null,
                contract + " salario=" + salary + " repasse=" + share + "%", null);
        return Result.done(professionalId);
    }

    /** Month's payroll with cost analysis, trend and forecast (see {@link Payroll}). */
    public Map<String, Object> payroll(String competence, Map<String, String> filters, utils.Page page) {
        return new Payroll().overview(competence, filters, page);
    }

    /**
     * Generates the month's payroll: bills the month first (doctor's share depends on it), then one
     * item per active professional with pay set, and its payable due on the 5th of the next month.
     */
    public Result generatePayroll(String competence, Integer userId) {
        String m = month(competence);
        if (YearMonth.parse(m).isAfter(YearMonth.from(Patient.today()))) {
            return Result.fail("Não é possível gerar folha de competência futura.");
        }
        bill(m, userId);
        try (Connection conn = ConnectionFactory.getConnection()) {
            conn.setAutoCommit(false);
            try {
                // A PJ doctor with nothing billed in the month gets no item (nothing to pay).
                int created = Sql.execute(conn, "INSERT IGNORE INTO folha_pagamento (id_profissional, competencia, vinculo, salario_base, repasse, descontos) "
                        + "SELECT * FROM (SELECT p.id_profissional, ? AS competencia, p.vinculo, p.salario_base, ROUND(p.repasse_pct / 100 * COALESCE((SELECT SUM(l.valor) "
                        + "FROM lancamentos l JOIN consultas c ON c.id_consulta = l.id_origem WHERE l.origem = 'consulta' AND l.tipo = 'receber' AND l.status <> 'cancelado' "
                        + "AND c.id_medico = p.id_profissional AND l.competencia = ?), 0), 2) AS repasse, IF(p.vinculo = 'clt', ROUND(p.salario_base * ?, 2), 0) AS descontos "
                        + "FROM profissionais p WHERE p.ativo = 1 AND (p.salario_base > 0 OR p.repasse_pct > 0)) x WHERE x.salario_base + x.repasse > 0",
                        m, m, PayrollItem.CLT_DEDUCTION);
                Sql.execute(conn, "INSERT IGNORE INTO lancamentos (tipo, categoria, descricao, valor, vencimento, origem, id_origem, parte, competencia, criado_por) "
                        + "SELECT 'pagar', 'folha', CONCAT(IF(f.vinculo = 'pj', 'Repasse médico · ', 'Salário · '), pr.nome, ' · ', f.competencia), f.liquido, "
                        + "DATE_ADD(STR_TO_DATE(CONCAT(f.competencia, '-05'), '%Y-%m-%d'), INTERVAL 1 MONTH), 'folha', f.id_folha, 'unico', f.competencia, ? "
                        + "FROM folha_pagamento f JOIN profissionais pr ON pr.id_profissional = f.id_profissional WHERE f.competencia = ? AND f.liquido > 0", userId, m);
                AuditLog.record(conn, userId, "financeiro.folha.gerada", "folha_pagamento", null, null, "competencia=" + m + " itens=" + created, null);
                conn.commit();
                return Result.done(created);
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Falha ao gerar a folha " + m, e);
        }
    }

    /** Adjusts additions and deductions of an open item and its payable. */
    public Result adjustPayroll(long id, Map<String, Object> p, Integer userId) {
        PayrollDAO dao = new PayrollDAO();
        Optional<PayrollItem> found = dao.findById(id);
        if (found.isEmpty()) {
            return Result.fail("Item da folha não encontrado.");
        }
        PayrollItem f = found.get();
        if (!"aberta".equals(f.getStatus())) {
            return Result.fail("Folha já paga não muda.");
        }
        if (p.containsKey("adicionais")) {
            f.setAdditions(dec(p.get("adicionais")) == null ? BigDecimal.valueOf(-1) : dec(p.get("adicionais")));
        }
        if (p.containsKey("descontos")) {
            f.setDeductions(dec(p.get("descontos")) == null ? BigDecimal.valueOf(-1) : dec(p.get("descontos")));
        }
        Map<String, String> e = f.validate();
        if (!e.isEmpty()) {
            return Result.invalid(e);
        }
        dao.update(f);
        // The payable follows the net: a net of zero cancels it (nothing to pay) and a later raise reopens it.
        if (f.getNet().signum() == 0) {
            Sql.execute("UPDATE lancamentos SET status = 'cancelado', motivo_cancelamento = 'Líquido da folha zerado no ajuste' "
                    + "WHERE origem = 'folha' AND id_origem = ? AND status = 'aberto'", id);
        } else if (Sql.execute("UPDATE lancamentos SET valor = ?, status = 'aberto', motivo_cancelamento = NULL WHERE origem = 'folha' AND id_origem = ? "
                + "AND status IN ('aberto', 'cancelado')", f.getNet(), id) == 0) {
            Sql.execute("INSERT INTO lancamentos (tipo, categoria, descricao, valor, vencimento, origem, id_origem, parte, competencia, criado_por) "
                    + "SELECT 'pagar', 'folha', CONCAT(IF(f.vinculo = 'pj', 'Repasse médico · ', 'Salário · '), pr.nome, ' · ', f.competencia), f.liquido, "
                    + "DATE_ADD(STR_TO_DATE(CONCAT(f.competencia, '-05'), '%Y-%m-%d'), INTERVAL 1 MONTH), 'folha', f.id_folha, 'unico', f.competencia, ? "
                    + "FROM folha_pagamento f JOIN profissionais pr ON pr.id_profissional = f.id_profissional WHERE f.id_folha = ?", userId, id);
        }
        AuditLog.record(userId, "financeiro.folha.ajuste", "folha_pagamento", id, null,
                "adicionais=" + f.getAdditions() + " descontos=" + f.getDeductions(), null);
        return Result.done(id);
    }

    public Result payPayroll(long id, Integer userId) {
        Optional<FinancialEntry> entry = Sql.list("SELECT id_lancamento FROM lancamentos WHERE origem = 'folha' AND id_origem = ?", id).stream()
                .findFirst().flatMap(r -> new FinancialEntryDAO().findById(((Number) r.get("id_lancamento")).longValue()));
        Optional<PayrollItem> item = new PayrollDAO().findById(id);
        if (item.isEmpty() || entry.isEmpty()) {
            return Result.fail("Item da folha não encontrado.");
        }
        if (!"aberta".equals(item.get().getStatus())) {
            return Result.fail("Este item já foi pago.");
        }
        if (item.get().getNet().signum() == 0) {
            return Result.fail("O líquido deste item é zero: não há nada a pagar.");
        }
        return payPayrollEntry(entry.get(), Patient.today(), userId);
    }

    private Result payPayrollEntry(FinancialEntry e, LocalDate on, Integer userId) {
        try (Connection conn = ConnectionFactory.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int a = Sql.execute(conn, "UPDATE folha_pagamento SET status = 'paga', pago_em = ? WHERE id_folha = ? AND status = 'aberta'", on, Long.parseLong(
                        String.valueOf(Sql.one(conn, "SELECT id_origem FROM lancamentos WHERE id_lancamento = ?", e.getId()).get("id_origem"))));
                int b = Sql.execute(conn, "UPDATE lancamentos SET status = 'pago', pago_em = ?, valor_pago = valor, forma_pagamento = 'transferencia' "
                        + "WHERE id_lancamento = ? AND status = 'aberto'", on, e.getId());
                if (a != 1 || b != 1) {
                    conn.rollback();
                    return Result.fail("A folha mudou enquanto você editava. Atualize a lista.");
                }
                AuditLog.record(conn, userId, "financeiro.folha.paga", "lancamentos", e.getId(), null, e.getDescription(), null);
                conn.commit();
                return Result.done(e.getId());
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Falha ao pagar a folha", ex);
        }
    }
}
