package dao;

import domain.Insurer;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;

public class InsurerDAO extends AbstractDAO<Insurer> {

    @Override
    protected String table() {
        return "convenios";
    }

    @Override
    protected String idColumn() {
        return "id_convenio";
    }

    @Override
    protected String defaultOrder() {
        return "ativo DESC, nome";
    }

    public boolean nameTaken(String name, Long exceptId) {
        return !query("SELECT * FROM convenios WHERE nome = ? AND id_convenio <> ?", name, exceptId == null ? 0L : exceptId).isEmpty();
    }

    @Override
    protected Insurer map(ResultSet rs) throws SQLException {
        Insurer i = new Insurer();
        i.setId(rs.getLong("id_convenio"));
        i.setName(rs.getString("nome"));
        i.setAnsCode(rs.getString("registro_ans"));
        i.setCnpj(rs.getString("cnpj"));
        i.setPaymentDays(rs.getInt("prazo_pagamento_dias"));
        i.setActive(rs.getInt("ativo") == 1);
        return i;
    }

    @Override
    protected Insurer insert(Connection conn, Insurer i) throws SQLException {
        i.setId(insertKey(conn, "INSERT INTO convenios (nome, registro_ans, cnpj, prazo_pagamento_dias, ativo) VALUES (?, ?, ?, ?, ?)",
                i.getName(), i.getAnsCode(), i.getCnpj(), i.getPaymentDays(), i.isActive()));
        return i;
    }

    @Override
    protected boolean update(Connection conn, Insurer i) throws SQLException {
        return execute(conn, "UPDATE convenios SET nome = ?, registro_ans = ?, cnpj = ?, prazo_pagamento_dias = ?, ativo = ? WHERE id_convenio = ?",
                i.getName(), i.getAnsCode(), i.getCnpj(), i.getPaymentDays(), i.isActive(), i.getId()) > 0;
    }

    @Override
    public boolean delete(Long id) {
        throw new UnsupportedOperationException("Insurers are deactivated, not deleted (prices and bills point to them).");
    }
}
