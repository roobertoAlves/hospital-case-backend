package models;

import config.ConnectionFactory;
import dao.MaterialDAO;
import database.Sql;
import domain.Material;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import utils.Page;

/**
 * Material stock: balance, purchases (entries), inventory counts and usage, plus the replenishment
 * forecast of each item ({@link StockForecast}). The balance only changes here, inside a transaction
 * that also writes the movement, so the history always explains the balance.
 */
public class Stock {

    /** Order used by "most urgent first". */
    private static final List<String> URGENCY = List.of("sem_estoque", "critico", "repor", "atencao", "ok", "sem_consumo", "inativo");
    /** Situations that need a purchase now or soon. */
    public static final List<String> TO_BUY = List.of("sem_estoque", "critico", "repor", "atencao");

    static String str(Object v) {
        return v == null ? "" : v.toString().trim();
    }

    // ---- reading -------------------------------------------------------------------------

    /** Daily usage of every material in the last 90 days: id -> array (oldest first, last = today). */
    Map<Long, double[]> dailyUsage(LocalDate today) {
        int days = StockForecast.HISTORY_DAYS;
        Map<Long, double[]> out = new HashMap<>();
        for (Map<String, Object> r : Sql.list("SELECT id_material, DATEDIFF(?, DATE(registrado_em)) AS ago, SUM(quantidade) AS q FROM consumo_materiais "
                + "WHERE registrado_em >= ? AND registrado_em < ? GROUP BY id_material, ago",
                today, today.minusDays(days - 1L).atStartOfDay(), today.plusDays(1).atStartOfDay())) {
            int ago = ((Number) r.get("ago")).intValue();
            if (ago < 0 || ago >= days) {
                continue;
            }
            double[] arr = out.computeIfAbsent(((Number) r.get("id_material")).longValue(), k -> new double[days]);
            arr[days - 1 - ago] += ((Number) r.get("q")).doubleValue();
        }
        return out;
    }

    Map<String, Object> row(Material m, double[] daily, LocalDate today) {
        Map<String, Object> row = m.toMap();
        if (!m.isActive()) {
            row.put("situacao", "inativo");
            row.put("explicacao", "Item inativo: não entra na previsão nem nas compras sugeridas.");
            return row;
        }
        StockForecast.Result f = StockForecast.compute(daily, m.getStock().doubleValue(), m.getMinStock().doubleValue(),
                m.getLeadTimeDays(), m.getTargetCoverageDays(), m.getUnitCost(), m.getUnit(), today);
        row.putAll(f.toMap());
        return row;
    }

    /**
     * Stock screen: the summary is always over every item; the list is filtered, sorted and paged.
     * Filters: {@code q} (name), {@code categoria}, {@code situacao} (one code or {@code comprar} for all
     * that need a purchase), {@code ordem} (urgencia, nome, custo_mes, valor_estoque, cobertura).
     */
    public Map<String, Object> overview(String competence, Map<String, String> filters, Page page) {
        YearMonth ym = YearMonth.parse(Finance.month(competence));
        LocalDate today = Patient.today();
        Map<Long, double[]> daily = dailyUsage(today);
        List<Map<String, Object>> all = new ArrayList<>();
        for (Material m : new MaterialDAO().withUsage(ym.atDay(1), ym.plusMonths(1).atDay(1))) {
            all.add(row(m, daily.get(m.getId()), today));
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        Map<String, Integer> byStatus = new LinkedHashMap<>();
        URGENCY.forEach(s -> byStatus.put(s, 0));
        BigDecimal stockValue = BigDecimal.ZERO;
        BigDecimal toBuy = BigDecimal.ZERO;
        BigDecimal cost30 = BigDecimal.ZERO;
        BigDecimal monthCost = BigDecimal.ZERO;
        int toBuyItems = 0;
        for (Map<String, Object> r : all) {
            String s = str(r.get("situacao"));
            byStatus.merge(s, 1, Integer::sum);
            monthCost = monthCost.add(Finance.money(r.get("custo_usado")));
            if ("inativo".equals(s)) {
                continue;
            }
            stockValue = stockValue.add(Finance.money(r.get("valor_estoque")));
            cost30 = cost30.add(Finance.money(r.get("custo_previsto_30d")));
            if (TO_BUY.contains(s)) {
                toBuyItems++;
                toBuy = toBuy.add(Finance.money(r.get("custo_compra_sugerida")));
            }
        }
        summary.put("valor_estoque", stockValue);
        summary.put("custo_mes", monthCost);
        summary.put("custo_previsto_30d", cost30);
        summary.put("compras_sugeridas_itens", toBuyItems);
        summary.put("compras_sugeridas_valor", toBuy);
        summary.put("por_situacao", byStatus);
        summary.put("itens_ativos", all.stream().filter(r -> !"inativo".equals(r.get("situacao"))).count());

        String q = str(filters.get("q")).toLowerCase();
        String category = str(filters.get("categoria"));
        String status = str(filters.get("situacao"));
        List<Map<String, Object>> filtered = all.stream()
                .filter(r -> q.isEmpty() || str(r.get("nome")).toLowerCase().contains(q))
                .filter(r -> category.isEmpty() || category.equals(r.get("categoria")))
                .filter(r -> status.isEmpty() || ("comprar".equals(status) ? TO_BUY.contains(str(r.get("situacao"))) : status.equals(r.get("situacao"))))
                .sorted(order(str(filters.get("ordem"))))
                .toList();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("competencia", ym.toString());
        out.put("hoje", today);
        out.put("resumo", summary);
        out.put("categorias", all.stream().map(r -> str(r.get("categoria"))).distinct().sorted().toList());
        out.put("lista", page.reply(page.slice(filtered), filtered.size()));
        out.put("serie_semanal", weeklyCost(today, all));
        out.put("por_profissional", Sql.list("SELECT p.id_profissional, p.nome, p.tipo, COUNT(DISTINCT c.id_consulta) AS atendimentos, "
                + "SUM(c.quantidade * c.custo_unitario) AS custo FROM consumo_materiais c JOIN profissionais p ON p.id_profissional = c.id_profissional "
                + "WHERE c.registrado_em >= ? AND c.registrado_em < ? GROUP BY p.id_profissional, p.nome, p.tipo ORDER BY custo DESC LIMIT 10",
                ym.atDay(1).atStartOfDay(), ym.plusMonths(1).atDay(1).atStartOfDay()));
        out.put("por_setor", Sql.list("SELECT setor, SUM(quantidade * custo_unitario) AS custo FROM consumo_materiais WHERE registrado_em >= ? AND registrado_em < ? "
                + "GROUP BY setor ORDER BY custo DESC", ym.atDay(1).atStartOfDay(), ym.plusMonths(1).atDay(1).atStartOfDay()));
        return out;
    }

    private static Comparator<Map<String, Object>> order(String key) {
        Comparator<Map<String, Object>> byName = Comparator.comparing(r -> str(r.get("nome")).toLowerCase());
        return switch (key) {
            case "nome" -> byName;
            case "custo_mes" -> Comparator.<Map<String, Object>, BigDecimal>comparing(r -> Finance.money(r.get("custo_usado"))).reversed().thenComparing(byName);
            case "valor_estoque" -> Comparator.<Map<String, Object>, BigDecimal>comparing(r -> Finance.money(r.get("valor_estoque"))).reversed().thenComparing(byName);
            case "cobertura" -> Comparator.<Map<String, Object>>comparingDouble(r -> coverage(r)).thenComparing(byName);
            default -> Comparator.<Map<String, Object>>comparingInt(r -> URGENCY.indexOf(str(r.get("situacao"))))
                    .thenComparingDouble(Stock::coverage).thenComparing(byName);
        };
    }

    private static double coverage(Map<String, Object> r) {
        Object c = r.get("dias_cobertura");
        return c instanceof Number n ? n.doubleValue() : Double.MAX_VALUE;
    }

    /** Material cost per week (Monday to Sunday) for the last 12 weeks, plus 4 projected weeks. */
    List<Map<String, Object>> weeklyCost(LocalDate today, List<Map<String, Object>> rows) {
        LocalDate thisMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate from = thisMonday.minusWeeks(11);
        Map<LocalDate, Map<String, Object>> weeks = new LinkedHashMap<>();
        for (int i = 0; i < 12; i++) {
            LocalDate w = from.plusWeeks(i);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("semana", w);
            m.put("custo", BigDecimal.ZERO.setScale(2));
            m.put("previsto", false);
            weeks.put(w, m);
        }
        for (Map<String, Object> r : Sql.list("SELECT DATE(registrado_em) AS dia, SUM(quantidade * custo_unitario) AS custo FROM consumo_materiais "
                + "WHERE registrado_em >= ? AND registrado_em < ? GROUP BY DATE(registrado_em)", from.atStartOfDay(), today.plusDays(1).atStartOfDay())) {
            LocalDate day = Finance.date(r.get("dia"));
            Map<String, Object> w = day == null ? null : weeks.get(day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)));
            if (w != null) {
                w.put("custo", Finance.money(w.get("custo")).add(Finance.money(r.get("custo"))));
            }
        }
        BigDecimal perWeek = rows.stream().filter(r -> !"inativo".equals(r.get("situacao")))
                .map(r -> Finance.money(r.get("custo_previsto_30d"))).reduce(BigDecimal.ZERO, BigDecimal::add)
                .multiply(BigDecimal.valueOf(7)).divide(BigDecimal.valueOf(30), 2, RoundingMode.HALF_UP);
        List<Map<String, Object>> out = new ArrayList<>(weeks.values());
        for (int i = 1; i <= 4; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("semana", thisMonday.plusWeeks(i));
            m.put("custo", perWeek);
            m.put("previsto", true);
            out.add(m);
        }
        return out;
    }

    /** One material: forecast, usage per day (90), per week (13) and per month (6), balance projection and movements. */
    public Optional<Map<String, Object>> detail(long id, Page movementsPage) {
        Optional<Material> found = new MaterialDAO().findById(id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        LocalDate today = Patient.today();
        double[] daily = dailyUsage(today).getOrDefault(id, new double[StockForecast.HISTORY_DAYS]);
        Map<String, Object> out = row(found.get(), daily, today);

        List<Map<String, Object>> days = new ArrayList<>();
        for (int i = 0; i < daily.length; i++) {
            days.add(Map.of("data", today.minusDays(daily.length - 1L - i), "qtd", daily[i]));
        }
        out.put("serie_diaria", days);

        List<Map<String, Object>> weeks = new ArrayList<>();
        LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        for (int w = 12; w >= 0; w--) {
            LocalDate start = monday.minusWeeks(w);
            double q = 0;
            for (int i = 0; i < 7; i++) {
                long ago = today.toEpochDay() - start.plusDays(i).toEpochDay();
                if (ago >= 0 && ago < daily.length) {
                    q += daily[daily.length - 1 - (int) ago];
                }
            }
            weeks.add(Map.of("semana", start, "qtd", q, "parcial", w == 0));
        }
        out.put("serie_semanal", weeks);

        out.put("serie_mensal", Sql.list("SELECT DATE_FORMAT(registrado_em, '%Y-%m') AS mes, SUM(quantidade) AS qtd, SUM(quantidade * custo_unitario) AS custo, "
                + "ROUND(SUM(quantidade * custo_unitario) / SUM(quantidade), 2) AS custo_medio FROM consumo_materiais WHERE id_material = ? AND registrado_em >= ? "
                + "GROUP BY 1 ORDER BY 1", id, YearMonth.from(today).minusMonths(5).atDay(1).atStartOfDay()));

        double demand = out.get("demanda_diaria") instanceof Number n ? n.doubleValue() : 0;
        double balance = found.get().getStock().doubleValue();
        List<Map<String, Object>> projection = new ArrayList<>();
        for (int k = 0; k <= 30; k++) {
            projection.add(Map.of("data", today.plusDays(k), "saldo", Math.max(0, Math.round((balance - demand * k) * 10) / 10.0)));
        }
        out.put("projecao_saldo", projection);
        out.put("movimentos", movements(id, movementsPage));
        return Optional.of(out);
    }

    public Map<String, Object> movements(long id, Page page) {
        long total = Sql.number("SELECT COUNT(*) FROM estoque_movimentos WHERE id_material = ?", id);
        Page p = page.clamp(total);
        List<Map<String, Object>> items = Sql.list("SELECT e.id_movimento, e.tipo, e.quantidade, e.saldo_apos, e.custo_unitario, e.fornecedor, e.documento, e.motivo, "
                + "e.registrado_em, e.id_lancamento, e.setor, u.nome AS usuario FROM (SELECT m.*, c.setor FROM estoque_movimentos m "
                + "LEFT JOIN consumo_materiais c ON c.id_consumo = m.id_consumo WHERE m.id_material = ?) e "
                + "LEFT JOIN usuarios u ON u.id_usuario = e.registrado_por ORDER BY e.registrado_em DESC, e.id_movimento DESC LIMIT ? OFFSET ?",
                id, p.size(), p.offset());
        return p.reply(items, total);
    }

    // ---- writing -------------------------------------------------------------------------

    /**
     * Purchase received. The unit cost becomes the weighted average of what was on the shelf and what
     * arrived (the usual stock costing). Optionally creates the payable to the supplier.
     */
    public Finance.Result entry(long id, Map<String, Object> p, Integer userId) {
        Optional<Material> found = new MaterialDAO().findById(id);
        if (found.isEmpty()) {
            return Finance.Result.fail("Material não encontrado.");
        }
        Material m = found.get();
        BigDecimal qty = Finance.dec(p.get("quantidade"));
        boolean costGiven = !str(p.get("custo_unitario")).isEmpty();
        BigDecimal unitCost = costGiven ? Finance.dec(p.get("custo_unitario")) : m.getUnitCost();
        String supplier = str(p.get("fornecedor"));
        String document = str(p.get("documento"));
        boolean payable = Finance.bool(p.get("gerar_conta"), true);
        LocalDate due = str(p.get("vencimento")).isEmpty() ? Patient.today().plusDays(30) : Finance.date(p.get("vencimento"));
        Map<String, String> e = new LinkedHashMap<>();
        if (!m.isActive()) {
            e.put("id_material", "Material inativo: reative antes de lançar entrada.");
        }
        if (qty == null || qty.signum() <= 0 || qty.compareTo(BigDecimal.valueOf(1_000_000)) > 0) {
            e.put("quantidade", "Quantidade entre 0 e 1.000.000.");
        }
        if (unitCost == null || unitCost.signum() < 0 || unitCost.compareTo(BigDecimal.valueOf(1_000_000)) > 0) {
            e.put("custo_unitario", "Custo unitário inválido.");
        }
        if (supplier.length() > 120) {
            e.put("fornecedor", "Fornecedor com até 120 caracteres.");
        }
        if (document.length() > 60) {
            e.put("documento", "Documento com até 60 caracteres.");
        }
        if (payable && (due == null || due.isBefore(Patient.today().minusDays(60)))) {
            e.put("vencimento", "Informe um vencimento válido.");
        }
        if (payable && unitCost != null && qty != null && unitCost.multiply(qty).signum() <= 0) {
            e.put("custo_unitario", "Para gerar a conta a pagar, informe o custo da compra.");
        }
        if (!e.isEmpty()) {
            return Finance.Result.invalid(e);
        }
        try (Connection conn = ConnectionFactory.getConnection()) {
            conn.setAutoCommit(false);
            try {
                long movement = receive(conn, id, qty, unitCost, costGiven, supplier, document, "Compra recebida", userId);
                Long entryId = null;
                if (payable) {
                    BigDecimal total = qty.multiply(unitCost).setScale(2, RoundingMode.HALF_UP);
                    String desc = "Compra · " + m.getName() + " · " + qty.stripTrailingZeros().toPlainString() + " " + m.getUnit()
                            + (supplier.isEmpty() ? "" : " · " + supplier) + (document.isEmpty() ? "" : " · NF " + document);
                    entryId = Sql.insert(conn, "INSERT INTO lancamentos (tipo, categoria, descricao, valor, vencimento, origem, id_origem, parte, competencia, criado_por) "
                            + "VALUES ('pagar', 'material', ?, ?, ?, 'estoque', ?, 'unico', ?, ?)", desc.length() > 200 ? desc.substring(0, 200) : desc, total, due,
                            movement, YearMonth.from(Patient.today()).toString(), userId);
                    Sql.execute(conn, "UPDATE estoque_movimentos SET id_lancamento = ? WHERE id_movimento = ?", entryId, movement);
                }
                AuditLog.record(conn, userId, "financeiro.estoque.entrada", "estoque_movimentos", movement, null,
                        m.getName() + " +" + qty + " a " + unitCost + (entryId == null ? "" : " lancamento=" + entryId), null);
                conn.commit();
                return Finance.Result.done(movement);
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Falha ao registrar a entrada", ex);
        }
    }

    /**
     * Adds stock inside the caller's transaction: locks the material, updates the balance and the
     * weighted average cost (when the cost is known) and writes the 'entrada' movement.
     */
    static long receive(Connection conn, long id, BigDecimal qty, BigDecimal unitCost, boolean costGiven, String supplier, String document,
            String reason, Integer userId) throws SQLException {
        Map<String, Object> cur = Sql.one(conn, "SELECT estoque_atual, custo_unitario FROM materiais WHERE id_material = ? FOR UPDATE", id);
        BigDecimal before = Finance.money(cur.get("estoque_atual"));
        BigDecimal oldCost = Finance.money(cur.get("custo_unitario"));
        BigDecimal after = before.add(qty);
        BigDecimal avgCost = before.signum() <= 0 ? unitCost
                : before.multiply(oldCost).add(qty.multiply(unitCost)).divide(after, 2, RoundingMode.HALF_UP);
        Sql.execute(conn, "UPDATE materiais SET estoque_atual = ?, custo_unitario = ? WHERE id_material = ?", after, costGiven ? avgCost : oldCost, id);
        return Sql.insert(conn, "INSERT INTO estoque_movimentos (id_material, tipo, quantidade, saldo_apos, custo_unitario, fornecedor, documento, "
                + "motivo, registrado_por) VALUES (?, 'entrada', ?, ?, ?, ?, ?, ?, ?)", id, qty, after, unitCost,
                supplier == null || supplier.isEmpty() ? null : supplier, document == null || document.isEmpty() ? null : document, reason, userId);
    }

    /** Inventory count: the counted quantity becomes the balance and the difference is recorded with the reason. */
    public Finance.Result inventory(long id, Map<String, Object> p, Integer userId) {
        Optional<Material> found = new MaterialDAO().findById(id);
        if (found.isEmpty()) {
            return Finance.Result.fail("Material não encontrado.");
        }
        BigDecimal counted = Finance.dec(p.get("quantidade_contada"));
        String reason = str(p.get("motivo"));
        Map<String, String> e = new LinkedHashMap<>();
        if (counted == null || counted.signum() < 0 || counted.compareTo(BigDecimal.valueOf(1_000_000)) > 0) {
            e.put("quantidade_contada", "Informe a quantidade contada (0 ou mais).");
        }
        if (reason.length() < 5 || reason.length() > 255) {
            e.put("motivo", "Explique o ajuste (5 a 255 caracteres): perda, validade, contagem…");
        }
        if (!e.isEmpty()) {
            return Finance.Result.invalid(e);
        }
        try (Connection conn = ConnectionFactory.getConnection()) {
            conn.setAutoCommit(false);
            try {
                Map<String, Object> cur = Sql.one(conn, "SELECT estoque_atual, custo_unitario FROM materiais WHERE id_material = ? FOR UPDATE", id);
                BigDecimal before = Finance.money(cur.get("estoque_atual"));
                BigDecimal diff = counted.subtract(before);
                if (diff.signum() == 0) {
                    conn.rollback();
                    return Finance.Result.done(0);
                }
                Sql.execute(conn, "UPDATE materiais SET estoque_atual = ? WHERE id_material = ?", counted, id);
                long movement = Sql.insert(conn, "INSERT INTO estoque_movimentos (id_material, tipo, quantidade, saldo_apos, custo_unitario, motivo, registrado_por) "
                        + "VALUES (?, 'ajuste', ?, ?, ?, ?, ?)", id, diff, counted, cur.get("custo_unitario"), reason, userId);
                AuditLog.record(conn, userId, "financeiro.estoque.inventario", "estoque_movimentos", movement, null,
                        found.get().getName() + " " + before + " -> " + counted + ": " + reason, null);
                conn.commit();
                return Finance.Result.done(movement);
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Falha ao registrar o inventário", ex);
        }
    }

    /**
     * Usage: lowers the balance in the same transaction that records the usage, and refuses when the
     * shelf does not have it (the balance would stop matching reality).
     */
    public Finance.Result usage(Map<String, Object> p, Integer userId) {
        Long material = Finance.lng(p.get("id_material"));
        BigDecimal qty = Finance.dec(p.get("quantidade"));
        Long professional = Finance.lng(p.get("id_profissional"));
        String sector = str(p.get("setor")).isEmpty() ? "Ambulatório" : str(p.get("setor"));
        Map<String, String> e = new LinkedHashMap<>();
        Optional<Material> m = material == null ? Optional.empty() : new MaterialDAO().findById(material);
        if (m.isEmpty() || !m.get().isActive()) {
            e.put("id_material", "Escolha um material ativo.");
        }
        if (qty == null || qty.signum() <= 0 || qty.compareTo(BigDecimal.valueOf(10000)) > 0) {
            e.put("quantidade", "Quantidade entre 0 e 10.000.");
        }
        if (professional != null && professional > 0 && Sql.number("SELECT COUNT(*) FROM profissionais WHERE id_profissional = ?", professional) == 0) {
            e.put("id_profissional", "Profissional não encontrado.");
        }
        if (sector.length() > 60) {
            e.put("setor", "Setor com até 60 caracteres.");
        }
        if (!e.isEmpty()) {
            return Finance.Result.invalid(e);
        }
        try (Connection conn = ConnectionFactory.getConnection()) {
            conn.setAutoCommit(false);
            try {
                if (Sql.execute(conn, "UPDATE materiais SET estoque_atual = estoque_atual - ? WHERE id_material = ? AND estoque_atual >= ?", qty, material, qty) != 1) {
                    conn.rollback();
                    BigDecimal have = Finance.money(Sql.one("SELECT estoque_atual FROM materiais WHERE id_material = ?", material).get("estoque_atual"));
                    return Finance.Result.invalid(Map.of("quantidade", "Estoque insuficiente: há " + have.stripTrailingZeros().toPlainString() + " "
                            + m.get().getUnit() + ". Registre a entrada da compra ou corrija pelo inventário."));
                }
                BigDecimal after = Finance.money(Sql.one(conn, "SELECT estoque_atual FROM materiais WHERE id_material = ?", material).get("estoque_atual"));
                long usage = Sql.insert(conn, "INSERT INTO consumo_materiais (id_material, quantidade, custo_unitario, id_profissional, setor) VALUES (?, ?, ?, ?, ?)",
                        material, qty, m.get().getUnitCost(), professional != null && professional > 0 ? professional : null, sector);
                Sql.insert(conn, "INSERT INTO estoque_movimentos (id_material, tipo, quantidade, saldo_apos, custo_unitario, id_consumo, motivo, registrado_por) "
                        + "VALUES (?, 'saida', ?, ?, ?, ?, 'Consumo', ?)", material, qty.negate(), after, m.get().getUnitCost(), usage, userId);
                AuditLog.record(conn, userId, "financeiro.material.consumo", "consumo_materiais", usage, null, m.get().getName() + " x" + qty, null);
                conn.commit();
                return Finance.Result.done(usage);
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Falha ao registrar consumo", ex);
        }
    }
}
