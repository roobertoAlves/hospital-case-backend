package dao;

import domain.FinancialEntry;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Receivables and payables. Only the patient's name is read: no clinical data reaches finance. */
public class FinancialEntryDAO extends AbstractDAO<FinancialEntry> {

    private static final String SELECT = "SELECT l.*, cv.nome AS convenio_nome, pa.nome AS paciente_nome FROM lancamentos l "
            + "LEFT JOIN convenios cv ON cv.id_convenio = l.id_convenio LEFT JOIN pacientes pa ON pa.id_paciente = l.id_paciente ";

    @Override
    protected String table() {
        return "lancamentos";
    }

    @Override
    protected String idColumn() {
        return "id_lancamento";
    }

    @Override
    public Optional<FinancialEntry> findById(Long id) {
        return queryOne(SELECT + "WHERE l.id_lancamento = ?", id);
    }

    /**
     * Filtered list. {@code status} accepts aberto, pago, cancelado or vencido (open and past due).
     * {@code competence} AAAA-MM; empty means every month.
     */
    public List<FinancialEntry> search(String type, String status, String competence, Long insurerId, String text, LocalDate today, utils.Page page) {
        List<Object> p = new ArrayList<>();
        String where = where(type, status, competence, insurerId, text, today, p);
        utils.Page served = page.clamp(totals(type, status, competence, insurerId, text, today).count());
        p.add(served.size());
        p.add(served.offset());
        return query(SELECT + where + "ORDER BY l.vencimento DESC, l.id_lancamento DESC LIMIT ? OFFSET ?", p.toArray());
    }

    /** Count and sums of the filtered entries (whole result, not only the page). */
    public record Totals(long count, java.math.BigDecimal receivable, java.math.BigDecimal payable, java.math.BigDecimal open) {
    }

    public Totals totals(String type, String status, String competence, Long insurerId, String text, LocalDate today) {
        List<Object> p = new ArrayList<>();
        String where = where(type, status, competence, insurerId, text, today, p);
        java.util.Map<String, Object> r = database.Sql.one("SELECT COUNT(*) AS qtd, COALESCE(SUM(IF(l.tipo = 'receber' AND l.status <> 'cancelado', l.valor, 0)), 0) AS receber, "
                + "COALESCE(SUM(IF(l.tipo = 'pagar' AND l.status <> 'cancelado', l.valor, 0)), 0) AS pagar, "
                + "COALESCE(SUM(IF(l.status = 'aberto', IF(l.tipo = 'receber', l.valor, -l.valor), 0)), 0) AS aberto "
                + "FROM lancamentos l LEFT JOIN pacientes pa ON pa.id_paciente = l.id_paciente " + where, p.toArray());
        return new Totals(((Number) r.get("qtd")).longValue(), new java.math.BigDecimal(r.get("receber").toString()),
                new java.math.BigDecimal(r.get("pagar").toString()), new java.math.BigDecimal(r.get("aberto").toString()));
    }

    private static String where(String type, String status, String competence, Long insurerId, String text, LocalDate today, List<Object> p) {
        StringBuilder sql = new StringBuilder("WHERE 1 = 1 ");
        if (type != null && !type.isBlank()) {
            sql.append("AND l.tipo = ? ");
            p.add(type);
        }
        if ("vencido".equals(status)) {
            sql.append("AND l.status = 'aberto' AND l.vencimento < ? ");
            p.add(today);
        } else if (status != null && !status.isBlank()) {
            sql.append("AND l.status = ? ");
            p.add(status);
        }
        if (competence != null && !competence.isBlank()) {
            sql.append("AND l.competencia = ? ");
            p.add(competence);
        }
        if (insurerId != null && insurerId > 0) {
            sql.append("AND l.id_convenio = ? ");
            p.add(insurerId);
        }
        if (text != null && !text.isBlank()) {
            sql.append("AND (l.descricao LIKE ? OR pa.nome LIKE ?) ");
            p.add("%" + text + "%");
            p.add("%" + text + "%");
        }
        return sql.toString();
    }

    public boolean pay(long id, LocalDate on, java.math.BigDecimal amount, String method) {
        return execute("UPDATE lancamentos SET status = 'pago', pago_em = ?, valor_pago = ?, forma_pagamento = ? "
                + "WHERE id_lancamento = ? AND status = 'aberto'", on, amount, method, id) > 0;
    }

    public boolean cancel(long id, String reason) {
        return execute("UPDATE lancamentos SET status = 'cancelado', motivo_cancelamento = ? WHERE id_lancamento = ? AND status = 'aberto'",
                reason, id) > 0;
    }

    @Override
    protected FinancialEntry map(ResultSet rs) throws SQLException {
        FinancialEntry e = new FinancialEntry();
        e.setId(rs.getLong("id_lancamento"));
        e.setType(rs.getString("tipo"));
        e.setCategory(rs.getString("categoria"));
        e.setDescription(rs.getString("descricao"));
        e.setAmount(rs.getBigDecimal("valor"));
        e.setDueDate(date(rs, "vencimento"));
        e.setStatus(rs.getString("status"));
        e.setPaidOn(date(rs, "pago_em"));
        e.setPaidAmount(rs.getBigDecimal("valor_pago"));
        e.setPaymentMethod(rs.getString("forma_pagamento"));
        e.setInsurerId(longOrNull(rs, "id_convenio"));
        e.setInsurerName(rs.getString("convenio_nome"));
        e.setPatientId(longOrNull(rs, "id_paciente"));
        e.setPatientName(rs.getString("paciente_nome"));
        e.setOrigin(rs.getString("origem"));
        e.setCompetence(rs.getString("competencia"));
        e.setCancelReason(rs.getString("motivo_cancelamento"));
        return e;
    }

    @Override
    protected FinancialEntry insert(Connection conn, FinancialEntry e) throws SQLException {
        e.setId(insertKey(conn, "INSERT INTO lancamentos (tipo, categoria, descricao, valor, vencimento, id_convenio, origem, competencia, criado_por) "
                + "VALUES (?, ?, ?, ?, ?, ?, 'manual', ?, ?)", e.getType(), e.getCategory(), e.getDescription(), e.getAmount(), e.getDueDate(),
                e.getInsurerId(), e.getCompetence(), e.getCreatedBy()));
        return e;
    }

    @Override
    protected boolean update(Connection conn, FinancialEntry e) {
        throw new UnsupportedOperationException("Entries change only by pay() or cancel(); cancel and create a new one to correct.");
    }

    @Override
    public boolean delete(Long id) {
        throw new UnsupportedOperationException("Entries are cancelled with a reason, never deleted.");
    }
}
