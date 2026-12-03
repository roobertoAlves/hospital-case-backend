package dao;

import domain.ExamAttachment;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Attachments are stored in the database (MEDIUMBLOB); listings never load the content. */
public class ExamAttachmentDAO extends AbstractDAO<ExamAttachment> {

    private static final String META = "SELECT a.id_anexo, a.id_resultado, a.nome_original, a.mime_type, a.tamanho_bytes, a.sha256, "
            + "a.enviado_em, r.id_paciente FROM anexos_exame a JOIN resultados_exame r ON r.id_resultado = a.id_resultado ";

    @Override
    protected String table() {
        return "anexos_exame";
    }

    @Override
    protected String idColumn() {
        return "id_anexo";
    }

    @Override
    public Optional<ExamAttachment> findById(Long id) {
        return queryOne(META + "WHERE a.id_anexo = ?", id);
    }

    @Override
    public List<ExamAttachment> findAll() {
        return query(META + "ORDER BY a.id_anexo");
    }

    /** Metadata plus the file bytes. */
    public Optional<ExamAttachment> withContent(long id) {
        return queryOne("SELECT a.*, r.id_paciente FROM anexos_exame a JOIN resultados_exame r ON r.id_resultado = a.id_resultado "
                + "WHERE a.id_anexo = ?", id);
    }

    public List<ExamAttachment> ofResults(Collection<Long> resultIds) {
        if (resultIds.isEmpty()) {
            return List.of();
        }
        String marks = String.join(",", java.util.Collections.nCopies(resultIds.size(), "?"));
        return query(META + "WHERE a.id_resultado IN (" + marks + ") ORDER BY a.id_anexo", resultIds.toArray());
    }

    @Override
    protected ExamAttachment map(ResultSet rs) throws SQLException {
        ExamAttachment a = new ExamAttachment();
        a.setId(rs.getLong("id_anexo"));
        a.setResultId(rs.getLong("id_resultado"));
        a.setOriginalName(rs.getString("nome_original"));
        a.setMimeType(rs.getString("mime_type"));
        a.setSize(rs.getLong("tamanho_bytes"));
        a.setSha256(rs.getString("sha256"));
        a.setSentAt(dateTime(rs, "enviado_em"));
        a.setPatientId(rs.getLong("id_paciente"));
        if (hasColumn(rs, "conteudo")) {
            a.setContent(rs.getBytes("conteudo"));
        }
        return a;
    }

    private static boolean hasColumn(ResultSet rs, String column) throws SQLException {
        var meta = rs.getMetaData();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            if (column.equalsIgnoreCase(meta.getColumnLabel(i))) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected ExamAttachment insert(Connection conn, ExamAttachment a) throws SQLException {
        a.setId(insertKey(conn, "INSERT INTO anexos_exame (id_resultado, nome_original, mime_type, tamanho_bytes, sha256, conteudo) "
                + "VALUES (?, ?, ?, ?, ?, ?)", a.getResultId(), a.getOriginalName(), a.getMimeType(), a.getSize(), a.getSha256(),
                a.getContent()));
        return a;
    }

    @Override
    protected boolean update(Connection conn, ExamAttachment a) {
        throw new UnsupportedOperationException("Exam attachments are immutable.");
    }

    @Override
    public boolean delete(Long id) {
        throw new UnsupportedOperationException("Exam attachments cannot be deleted.");
    }
}
