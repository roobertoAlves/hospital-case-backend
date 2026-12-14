package domain;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/** "Break-glass" access: a doctor without a care link opens a record with a written reason, for a limited time. */
public class EmergencyAccess extends Entity {

    public static final int MIN_REASON = 20;
    public static final int HOURS = 4;

    private long professionalId;
    private long patientId;
    private String reason;
    private LocalDateTime start;
    private LocalDateTime expiresAt;
    private String review = "pendente";
    private Long reviewedBy;
    private LocalDateTime reviewedAt;
    private String professionalName;
    private String patientName;

    public long getProfessionalId() {
        return professionalId;
    }

    public void setProfessionalId(long professionalId) {
        this.professionalId = professionalId;
    }

    public long getPatientId() {
        return patientId;
    }

    public void setPatientId(long patientId) {
        this.patientId = patientId;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = clean(reason);
    }

    public LocalDateTime getStart() {
        return start;
    }

    public void setStart(LocalDateTime start) {
        this.start = start;
    }

    public LocalDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(LocalDateTime expiresAt) {
        this.expiresAt = expiresAt;
    }

    public String getReview() {
        return review;
    }

    public void setReview(String review) {
        if (review != null && !java.util.List.of("pendente", "justificado", "indevido").contains(review)) {
            throw new IllegalArgumentException("invalid review");
        }
        this.review = review == null ? "pendente" : review;
    }

    public Long getReviewedBy() {
        return reviewedBy;
    }

    public void setReviewedBy(Long reviewedBy) {
        this.reviewedBy = reviewedBy;
    }

    public LocalDateTime getReviewedAt() {
        return reviewedAt;
    }

    public void setReviewedAt(LocalDateTime reviewedAt) {
        this.reviewedAt = reviewedAt;
    }

    public String getProfessionalName() {
        return professionalName;
    }

    public void setProfessionalName(String professionalName) {
        this.professionalName = professionalName;
    }

    public String getPatientName() {
        return patientName;
    }

    public void setPatientName(String patientName) {
        this.patientName = patientName;
    }

    public boolean isActive(LocalDateTime now) {
        return expiresAt != null && now.isBefore(expiresAt);
    }

    @Override
    public Map<String, String> validate() {
        Map<String, String> e = errors();
        if (reason == null || reason.length() < MIN_REASON) {
            e.put("justificativa", "Descreva o motivo com pelo menos " + MIN_REASON + " caracteres.");
        } else if (reason.length() > 500) {
            e.put("justificativa", "Justificativa com no máximo 500 caracteres.");
        }
        return e;
    }

    @Override
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id_acesso", getId());
        m.put("id_profissional", professionalId);
        m.put("profissional", professionalName);
        m.put("id_paciente", patientId);
        m.put("paciente", patientName);
        m.put("justificativa", reason);
        m.put("inicio", start);
        m.put("expira_em", expiresAt);
        m.put("parecer", review);
        m.put("revisado_em", reviewedAt);
        return m;
    }
}
