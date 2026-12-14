package dao;

import domain.EmergencyAccess;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

public class EmergencyAccessDAO extends AbstractDAO<EmergencyAccess> {

    private static final String SELECT = "SELECT a.*, pr.nome AS profissional_nome, pa.nome AS paciente_nome "
            + "FROM acessos_emergencia a JOIN profissionais pr ON pr.id_profissional = a.id_profissional "
            + "JOIN pacientes pa ON pa.id_paciente = a.id_paciente ";

    @Override
    protected String table() {
        return "acessos_emergencia";
    }

    @Override
    protected String idColumn() {
        return "id_acesso";
    }

    @Override
    public Optional<EmergencyAccess> findById(Long id) {
        return queryOne(SELECT + "WHERE a.id_acesso = ?", id);
    }

    @Override
    public List<EmergencyAccess> findAll() {
        return query(SELECT + "ORDER BY a.inicio DESC LIMIT 500");
    }

    public Optional<EmergencyAccess> active(long professionalId, long patientId) {
        return queryOne(SELECT + "WHERE a.id_profissional = ? AND a.id_paciente = ? AND a.expira_em > NOW() "
                + "ORDER BY a.expira_em DESC LIMIT 1", professionalId, patientId);
    }

    public static boolean hasActive(Connection conn, long professionalId, long patientId) throws SQLException {
        try (var ps = conn.prepareStatement("SELECT 1 FROM acessos_emergencia WHERE id_profissional = ? AND id_paciente = ? "
                + "AND expira_em > NOW() LIMIT 1")) {
            bind(ps, professionalId, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    public List<EmergencyAccess> byReview(String review) {
        return query(SELECT + "WHERE a.parecer = ? ORDER BY a.inicio DESC LIMIT 200", review);
    }

    public List<EmergencyAccess> ofPatient(long patientId) {
        return query(SELECT + "WHERE a.id_paciente = ? ORDER BY a.inicio DESC", patientId);
    }

    public boolean review(long id, String review, long reviewerUserId) {
        return execute("UPDATE acessos_emergencia SET parecer = ?, revisado_por = ?, revisado_em = NOW() "
                + "WHERE id_acesso = ? AND parecer = 'pendente'", review, reviewerUserId, id) > 0;
    }

    @Override
    protected EmergencyAccess map(ResultSet rs) throws SQLException {
        EmergencyAccess a = new EmergencyAccess();
        a.setId(rs.getLong("id_acesso"));
        a.setProfessionalId(rs.getLong("id_profissional"));
        a.setPatientId(rs.getLong("id_paciente"));
        a.setReason(rs.getString("justificativa"));
        a.setStart(dateTime(rs, "inicio"));
        a.setExpiresAt(dateTime(rs, "expira_em"));
        a.setReview(rs.getString("parecer"));
        a.setReviewedBy(longOrNull(rs, "revisado_por"));
        a.setReviewedAt(dateTime(rs, "revisado_em"));
        a.setProfessionalName(rs.getString("profissional_nome"));
        a.setPatientName(rs.getString("paciente_nome"));
        return a;
    }

    @Override
    protected EmergencyAccess insert(Connection conn, EmergencyAccess a) throws SQLException {
        a.setId(insertKey(conn, "INSERT INTO acessos_emergencia (id_profissional, id_paciente, justificativa, inicio, expira_em) "
                        + "VALUES (?, ?, ?, NOW(), DATE_ADD(NOW(), INTERVAL " + EmergencyAccess.HOURS + " HOUR))",
                a.getProfessionalId(), a.getPatientId(), a.getReason()));
        return a;
    }

    @Override
    protected boolean update(Connection conn, EmergencyAccess a) throws SQLException {
        return execute(conn, "UPDATE acessos_emergencia SET parecer = ?, revisado_por = ?, revisado_em = ? WHERE id_acesso = ?",
                a.getReview(), a.getReviewedBy(), a.getReviewedAt(), a.getId()) > 0;
    }
}
