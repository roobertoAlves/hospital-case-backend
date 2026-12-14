package models;

import config.ConnectionFactory;
import dao.ClinicalEntryDAO;
import dao.ExamAttachmentDAO;
import dao.ExamResultDAO;
import database.Sql;
import domain.ClinicalEntry;
import domain.ExamAttachment;
import domain.ExamResult;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import utils.Sanitize;

/**
 * Exam results written by whoever performed the exam (doctor or nursing). Business rules:
 * <ul>
 *   <li>only exams that already happened (scheduled time in the past, not cancelled or missed);</li>
 *   <li>one main report per exam; corrections are complementary reports, never edits;</li>
 *   <li>registering marks the scheduled exam as done and links the performer to the patient;</li>
 *   <li>the result becomes a record entry, notifies the requesting doctor (urgent when critical)
 *       and, when released, the patient, who sees it in the portal;</li>
 *   <li>a result held for in-person delivery is released later by the requesting doctor or the performer.</li>
 * </ul>
 */
public class ExamResults {

    public static final int WORKLIST_DAYS = 30;

    public record Result(long id, Map<String, String> errors, String error) {
        public boolean ok() {
            return errors.isEmpty() && error == null;
        }

        static Result fail(String error) {
            return new Result(0, Map.of(), error);
        }
    }

    private final ExamResultDAO results = new ExamResultDAO();
    private final ExamAttachmentDAO attachments = new ExamAttachmentDAO();
    private final ClinicalEntryDAO entries = new ClinicalEntryDAO();

    /** Exams of the last 30 days up to today that still need (or already have) a report. */
    public List<Map<String, Object>> worklist(String filter) {
        LocalDateTime now = Appointments.now();
        String pending = "pendentes".equals(filter)
                ? "AND NOT EXISTS (SELECT 1 FROM resultados_exame r WHERE r.id_exame_agendado = x.id_exame_agendado) " : "";
        return Sql.list("SELECT x.id_exame_agendado, x.id_paciente, x.data_hora, x.status, x.realizado_em, x.id_solicitacao, "
                + "pa.nome AS paciente, t.nome AS exame, t.codigo, t.categoria, l.nome AS local, "
                + "e.justificativa, m.nome AS medico_solicitante, ex.nome AS executante, "
                + "(SELECT r.id_resultado FROM resultados_exame r WHERE r.id_exame_agendado = x.id_exame_agendado "
                + " AND r.complementa_id IS NULL LIMIT 1) AS id_resultado "
                + "FROM exames_agendados x JOIN pacientes pa ON pa.id_paciente = x.id_paciente "
                + "JOIN tipos_exame t ON t.id_tipo_exame = x.id_tipo_exame JOIN locais_exame l ON l.id_local = x.id_local "
                + "LEFT JOIN exames e ON e.id_exame = x.id_solicitacao LEFT JOIN profissionais m ON m.id_profissional = e.id_medico "
                + "LEFT JOIN profissionais ex ON ex.id_profissional = x.id_executante "
                + "WHERE x.status IN ('agendado', 'realizado') AND x.data_hora BETWEEN ? AND ? " + pending
                + "ORDER BY (SELECT COUNT(*) FROM resultados_exame r WHERE r.id_exame_agendado = x.id_exame_agendado) ASC, x.data_hora DESC "
                + "LIMIT 200",
                now.toLocalDate().minusDays(WORKLIST_DAYS).atStartOfDay(), now.toLocalDate().plusDays(1).atStartOfDay());
    }

    public Result register(int performerId, Map<String, Object> data, int userId) {
        ExamResult r = new ExamResult();
        r.setPerformerId(performerId);
        r.setRecordedBy((long) userId);
        r.setScheduledExamId((long) Sanitize.intVal(data.get("id_exame_agendado"), 0));
        r.setRequestId((long) Sanitize.intVal(data.get("id_solicitacao"), 0));
        r.setComplementsId((long) Sanitize.intVal(data.get("complementa_id"), 0));
        r.setReport(text(data.get("laudo")));
        r.setConclusion(text(data.get("conclusao")));
        r.setCritical(flag(data.get("critico"), false));
        r.setReleasedToPortal(flag(data.get("liberado_portal"), true));
        Map<String, String> fileErrors = new LinkedHashMap<>();
        r.setAttachments(decode(data.get("anexos"), fileErrors));
        LocalDateTime now = Appointments.now();
        Map<String, Object> exam;
        if (r.getScheduledExamId() != null) {
            exam = Sql.one("SELECT x.id_paciente, x.status, x.data_hora, x.id_executante, x.id_solicitacao, t.nome "
                    + "FROM exames_agendados x JOIN tipos_exame t ON t.id_tipo_exame = x.id_tipo_exame WHERE x.id_exame_agendado = ?",
                    r.getScheduledExamId());
            if (exam == null) {
                return Result.fail("Exame agendado não encontrado.");
            }
            String status = String.valueOf(exam.get("status"));
            if ("cancelado".equals(status) || "ausente".equals(status)) {
                return Result.fail("Exame " + status + ": não há resultado a registrar.");
            }
            if (Appointments.dateTime(exam.get("data_hora")).isAfter(now)) {
                return Result.fail("O exame ainda não aconteceu. Registre o resultado depois de realizá-lo.");
            }
            Object performer = exam.get("id_executante");
            if (performer != null && ((Number) performer).intValue() != performerId) {
                return Result.fail("Este exame foi realizado por outro profissional; só ele registra o laudo.");
            }
            if (exam.get("id_solicitacao") != null) {
                r.setRequestId(((Number) exam.get("id_solicitacao")).longValue());
            }
        } else if (r.getRequestId() != null) {
            exam = Sql.one("SELECT c.id_paciente, e.status, e.nome_exame AS nome FROM exames e JOIN consultas c ON c.id_consulta = e.id_consulta "
                    + "WHERE e.id_exame = ?", r.getRequestId());
            if (exam == null || "cancelado".equals(exam.get("status"))) {
                return Result.fail("Solicitação de exame não encontrada ou cancelada.");
            }
        } else {
            exam = null;
        }
        if (exam != null) {
            r.setPatientId(((Number) exam.get("id_paciente")).longValue());
            r.setExamName(String.valueOf(exam.get("nome")));
        }
        r.setPerformedAt(now);
        Map<String, String> errors = new LinkedHashMap<>(r.validate());
        errors.putAll(fileErrors);
        if (!errors.isEmpty()) {
            return new Result(0, errors, "Revise os campos destacados.");
        }
        Optional<ExamResult> existing = r.getScheduledExamId() != null ? results.ofScheduledExam(r.getScheduledExamId())
                : results.ofRequest(r.getRequestId());
        if (r.getComplementsId() == null && existing.isPresent()) {
            return Result.fail("Este exame já tem laudo. Para corrigir ou acrescentar, registre um laudo complementar.");
        }
        if (r.getComplementsId() != null) {
            Optional<ExamResult> original = results.findById(r.getComplementsId());
            if (original.isEmpty() || original.get().getPatientId() != r.getPatientId()) {
                return Result.fail("O laudo original não é deste exame.");
            }
            r.setPerformedAt(original.get().getPerformedAt());
        }
        try (Connection conn = ConnectionFactory.getConnection()) {
            conn.setAutoCommit(false);
            try {
                if (r.getScheduledExamId() != null) {
                    Sql.execute(conn, "UPDATE exames_agendados SET status = 'realizado', id_executante = ?, "
                            + "realizado_em = COALESCE(realizado_em, data_hora) WHERE id_exame_agendado = ?",
                            performerId, r.getScheduledExamId());
                    Object done = Sql.one(conn, "SELECT realizado_em FROM exames_agendados WHERE id_exame_agendado = ?",
                            r.getScheduledExamId()).get("realizado_em");
                    if (r.getComplementsId() == null) {
                        r.setPerformedAt(Appointments.dateTime(done));
                    }
                }
                results.insertIn(conn, r);
                ClinicalEntry e = new ClinicalEntry();
                e.setPatientId(r.getPatientId());
                e.setAuthorId(performerId);
                e.setType("resultado_exame");
                e.setTitle(cut((r.getComplementsId() != null ? "Laudo complementar: " : "Resultado: ") + r.getExamName(), 150));
                e.setText(cut((r.isCritical() ? "VALOR CRÍTICO. " : "") + (r.getConclusion() != null ? r.getConclusion() : r.getReport()), 5000));
                e.setScheduledExamId(r.getScheduledExamId());
                e.setOrigin("exame");
                entries.insertIn(conn, e);
                AuditLog.record(conn, userId, "exame.resultado.anexado", "resultados_exame", r.getId(), (int) r.getPatientId(),
                        r.getExamName() + " · " + r.getAttachments().size() + " anexo(s)" + (r.isCritical() ? " · crítico" : ""), null);
                conn.commit();
            } catch (SQLException | RuntimeException ex) {
                conn.rollback();
                throw ex;
            }
        } catch (SQLException ex) {
            throw new RuntimeException("Could not register the exam result", ex);
        }
        notifyResult(r, userId);
        return new Result(r.getId(), Map.of(), null);
    }

    public Result release(int resultId, int professionalId, int userId) {
        Optional<ExamResult> r = results.findById((long) resultId);
        if (r.isEmpty()) {
            return Result.fail("Resultado não encontrado.");
        }
        ExamResult x = r.get();
        boolean allowed = x.getPerformerId() == professionalId
                || (x.getRequestingDoctorId() != null && x.getRequestingDoctorId() == professionalId);
        if (!allowed) {
            return Result.fail("Só o médico que pediu o exame ou quem o realizou libera o resultado.");
        }
        if (x.isReleasedToPortal()) {
            return Result.fail("O resultado já está liberado no portal.");
        }
        results.release(resultId, userId);
        AuditLog.record(userId, "exame.resultado.liberado", "resultados_exame", resultId, (int) x.getPatientId(), x.getExamName(), null);
        x.setReleasedToPortal(true);
        notifyPatient(x, userId);
        return new Result(resultId, Map.of(), null);
    }

    public List<Map<String, Object>> ofPatient(int patientId) {
        return results.ofPatient(patientId, false).stream().map(ExamResult::toMap).toList();
    }

    public List<Map<String, Object>> forPortal(int patientId) {
        return results.ofPatient(patientId, true).stream().map(r -> {
            Map<String, Object> m = r.toPortalMap();
            m.put("codigo_verificacao", DocumentVerification.codeFor("laudo", r.getId()));
            return m;
        }).toList();
    }

    public Optional<ExamAttachment> attachment(long id) {
        return attachments.withContent(id);
    }

    /** Released to the portal: the patient may open its attachments. */
    public static boolean releasedToPatient(long resultId) {
        return Sql.number("SELECT COUNT(*) FROM resultados_exame WHERE id_resultado = ? AND liberado_portal = 1", resultId) > 0;
    }

    private void notifyResult(ExamResult r, int userId) {
        Map<String, Object> names = Sql.one("SELECT pa.nome AS paciente, pa.email, pr.nome AS executante FROM pacientes pa, profissionais pr "
                + "WHERE pa.id_paciente = ? AND pr.id_profissional = ?", r.getPatientId(), r.getPerformerId());
        if (names == null) {
            return;
        }
        if (r.getRequestId() != null) {
            Map<String, Object> doctor = Sql.one("SELECT pr.nome, COALESCE(u.email, pr.email) AS email FROM exames e "
                    + "JOIN profissionais pr ON pr.id_profissional = e.id_medico LEFT JOIN usuarios u ON u.id_usuario = pr.id_usuario "
                    + "WHERE e.id_exame = ?", r.getRequestId());
            if (doctor != null && doctor.get("email") != null) {
                Notifications.examResultToDoctor(String.valueOf(doctor.get("email")), String.valueOf(doctor.get("nome")),
                        String.valueOf(names.get("paciente")), r.getExamName(), String.valueOf(names.get("executante")),
                        r.getConclusion(), r.isCritical(), userId);
            }
        }
        if (r.isReleasedToPortal()) {
            notifyPatient(r, userId);
        }
    }

    private void notifyPatient(ExamResult r, int userId) {
        Map<String, Object> p = Sql.one("SELECT nome, email FROM pacientes WHERE id_paciente = ?", r.getPatientId());
        if (p != null && p.get("email") != null) {
            Notifications.examResultToPatient(String.valueOf(p.get("email")), String.valueOf(p.get("nome")), r.getExamName(), userId);
        }
    }

    /** Files come as [{nome, base64}] (data URI accepted). */
    static List<ExamAttachment> decode(Object raw, Map<String, String> errors) {
        List<ExamAttachment> out = new ArrayList<>();
        if (!(raw instanceof List<?> list)) {
            return out;
        }
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m)) {
                continue;
            }
            String name = m.get("nome") == null ? "anexo" : String.valueOf(m.get("nome"));
            String b64 = m.get("base64") == null ? "" : String.valueOf(m.get("base64"));
            int comma = b64.indexOf(',');
            if (b64.startsWith("data:") && comma > 0) {
                b64 = b64.substring(comma + 1);
            }
            if (b64.length() > (ExamAttachment.MAX_BYTES / 3 + 1) * 4 + 16) {
                errors.put("anexos", "Cada arquivo pode ter até 10 MB (" + name + ").");
                continue;
            }
            try {
                out.add(ExamAttachment.of(name, Base64.getMimeDecoder().decode(b64)));
            } catch (IllegalArgumentException e) {
                errors.put("anexos", "Arquivo corrompido (" + name + ").");
            }
        }
        return out;
    }

    private static boolean flag(Object v, boolean fallback) {
        if (v == null || String.valueOf(v).isBlank()) {
            return fallback;
        }
        String s = String.valueOf(v).toLowerCase();
        return s.equals("true") || s.equals("1") || s.equals("1.0") || s.equals("sim");
    }

    private static String text(Object v) {
        return v == null ? null : Sanitize.string(String.valueOf(v)).trim();
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
