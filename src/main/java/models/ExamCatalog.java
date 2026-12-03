package models;

import database.Sql;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import utils.Sanitize;

public class ExamCatalog {

    public record Result(long id, Map<String, String> errors) {
        public boolean ok() {
            return errors.isEmpty();
        }
    }

    public List<Map<String, Object>> all() {
        return Sql.list("SELECT t.id_tipo_exame, t.codigo, t.nome, t.categoria, t.duracao_min, t.preparo, t.descricao, t.exige_pedido, "
                + "t.ativo, t.id_local, l.nome AS local, t.imagem_arquivo IS NOT NULL AS tem_imagem, "
                + "(SELECT COUNT(*) FROM exames_agendados a WHERE a.id_tipo_exame = t.id_tipo_exame) AS agendamentos "
                + "FROM tipos_exame t JOIN locais_exame l ON l.id_local = t.id_local ORDER BY t.ativo DESC, t.categoria, t.nome");
    }

    public Map<String, Object> options() {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("locations", Sql.list("SELECT id_local, nome FROM locais_exame WHERE ativo = 1 ORDER BY nome"));
        d.put("categories", Sql.list("SELECT categoria, COUNT(*) AS total FROM tipos_exame GROUP BY categoria ORDER BY categoria"));
        return d;
    }

    public Result save(int id, Map<String, Object> data, int userId) {
        Map<String, String> errors = new LinkedHashMap<>();
        String name = Sanitize.string(data.get("nome")).trim();
        String code = Sanitize.string(data.get("codigo")).trim().toUpperCase();
        String category = Sanitize.string(data.get("categoria")).trim();
        int location = Sanitize.intVal(data.get("id_local"), 0);
        int duration = Sanitize.intVal(data.get("duracao_min"), 0);
        String prep = Sanitize.string(data.get("preparo")).trim();
        String description = Sanitize.string(data.get("descricao")).trim();
        boolean order = List.of("1", "true", "on").contains(String.valueOf(data.get("exige_pedido")).toLowerCase());

        if (name.length() < 3 || name.length() > 150) {
            errors.put("nome", "Informe o nome do exame (3 a 150 caracteres).");
        } else if (Sql.number("SELECT COUNT(*) FROM tipos_exame WHERE nome = ? AND id_tipo_exame <> ?", name, id) > 0) {
            errors.put("nome", "Já existe um exame com este nome.");
        }
        if (!code.matches("^[A-Z0-9][A-Z0-9.\\-]{1,19}$")) {
            errors.put("codigo", "Código com 2 a 20 letras, números, ponto ou hífen (ex.: LAB-049).");
        } else if (Sql.number("SELECT COUNT(*) FROM tipos_exame WHERE codigo = ? AND id_tipo_exame <> ?", code, id) > 0) {
            errors.put("codigo", "Este código já pertence a outro exame.");
        }
        if (category.length() < 3 || category.length() > 40) {
            errors.put("categoria", "Informe a categoria.");
        }
        if (Sql.one("SELECT 1 FROM locais_exame WHERE id_local = ? AND ativo = 1", location) == null) {
            errors.put("id_local", "Escolha o local onde o exame é feito.");
        }
        if (duration < 5 || duration > 240) {
            errors.put("duracao_min", "Duração entre 5 e 240 minutos.");
        }
        if (prep.length() > 500) {
            errors.put("preparo", "Preparo com no máximo 500 caracteres.");
        }
        if (description.length() > 300) {
            errors.put("descricao", "Descrição com no máximo 300 caracteres.");
        }
        if (!errors.isEmpty()) {
            return new Result(0, errors);
        }
        Object prepValue = prep.isEmpty() ? null : prep;
        Object descriptionValue = description.isEmpty() ? null : description;
        long saved;
        if (id > 0) {
            Sql.execute("UPDATE tipos_exame SET nome = ?, codigo = ?, categoria = ?, id_local = ?, duracao_min = ?, preparo = ?, "
                    + "descricao = ?, exige_pedido = ? WHERE id_tipo_exame = ?", name, code, category, location, duration,
                    prepValue, descriptionValue, order ? 1 : 0, id);
            saved = id;
        } else {
            try (java.sql.Connection conn = database.DBConnection.openConnection()) {
                saved = Sql.insert(conn, "INSERT INTO tipos_exame (nome, codigo, categoria, id_local, duracao_min, preparo, descricao, exige_pedido) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)", name, code, category, location, duration, prepValue, descriptionValue, order ? 1 : 0);
            } catch (java.sql.SQLException e) {
                throw new RuntimeException("Could not create the exam type", e);
            }
        }
        AuditLog.record(userId, id > 0 ? "catalogo_exame.alterado" : "catalogo_exame.criado", "tipos_exame", saved, null, code, null);
        return new Result(saved, errors);
    }

    public boolean exists(int id) {
        return Sql.one("SELECT 1 FROM tipos_exame WHERE id_tipo_exame = ?", id) != null;
    }

    public void setActive(int id, boolean active, int userId) {
        Sql.execute("UPDATE tipos_exame SET ativo = ? WHERE id_tipo_exame = ?", active ? 1 : 0, id);
        AuditLog.record(userId, active ? "catalogo_exame.reativado" : "catalogo_exame.desativado", "tipos_exame", id, null, null, null);
    }

    /**
     * Deletes an exam type that was never used. Once scheduled, requested or billed it only gets
     * deactivated, so history keeps pointing at it.
     */
    public String delete(int id, int userId) {
        long uses = Sql.number("SELECT (SELECT COUNT(*) FROM exames_agendados WHERE id_tipo_exame = ?) "
                + "+ (SELECT COUNT(*) FROM exames WHERE id_tipo_exame = ?)", id, id);
        if (uses > 0) {
            return "Este exame já foi agendado ou pedido: desative em vez de excluir (o histórico continua apontando para ele).";
        }
        Map<String, Object> row = Sql.one("SELECT codigo, imagem_arquivo FROM tipos_exame WHERE id_tipo_exame = ?", id);
        try {
            Sql.execute("DELETE FROM precos WHERE tipo = 'exame' AND id_referencia = ?", id);
            Sql.execute("DELETE FROM tipos_exame WHERE id_tipo_exame = ?", id);
        } catch (RuntimeException e) {
            return "Este exame está ligado a outros registros: desative em vez de excluir.";
        }
        deleteStoredFile(row == null ? null : row.get("imagem_arquivo"));
        AuditLog.record(userId, "catalogo_exame.excluido", "tipos_exame", id, null, row == null ? null : String.valueOf(row.get("codigo")), null);
        return null;
    }

    // ---- image ---------------------------------------------------------------------------------

    public static final int MAX_IMAGE_BYTES = 3 * 1024 * 1024;
    private static final String DEMO_PREFIX = "demo:";

    public record Image(String mime, byte[] bytes) {
    }

    /** JPEG, PNG or WEBP checked by content (magic bytes), never by the name or the browser's type. */
    public static String imageType(byte[] b) {
        if (b == null || b.length < 12) {
            return null;
        }
        String t = domain.ExamAttachment.detectType(b);
        if ("image/jpeg".equals(t) || "image/png".equals(t)) {
            return t;
        }
        boolean webp = b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P';
        return webp ? "image/webp" : null;
    }

    /**
     * Stores the image outside any public folder (WEB-INF/storage/uploads/catalogo), as Base64 like
     * the other uploads, and links it to the exam type. Returns an error message or null.
     */
    public String saveImage(int id, byte[] bytes, int userId) {
        if (bytes == null || bytes.length == 0) {
            return "Escolha a imagem.";
        }
        if (bytes.length > MAX_IMAGE_BYTES) {
            return "A imagem pode ter até 3 MB.";
        }
        String mime = imageType(bytes);
        if (mime == null) {
            return "Envie uma imagem JPG, PNG ou WEBP.";
        }
        String ext = mime.substring(mime.indexOf('/') + 1).replace("jpeg", "jpg");
        String stored = id + "-" + utils.CodeGenerator.generateSecureToken(8) + "." + ext + ".base64";
        java.io.File dir = utils.Config.getStorageDir("uploads/catalogo");
        try {
            java.nio.file.Files.writeString(new java.io.File(dir, stored).toPath(), java.util.Base64.getEncoder().encodeToString(bytes),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Could not store the catalog image", e);
        }
        Map<String, Object> old = Sql.one("SELECT imagem_arquivo FROM tipos_exame WHERE id_tipo_exame = ?", id);
        Sql.execute("UPDATE tipos_exame SET imagem_arquivo = ?, imagem_mime = ? WHERE id_tipo_exame = ?", stored, mime, id);
        deleteStoredFile(old == null ? null : old.get("imagem_arquivo"));
        AuditLog.record(userId, "catalogo_exame.imagem", "tipos_exame", id, null, mime + " " + bytes.length + " bytes", null);
        return null;
    }

    public void removeImage(int id, int userId) {
        Map<String, Object> old = Sql.one("SELECT imagem_arquivo FROM tipos_exame WHERE id_tipo_exame = ?", id);
        Sql.execute("UPDATE tipos_exame SET imagem_arquivo = NULL, imagem_mime = NULL WHERE id_tipo_exame = ?", id);
        deleteStoredFile(old == null ? null : old.get("imagem_arquivo"));
        AuditLog.record(userId, "catalogo_exame.imagem_removida", "tipos_exame", id, null, null, null);
    }

    /** Image bytes for the FileServlet-style endpoint, or null. Demo images ship in WEB-INF/etc/demo-catalogo. */
    public Image image(int id) {
        Map<String, Object> row = Sql.one("SELECT imagem_arquivo, imagem_mime FROM tipos_exame WHERE id_tipo_exame = ?", id);
        if (row == null || row.get("imagem_arquivo") == null) {
            return null;
        }
        String file = String.valueOf(row.get("imagem_arquivo"));
        try {
            byte[] bytes;
            if (file.startsWith(DEMO_PREFIX)) {
                String name = new java.io.File(file.substring(DEMO_PREFIX.length())).getName();
                java.io.File f = new java.io.File(utils.Config.getWebappRoot(), "WEB-INF/etc/demo-catalogo/" + name);
                if (!f.isFile()) {
                    return null;
                }
                bytes = java.nio.file.Files.readAllBytes(f.toPath());
            } else {
                java.io.File f = new java.io.File(utils.Config.getStorageDir("uploads/catalogo"), new java.io.File(file).getName());
                if (!f.isFile()) {
                    return null;
                }
                bytes = java.util.Base64.getMimeDecoder().decode(java.nio.file.Files.readString(f.toPath(), java.nio.charset.StandardCharsets.UTF_8).trim());
            }
            String mime = imageType(bytes);
            return mime == null ? null : new Image(mime, bytes);
        } catch (java.io.IOException | IllegalArgumentException e) {
            return null;
        }
    }

    private static void deleteStoredFile(Object stored) {
        if (stored == null || String.valueOf(stored).startsWith(DEMO_PREFIX)) {
            return;
        }
        java.io.File f = new java.io.File(utils.Config.getStorageDir("uploads/catalogo"), new java.io.File(String.valueOf(stored)).getName());
        if (f.isFile() && !f.delete()) {
            f.deleteOnExit();
        }
    }
}
