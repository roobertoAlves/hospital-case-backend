package dao;

import domain.Specialty;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

public class SpecialtyDAO extends AbstractDAO<Specialty> {

    @Override
    protected String table() {
        return "especialidades";
    }

    @Override
    protected String idColumn() {
        return "id_especialidade";
    }

    @Override
    protected String defaultOrder() {
        return "ativo DESC, nome";
    }

    @Override
    protected Specialty map(ResultSet rs) throws SQLException {
        Specialty s = new Specialty();
        s.setId(rs.getLong("id_especialidade"));
        s.setName(rs.getString("nome"));
        s.setDescription(rs.getString("descricao"));
        s.setActive(rs.getInt("ativo") == 1);
        return s;
    }

    @Override
    protected Specialty insert(Connection conn, Specialty s) throws SQLException {
        s.setId(insertKey(conn, "INSERT INTO especialidades (nome, descricao, ativo) VALUES (?, ?, ?)",
                s.getName(), s.getDescription(), s.isActive()));
        return s;
    }

    @Override
    protected boolean update(Connection conn, Specialty s) throws SQLException {
        return execute(conn, "UPDATE especialidades SET nome = ?, descricao = ? WHERE id_especialidade = ?",
                s.getName(), s.getDescription(), s.getId()) > 0;
    }

    public List<Specialty> findActive() {
        return query("SELECT * FROM especialidades WHERE ativo = 1 ORDER BY nome");
    }

    public boolean nameTaken(String name, long exceptId) {
        return !query("SELECT * FROM especialidades WHERE nome = ? AND id_especialidade <> ?", name, exceptId).isEmpty();
    }

    public void setActive(long id, boolean active) {
        execute("UPDATE especialidades SET ativo = ? WHERE id_especialidade = ?", active, id);
    }

    public Specialty save(Connection conn, Specialty s) throws SQLException {
        if (s.isNew()) {
            return insert(conn, s);
        }
        update(conn, s);
        return s;
    }
}
