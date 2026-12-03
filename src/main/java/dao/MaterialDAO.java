package dao;

import domain.Material;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;

public class MaterialDAO extends AbstractDAO<Material> {

    @Override
    protected String table() {
        return "materiais";
    }

    @Override
    protected String idColumn() {
        return "id_material";
    }

    @Override
    protected String defaultOrder() {
        return "nome";
    }

    /** Materials with what was used between the two dates (quantity and cost at the time of use). */
    public List<Material> withUsage(LocalDate from, LocalDate to) {
        return query("SELECT m.*, COALESCE(SUM(c.quantidade), 0) AS qtd_usada, COALESCE(SUM(c.quantidade * c.custo_unitario), 0) AS custo_usado "
                + "FROM materiais m LEFT JOIN consumo_materiais c ON c.id_material = m.id_material AND c.registrado_em >= ? AND c.registrado_em < ? "
                + "GROUP BY m.id_material ORDER BY custo_usado DESC, m.nome", from.atStartOfDay(), to.atStartOfDay());
    }

    public boolean nameTaken(String name, Long exceptId) {
        return !query("SELECT * FROM materiais WHERE nome = ? AND id_material <> ?", name, exceptId == null ? 0L : exceptId).isEmpty();
    }

    @Override
    protected Material map(ResultSet rs) throws SQLException {
        Material m = new Material();
        m.setId(rs.getLong("id_material"));
        m.setName(rs.getString("nome"));
        m.setCategory(rs.getString("categoria"));
        m.setUnit(rs.getString("unidade"));
        m.setUnitCost(rs.getBigDecimal("custo_unitario"));
        m.setActive(rs.getInt("ativo") == 1);
        if (rs.getMetaData().getColumnCount() > 6) {
            m.setUsedQuantity(rs.getBigDecimal("qtd_usada"));
            m.setUsedCost(rs.getBigDecimal("custo_usado"));
        }
        return m;
    }

    @Override
    protected Material insert(Connection conn, Material m) throws SQLException {
        m.setId(insertKey(conn, "INSERT INTO materiais (nome, categoria, unidade, custo_unitario, ativo) VALUES (?, ?, ?, ?, ?)",
                m.getName(), m.getCategory(), m.getUnit(), m.getUnitCost(), m.isActive()));
        return m;
    }

    @Override
    protected boolean update(Connection conn, Material m) throws SQLException {
        return execute(conn, "UPDATE materiais SET nome = ?, categoria = ?, unidade = ?, custo_unitario = ?, ativo = ? WHERE id_material = ?",
                m.getName(), m.getCategory(), m.getUnit(), m.getUnitCost(), m.isActive(), m.getId()) > 0;
    }

    @Override
    public boolean delete(Long id) {
        throw new UnsupportedOperationException("Materials are deactivated, not deleted (usage history points to them).");
    }
}
