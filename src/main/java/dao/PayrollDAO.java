package dao;

import domain.PayrollItem;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

public class PayrollDAO extends AbstractDAO<PayrollItem> {

    private static final String SELECT = "SELECT f.*, p.nome AS profissional_nome, p.tipo AS profissional_tipo FROM folha_pagamento f "
            + "JOIN profissionais p ON p.id_profissional = f.id_profissional ";

    @Override
    protected String table() {
        return "folha_pagamento";
    }

    @Override
    protected String idColumn() {
        return "id_folha";
    }

    @Override
    public Optional<PayrollItem> findById(Long id) {
        return queryOne(SELECT + "WHERE f.id_folha = ?", id);
    }

    public List<PayrollItem> ofCompetence(String competence) {
        return query(SELECT + "WHERE f.competencia = ? ORDER BY p.tipo, p.nome", competence);
    }

    @Override
    protected PayrollItem map(ResultSet rs) throws SQLException {
        PayrollItem f = new PayrollItem();
        f.setId(rs.getLong("id_folha"));
        f.setProfessionalId(rs.getLong("id_profissional"));
        f.setProfessionalName(rs.getString("profissional_nome"));
        f.setProfessionalType(rs.getString("profissional_tipo"));
        f.setCompetence(rs.getString("competencia"));
        f.setContract(rs.getString("vinculo"));
        f.setBaseSalary(money(rs, "salario_base"));
        f.setShare(money(rs, "repasse"));
        f.setAdditions(money(rs, "adicionais"));
        f.setDeductions(money(rs, "descontos"));
        f.setStatus(rs.getString("status"));
        f.setPaidOn(date(rs, "pago_em"));
        return f;
    }

    @Override
    protected PayrollItem insert(Connection conn, PayrollItem f) throws SQLException {
        f.setId(insertKey(conn, "INSERT INTO folha_pagamento (id_profissional, competencia, vinculo, salario_base, repasse, adicionais, descontos) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)", f.getProfessionalId(), f.getCompetence(), f.getContract(), f.getBaseSalary(), f.getShare(),
                f.getAdditions(), f.getDeductions()));
        return f;
    }

    /** Only additions and deductions of an open item change. */
    @Override
    protected boolean update(Connection conn, PayrollItem f) throws SQLException {
        return execute(conn, "UPDATE folha_pagamento SET adicionais = ?, descontos = ? WHERE id_folha = ? AND status = 'aberta'",
                f.getAdditions(), f.getDeductions(), f.getId()) > 0;
    }

    @Override
    public boolean delete(Long id) {
        throw new UnsupportedOperationException("Payroll items are kept for the record.");
    }
}
