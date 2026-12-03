package dao;

import domain.ExamAttachment;
import domain.ExamResult;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** Exam results: insert and release only. Deletion is blocked here and by a database trigger. */
public class ExamResultDAO extends AbstractDAO<ExamResult> {

    private static final String SELECT = "SELECT r.*, p.nome AS executante_nome, p.tipo AS executante_tipo, "
            + "m.nome AS solicitante_nome, e.id_medico AS solicitante_id "
            + "FROM resultados_exame r JOIN profissionais p ON p.id_profissional = r.id_executante "
            + "LEFT JOIN exames_agendados x ON x.id_exame_agendado = r.id_exame_agendado "
            + "LEFT JOIN exames e ON e.id_exame = COALESCE(r.id_solicitacao, x.id_solicitacao) "
            + "LEFT JOIN profissionais m ON m.id_profissional = e.id_medico ";

    private final ExamAttachmentDAO attachments = new ExamAttachmentDAO();

    @Override
    protected String table() {
        return "resultados_exame";
    }

    @Override
    protected String idColumn() {
        return "id_resultado";
    }

    @Override
    public Optional<ExamResult> findById(Long id) {
        return withAttachments(queryOne(SELECT + "WHERE r.id_resultado = ?", id).map(List::of).orElse(List.of()))
                .stream().findFirst();
    }

    @Override
    public List<ExamResult> findAll() {
        return query(SELECT + "ORDER BY r.realizado_em DESC");
    }

    /** All results of a patient, newest first; {@code releasedOnly} for the patient portal. */
    public List<ExamResult> ofPatient(long patientId, boolean releasedOnly) {
        return withAttachments(query(SELECT + "WHERE r.id_paciente = ? " + (releasedOnly ? "AND r.liberado_portal = 1 " : "")
                + "ORDER BY r.realizado_em DESC, r.id_resultado DESC", patientId));
    }

    public Optional<ExamResult> ofScheduledExam(long scheduledExamId) {
        return queryOne(SELECT + "WHERE r.id_exame_agendado = ? AND r.complementa_id IS NULL", scheduledExamId);
    }

    public Optional<ExamResult> ofRequest(long requestId) {
        return queryOne(SELECT + "WHERE r.id_solicitacao = ? AND r.complementa_id IS NULL", requestId);
    }

    public boolean release(long resultId, long userId) {
        return execute("UPDATE resultados_exame SET liberado_portal = 1, liberado_em = NOW(), liberado_por = ? "
                + "WHERE id_resultado = ? AND liberado_portal = 0", userId, resultId) > 0;
    }

    private List<ExamResult> withAttachments(List<ExamResult> results) {
        if (results.isEmpty()) {
            return results;
        }
        Map<Long, List<ExamAttachment>> byResult = attachments.ofResults(results.stream().map(ExamResult::getId).toList())
                .stream().collect(Collectors.groupingBy(ExamAttachment::getResultId));
        for (ExamResult r : results) {
            r.setAttachments(new java.util.ArrayList<>(byResult.getOrDefault(r.getId(), List.of())));
        }
        return results;
    }

    @Override
    protected ExamResult map(ResultSet rs) throws SQLException {
        ExamResult r = new ExamResult();
        r.setId(rs.getLong("id_resultado"));
        r.setPatientId(rs.getLong("id_paciente"));
        r.setScheduledExamId(longOrNull(rs, "id_exame_agendado"));
        r.setRequestId(longOrNull(rs, "id_solicitacao"));
        r.setExamName(rs.getString("nome_exame"));
        r.setPerformerId(rs.getLong("id_executante"));
        r.setPerformedAt(dateTime(rs, "realizado_em"));
        r.setReport(rs.getString("laudo"));
        r.setConclusion(rs.getString("conclusao"));
        r.setCritical(rs.getInt("critico") == 1);
        r.setReleasedToPortal(rs.getInt("liberado_portal") == 1);
        r.setReleasedAt(dateTime(rs, "liberado_em"));
        r.setComplementsId(longOrNull(rs, "complementa_id"));
        r.setRecordedAt(dateTime(rs, "registrado_em"));
        r.setRecordedBy(longOrNull(rs, "registrado_por"));
        r.setPerformerName(rs.getString("executante_nome"));
        r.setPerformerRole(rs.getString("executante_tipo"));
        r.setRequestingDoctor(rs.getString("solicitante_nome"));
        r.setRequestingDoctorId(longOrNull(rs, "solicitante_id"));
        return r;
    }

    /** Inserts the result and its attachments in the caller's transaction. */
    @Override
    protected ExamResult insert(Connection conn, ExamResult r) throws SQLException {
        r.setId(insertKey(conn, "INSERT INTO resultados_exame (id_paciente, id_exame_agendado, id_solicitacao, nome_exame, id_executante, "
                        + "realizado_em, laudo, conclusao, critico, liberado_portal, liberado_em, complementa_id, registrado_por) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, IF(? = 1, NOW(), NULL), ?, ?)",
                r.getPatientId(), r.getScheduledExamId(), r.getRequestId(), r.getExamName(), r.getPerformerId(), r.getPerformedAt(),
                r.getReport(), r.getConclusion(), r.isCritical(), r.isReleasedToPortal(), r.isReleasedToPortal(), r.getComplementsId(),
                r.getRecordedBy()));
        for (ExamAttachment a : r.getAttachments()) {
            a.setResultId(r.getId());
            attachments.insert(conn, a);
        }
        return r;
    }

    public ExamResult insertIn(Connection conn, ExamResult r) throws SQLException {
        return insert(conn, r);
    }

    @Override
    protected boolean update(Connection conn, ExamResult r) {
        throw new UnsupportedOperationException("Exam results are not edited; register a complementary report.");
    }

    @Override
    public boolean delete(Long id) {
        throw new UnsupportedOperationException("Exam results cannot be deleted.");
    }
}
