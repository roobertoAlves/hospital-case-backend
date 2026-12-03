package domain;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Report of an exam written by whoever performed it. Never deleted; a correction is a new
 * result that points to the original ({@code complementsId}).
 */
public class ExamResult extends Entity {

    private long patientId;
    private Long scheduledExamId;
    private Long requestId;
    private String examName;
    private long performerId;
    private LocalDateTime performedAt;
    private String report;
    private String conclusion;
    private boolean critical;
    private boolean releasedToPortal = true;
    private LocalDateTime releasedAt;
    private Long complementsId;
    private LocalDateTime recordedAt;
    private Long recordedBy;
    private String performerName;
    private String performerRole;
    private String requestingDoctor;
    private Long requestingDoctorId;
    private List<ExamAttachment> attachments = new ArrayList<>();

    @Override
    public Map<String, String> validate() {
        Map<String, String> e = errors();
        if (report == null || report.length() < 10) {
            e.put("laudo", "Descreva o laudo (mínimo de 10 caracteres).");
        } else if (report.length() > 10000) {
            e.put("laudo", "Laudo com no máximo 10000 caracteres.");
        }
        if (conclusion != null && conclusion.length() > 500) {
            e.put("conclusao", "Conclusão com no máximo 500 caracteres.");
        }
        if (examName == null || examName.isBlank()) {
            e.put("nome_exame", "Exame não identificado.");
        }
        if (scheduledExamId == null && requestId == null) {
            e.put("id_exame_agendado", "Escolha o exame realizado.");
        }
        if (attachments.size() > ExamAttachment.MAX_PER_RESULT) {
            e.put("anexos", "No máximo " + ExamAttachment.MAX_PER_RESULT + " arquivos por resultado.");
        }
        for (ExamAttachment a : attachments) {
            e.putAll(a.validate());
        }
        return e;
    }

    /** Patient view: no internal ids of staff users. */
    public Map<String, Object> toPortalMap() {
        Map<String, Object> m = toMap();
        m.remove("registrado_por");
        m.remove("id_medico_solicitante");
        return m;
    }

    @Override
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id_resultado", getId());
        m.put("id_paciente", patientId);
        m.put("id_exame_agendado", scheduledExamId);
        m.put("id_solicitacao", requestId);
        m.put("nome_exame", examName);
        m.put("id_executante", performerId);
        m.put("executante", performerName);
        m.put("executante_tipo", performerRole);
        m.put("medico_solicitante", requestingDoctor);
        m.put("id_medico_solicitante", requestingDoctorId);
        m.put("realizado_em", performedAt);
        m.put("laudo", report);
        m.put("conclusao", conclusion);
        m.put("critico", critical);
        m.put("liberado_portal", releasedToPortal);
        m.put("liberado_em", releasedAt);
        m.put("complementa_id", complementsId);
        m.put("registrado_em", recordedAt);
        m.put("registrado_por", recordedBy);
        m.put("anexos", attachments.stream().map(ExamAttachment::toMap).toList());
        return m;
    }

    public long getPatientId() {
        return patientId;
    }

    public void setPatientId(long patientId) {
        this.patientId = patientId;
    }

    public Long getScheduledExamId() {
        return scheduledExamId;
    }

    public void setScheduledExamId(Long scheduledExamId) {
        this.scheduledExamId = scheduledExamId != null && scheduledExamId > 0 ? scheduledExamId : null;
    }

    public Long getRequestId() {
        return requestId;
    }

    public void setRequestId(Long requestId) {
        this.requestId = requestId != null && requestId > 0 ? requestId : null;
    }

    public String getExamName() {
        return examName;
    }

    public void setExamName(String examName) {
        this.examName = clean(examName);
    }

    public long getPerformerId() {
        return performerId;
    }

    public void setPerformerId(long performerId) {
        this.performerId = performerId;
    }

    public LocalDateTime getPerformedAt() {
        return performedAt;
    }

    public void setPerformedAt(LocalDateTime performedAt) {
        this.performedAt = performedAt;
    }

    public String getReport() {
        return report;
    }

    public void setReport(String report) {
        this.report = blank(report) ? null : clean(report);
    }

    public String getConclusion() {
        return conclusion;
    }

    public void setConclusion(String conclusion) {
        this.conclusion = blank(conclusion) ? null : clean(conclusion);
    }

    public boolean isCritical() {
        return critical;
    }

    public void setCritical(boolean critical) {
        this.critical = critical;
    }

    public boolean isReleasedToPortal() {
        return releasedToPortal;
    }

    public void setReleasedToPortal(boolean releasedToPortal) {
        this.releasedToPortal = releasedToPortal;
    }

    public LocalDateTime getReleasedAt() {
        return releasedAt;
    }

    public void setReleasedAt(LocalDateTime releasedAt) {
        this.releasedAt = releasedAt;
    }

    public Long getComplementsId() {
        return complementsId;
    }

    public void setComplementsId(Long complementsId) {
        this.complementsId = complementsId != null && complementsId > 0 ? complementsId : null;
    }

    public LocalDateTime getRecordedAt() {
        return recordedAt;
    }

    public void setRecordedAt(LocalDateTime recordedAt) {
        this.recordedAt = recordedAt;
    }

    public Long getRecordedBy() {
        return recordedBy;
    }

    public void setRecordedBy(Long recordedBy) {
        this.recordedBy = recordedBy;
    }

    public String getPerformerName() {
        return performerName;
    }

    public void setPerformerName(String performerName) {
        this.performerName = performerName;
    }

    public String getPerformerRole() {
        return performerRole;
    }

    public void setPerformerRole(String performerRole) {
        this.performerRole = performerRole;
    }

    public String getRequestingDoctor() {
        return requestingDoctor;
    }

    public void setRequestingDoctor(String requestingDoctor) {
        this.requestingDoctor = requestingDoctor;
    }

    public Long getRequestingDoctorId() {
        return requestingDoctorId;
    }

    public void setRequestingDoctorId(Long requestingDoctorId) {
        this.requestingDoctorId = requestingDoctorId;
    }

    public List<ExamAttachment> getAttachments() {
        return attachments;
    }

    public void setAttachments(List<ExamAttachment> attachments) {
        this.attachments = attachments == null ? new ArrayList<>() : attachments;
    }
}
