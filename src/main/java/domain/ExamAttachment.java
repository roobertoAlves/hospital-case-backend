package domain;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Image or PDF attached to an exam result. The type is checked by the file's first bytes, not by its name. */
public class ExamAttachment extends Entity {

    public static final long MAX_BYTES = 10L * 1024 * 1024;
    public static final int MAX_PER_RESULT = 6;
    public static final List<String> TYPES = List.of("image/jpeg", "image/png", "application/pdf");

    private long resultId;
    private String originalName;
    private String mimeType;
    private long size;
    private String sha256;
    private byte[] content;
    private LocalDateTime sentAt;
    private long patientId;

    /** Detects JPEG, PNG or PDF by the magic bytes; null for anything else. */
    public static String detectType(byte[] b) {
        if (b == null || b.length < 4) {
            return null;
        }
        if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if ((b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return "image/png";
        }
        if (b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F') {
            return "application/pdf";
        }
        return null;
    }

    public static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Builds an attachment from raw bytes: type, size and hash come from the content. */
    public static ExamAttachment of(String name, byte[] content) {
        ExamAttachment a = new ExamAttachment();
        a.setContent(content);
        a.setMimeType(detectType(content));
        a.setSize(content == null ? 0 : content.length);
        a.setSha256(content == null ? null : sha256(content));
        String clean = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_").trim();
        a.setOriginalName(clean.isEmpty() ? "anexo" : clean.length() > 200 ? clean.substring(clean.length() - 200) : clean);
        return a;
    }

    @Override
    public Map<String, String> validate() {
        Map<String, String> e = errors();
        if (content == null || content.length == 0) {
            e.put("anexos", "Arquivo vazio.");
        } else if (mimeType == null || !TYPES.contains(mimeType)) {
            e.put("anexos", "Envie apenas JPG, PNG ou PDF (" + originalName + ").");
        } else if (size > MAX_BYTES) {
            e.put("anexos", "Cada arquivo pode ter até 10 MB (" + originalName + ").");
        }
        return e;
    }

    @Override
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id_anexo", getId());
        m.put("id_resultado", resultId);
        m.put("nome_original", originalName);
        m.put("mime_type", mimeType);
        m.put("tamanho_bytes", size);
        m.put("sha256", sha256);
        m.put("enviado_em", sentAt);
        return m;
    }

    public long getResultId() {
        return resultId;
    }

    public void setResultId(long resultId) {
        this.resultId = resultId;
    }

    public String getOriginalName() {
        return originalName;
    }

    public void setOriginalName(String originalName) {
        this.originalName = originalName;
    }

    public String getMimeType() {
        return mimeType;
    }

    public void setMimeType(String mimeType) {
        this.mimeType = mimeType;
    }

    public long getSize() {
        return size;
    }

    public void setSize(long size) {
        this.size = size;
    }

    public String getSha256() {
        return sha256;
    }

    public void setSha256(String sha256) {
        this.sha256 = sha256;
    }

    public byte[] getContent() {
        return content;
    }

    public void setContent(byte[] content) {
        this.content = content;
    }

    public LocalDateTime getSentAt() {
        return sentAt;
    }

    public void setSentAt(LocalDateTime sentAt) {
        this.sentAt = sentAt;
    }

    public long getPatientId() {
        return patientId;
    }

    public void setPatientId(long patientId) {
        this.patientId = patientId;
    }
}
