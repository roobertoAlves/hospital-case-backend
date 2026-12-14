package models;

import database.DBConnection;
import database.Sql;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import utils.Sanitize;
import utils.Validation;

public class Patient {

    public static final List<String> FIELDS = List.of(
            "nome", "nome_social", "nome_mae", "cpf", "data_nascimento", "sexo", "estado_civil", "profissao", "naturalidade",
            "tipo_sanguineo", "telefone", "email", "cep", "logradouro", "numero", "complemento", "bairro", "cidade", "uf",
            "contato_emergencia_nome", "contato_emergencia_telefone", "contato_emergencia_parentesco",
            "responsavel_nome", "responsavel_parentesco", "responsavel_telefone",
            "convenio", "id_convenio", "numero_carteirinha", "cartao_sus");

    private static final List<String> SEXES = List.of("feminino", "masculino", "outro", "nao_informado");
    private static final List<String> MARITAL_STATUSES =
            List.of("solteiro", "casado", "uniao_estavel", "divorciado", "viuvo", "nao_informado");
    private static final List<String> BLOOD_TYPES = List.of("A+", "A-", "B+", "B-", "AB+", "AB-", "O+", "O-");

    public record Page(List<Map<String, Object>> items, long total, int page, int byPage) {
        public int totalPages() {
            return (int) Math.max(1, (total + byPage - 1) / byPage);
        }
    }

    public record Result(long id, Map<String, String> errors) {
        public boolean ok() {
            return errors.isEmpty();
        }
    }

    public static LocalDate today() {
        return LocalDate.now(ZoneOffset.ofHours(-3));
    }

    public Page search(String term, boolean includeInactive, int page, int byPage) {
        String t = term == null ? "" : term.trim();
        String digits = Validation.digits(t);
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> params = new ArrayList<>();
        if (!includeInactive) {
            where.append(" AND ativo = 1");
        }
        if (!t.isEmpty()) {
            if (!digits.isEmpty() && digits.length() == t.replaceAll("[.\\-\\s]", "").length()) {
                where.append(" AND cpf LIKE ?");
                params.add(digits + "%");
            } else {
                where.append(" AND nome LIKE ?");
                params.add("%" + t.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
            }
        }
        long total = Sql.number("SELECT COUNT(*) FROM pacientes" + where, params.toArray());
        int p = Math.max(1, page);
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(byPage);
        pageParams.add((p - 1) * byPage);
        List<Map<String, Object>> items = Sql.list(
                "SELECT id_paciente, nome, cpf, data_nascimento, telefone, ativo FROM pacientes" + where
                        + " ORDER BY nome LIMIT ? OFFSET ?", pageParams.toArray());
        return new Page(items, total, p, byPage);
    }

    public Map<String, Object> byId(int id) {
        return Sql.one("SELECT * FROM pacientes WHERE id_paciente = ?", id);
    }

    public Result create(Map<String, Object> data, int userId) {
        Map<String, Object> clean = new LinkedHashMap<>();
        Map<String, String> errors = validate(data, clean, 0);
        if (!errors.isEmpty()) {
            return new Result(0, errors);
        }
        try (Connection conn = DBConnection.openConnection()) {
            StringBuilder cols = new StringBuilder();
            StringBuilder marks = new StringBuilder();
            List<Object> params = new ArrayList<>();
            for (Map.Entry<String, Object> e : clean.entrySet()) {
                cols.append(e.getKey()).append(", ");
                marks.append("?, ");
                params.add(e.getValue());
            }
            params.add(userId);
            params.add(userId);
            long id = Sql.insert(conn, "INSERT INTO pacientes (" + cols + "criado_por, atualizado_por) VALUES ("
                    + marks + "?, ?)", params.toArray());
            return new Result(id, errors);
        } catch (SQLException e) {
            if (Sql.isDuplicate(e)) {
                errors.put("cpf", "Já existe um paciente com este CPF.");
                return new Result(0, errors);
            }
            throw new RuntimeException("Could not register the patient", e);
        }
    }

    public Result update(int id, Map<String, Object> data, int userId) {
        Map<String, Object> clean = new LinkedHashMap<>();
        Map<String, String> errors = validate(data, clean, id);
        if (!errors.isEmpty()) {
            return new Result(id, errors);
        }
        StringBuilder set = new StringBuilder();
        List<Object> params = new ArrayList<>();
        for (Map.Entry<String, Object> e : clean.entrySet()) {
            set.append(e.getKey()).append(" = ?, ");
            params.add(e.getValue());
        }
        params.add(userId);
        params.add(id);
        try (Connection conn = DBConnection.openConnection()) {
            Sql.execute(conn, "UPDATE pacientes SET " + set + "atualizado_por = ? WHERE id_paciente = ?", params.toArray());
            return new Result(id, errors);
        } catch (SQLException e) {
            if (Sql.isDuplicate(e)) {
                errors.put("cpf", "Já existe um paciente com este CPF.");
                return new Result(id, errors);
            }
            throw new RuntimeException("Could not update the patient", e);
        }
    }

    public void setActive(int id, boolean active, int userId) {
        Sql.execute("UPDATE pacientes SET ativo = ?, atualizado_por = ? WHERE id_paciente = ?", active ? 1 : 0, userId, id);
    }

    Map<String, String> validate(Map<String, Object> data, Map<String, Object> clean, int currentId) {
        Map<String, String> errors = new LinkedHashMap<>();
        for (String field : FIELDS) {
            Object v = data.get(field);
            String s = v == null ? "" : Sanitize.string(v).trim();
            clean.put(field, s.isEmpty() ? null : s);
        }

        String name = (String) clean.get("nome");
        if (name == null || name.length() < 3) {
            errors.put("nome", "Informe o nome completo.");
        } else if (name.length() > 150) {
            errors.put("nome", "Nome com no máximo 150 caracteres.");
        }

        String cpf = Validation.digits((String) clean.get("cpf"));
        if (!Validation.validCpf(cpf)) {
            errors.put("cpf", "CPF inválido.");
        } else {
            clean.put("cpf", cpf);
            if (Sql.number("SELECT COUNT(*) FROM pacientes WHERE cpf = ? AND id_paciente <> ?", cpf, currentId) > 0) {
                errors.put("cpf", "Já existe um paciente com este CPF.");
            }
        }

        LocalDate birth = Validation.date((String) clean.get("data_nascimento"));
        if (!Validation.validBirth(birth, today())) {
            errors.put("data_nascimento", "Data de nascimento inválida.");
        } else {
            clean.put("data_nascimento", birth);
        }

        String sex = (String) clean.get("sexo");
        if (sex != null && !SEXES.contains(sex)) {
            errors.put("sexo", "Opção inválida.");
        }

        String marital = (String) clean.get("estado_civil");
        if (marital != null && !MARITAL_STATUSES.contains(marital)) {
            errors.put("estado_civil", "Opção inválida.");
        }
        String blood = (String) clean.get("tipo_sanguineo");
        if (blood != null && !BLOOD_TYPES.contains(blood)) {
            errors.put("tipo_sanguineo", "Opção inválida.");
        }
        for (String[] limit : new String[][]{{"nome_social", "150"}, {"nome_mae", "150"}, {"profissao", "80"}, {"naturalidade", "80"},
                {"responsavel_nome", "150"}, {"responsavel_parentesco", "40"}, {"convenio", "80"}, {"numero_carteirinha", "30"}}) {
            String v = (String) clean.get(limit[0]);
            if (v != null && v.length() > Integer.parseInt(limit[1])) {
                errors.put(limit[0], "No máximo " + limit[1] + " caracteres.");
            }
        }
        String sus = (String) clean.get("cartao_sus");
        if (sus != null) {
            String digits = Validation.digits(sus);
            if (digits.length() != 15) {
                errors.put("cartao_sus", "O Cartão SUS tem 15 dígitos.");
            } else {
                clean.put("cartao_sus", digits);
            }
        }

        linkInsurer(clean, errors);

        normalizePhone(clean, "telefone", errors);
        normalizePhone(clean, "contato_emergencia_telefone", errors);
        normalizePhone(clean, "responsavel_telefone", errors);

        String email = (String) clean.get("email");
        if (email != null && !Validation.validEmail(email)) {
            errors.put("email", "E-mail inválido.");
        }
        String cep = (String) clean.get("cep");
        if (cep != null) {
            if (!Validation.validCep(cep)) {
                errors.put("cep", "CEP com 8 dígitos.");
            } else {
                clean.put("cep", Validation.digits(cep));
            }
        }
        String uf = (String) clean.get("uf");
        if (uf != null) {
            if (!Validation.validUf(uf)) {
                errors.put("uf", "UF inválida.");
            } else {
                clean.put("uf", uf.toUpperCase());
            }
        }
        return errors;
    }

    /**
     * A registered convênio (Financeiro) wins over free text: the text then mirrors its name. Free text
     * that matches a registered name is linked too; anything else stays as text and bills as particular.
     */
    private static void linkInsurer(Map<String, Object> clean, Map<String, String> errors) {
        String raw = (String) clean.get("id_convenio");
        if (raw != null) {
            Map<String, Object> c = raw.matches("\\d{1,9}")
                    ? Sql.one("SELECT id_convenio, nome FROM convenios WHERE id_convenio = ? AND ativo = 1", Integer.parseInt(raw)) : null;
            if (c == null) {
                errors.put("id_convenio", "Convênio não encontrado ou inativo.");
                return;
            }
            clean.put("id_convenio", c.get("id_convenio"));
            clean.put("convenio", c.get("nome"));
            return;
        }
        String text = (String) clean.get("convenio");
        Map<String, Object> c = text == null ? null : Sql.one("SELECT id_convenio FROM convenios WHERE nome = ? AND ativo = 1", text);
        clean.put("id_convenio", c == null ? null : c.get("id_convenio"));
    }

    private static void normalizePhone(Map<String, Object> clean, String field, Map<String, String> errors) {
        String phone = (String) clean.get(field);
        if (phone == null) {
            return;
        }
        if (!Validation.validPhone(phone)) {
            errors.put(field, "Telefone com DDD (10 ou 11 dígitos).");
            return;
        }
        String d = Validation.digits(phone);
        clean.put(field, d.length() == 11
                ? "(" + d.substring(0, 2) + ") " + d.substring(2, 7) + "-" + d.substring(7)
                : "(" + d.substring(0, 2) + ") " + d.substring(2, 6) + "-" + d.substring(6));
    }

    public List<Map<String, Object>> administrativeHistory(int patientId) {
        return Sql.list(
                "SELECT 'consulta' AS tipo, c.id_consulta AS id, c.data_hora, c.status, "
                        + "CONCAT(e.nome, ' · ', p.nome) AS descricao, c.motivo_cancelamento "
                        + "FROM consultas c JOIN especialidades e ON e.id_especialidade = c.id_especialidade "
                        + "JOIN profissionais p ON p.id_profissional = c.id_medico WHERE c.id_paciente = ? "
                        + "UNION ALL "
                        + "SELECT 'exame', x.id_exame_agendado, x.data_hora, x.status, "
                        + "CONCAT(t.nome, ' · ', l.nome), x.motivo_cancelamento "
                        + "FROM exames_agendados x JOIN tipos_exame t ON t.id_tipo_exame = x.id_tipo_exame "
                        + "JOIN locais_exame l ON l.id_local = x.id_local WHERE x.id_paciente = ? "
                        + "ORDER BY data_hora DESC LIMIT 50", patientId, patientId);
    }
}
