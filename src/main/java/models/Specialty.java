package models;

import config.ConnectionFactory;
import dao.SpecialtyDAO;
import database.Sql;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import utils.Sanitize;

/**
 * Business rules of specialties. Persistence goes through {@link SpecialtyDAO} and the
 * {@link domain.Specialty} JavaBean, which validates its own fields.
 */
public class Specialty {

    private final SpecialtyDAO dao = new SpecialtyDAO();

    public List<Map<String, Object>> list() {
        return Sql.list("SELECT e.id_especialidade, e.nome, e.descricao, e.ativo, "
                + "(SELECT COUNT(*) FROM medico_especialidades me JOIN profissionais p ON p.id_profissional = me.id_profissional "
                + " WHERE me.id_especialidade = e.id_especialidade AND p.ativo = 1) AS medicos, "
                + "(SELECT COUNT(*) FROM consultas c WHERE c.id_especialidade = e.id_especialidade "
                + " AND c.status = 'agendada' AND c.data_hora >= NOW()) AS consultas_futuras "
                + "FROM especialidades e ORDER BY e.ativo DESC, e.nome");
    }

    public List<Map<String, Object>> active() {
        return dao.findActive().stream().map(domain.Specialty::toMap).toList();
    }

    public Map<String, Object> byId(int id) {
        return dao.findById((long) id).map(domain.Specialty::toMap).orElse(null);
    }

    public Map<String, String> save(int id, Map<String, Object> data, int loggedInUserId, long[] generatedId) {
        domain.Specialty s = new domain.Specialty();
        if (id > 0) {
            s.setId((long) id);
        }
        s.setName(text(data.get("nome")));
        s.setDescription(text(data.get("descricao")));
        Map<String, String> errors = s.validate();
        if (errors.isEmpty() && dao.nameTaken(s.getName(), id)) {
            errors.put("nome", "Já existe uma especialidade com este nome.");
        }
        if (!errors.isEmpty()) {
            return errors;
        }
        try (Connection conn = ConnectionFactory.getConnection()) {
            dao.save(conn, s);
            AuditLog.record(conn, loggedInUserId, id > 0 ? "especialidade.atualizada" : "especialidade.criada",
                    "especialidades", s.getId(), null, null, null);
            generatedId[0] = s.getId();
        } catch (SQLException e) {
            if (Sql.isDuplicate(e)) {
                errors.put("nome", "Já existe uma especialidade com este nome.");
                return errors;
            }
            throw new RuntimeException("Could not save the specialty", e);
        }
        return errors;
    }

    public String setActive(int id, boolean active) {
        if (!active) {
            long future = Sql.number("SELECT COUNT(*) FROM consultas WHERE id_especialidade = ? AND status = 'agendada' "
                    + "AND data_hora >= NOW()", id);
            if (future > 0) {
                return "Há " + future + (future == 1 ? " consulta agendada" : " consultas agendadas")
                        + " nesta especialidade. Remarque ou cancele antes de inativar.";
            }
        }
        dao.setActive(id, active);
        return null;
    }

    private static String text(Object v) {
        return v == null ? "" : Sanitize.string(v).trim();
    }
}
