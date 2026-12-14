package dao;

import domain.ClinicalEntry;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/** Clinical entries are append-only (database triggers block UPDATE and DELETE). */
public class ClinicalEntryDAO extends AbstractDAO<ClinicalEntry> {

    private static final String SELECT = "SELECT r.*, p.nome AS autor_nome, p.tipo AS autor_tipo "
            + "FROM registros_clinicos r JOIN profissionais p ON p.id_profissional = r.id_autor ";

    @Override
    protected String table() {
        return "registros_clinicos";
    }

    @Override
    protected String idColumn() {
        return "id_registro";
    }

    @Override
    public Optional<ClinicalEntry> findById(Long id) {
        return queryOne(SELECT + "WHERE r.id_registro = ?", id);
    }

    @Override
    public List<ClinicalEntry> findAll() {
        return query(SELECT + "ORDER BY r.registrado_em DESC");
    }

    public List<ClinicalEntry> ofPatient(long patientId) {
        return query(SELECT + "WHERE r.id_paciente = ? ORDER BY r.registrado_em DESC, r.id_registro DESC", patientId);
    }

    @Override
    protected ClinicalEntry map(ResultSet rs) throws SQLException {
        ClinicalEntry e = new ClinicalEntry();
        e.setId(rs.getLong("id_registro"));
        e.setPatientId(rs.getLong("id_paciente"));
        e.setAuthorId(rs.getLong("id_autor"));
        e.setType(rs.getString("tipo"));
        e.setTitle(rs.getString("titulo"));
        e.setText(rs.getString("texto"));
        e.setMedication(rs.getString("medicamento"));
        e.setDose(rs.getString("dose"));
        e.setRoute(rs.getString("via"));
        e.setFrequency(rs.getString("frequencia"));
        e.setAppointmentId(longOrNull(rs, "id_consulta"));
        e.setScheduledExamId(longOrNull(rs, "id_exame_agendado"));
        e.setOrigin(rs.getString("origem"));
        e.setRecordedAt(dateTime(rs, "registrado_em"));
        e.setAuthorName(rs.getString("autor_nome"));
        e.setAuthorRole(rs.getString("autor_tipo"));
        return e;
    }

    @Override
    protected ClinicalEntry insert(Connection conn, ClinicalEntry e) throws SQLException {
        e.setId(insertKey(conn, "INSERT INTO registros_clinicos (id_paciente, id_autor, tipo, titulo, texto, medicamento, dose, "
                        + "via, frequencia, id_consulta, id_exame_agendado, origem) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                e.getPatientId(), e.getAuthorId(), e.getType(), e.getTitle(), e.getText(), e.getMedication(), e.getDose(),
                e.getRoute(), e.getFrequency(), e.getAppointmentId(), e.getScheduledExamId(), e.getOrigin()));
        return e;
    }

    /** Insert inside the caller's transaction (e.g. together with an exam result). */
    public ClinicalEntry insertIn(Connection conn, ClinicalEntry e) throws SQLException {
        return insert(conn, e);
    }

    @Override
    protected boolean update(Connection conn, ClinicalEntry e) {
        throw new UnsupportedOperationException("Clinical entries are immutable; add a new entry instead.");
    }

    @Override
    public boolean delete(Long id) {
        throw new UnsupportedOperationException("Clinical entries cannot be deleted.");
    }
}
