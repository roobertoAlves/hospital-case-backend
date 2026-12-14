package models;

import config.ConnectionFactory;
import dao.ClinicalEntryDAO;
import dao.EmergencyAccessDAO;
import database.Sql;
import domain.ClinicalEntry;
import domain.EmergencyAccess;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import utils.Sanitize;

/**
 * Connected medical record: entries from every professional who took part in the care,
 * emergency ("break-glass") access and the detailed access history of each record item.
 */
public class ClinicalRecord {

    public record Result(long id, Map<String, String> errors, String error) {
        public boolean ok() {
            return errors.isEmpty() && error == null;
        }

        static Result fail(String error) {
            return new Result(0, Map.of(), error);
        }
    }

    private static final Map<String, String> ACTION_LABELS = new LinkedHashMap<>();

    static {
        ACTION_LABELS.put("historico.leitura", "Abriu o histórico clínico");
        ACTION_LABELS.put("historico.negado", "Tentou abrir o histórico (negado)");
        ACTION_LABELS.put("prontuario.leitura", "Abriu o atendimento");
        ACTION_LABELS.put("prontuario.quebra_de_vidro", "Acesso de emergência (quebra de vidro)");
        ACTION_LABELS.put("prontuario.registro", "Acrescentou registro ao prontuário");
        ACTION_LABELS.put("prontuario.acessos", "Consultou o histórico de acessos");
        ACTION_LABELS.put("receita.leitura", "Abriu a receita");
        ACTION_LABELS.put("atestado.leitura", "Abriu o atestado");
        ACTION_LABELS.put("exame.resultado.leitura", "Abriu o resultado de exame");
        ACTION_LABELS.put("exame.resultado.anexado", "Anexou resultado de exame");
        ACTION_LABELS.put("exame.resultado.liberado", "Liberou o resultado no portal");
        ACTION_LABELS.put("exame.anexo.leitura", "Abriu imagem/PDF do exame");
        ACTION_LABELS.put("exame.anexo.negado", "Tentou abrir anexo de exame (negado)");
        ACTION_LABELS.put("portal.resultados", "O paciente consultou seus resultados de exame");
        ACTION_LABELS.put("portal.acessos", "O paciente consultou quem acessou seus dados");
    }

    private final ClinicalEntryDAO entries = new ClinicalEntryDAO();
    private final EmergencyAccessDAO emergencies = new EmergencyAccessDAO();

    /** Who may add entries: doctors with a care link or active emergency access, nurses with a care link. */
    public static boolean canRecord(String professionalType, int professionalId, int patientId) {
        if (professionalId <= 0) {
            return false;
        }
        if ("medico".equals(professionalType)) {
            return ClinicalAccess.doctorCanAccessPatient(professionalId, patientId);
        }
        if ("enfermeiro".equals(professionalType)) {
            return ClinicalAccess.nurseCanAccessPatient(professionalId, patientId);
        }
        return false;
    }

    public Result addEntry(int patientId, int professionalId, Map<String, Object> data, int userId) {
        ClinicalEntry e = new ClinicalEntry();
        e.setPatientId(patientId);
        e.setAuthorId(professionalId);
        e.setType(text(data.get("tipo")));
        e.setTitle(text(data.get("titulo")));
        e.setText(text(data.get("texto")));
        e.setMedication(text(data.get("medicamento")));
        e.setDose(text(data.get("dose")));
        e.setRoute(text(data.get("via")));
        e.setFrequency(text(data.get("frequencia")));
        e.setAppointmentId((long) Sanitize.intVal(data.get("id_consulta"), 0));
        e.setScheduledExamId((long) Sanitize.intVal(data.get("id_exame_agendado"), 0));
        e.setOrigin(text(data.get("origem")));
        Map<String, String> errors = e.validate();
        if (!errors.isEmpty()) {
            return new Result(0, errors, "Revise os campos destacados.");
        }
        if (e.getAppointmentId() != null && Sql.number("SELECT COUNT(*) FROM consultas WHERE id_consulta = ? AND id_paciente = ?",
                e.getAppointmentId(), patientId) == 0) {
            return Result.fail("O atendimento informado não é deste paciente.");
        }
        if (e.getScheduledExamId() != null && Sql.number("SELECT COUNT(*) FROM exames_agendados WHERE id_exame_agendado = ? "
                + "AND id_paciente = ?", e.getScheduledExamId(), patientId) == 0) {
            return Result.fail("O exame informado não é deste paciente.");
        }
        try (Connection conn = ConnectionFactory.getConnection()) {
            entries.insert(e);
            AuditLog.record(conn, userId, "prontuario.registro", "registros_clinicos", e.getId(), patientId,
                    e.getType() + ": " + e.getTitle(), null);
        } catch (SQLException ex) {
            throw new RuntimeException("Could not record the clinical entry", ex);
        }
        return new Result(e.getId(), Map.of(), null);
    }

    public List<Map<String, Object>> entriesOf(int patientId) {
        return entries.ofPatient(patientId).stream().map(ClinicalEntry::toMap).toList();
    }

    public Result openEmergency(int doctorId, int patientId, String reason, int userId, String ip) {
        if (ClinicalAccess.doctorHasCareLink(doctorId, patientId)) {
            return Result.fail("Você já tem vínculo de atendimento com este paciente.");
        }
        if (Sql.number("SELECT COUNT(*) FROM pacientes WHERE id_paciente = ?", patientId) == 0) {
            return Result.fail("Paciente não encontrado.");
        }
        EmergencyAccess a = new EmergencyAccess();
        a.setProfessionalId(doctorId);
        a.setPatientId(patientId);
        a.setReason(reason);
        Map<String, String> errors = a.validate();
        if (!errors.isEmpty()) {
            return new Result(0, errors, "Revise os campos destacados.");
        }
        if (emergencies.active(doctorId, patientId).isPresent()) {
            return new Result(emergencies.active(doctorId, patientId).get().getId(), Map.of(), null);
        }
        emergencies.insert(a);
        AuditLog.record(userId, "prontuario.quebra_de_vidro", "acessos_emergencia", a.getId(), patientId,
                a.getReason(), ip);
        Map<String, Object> names = Sql.one("SELECT pr.nome AS profissional, pa.nome AS paciente FROM profissionais pr, pacientes pa "
                + "WHERE pr.id_profissional = ? AND pa.id_paciente = ?", doctorId, patientId);
        for (Map<String, Object> admin : Sql.list("SELECT u.nome, u.email FROM usuarios u JOIN usuarios_grupos ug ON ug.id_usuario = u.id_usuario "
                + "JOIN grupos g ON g.id_grupo = ug.id_grupo WHERE g.nome = 'admin' AND u.status = 1")) {
            Notifications.emergencyAccess(String.valueOf(admin.get("email")), String.valueOf(admin.get("nome")),
                    String.valueOf(names.get("profissional")), String.valueOf(names.get("paciente")), a.getReason(), userId);
        }
        return new Result(a.getId(), Map.of(), null);
    }

    public Map<String, Object> activeEmergency(int doctorId, int patientId) {
        return emergencies.active(doctorId, patientId).map(EmergencyAccess::toMap).orElse(null);
    }

    public List<Map<String, Object>> emergencies(String review) {
        List<EmergencyAccess> rows = review == null || review.isBlank() ? emergencies.findAll() : emergencies.byReview(review);
        return rows.stream().map(EmergencyAccess::toMap).toList();
    }

    public String review(int accessId, String review, int adminUserId) {
        if (!List.of("justificado", "indevido").contains(review)) {
            return "Escolha justificado ou indevido.";
        }
        if (!emergencies.review(accessId, review, adminUserId)) {
            return "Acesso não encontrado ou já revisado.";
        }
        Map<String, Object> a = Sql.one("SELECT id_paciente FROM acessos_emergencia WHERE id_acesso = ?", accessId);
        AuditLog.record(adminUserId, "emergencia.revisada", "acessos_emergencia", accessId,
                a == null ? null : ((Number) a.get("id_paciente")).intValue(), review, null);
        return null;
    }

    /**
     * Who accessed the patient's data. Optional filter by record item (entity + id). With
     * {@code includeIp} false the IP address is hidden (patient view).
     */
    public List<Map<String, Object>> accessLog(int patientId, String entity, long entityId, boolean includeIp) {
        StringBuilder sql = new StringBuilder("SELECT a.id_auditoria, a.acao, a.entidade, a.id_entidade, a.detalhes, a.ip, a.registrado_em, "
                + "u.nome AS usuario, (SELECT GROUP_CONCAT(g.nome ORDER BY g.nome) FROM usuarios_grupos ug "
                + "JOIN grupos g ON g.id_grupo = ug.id_grupo WHERE ug.id_usuario = a.id_usuario) AS perfis "
                + "FROM auditoria a LEFT JOIN usuarios u ON u.id_usuario = a.id_usuario WHERE a.id_paciente = ? ");
        List<Object> params = new ArrayList<>(List.of(patientId));
        if (entity != null && !entity.isBlank()) {
            sql.append("AND a.entidade = ? ");
            params.add(entity);
            if (entityId > 0) {
                sql.append("AND a.id_entidade = ? ");
                params.add(entityId);
            }
        }
        sql.append("ORDER BY a.registrado_em DESC LIMIT 300");
        List<Map<String, Object>> rows = Sql.list(sql.toString(), params.toArray());
        for (Map<String, Object> r : rows) {
            r.put("descricao", ACTION_LABELS.getOrDefault(String.valueOf(r.get("acao")), String.valueOf(r.get("acao"))));
            r.put("emergencia", "prontuario.quebra_de_vidro".equals(r.get("acao")));
            if (!includeIp) {
                r.remove("ip");
                r.remove("detalhes");
            }
        }
        return rows;
    }

    private static String text(Object v) {
        return v == null ? "" : Sanitize.string(v).trim();
    }
}
