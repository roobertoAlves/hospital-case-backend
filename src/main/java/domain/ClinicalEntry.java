package domain;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Entry added to a patient's record by any professional who took part in the care. Immutable once saved. */
public class ClinicalEntry extends Entity {

    public static final List<String> TYPES =
            List.of("nota", "resultado_exame", "medicamento", "procedimento", "alergia", "vacina", "outro");
    public static final List<String> ORIGINS = List.of("consulta", "triagem", "exame", "vacina", "emergencia", "avulso");

    private long patientId;
    private long authorId;
    private String type;
    private String title;
    private String text;
    private String medication;
    private String dose;
    private String route;
    private String frequency;
    private Long appointmentId;
    private Long scheduledExamId;
    private String origin = "avulso";
    private LocalDateTime recordedAt;
    private String authorName;
    private String authorRole;

    public long getPatientId() {
        return patientId;
    }

    public void setPatientId(long patientId) {
        this.patientId = patientId;
    }

    public long getAuthorId() {
        return authorId;
    }

    public void setAuthorId(long authorId) {
        this.authorId = authorId;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = clean(type);
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = clean(title);
    }

    public String getText() {
        return text;
    }

    public void setText(String text) {
        String t = clean(text);
        this.text = blank(t) ? null : t;
    }

    public String getMedication() {
        return medication;
    }

    public void setMedication(String medication) {
        String m = clean(medication);
        this.medication = blank(m) ? null : m;
    }

    public String getDose() {
        return dose;
    }

    public void setDose(String dose) {
        String d = clean(dose);
        this.dose = blank(d) ? null : d;
    }

    public String getRoute() {
        return route;
    }

    public void setRoute(String route) {
        String r = clean(route);
        this.route = blank(r) ? null : r;
    }

    public String getFrequency() {
        return frequency;
    }

    public void setFrequency(String frequency) {
        String f = clean(frequency);
        this.frequency = blank(f) ? null : f;
    }

    public Long getAppointmentId() {
        return appointmentId;
    }

    public void setAppointmentId(Long appointmentId) {
        this.appointmentId = appointmentId != null && appointmentId > 0 ? appointmentId : null;
    }

    public Long getScheduledExamId() {
        return scheduledExamId;
    }

    public void setScheduledExamId(Long scheduledExamId) {
        this.scheduledExamId = scheduledExamId != null && scheduledExamId > 0 ? scheduledExamId : null;
    }

    public String getOrigin() {
        return origin;
    }

    public void setOrigin(String origin) {
        this.origin = blank(origin) ? "avulso" : origin.trim();
    }

    public LocalDateTime getRecordedAt() {
        return recordedAt;
    }

    public void setRecordedAt(LocalDateTime recordedAt) {
        this.recordedAt = recordedAt;
    }

    public String getAuthorName() {
        return authorName;
    }

    public void setAuthorName(String authorName) {
        this.authorName = authorName;
    }

    public String getAuthorRole() {
        return authorRole;
    }

    public void setAuthorRole(String authorRole) {
        this.authorRole = authorRole;
    }

    @Override
    public Map<String, String> validate() {
        Map<String, String> e = errors();
        if (type == null || !TYPES.contains(type)) {
            e.put("tipo", "Escolha o tipo do registro.");
        }
        if (title == null || title.length() < 3 || title.length() > 150) {
            e.put("titulo", "Título entre 3 e 150 caracteres.");
        }
        if (text != null && text.length() > 5000) {
            e.put("texto", "Texto com no máximo 5000 caracteres.");
        }
        if ("medicamento".equals(type) && medication == null) {
            e.put("medicamento", "Informe o medicamento.");
        }
        if (!ORIGINS.contains(origin)) {
            e.put("origem", "Origem inválida.");
        }
        if (patientId <= 0) {
            e.put("id_paciente", "Paciente obrigatório.");
        }
        if (authorId <= 0) {
            e.put("id_autor", "Autor obrigatório.");
        }
        return e;
    }

    @Override
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id_registro", getId());
        m.put("id_paciente", patientId);
        m.put("id_autor", authorId);
        m.put("autor", authorName);
        m.put("autor_tipo", authorRole);
        m.put("tipo", type);
        m.put("titulo", title);
        m.put("texto", text);
        m.put("medicamento", medication);
        m.put("dose", dose);
        m.put("via", route);
        m.put("frequencia", frequency);
        m.put("id_consulta", appointmentId);
        m.put("id_exame_agendado", scheduledExamId);
        m.put("origem", origin);
        m.put("registrado_em", recordedAt);
        return m;
    }
}
