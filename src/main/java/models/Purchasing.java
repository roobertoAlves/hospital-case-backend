package models;

import config.ConnectionFactory;
import database.Sql;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import utils.CodeGenerator;
import utils.Page;
import utils.PasswordSecurity;
import utils.Validation;

/**
 * Suppliers and purchasing. A supplier is registered by Finance, inspected (vistoria with a
 * checklist) and becomes qualified for 12 months when every required item passes. Purchase orders
 * only go to qualified suppliers; the supplier answers in its own portal (accept, refuse or
 * counter-offer, plus a chat per order). Accepted orders carry the platform fee (1% by default),
 * paid by the supplier. Receiving an order adds the stock (weighted average cost) and creates one
 * payable. Clinicians request missing materials (or materials for a surgery) and Finance answers.
 */
public class Purchasing {

    /** Inspection checklist: key, label, required for qualification. */
    public static final List<Object[]> CHECKLIST = List.of(
            new Object[] {"cnpj_ativo", "CNPJ ativo e compatível com a atividade", true},
            new Object[] {"alvara_sanitario", "Alvará ou licença sanitária vigente", true},
            new Object[] {"afe_anvisa", "Autorização de Funcionamento (AFE) da ANVISA", true},
            new Object[] {"responsavel_tecnico", "Responsável técnico habilitado", true},
            new Object[] {"armazenamento", "Armazenamento adequado (temperatura, umidade, limpeza)", true},
            new Object[] {"rastreabilidade_lotes", "Controle de lote e validade (rastreabilidade)", true},
            new Object[] {"certidoes_negativas", "Certidões negativas de débitos", false},
            new Object[] {"transporte", "Transporte adequado (inclusive cadeia fria)", false});
    public static final int QUALIFICATION_MONTHS = 12;
    static final List<String> SUPPLIER_STATUS = List.of("pendente", "em_vistoria", "habilitado", "suspenso", "reprovado");
    static final List<String> ORDER_STATUS = List.of("rascunho", "enviado", "em_negociacao", "aceito", "recebido", "recusado", "cancelado");
    static final List<String> URGENCY = List.of("normal", "urgente", "cirurgia");
    static final List<String> REQUEST_STATUS = List.of("aberta", "aprovada", "em_compra", "atendida", "recusada");

    private static String str(Object v) {
        return Finance.str(v);
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    static boolean validCnpj(String raw) {
        String c = raw == null ? "" : raw.replaceAll("\\D", "");
        if (c.length() != 14 || c.chars().distinct().count() == 1) {
            return false;
        }
        int[] w1 = {5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2};
        int[] w2 = {6, 5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2};
        int s = 0;
        for (int i = 0; i < 12; i++) {
            s += (c.charAt(i) - '0') * w1[i];
        }
        int d1 = s % 11 < 2 ? 0 : 11 - s % 11;
        s = 0;
        for (int i = 0; i < 13; i++) {
            s += (i == 12 ? d1 : c.charAt(i) - '0') * w2[i];
        }
        int d2 = s % 11 < 2 ? 0 : 11 - s % 11;
        return d1 == c.charAt(12) - '0' && d2 == c.charAt(13) - '0';
    }

    /** Qualified = status habilitado and the inspection still valid. */
    public static boolean qualified(Map<String, Object> s) {
        if (s == null) {
            return false;
        }
        Object until = s.get("habilitado_ate");
        return "habilitado".equals(s.get("status")) && until != null && !LocalDate.parse(until.toString().substring(0, 10)).isBefore(Patient.today());
    }

    private static List<Map<String, Object>> list(Object raw) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (raw instanceof List<?> l) {
            for (Object o : l) {
                if (o instanceof Map<?, ?> m) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    m.forEach((k, v) -> row.put(String.valueOf(k), v));
                    out.add(row);
                }
            }
        }
        return out;
    }

    // ---- suppliers -----------------------------------------------------------------------

    private static final String SUPPLIER_COLUMNS = "f.id_fornecedor, f.razao_social, f.nome_fantasia, f.cnpj, f.email, f.telefone, f.cidade, f.uf, f.categorias, "
            + "f.prazo_entrega_dias, f.prazo_pagamento_dias, f.taxa_plataforma_pct, f.status, f.habilitado_ate, f.id_usuario, f.criado_em ";

    public Map<String, Object> suppliers(Map<String, String> filters, Page page) {
        StringBuilder where = new StringBuilder("WHERE 1 = 1 ");
        List<Object> p = new ArrayList<>();
        String status = filters.getOrDefault("status", "");
        if ("vencida".equals(status)) {
            where.append("AND f.status = 'habilitado' AND f.habilitado_ate < ? ");
            p.add(Patient.today());
        } else if (SUPPLIER_STATUS.contains(status)) {
            where.append("AND f.status = ? ");
            p.add(status);
        }
        String q = filters.getOrDefault("q", "");
        if (!q.isEmpty()) {
            where.append("AND (f.razao_social LIKE ? OR f.nome_fantasia LIKE ? OR f.cnpj LIKE ? OR f.categorias LIKE ?) ");
            String like = "%" + q + "%";
            p.addAll(List.of(like, like, "%" + q.replaceAll("\\D", "x") + "%", like));
        }
        long total = Sql.number("SELECT COUNT(*) FROM fornecedores f " + where, p.toArray());
        Page served = page.clamp(total);
        List<Object> args = new ArrayList<>(p);
        args.add(served.size());
        args.add(served.offset());
        List<Map<String, Object>> rows = Sql.list("SELECT " + SUPPLIER_COLUMNS + ", "
                + "(SELECT COUNT(*) FROM pedidos_compra o WHERE o.id_fornecedor = f.id_fornecedor AND o.status IN ('enviado', 'em_negociacao', 'aceito')) AS pedidos_abertos, "
                + "(SELECT COALESCE(SUM(o.valor_total), 0) FROM pedidos_compra o WHERE o.id_fornecedor = f.id_fornecedor AND o.status = 'recebido') AS total_comprado, "
                + "(SELECT v.nota FROM fornecedor_vistorias v WHERE v.id_fornecedor = f.id_fornecedor ORDER BY v.realizada_em DESC, v.id_vistoria DESC LIMIT 1) AS ultima_nota "
                + "FROM fornecedores f " + where + "ORDER BY FIELD(f.status, 'habilitado', 'em_vistoria', 'pendente', 'suspenso', 'reprovado'), f.razao_social LIMIT ? OFFSET ?",
                args.toArray());
        rows.forEach(r -> r.put("apto", qualified(r)));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("lista", served.reply(rows, total));
        Map<String, Object> counts = new LinkedHashMap<>();
        for (Map<String, Object> r : Sql.list("SELECT status, COUNT(*) AS qtd FROM fornecedores GROUP BY status")) {
            counts.put(String.valueOf(r.get("status")), ((Number) r.get("qtd")).intValue());
        }
        counts.put("vencida", (int) Sql.number("SELECT COUNT(*) FROM fornecedores WHERE status = 'habilitado' AND habilitado_ate < ?", Patient.today()));
        out.put("por_status", counts);
        out.put("checklist", checklistInfo());
        return out;
    }

    static List<Map<String, Object>> checklistInfo() {
        return CHECKLIST.stream().map(c -> Map.<String, Object>of("chave", c[0], "rotulo", c[1], "obrigatorio", c[2])).toList();
    }

    public Optional<Map<String, Object>> supplier(long id) {
        Map<String, Object> s = Sql.one("SELECT " + SUPPLIER_COLUMNS + ", u.email AS acesso_email FROM fornecedores f LEFT JOIN usuarios u ON u.id_usuario = f.id_usuario "
                + "WHERE f.id_fornecedor = ?", id);
        if (s == null || s.isEmpty()) {
            return Optional.empty();
        }
        s.put("apto", qualified(s));
        List<Map<String, Object>> inspections = Sql.list("SELECT v.id_vistoria, v.realizada_em, v.resultado, v.checklist, v.nota, v.observacoes, v.valida_ate, u.nome AS registrado_por "
                + "FROM fornecedor_vistorias v LEFT JOIN usuarios u ON u.id_usuario = v.registrado_por WHERE v.id_fornecedor = ? ORDER BY v.realizada_em DESC, v.id_vistoria DESC", id);
        for (Map<String, Object> v : inspections) {
            String json = String.valueOf(v.get("checklist"));
            Map<String, Object> items = new LinkedHashMap<>();
            for (Object[] c : CHECKLIST) {
                items.put((String) c[0], json.replace(" ", "").contains("\"" + c[0] + "\":true"));
            }
            v.put("checklist", items);
        }
        s.put("vistorias", inspections);
        s.put("pedidos", Sql.list("SELECT id_pedido, status, valor_total, criado_em FROM pedidos_compra WHERE id_fornecedor = ? ORDER BY id_pedido DESC LIMIT 10", id));
        s.put("checklist_itens", checklistInfo());
        return Optional.of(s);
    }

    public Finance.Result saveSupplier(Long id, Map<String, Object> p, Integer userId) {
        Map<String, Object> current = id == null ? null : Sql.one("SELECT id_fornecedor FROM fornecedores WHERE id_fornecedor = ?", id);
        if (id != null && (current == null || current.isEmpty())) {
            return Finance.Result.fail("Fornecedor não encontrado.");
        }
        String name = str(p.get("razao_social"));
        String trade = str(p.get("nome_fantasia"));
        String cnpj = str(p.get("cnpj")).replaceAll("\\D", "");
        String email = str(p.get("email")).toLowerCase(Locale.ROOT);
        String phone = str(p.get("telefone"));
        String city = str(p.get("cidade"));
        String uf = str(p.get("uf")).toUpperCase(Locale.ROOT);
        String categories = str(p.get("categorias"));
        Long lead = Finance.lng(p.get("prazo_entrega_dias") == null ? "7" : p.get("prazo_entrega_dias"));
        Long terms = Finance.lng(p.get("prazo_pagamento_dias") == null ? "30" : p.get("prazo_pagamento_dias"));
        Map<String, String> e = new LinkedHashMap<>();
        if (name.length() < 3 || name.length() > 150) {
            e.put("razao_social", "Razão social com 3 a 150 caracteres.");
        }
        if (trade.length() > 120) {
            e.put("nome_fantasia", "Nome fantasia com até 120 caracteres.");
        }
        if (!validCnpj(cnpj)) {
            e.put("cnpj", "CNPJ inválido.");
        } else if (Sql.number("SELECT COUNT(*) FROM fornecedores WHERE cnpj = ? AND id_fornecedor <> ?", cnpj, id == null ? 0 : id) > 0) {
            e.put("cnpj", "Já existe um fornecedor com este CNPJ.");
        }
        if (!Validation.validEmail(email)) {
            e.put("email", "E-mail inválido.");
        }
        if (!phone.isEmpty() && !Validation.validPhone(phone)) {
            e.put("telefone", "Telefone inválido.");
        }
        if (!uf.isEmpty() && !Validation.validUf(uf)) {
            e.put("uf", "UF inválida.");
        }
        if (city.length() > 80) {
            e.put("cidade", "Cidade com até 80 caracteres.");
        }
        if (categories.length() > 255) {
            e.put("categorias", "Categorias com até 255 caracteres.");
        }
        if (lead == null || lead < 0 || lead > 180) {
            e.put("prazo_entrega_dias", "Prazo de entrega entre 0 e 180 dias.");
        }
        if (terms == null || terms < 0 || terms > 180) {
            e.put("prazo_pagamento_dias", "Prazo de pagamento entre 0 e 180 dias.");
        }
        if (!e.isEmpty()) {
            return Finance.Result.invalid(e);
        }
        long savedId;
        if (id == null) {
            try (Connection conn = ConnectionFactory.getConnection()) {
                savedId = Sql.insert(conn, "INSERT INTO fornecedores (razao_social, nome_fantasia, cnpj, email, telefone, cidade, uf, categorias, prazo_entrega_dias, "
                        + "prazo_pagamento_dias, criado_por) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", name, trade.isEmpty() ? null : trade, cnpj, email,
                        phone.isEmpty() ? null : phone, city.isEmpty() ? null : city, uf.isEmpty() ? null : uf, categories.isEmpty() ? null : categories, lead, terms, userId);
            } catch (SQLException ex) {
                throw new IllegalStateException("Falha ao cadastrar o fornecedor", ex);
            }
        } else {
            Sql.execute("UPDATE fornecedores SET razao_social = ?, nome_fantasia = ?, cnpj = ?, email = ?, telefone = ?, cidade = ?, uf = ?, categorias = ?, "
                    + "prazo_entrega_dias = ?, prazo_pagamento_dias = ? WHERE id_fornecedor = ?", name, trade.isEmpty() ? null : trade, cnpj, email,
                    phone.isEmpty() ? null : phone, city.isEmpty() ? null : city, uf.isEmpty() ? null : uf, categories.isEmpty() ? null : categories, lead, terms, id);
            savedId = id;
        }
        AuditLog.record(userId, id == null ? "compras.fornecedor.criado" : "compras.fornecedor.alterado", "fornecedores", savedId, null, name + " " + cnpj, null);
        return Finance.Result.done(savedId);
    }

    /**
     * Records an inspection. Every required item passed: approved and qualified for 12 months.
     * Otherwise "pendencias" (half or more of the items) or "reprovada".
     */
    public Finance.Result inspect(long id, Map<String, Object> p, Integer userId) {
        Map<String, Object> s = Sql.one("SELECT id_fornecedor, razao_social FROM fornecedores WHERE id_fornecedor = ?", id);
        if (s == null || s.isEmpty()) {
            return Finance.Result.fail("Fornecedor não encontrado.");
        }
        LocalDate on = str(p.get("realizada_em")).isEmpty() ? Patient.today() : Finance.date(p.get("realizada_em"));
        String notes = str(p.get("observacoes"));
        Map<String, String> e = new LinkedHashMap<>();
        if (on == null || on.isAfter(Patient.today()) || on.isBefore(Patient.today().minusDays(90))) {
            e.put("realizada_em", "Data da vistoria nos últimos 90 dias (não futura).");
        }
        if (notes.length() > 1000) {
            e.put("observacoes", "Observações com até 1000 caracteres.");
        }
        Map<String, Object> checks = new LinkedHashMap<>();
        if (p.get("checklist") instanceof Map<?, ?> m) {
            m.forEach((k, v) -> checks.put(String.valueOf(k), v));
        }
        int passed = 0;
        boolean required = true;
        StringBuilder json = new StringBuilder("{");
        for (Object[] c : CHECKLIST) {
            boolean ok = Finance.bool(checks.get((String) c[0]), false);
            passed += ok ? 1 : 0;
            if (!ok && (Boolean) c[2]) {
                required = false;
            }
            json.append(json.length() > 1 ? ", " : "").append('"').append(c[0]).append("\": ").append(ok);
        }
        json.append('}');
        int score = Math.round(passed * 100f / CHECKLIST.size());
        String result = required ? "aprovada" : score >= 50 ? "pendencias" : "reprovada";
        if (!required && notes.length() < 5) {
            e.put("observacoes", "Descreva as pendências encontradas.");
        }
        if (!e.isEmpty()) {
            return Finance.Result.invalid(e);
        }
        LocalDate validUntil = required ? on.plusMonths(QUALIFICATION_MONTHS) : null;
        String status = switch (result) {
            case "aprovada" -> "habilitado";
            case "pendencias" -> "em_vistoria";
            default -> "reprovado";
        };
        try (Connection conn = ConnectionFactory.getConnection()) {
            conn.setAutoCommit(false);
            try {
                long vid = Sql.insert(conn, "INSERT INTO fornecedor_vistorias (id_fornecedor, realizada_em, resultado, checklist, nota, observacoes, valida_ate, registrado_por) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)", id, on, result, json.toString(), score, notes.isEmpty() ? null : notes, validUntil, userId);
                Sql.execute(conn, "UPDATE fornecedores SET status = ?, habilitado_ate = ? WHERE id_fornecedor = ?", status, validUntil, id);
                AuditLog.record(conn, userId, "compras.fornecedor.vistoria", "fornecedores", id, null, result + " nota=" + score + " vistoria=" + vid, null);
                conn.commit();
                return Finance.Result.done(vid);
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Falha ao registrar a vistoria", ex);
        }
    }

    /** Suspends a supplier or lifts the suspension (only with a valid approved inspection). */
    public Finance.Result setStatus(long id, String status, String reason, Integer userId) {
        Map<String, Object> s = Sql.one("SELECT id_fornecedor, status, habilitado_ate FROM fornecedores WHERE id_fornecedor = ?", id);
        if (s == null || s.isEmpty()) {
            return Finance.Result.fail("Fornecedor não encontrado.");
        }
        String r = reason == null ? "" : reason.trim();
        if ("suspenso".equals(status)) {
            if (r.length() < 5 || r.length() > 255) {
                return Finance.Result.invalid(Map.of("motivo", "Explique a suspensão (5 a 255 caracteres)."));
            }
            Sql.execute("UPDATE fornecedores SET status = 'suspenso' WHERE id_fornecedor = ?", id);
        } else if ("habilitado".equals(status)) {
            Object until = s.get("habilitado_ate");
            if (until == null || LocalDate.parse(until.toString().substring(0, 10)).isBefore(Patient.today())) {
                return Finance.Result.fail("Sem vistoria aprovada válida: registre uma nova vistoria para habilitar.");
            }
            Sql.execute("UPDATE fornecedores SET status = 'habilitado' WHERE id_fornecedor = ?", id);
        } else {
            return Finance.Result.fail("Situação inválida.");
        }
        AuditLog.record(userId, "compras.fornecedor.situacao", "fornecedores", id, null, status + (r.isEmpty() ? "" : " motivo=" + r), null);
        return Finance.Result.done(id);
    }

    /** Portal access for the supplier: a user in the "fornecedor" group with a temporary password. */
    public record Access(Finance.Result result, String email, String name, String password) {
    }

    public Access createAccess(long id, Integer userId) {
        Map<String, Object> s = Sql.one("SELECT id_fornecedor, razao_social, nome_fantasia, email, id_usuario FROM fornecedores WHERE id_fornecedor = ?", id);
        if (s == null || s.isEmpty()) {
            return new Access(Finance.Result.fail("Fornecedor não encontrado."), null, null, null);
        }
        if (s.get("id_usuario") != null) {
            return new Access(Finance.Result.fail("Este fornecedor já tem acesso ao portal."), null, null, null);
        }
        String email = String.valueOf(s.get("email"));
        if (Sql.number("SELECT COUNT(*) FROM usuarios WHERE email = ?", email) > 0) {
            return new Access(Finance.Result.invalid(Map.of("email", "Já existe um usuário com o e-mail do fornecedor. Altere o e-mail do cadastro.")), null, null, null);
        }
        String name = s.get("nome_fantasia") != null ? String.valueOf(s.get("nome_fantasia")) : String.valueOf(s.get("razao_social"));
        String password = CodeGenerator.generatePassword(12);
        try (Connection conn = ConnectionFactory.getConnection()) {
            conn.setAutoCommit(false);
            try {
                long uid = Sql.insert(conn, "INSERT INTO usuarios (nome, email, senha_hash, status, primeiro_acesso) VALUES (?, ?, ?, 1, 1)",
                        name, email, PasswordSecurity.hash(password));
                Sql.execute(conn, "INSERT INTO usuarios_grupos (id_usuario, id_grupo) SELECT ?, id_grupo FROM grupos WHERE nome = 'fornecedor'", uid);
                Sql.execute(conn, "UPDATE fornecedores SET id_usuario = ? WHERE id_fornecedor = ?", uid, id);
                AuditLog.record(conn, userId, "compras.fornecedor.acesso", "fornecedores", id, null, "usuario=" + uid, null);
                conn.commit();
                return new Access(Finance.Result.done(uid), email, name, password);
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Falha ao criar o acesso do fornecedor", ex);
        }
    }

    // ---- material requests ---------------------------------------------------------------

    private static final String REQUEST_SELECT = "SELECT s.id_solicitacao, s.id_material, s.descricao, s.quantidade, s.unidade, s.urgencia, s.necessario_ate, s.motivo, "
            + "s.status, s.resposta, s.id_pedido, s.solicitado_em, s.respondido_em, u.nome AS solicitante, r.nome AS respondido_por, m.estoque_atual "
            + "FROM solicitacoes_materiais s JOIN usuarios u ON u.id_usuario = s.solicitado_por LEFT JOIN usuarios r ON r.id_usuario = s.respondido_por "
            + "LEFT JOIN materiais m ON m.id_material = s.id_material ";
    private static final String REQUEST_ORDER = "ORDER BY FIELD(s.status, 'aberta', 'aprovada', 'em_compra', 'atendida', 'recusada'), "
            + "FIELD(s.urgencia, 'cirurgia', 'urgente', 'normal'), s.necessario_ate IS NULL, s.necessario_ate, s.id_solicitacao DESC ";

    public Finance.Result createRequest(Map<String, Object> p, Integer userId) {
        Long material = Finance.lng(p.get("id_material"));
        Map<String, Object> m = material == null || material <= 0 ? null : Sql.one("SELECT id_material, nome, unidade, ativo FROM materiais WHERE id_material = ?", material);
        String description = m == null || m.isEmpty() ? str(p.get("descricao")) : String.valueOf(m.get("nome"));
        String unit = m == null || m.isEmpty() ? (str(p.get("unidade")).isEmpty() ? "un" : str(p.get("unidade"))) : String.valueOf(m.get("unidade"));
        BigDecimal qty = Finance.dec(p.get("quantidade"));
        String urgency = str(p.get("urgencia")).isEmpty() ? "normal" : str(p.get("urgencia"));
        LocalDate needed = Finance.date(p.get("necessario_ate"));
        String reason = str(p.get("motivo"));
        Map<String, String> e = new LinkedHashMap<>();
        if (material != null && material > 0 && (m == null || m.isEmpty())) {
            e.put("id_material", "Material não encontrado.");
        }
        if (description.length() < 3 || description.length() > 150) {
            e.put("descricao", "Descreva o item (3 a 150 caracteres).");
        }
        if (unit.length() > 20) {
            e.put("unidade", "Unidade com até 20 caracteres.");
        }
        if (qty == null || qty.signum() <= 0 || qty.compareTo(BigDecimal.valueOf(100_000)) > 0) {
            e.put("quantidade", "Quantidade entre 0 e 100.000.");
        }
        if (!URGENCY.contains(urgency)) {
            e.put("urgencia", "Escolha a urgência.");
        }
        if (!str(p.get("necessario_ate")).isEmpty() && (needed == null || needed.isBefore(Patient.today()) || needed.isAfter(Patient.today().plusYears(1)))) {
            e.put("necessario_ate", "Data entre hoje e um ano.");
        } else if ("cirurgia".equals(urgency) && needed == null) {
            e.put("necessario_ate", "Para cirurgia, informe a data em que o material é necessário.");
        }
        if (reason.length() < 5 || reason.length() > 500) {
            e.put("motivo", "Explique o motivo (5 a 500 caracteres).");
        }
        if (!e.isEmpty()) {
            return Finance.Result.invalid(e);
        }
        try (Connection conn = ConnectionFactory.getConnection()) {
            long id = Sql.insert(conn, "INSERT INTO solicitacoes_materiais (id_material, descricao, quantidade, unidade, urgencia, necessario_ate, motivo, solicitado_por) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)", m == null || m.isEmpty() ? null : material, description, qty, unit, urgency, needed, reason, userId);
            AuditLog.record(conn, userId, "compras.solicitacao.criada", "solicitacoes_materiais", id, null, description + " x" + qty + " " + urgency, null);
            return Finance.Result.done(id);
        } catch (SQLException ex) {
            throw new IllegalStateException("Falha ao registrar a solicitação", ex);
        }
    }

    /** Requests: all of them (Finance) or only the user's own ({@code mine} = user id). */
    public Map<String, Object> requests(Map<String, String> filters, Page page, Integer mine) {
        StringBuilder where = new StringBuilder("WHERE 1 = 1 ");
        List<Object> p = new ArrayList<>();
        if (mine != null) {
            where.append("AND s.solicitado_por = ? ");
            p.add(mine);
        }
        String status = filters.getOrDefault("status", "");
        if ("pendentes".equals(status)) {
            where.append("AND s.status IN ('aberta', 'aprovada') ");
        } else if (REQUEST_STATUS.contains(status)) {
            where.append("AND s.status = ? ");
            p.add(status);
        }
        String urgency = filters.getOrDefault("urgencia", "");
        if (URGENCY.contains(urgency)) {
            where.append("AND s.urgencia = ? ");
            p.add(urgency);
        }
        long total = Sql.number("SELECT COUNT(*) FROM solicitacoes_materiais s " + where, p.toArray());
        Page served = page.clamp(total);
        List<Object> args = new ArrayList<>(p);
        args.add(served.size());
        args.add(served.offset());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("lista", served.reply(Sql.list(REQUEST_SELECT + where + REQUEST_ORDER + "LIMIT ? OFFSET ?", args.toArray()), total));
        Map<String, Object> counts = new LinkedHashMap<>();
        String scope = mine == null ? "" : "WHERE solicitado_por = " + mine.intValue() + " ";
        for (Map<String, Object> r : Sql.list("SELECT status, COUNT(*) AS qtd FROM solicitacoes_materiais " + scope + "GROUP BY status")) {
            counts.put(String.valueOf(r.get("status")), ((Number) r.get("qtd")).intValue());
        }
        out.put("por_status", counts);
        out.put("urgentes_abertas", Sql.number("SELECT COUNT(*) FROM solicitacoes_materiais WHERE status IN ('aberta', 'aprovada') AND urgencia <> 'normal'"
                + (mine == null ? "" : " AND solicitado_por = " + mine.intValue())));
        return out;
    }

    public Finance.Result answerRequest(long id, Map<String, Object> p, Integer userId) {
        Map<String, Object> r = Sql.one("SELECT id_solicitacao, status FROM solicitacoes_materiais WHERE id_solicitacao = ?", id);
        if (r == null || r.isEmpty()) {
            return Finance.Result.fail("Solicitação não encontrada.");
        }
        String decision = str(p.get("decisao"));
        String answer = str(p.get("resposta"));
        if (!List.of("aprovada", "recusada", "atendida").contains(decision)) {
            return Finance.Result.invalid(Map.of("decisao", "Escolha aprovar, recusar ou marcar como atendida."));
        }
        if (!List.of("aberta", "aprovada").contains(String.valueOf(r.get("status")))) {
            return Finance.Result.fail("Esta solicitação já foi encaminhada ou encerrada.");
        }
        if ("recusada".equals(decision) && (answer.length() < 5 || answer.length() > 500)) {
            return Finance.Result.invalid(Map.of("resposta", "Explique a recusa (5 a 500 caracteres)."));
        }
        if (answer.length() > 500) {
            return Finance.Result.invalid(Map.of("resposta", "Resposta com até 500 caracteres."));
        }
        Sql.execute("UPDATE solicitacoes_materiais SET status = ?, resposta = ?, respondido_por = ?, respondido_em = NOW() WHERE id_solicitacao = ?",
                decision, answer.isEmpty() ? null : answer, userId, id);
        AuditLog.record(userId, "compras.solicitacao." + decision, "solicitacoes_materiais", id, null, answer, null);
        return Finance.Result.done(id);
    }

    // ---- purchase orders (clinic side) ---------------------------------------------------

    private static final String ORDER_SELECT = "SELECT o.id_pedido, o.id_fornecedor, o.status, o.valor_total, o.taxa_pct, o.valor_taxa, o.prazo_entrega_dias, o.entrega_prevista, "
            + "o.observacoes, o.motivo, o.id_lancamento, o.criado_em, o.enviado_em, o.aceito_em, o.recebido_em, COALESCE(f.nome_fantasia, f.razao_social) AS fornecedor, "
            + "f.razao_social, f.cnpj, f.email AS fornecedor_email, f.telefone AS fornecedor_telefone, f.prazo_pagamento_dias, u.nome AS criado_por, "
            + "(SELECT COUNT(*) FROM pedido_itens i WHERE i.id_pedido = o.id_pedido) AS itens, "
            + "(SELECT COUNT(*) FROM pedido_itens i WHERE i.id_pedido = o.id_pedido AND i.preco_proposto IS NOT NULL) AS itens_com_proposta, "
            + "(SELECT m.autor FROM pedido_mensagens m WHERE m.id_pedido = o.id_pedido AND m.autor <> 'sistema' ORDER BY m.id_mensagem DESC LIMIT 1) AS ultima_mensagem_de "
            + "FROM pedidos_compra o JOIN fornecedores f ON f.id_fornecedor = o.id_fornecedor LEFT JOIN usuarios u ON u.id_usuario = o.criado_por ";

    /** Orders: all (clinic) or one supplier's, never its drafts ({@code supplierId}). */
    public Map<String, Object> orders(Map<String, String> filters, Page page, Long supplierId) {
        StringBuilder where = new StringBuilder("WHERE 1 = 1 ");
        List<Object> p = new ArrayList<>();
        if (supplierId != null) {
            where.append("AND o.id_fornecedor = ? AND o.status <> 'rascunho' ");
            p.add(supplierId);
        }
        String status = filters.getOrDefault("status", "");
        if ("abertos".equals(status)) {
            where.append("AND o.status IN ('rascunho', 'enviado', 'em_negociacao', 'aceito') ");
        } else if (ORDER_STATUS.contains(status)) {
            where.append("AND o.status = ? ");
            p.add(status);
        }
        Long supplier = Finance.lng(filters.get("id_fornecedor"));
        if (supplierId == null && supplier != null && supplier > 0) {
            where.append("AND o.id_fornecedor = ? ");
            p.add(supplier);
        }
        long total = Sql.number("SELECT COUNT(*) FROM pedidos_compra o " + where, p.toArray());
        Page served = page.clamp(total);
        List<Object> args = new ArrayList<>(p);
        args.add(served.size());
        args.add(served.offset());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("lista", served.reply(Sql.list(ORDER_SELECT + where + "ORDER BY FIELD(o.status, 'em_negociacao', 'aceito', 'enviado', 'rascunho', 'recebido', 'recusado', 'cancelado'), "
                + "o.id_pedido DESC LIMIT ? OFFSET ?", args.toArray()), total));
        Map<String, Object> counts = new LinkedHashMap<>();
        for (Map<String, Object> r : Sql.list("SELECT status, COUNT(*) AS qtd FROM pedidos_compra " + (supplierId == null ? "" : "WHERE id_fornecedor = " + supplierId.longValue() + " AND status <> 'rascunho' ")
                + "GROUP BY status")) {
            counts.put(String.valueOf(r.get("status")), ((Number) r.get("qtd")).intValue());
        }
        out.put("por_status", counts);
        Map<String, Object> sums = Sql.one("SELECT COALESCE(SUM(IF(status IN ('enviado', 'em_negociacao', 'aceito'), valor_total, 0)), 0) AS em_aberto, "
                + "COALESCE(SUM(IF(status = 'recebido' AND recebido_em >= DATE_FORMAT(CURDATE(), '%Y-%m-01'), valor_total, 0)), 0) AS recebido_mes, "
                + "COALESCE(SUM(IF(status IN ('aceito', 'recebido'), valor_taxa, 0)), 0) AS taxas, "
                + "COALESCE(SUM(IF(status IN ('aceito', 'recebido') AND aceito_em >= DATE_FORMAT(CURDATE(), '%Y-%m-01'), valor_taxa, 0)), 0) AS taxas_mes "
                + "FROM pedidos_compra" + (supplierId == null ? "" : " WHERE id_fornecedor = " + supplierId.longValue()));
        out.put("totais", sums);
        return out;
    }

    public Optional<Map<String, Object>> order(long id, Long supplierId) {
        Map<String, Object> o = Sql.one(ORDER_SELECT + "WHERE o.id_pedido = ?" + (supplierId == null ? "" : " AND o.id_fornecedor = " + supplierId.longValue()
                + " AND o.status <> 'rascunho'"), id);
        if (o == null || o.isEmpty()) {
            return Optional.empty();
        }
        List<Map<String, Object>> items = Sql.list("SELECT i.id_item, i.id_material, m.nome, m.unidade, m.categoria, i.quantidade, i.preco_unitario, i.preco_proposto, "
                + "ROUND(i.quantidade * i.preco_unitario, 2) AS subtotal, ROUND(i.quantidade * COALESCE(i.preco_proposto, i.preco_unitario), 2) AS subtotal_proposto "
                + "FROM pedido_itens i JOIN materiais m ON m.id_material = i.id_material WHERE i.id_pedido = ? ORDER BY m.nome", id);
        o.put("itens_lista", items);
        BigDecimal proposed = items.stream().map(i -> new BigDecimal(i.get("subtotal_proposto").toString())).reduce(BigDecimal.ZERO, BigDecimal::add);
        o.put("valor_proposto", ((Number) o.get("itens_com_proposta")).intValue() > 0 ? proposed : null);
        o.put("mensagens", Sql.list("SELECT m.id_mensagem, m.autor, m.texto, m.criado_em, u.nome AS usuario FROM pedido_mensagens m LEFT JOIN usuarios u "
                + "ON u.id_usuario = m.id_usuario WHERE m.id_pedido = ? ORDER BY m.id_mensagem", id));
        if (supplierId == null) {
            o.put("solicitacoes", Sql.list("SELECT s.id_solicitacao, s.descricao, s.quantidade, s.unidade, s.urgencia, s.necessario_ate, u.nome AS solicitante "
                    + "FROM solicitacoes_materiais s JOIN usuarios u ON u.id_usuario = s.solicitado_por WHERE s.id_pedido = ?", id));
        }
        return Optional.of(o);
    }

    /** Creates an order (draft, or sent right away with {@code enviar}). Only qualified suppliers. */
    public Finance.Result createOrder(Map<String, Object> p, Integer userId) {
        Long supplierId = Finance.lng(p.get("id_fornecedor"));
        Map<String, Object> s = supplierId == null ? null : Sql.one("SELECT id_fornecedor, status, habilitado_ate, prazo_entrega_dias, taxa_plataforma_pct FROM fornecedores "
                + "WHERE id_fornecedor = ?", supplierId);
        Map<String, String> e = new LinkedHashMap<>();
        if (s == null || s.isEmpty()) {
            e.put("id_fornecedor", "Escolha o fornecedor.");
        } else if (!qualified(s)) {
            e.put("id_fornecedor", "Só fornecedores habilitados, com vistoria válida, recebem pedidos.");
        }
        List<Map<String, Object>> items = list(p.get("itens"));
        if (items.isEmpty()) {
            e.put("itens", "Inclua pelo menos um material.");
        }
        List<Object[]> clean = new ArrayList<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (Map<String, Object> it : items) {
            Long mid = Finance.lng(it.get("id_material"));
            BigDecimal q = Finance.dec(it.get("quantidade"));
            BigDecimal price = Finance.dec(it.get("preco_unitario"));
            Map<String, Object> m = mid == null ? null : Sql.one("SELECT id_material, ativo FROM materiais WHERE id_material = ?", mid);
            if (m == null || m.isEmpty()) {
                e.put("itens", "Material não encontrado.");
            } else if (!seen.add(mid)) {
                e.put("itens", "Cada material aparece uma vez no pedido.");
            } else if (q == null || q.signum() <= 0 || q.compareTo(BigDecimal.valueOf(1_000_000)) > 0) {
                e.put("itens", "Quantidade de cada item entre 0 e 1.000.000.");
            } else if (price == null || price.signum() < 0 || price.compareTo(BigDecimal.valueOf(1_000_000)) > 0) {
                e.put("itens", "Preço unitário inválido.");
            } else {
                clean.add(new Object[] {mid, q, price});
            }
        }
        String notes = str(p.get("observacoes"));
        if (notes.length() > 1000) {
            e.put("observacoes", "Observações com até 1000 caracteres.");
        }
        List<Long> requestIds = new ArrayList<>();
        for (Object r : p.get("solicitacoes") instanceof List<?> l ? l : List.of()) {
            Long rid = Finance.lng(r);
            if (rid != null) {
                requestIds.add(rid);
            }
        }
        if (!e.isEmpty()) {
            return Finance.Result.invalid(e);
        }
        boolean send = Finance.bool(p.get("enviar"), false);
        BigDecimal total = clean.stream().map(c -> ((BigDecimal) c[1]).multiply((BigDecimal) c[2])).reduce(BigDecimal.ZERO, BigDecimal::add);
        try (Connection conn = ConnectionFactory.getConnection()) {
            conn.setAutoCommit(false);
            try {
                long id = Sql.insert(conn, "INSERT INTO pedidos_compra (id_fornecedor, status, valor_total, taxa_pct, prazo_entrega_dias, observacoes, criado_por, enviado_em) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)", supplierId, send ? "enviado" : "rascunho", money(total), s.get("taxa_plataforma_pct"),
                        s.get("prazo_entrega_dias"), notes.isEmpty() ? null : notes, userId, send ? java.time.LocalDateTime.now() : null);
                for (Object[] c : clean) {
                    Sql.execute(conn, "INSERT INTO pedido_itens (id_pedido, id_material, quantidade, preco_unitario) VALUES (?, ?, ?, ?)", id, c[0], c[1], c[2]);
                }
                for (Long rid : requestIds) {
                    Sql.execute(conn, "UPDATE solicitacoes_materiais SET status = 'em_compra', id_pedido = ?, respondido_por = COALESCE(respondido_por, ?), "
                            + "respondido_em = COALESCE(respondido_em, NOW()) WHERE id_solicitacao = ? AND status IN ('aberta', 'aprovada')", id, userId, rid);
                }
                if (send) {
                    Sql.execute(conn, "INSERT INTO pedido_mensagens (id_pedido, autor, texto) VALUES (?, 'sistema', 'Pedido enviado ao fornecedor.')", id);
                }
                AuditLog.record(conn, userId, "compras.pedido.criado", "pedidos_compra", id, null, "fornecedor=" + supplierId + " total=" + money(total), null);
                conn.commit();
                return Finance.Result.done(id);
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Falha ao criar o pedido", ex);
        }
    }

    private Map<String, Object> lockOrder(Connection conn, long id) throws SQLException {
        return Sql.one(conn, "SELECT o.*, f.status AS fornecedor_status, f.habilitado_ate, f.prazo_pagamento_dias, COALESCE(f.nome_fantasia, f.razao_social) AS fornecedor "
                + "FROM pedidos_compra o JOIN fornecedores f ON f.id_fornecedor = o.id_fornecedor WHERE o.id_pedido = ? FOR UPDATE", id);
    }

    private interface Step {
        Finance.Result run(Connection conn, Map<String, Object> o) throws SQLException;
    }

    /** Runs a state change of an order inside a transaction with the order row locked. */
    private Finance.Result withOrder(long id, Long supplierId, Step step) {
        try (Connection conn = ConnectionFactory.getConnection()) {
            conn.setAutoCommit(false);
            try {
                Map<String, Object> o = lockOrder(conn, id);
                if (o == null || o.isEmpty() || (supplierId != null && (((Number) o.get("id_fornecedor")).longValue() != supplierId || "rascunho".equals(o.get("status"))))) {
                    conn.rollback();
                    return Finance.Result.fail("Pedido não encontrado.");
                }
                Finance.Result r = step.run(conn, o);
                if (r.ok()) {
                    conn.commit();
                } else {
                    conn.rollback();
                }
                return r;
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Falha ao atualizar o pedido " + id, ex);
        }
    }

    private static void system(Connection conn, long id, String text) throws SQLException {
        Sql.execute(conn, "INSERT INTO pedido_mensagens (id_pedido, autor, texto) VALUES (?, 'sistema', ?)", id, text);
    }

    /** Fee owed by the supplier on the accepted value. */
    private static void accept(Connection conn, long id, Map<String, Object> o) throws SQLException {
        BigDecimal total = new BigDecimal(Sql.one(conn, "SELECT COALESCE(SUM(quantidade * preco_unitario), 0) AS v FROM pedido_itens WHERE id_pedido = ?", id).get("v").toString());
        BigDecimal fee = money(total.multiply(new BigDecimal(o.get("taxa_pct").toString())).divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP));
        int lead = ((Number) o.get("prazo_entrega_dias")).intValue();
        Sql.execute(conn, "UPDATE pedidos_compra SET status = 'aceito', valor_total = ?, valor_taxa = ?, aceito_em = NOW(), entrega_prevista = ? WHERE id_pedido = ?",
                money(total), fee, Patient.today().plusDays(lead), id);
    }

    public Finance.Result send(long id, Integer userId) {
        return withOrder(id, null, (conn, o) -> {
            if (!"rascunho".equals(o.get("status"))) {
                return Finance.Result.fail("Só rascunhos podem ser enviados.");
            }
            Map<String, Object> st = new java.util.HashMap<>();
            st.put("status", o.get("fornecedor_status"));
            st.put("habilitado_ate", o.get("habilitado_ate"));
            if (!qualified(st)) {
                return Finance.Result.fail("O fornecedor não está habilitado: refaça a vistoria antes de enviar.");
            }
            Sql.execute(conn, "UPDATE pedidos_compra SET status = 'enviado', enviado_em = NOW() WHERE id_pedido = ?", id);
            system(conn, id, "Pedido enviado ao fornecedor.");
            AuditLog.record(conn, userId, "compras.pedido.enviado", "pedidos_compra", id, null, null, null);
            return Finance.Result.done(id);
        });
    }

    /** The clinic accepts the supplier's counter-offer: the proposed prices become the order prices. */
    public Finance.Result acceptProposal(long id, Integer userId) {
        return withOrder(id, null, (conn, o) -> {
            if (!"em_negociacao".equals(o.get("status"))) {
                return Finance.Result.fail("Não há contraproposta em aberto neste pedido.");
            }
            Sql.execute(conn, "UPDATE pedido_itens SET preco_unitario = COALESCE(preco_proposto, preco_unitario), preco_proposto = NULL WHERE id_pedido = ?", id);
            accept(conn, id, o);
            system(conn, id, "A clínica aceitou a contraproposta. Pedido fechado.");
            AuditLog.record(conn, userId, "compras.pedido.proposta_aceita", "pedidos_compra", id, null, null, null);
            return Finance.Result.done(id);
        });
    }

    public Finance.Result cancel(long id, String reason, Integer userId) {
        String r = reason == null ? "" : reason.trim();
        if (r.length() < 5 || r.length() > 255) {
            return Finance.Result.invalid(Map.of("motivo", "Explique o cancelamento (5 a 255 caracteres)."));
        }
        return withOrder(id, null, (conn, o) -> {
            if (List.of("recebido", "cancelado", "recusado").contains(String.valueOf(o.get("status")))) {
                return Finance.Result.fail("Este pedido já foi encerrado.");
            }
            Sql.execute(conn, "UPDATE pedidos_compra SET status = 'cancelado', motivo = ? WHERE id_pedido = ?", r, id);
            Sql.execute(conn, "UPDATE solicitacoes_materiais SET status = 'aprovada', id_pedido = NULL WHERE id_pedido = ? AND status = 'em_compra'", id);
            system(conn, id, "Pedido cancelado pela clínica: " + r);
            AuditLog.record(conn, userId, "compras.pedido.cancelado", "pedidos_compra", id, null, r, null);
            return Finance.Result.done(id);
        });
    }

    /**
     * Goods arrived: each item enters the stock at the order price (weighted average cost), one
     * payable is created for the order and the linked requests are marked as served.
     */
    public Finance.Result receive(long id, Map<String, Object> p, Integer userId) {
        String invoice = str(p.get("documento"));
        if (invoice.length() > 60) {
            return Finance.Result.invalid(Map.of("documento", "Nota fiscal com até 60 caracteres."));
        }
        return withOrder(id, null, (conn, o) -> {
            if (!"aceito".equals(o.get("status"))) {
                return Finance.Result.fail("Só pedidos aceitos pelo fornecedor podem ser recebidos.");
            }
            String supplier = String.valueOf(o.get("fornecedor"));
            String sup = supplier.length() > 120 ? supplier.substring(0, 120) : supplier;
            for (Map<String, Object> it : Sql.list(conn, "SELECT id_material, quantidade, preco_unitario FROM pedido_itens WHERE id_pedido = ?", id)) {
                Stock.receive(conn, ((Number) it.get("id_material")).longValue(), new BigDecimal(it.get("quantidade").toString()),
                        new BigDecimal(it.get("preco_unitario").toString()), true, sup, invoice, "Pedido de compra #" + id, userId);
            }
            BigDecimal total = new BigDecimal(o.get("valor_total").toString());
            int terms = ((Number) o.get("prazo_pagamento_dias")).intValue();
            String desc = "Pedido de compra #" + id + " · " + supplier + (invoice.isEmpty() ? "" : " · NF " + invoice);
            long entry = Sql.insert(conn, "INSERT INTO lancamentos (tipo, categoria, descricao, valor, vencimento, origem, id_origem, parte, competencia, criado_por) "
                    + "VALUES ('pagar', 'material', ?, ?, ?, 'pedido', ?, 'unico', ?, ?)", desc.length() > 200 ? desc.substring(0, 200) : desc, total,
                    Patient.today().plusDays(terms), id, java.time.YearMonth.from(Patient.today()).toString(), userId);
            Sql.execute(conn, "UPDATE pedidos_compra SET status = 'recebido', recebido_em = NOW(), id_lancamento = ? WHERE id_pedido = ?", entry, id);
            Sql.execute(conn, "UPDATE solicitacoes_materiais SET status = 'atendida' WHERE id_pedido = ? AND status = 'em_compra'", id);
            system(conn, id, "Mercadoria recebida pela clínica" + (invoice.isEmpty() ? "" : " (NF " + invoice + ")") + ". Estoque atualizado.");
            AuditLog.record(conn, userId, "compras.pedido.recebido", "pedidos_compra", id, null, "lancamento=" + entry, null);
            return Finance.Result.done(id);
        });
    }

    /** Chat of an order; {@code supplierId} null = the clinic writes. */
    public Finance.Result message(long id, Long supplierId, String text, Integer userId) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty() || t.length() > 2000) {
            return Finance.Result.invalid(Map.of("texto", "Mensagem com 1 a 2000 caracteres."));
        }
        return withOrder(id, supplierId, (conn, o) -> {
            if (List.of("rascunho").contains(String.valueOf(o.get("status")))) {
                return Finance.Result.fail("Envie o pedido antes de conversar com o fornecedor.");
            }
            long mid = Sql.insert(conn, "INSERT INTO pedido_mensagens (id_pedido, autor, id_usuario, texto) VALUES (?, ?, ?, ?)", id,
                    supplierId == null ? "clinica" : "fornecedor", userId, t);
            return Finance.Result.done(mid);
        });
    }

    // ---- supplier portal -----------------------------------------------------------------

    /** Supplier of a portal user, or null. */
    public static Long supplierOf(int userId) {
        Map<String, Object> r = Sql.one("SELECT id_fornecedor FROM fornecedores WHERE id_usuario = ?", userId);
        return r == null || r.isEmpty() ? null : ((Number) r.get("id_fornecedor")).longValue();
    }

    public Map<String, Object> portalSummary(long supplierId) {
        Map<String, Object> s = Sql.one("SELECT " + SUPPLIER_COLUMNS + " FROM fornecedores f WHERE f.id_fornecedor = ?", supplierId);
        s.put("apto", qualified(s));
        s.put("ultima_vistoria", Sql.one("SELECT realizada_em, resultado, nota, observacoes, valida_ate FROM fornecedor_vistorias WHERE id_fornecedor = ? "
                + "ORDER BY realizada_em DESC, id_vistoria DESC LIMIT 1", supplierId));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("fornecedor", s);
        out.putAll(orders(Map.of("status", "abertos"), Page.of(1, 5), supplierId));
        return out;
    }

    private Finance.Result requireActive(long supplierId) {
        Map<String, Object> s = Sql.one("SELECT status, habilitado_ate FROM fornecedores WHERE id_fornecedor = ?", supplierId);
        return qualified(s) ? null : Finance.Result.fail("Seu cadastro não está habilitado no momento. Fale com o financeiro da clínica.");
    }

    public Finance.Result supplierAccept(long supplierId, long id, Integer userId) {
        Finance.Result blocked = requireActive(supplierId);
        if (blocked != null) {
            return blocked;
        }
        return withOrder(id, supplierId, (conn, o) -> {
            if (!List.of("enviado", "em_negociacao").contains(String.valueOf(o.get("status")))) {
                return Finance.Result.fail("Este pedido não aguarda a sua resposta.");
            }
            // Accepting means accepting the clinic's current prices: any open counter-offer is dropped.
            Sql.execute(conn, "UPDATE pedido_itens SET preco_proposto = NULL WHERE id_pedido = ?", id);
            accept(conn, id, o);
            system(conn, id, "O fornecedor aceitou o pedido. Taxa da plataforma registrada.");
            AuditLog.record(conn, userId, "compras.pedido.aceito", "pedidos_compra", id, null, null, null);
            return Finance.Result.done(id);
        });
    }

    public Finance.Result supplierRefuse(long supplierId, long id, String reason, Integer userId) {
        String r = reason == null ? "" : reason.trim();
        if (r.length() < 5 || r.length() > 255) {
            return Finance.Result.invalid(Map.of("motivo", "Explique a recusa (5 a 255 caracteres)."));
        }
        return withOrder(id, supplierId, (conn, o) -> {
            if (!List.of("enviado", "em_negociacao").contains(String.valueOf(o.get("status")))) {
                return Finance.Result.fail("Este pedido não aguarda a sua resposta.");
            }
            Sql.execute(conn, "UPDATE pedidos_compra SET status = 'recusado', motivo = ? WHERE id_pedido = ?", r, id);
            Sql.execute(conn, "UPDATE solicitacoes_materiais SET status = 'aprovada', id_pedido = NULL WHERE id_pedido = ? AND status = 'em_compra'", id);
            system(conn, id, "O fornecedor recusou o pedido: " + r);
            AuditLog.record(conn, userId, "compras.pedido.recusado", "pedidos_compra", id, null, r, null);
            return Finance.Result.done(id);
        });
    }

    /** Counter-offer: new unit prices for some items (and an optional message and delivery time). */
    public Finance.Result supplierPropose(long supplierId, long id, Map<String, Object> p, Integer userId) {
        Finance.Result blocked = requireActive(supplierId);
        if (blocked != null) {
            return blocked;
        }
        List<Map<String, Object>> items = list(p.get("itens"));
        String text = str(p.get("mensagem"));
        Long lead = p.get("prazo_entrega_dias") == null || str(p.get("prazo_entrega_dias")).isEmpty() ? null : Finance.lng(p.get("prazo_entrega_dias"));
        if (items.isEmpty()) {
            return Finance.Result.invalid(Map.of("itens", "Informe o novo preço de pelo menos um item."));
        }
        if (text.length() > 2000) {
            return Finance.Result.invalid(Map.of("mensagem", "Mensagem com até 2000 caracteres."));
        }
        if (lead != null && (lead < 0 || lead > 180)) {
            return Finance.Result.invalid(Map.of("prazo_entrega_dias", "Prazo de entrega entre 0 e 180 dias."));
        }
        return withOrder(id, supplierId, (conn, o) -> {
            if (!List.of("enviado", "em_negociacao").contains(String.valueOf(o.get("status")))) {
                return Finance.Result.fail("Este pedido não está aberto para negociação.");
            }
            int changed = 0;
            for (Map<String, Object> it : items) {
                Long itemId = Finance.lng(it.get("id_item"));
                BigDecimal price = Finance.dec(it.get("preco_proposto"));
                if (itemId == null || price == null || price.signum() < 0 || price.compareTo(BigDecimal.valueOf(1_000_000)) > 0) {
                    return Finance.Result.invalid(Map.of("itens", "Preço proposto inválido."));
                }
                changed += Sql.execute(conn, "UPDATE pedido_itens SET preco_proposto = IF(? = preco_unitario, NULL, ?) WHERE id_item = ? AND id_pedido = ?",
                        price, price, itemId, id);
            }
            if (changed == 0) {
                return Finance.Result.invalid(Map.of("itens", "Item não encontrado neste pedido."));
            }
            if (lead != null) {
                Sql.execute(conn, "UPDATE pedidos_compra SET prazo_entrega_dias = ? WHERE id_pedido = ?", lead, id);
            }
            Sql.execute(conn, "UPDATE pedidos_compra SET status = 'em_negociacao' WHERE id_pedido = ?", id);
            if (!text.isEmpty()) {
                Sql.execute(conn, "INSERT INTO pedido_mensagens (id_pedido, autor, id_usuario, texto) VALUES (?, 'fornecedor', ?, ?)", id, userId, text);
            }
            system(conn, id, "O fornecedor enviou uma contraproposta" + (lead == null ? "" : " (entrega em " + lead + " dias)") + ".");
            AuditLog.record(conn, userId, "compras.pedido.contraproposta", "pedidos_compra", id, null, null, null);
            return Finance.Result.done(id);
        });
    }

    /** Materials list for the request and order forms (no costs for clinicians). */
    public List<Map<String, Object>> materialOptions(boolean withCost) {
        return Sql.list("SELECT id_material, nome, unidade, categoria, estoque_atual" + (withCost ? ", custo_unitario" : "")
                + " FROM materiais WHERE ativo = 1 ORDER BY nome");
    }
}
