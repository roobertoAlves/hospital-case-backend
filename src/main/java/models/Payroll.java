package models;

import dao.PayrollDAO;
import database.Sql;
import domain.PayrollItem;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import utils.Page;

/**
 * Payroll analysis: the month's items (paged and filtered), the cost for the clinic (gross pay plus
 * FGTS and the 13th salary and vacation provisions of CLT staff), the trend of the last 6 months,
 * the comparison with the previous month and the forecast of the next one. Also builds the pay
 * statement of one item (lines and, for doctors, the production behind the share).
 *
 * <p>Charges are planning estimates: FGTS 8% and provisions of 1/12 (13th) plus 1/12 + 1/3 (vacation)
 * over the CLT gross. Employer INSS is left out because it depends on the tax regime.
 */
public class Payroll {

    public static final BigDecimal FGTS = new BigDecimal("0.08");
    /** 13th salary (1/12) plus vacation with the constitutional third (1/12 x 4/3). */
    public static final BigDecimal PROVISIONS = BigDecimal.ONE.divide(BigDecimal.valueOf(12), 10, RoundingMode.HALF_UP)
            .multiply(BigDecimal.ONE.add(new BigDecimal("4").divide(new BigDecimal("3"), 10, RoundingMode.HALF_UP)));
    public static final int TREND_MONTHS = 6;
    private static final int FORECAST_BASE_MONTHS = 3;
    /** A month counts in the forecast base only if it billed at least this share of the best month. */
    private static final BigDecimal MIN_ACTIVITY = new BigDecimal("0.20");

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal dec(Object v) {
        return v == null ? BigDecimal.ZERO : new BigDecimal(v.toString());
    }

    private static BigDecimal pct(BigDecimal part, BigDecimal whole) {
        return whole.signum() == 0 ? null : part.multiply(BigDecimal.valueOf(100)).divide(whole, 1, RoundingMode.HALF_UP);
    }

    static BigDecimal billed(String month) {
        return dec(Sql.one("SELECT COALESCE(SUM(valor), 0) AS v FROM lancamentos WHERE tipo = 'receber' AND status <> 'cancelado' AND competencia = ?", month).get("v"));
    }

    /** Totals of a set of items: gross by contract, charges, cost for the clinic and share of billing. */
    static Map<String, Object> summary(List<PayrollItem> items, BigDecimal billing) {
        BigDecimal cltGross = BigDecimal.ZERO;
        BigDecimal pjGross = BigDecimal.ZERO;
        BigDecimal salaries = BigDecimal.ZERO;
        BigDecimal shares = BigDecimal.ZERO;
        BigDecimal additions = BigDecimal.ZERO;
        BigDecimal deductions = BigDecimal.ZERO;
        BigDecimal net = BigDecimal.ZERO;
        BigDecimal paid = BigDecimal.ZERO;
        int clt = 0;
        int pj = 0;
        int open = 0;
        for (PayrollItem f : items) {
            BigDecimal gross = f.getBaseSalary().add(f.getShare()).add(f.getAdditions());
            if ("clt".equals(f.getContract())) {
                cltGross = cltGross.add(gross);
                clt++;
            } else {
                pjGross = pjGross.add(gross);
                pj++;
            }
            salaries = salaries.add(f.getBaseSalary());
            shares = shares.add(f.getShare());
            additions = additions.add(f.getAdditions());
            deductions = deductions.add(f.getDeductions());
            net = net.add(f.getNet());
            if ("paga".equals(f.getStatus())) {
                paid = paid.add(f.getNet());
            } else {
                open++;
            }
        }
        return totals(cltGross, pjGross, billing, Map.of("qtd", items.size(), "clt_qtd", clt, "pj_qtd", pj, "abertas", open),
                salaries, shares, additions, deductions, net, paid);
    }

    private static Map<String, Object> totals(BigDecimal cltGross, BigDecimal pjGross, BigDecimal billing, Map<String, Object> counts,
            BigDecimal salaries, BigDecimal shares, BigDecimal additions, BigDecimal deductions, BigDecimal net, BigDecimal paid) {
        BigDecimal fgts = money(cltGross.multiply(FGTS));
        BigDecimal provisions = money(cltGross.multiply(PROVISIONS));
        BigDecimal gross = cltGross.add(pjGross);
        BigDecimal cost = gross.add(fgts).add(provisions);
        Map<String, Object> r = new LinkedHashMap<>(counts);
        r.put("salarios", money(salaries));
        r.put("repasses", money(shares));
        r.put("adicionais", money(additions));
        r.put("descontos", money(deductions));
        r.put("bruto", money(gross));
        r.put("bruto_clt", money(cltGross));
        r.put("bruto_pj", money(pjGross));
        r.put("liquido", money(net));
        r.put("pago", money(paid));
        r.put("a_pagar", money(net.subtract(paid)));
        r.put("fgts", fgts);
        r.put("provisoes", provisions);
        r.put("encargos_estimados", fgts.add(provisions));
        r.put("custo_empresa", money(cost));
        r.put("faturamento", money(billing));
        r.put("folha_sobre_faturamento_pct", pct(cost, billing));
        return r;
    }

    // ---- month overview ------------------------------------------------------------------

    public Map<String, Object> overview(String competence, Map<String, String> filters, Page page) {
        String m = Finance.month(competence);
        YearMonth ym = YearMonth.parse(m);
        PayrollDAO dao = new PayrollDAO();
        List<PayrollItem> all = dao.ofCompetence(m);
        BigDecimal billing = billed(m);
        Map<String, Object> summary = summary(all, billing);

        String prev = ym.minusMonths(1).toString();
        List<PayrollItem> before = dao.ofCompetence(prev);
        Map<String, Object> previous = before.isEmpty() ? null : summary(before, billed(prev));
        if (previous != null) {
            summary.put("custo_mes_anterior", previous.get("custo_empresa"));
            summary.put("variacao_custo_pct", pct(dec(summary.get("custo_empresa")).subtract(dec(previous.get("custo_empresa"))), dec(previous.get("custo_empresa"))));
            summary.put("liquido_mes_anterior", previous.get("liquido"));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("competencia", m);
        out.put("total", summary.get("liquido"));
        out.put("abertas", summary.get("abertas"));
        out.put("sem_folha", missing(m));
        out.put("resumo", summary);
        out.put("por_funcao", byRole(all));
        out.put("serie", trend(ym));
        out.put("previsao", forecast(ym.plusMonths(1)));
        out.put("lista", list(all, filters, page));
        return out;
    }

    private static long missing(String m) {
        return Sql.number("SELECT COUNT(*) FROM profissionais p WHERE p.ativo = 1 AND (p.salario_base > 0 OR (p.repasse_pct > 0 "
                + "AND EXISTS (SELECT 1 FROM lancamentos l JOIN consultas c ON c.id_consulta = l.id_origem WHERE l.origem = 'consulta' AND l.tipo = 'receber' "
                + "AND l.status <> 'cancelado' AND c.id_medico = p.id_profissional AND l.competencia = ?))) "
                + "AND NOT EXISTS (SELECT 1 FROM folha_pagamento f WHERE f.id_profissional = p.id_profissional AND f.competencia = ?)", m, m);
    }

    private static List<Map<String, Object>> byRole(List<PayrollItem> items) {
        Map<String, BigDecimal[]> acc = new LinkedHashMap<>();
        for (PayrollItem f : items) {
            BigDecimal[] a = acc.computeIfAbsent(f.getProfessionalType() == null ? "outro" : f.getProfessionalType(), k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
            a[0] = a[0].add(BigDecimal.ONE);
            a[1] = a[1].add(f.getBaseSalary().add(f.getShare()).add(f.getAdditions()));
        }
        List<Map<String, Object>> out = new ArrayList<>();
        acc.forEach((role, a) -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("funcao", role);
            r.put("qtd", a[0].intValue());
            r.put("bruto", money(a[1]));
            out.add(r);
        });
        out.sort(Comparator.comparing((Map<String, Object> r) -> (BigDecimal) r.get("bruto")).reversed());
        return out;
    }

    private static Map<String, Object> list(List<PayrollItem> all, Map<String, String> f, Page page) {
        String q = f.getOrDefault("q", "").toLowerCase(Locale.ROOT);
        String contract = f.getOrDefault("vinculo", "");
        String status = f.getOrDefault("status", "");
        String order = f.getOrDefault("ordem", "");
        List<PayrollItem> rows = new ArrayList<>(all.stream()
                .filter(i -> q.isEmpty() || String.valueOf(i.getProfessionalName()).toLowerCase(Locale.ROOT).contains(q))
                .filter(i -> contract.isEmpty() || contract.equals(i.getContract()))
                .filter(i -> status.isEmpty() || status.equals(i.getStatus()))
                .toList());
        Comparator<PayrollItem> byName = Comparator.comparing(i -> String.valueOf(i.getProfessionalName()), String.CASE_INSENSITIVE_ORDER);
        rows.sort(switch (order) {
            case "liquido" -> Comparator.comparing(PayrollItem::getNet).reversed().thenComparing(byName);
            case "situacao" -> Comparator.comparing((PayrollItem i) -> "paga".equals(i.getStatus())).thenComparing(byName);
            default -> byName;
        });
        return page.reply(page.slice(rows).stream().map(PayrollItem::toMap).toList(), rows.size());
    }

    /** Last months up to {@code last}: gross by contract, charges, cost, net and billing. */
    private static List<Map<String, Object>> trend(YearMonth last) {
        YearMonth first = last.minusMonths(TREND_MONTHS - 1L);
        Map<String, Map<String, Object>> rows = new HashMap<>();
        for (Map<String, Object> r : Sql.list("SELECT competencia, COUNT(*) AS qtd, "
                + "COALESCE(SUM(IF(vinculo = 'clt', salario_base + repasse + adicionais, 0)), 0) AS clt, "
                + "COALESCE(SUM(IF(vinculo = 'pj', salario_base + repasse + adicionais, 0)), 0) AS pj, COALESCE(SUM(liquido), 0) AS liquido "
                + "FROM folha_pagamento WHERE competencia BETWEEN ? AND ? GROUP BY competencia", first.toString(), last.toString())) {
            rows.put(String.valueOf(r.get("competencia")), r);
        }
        Map<String, BigDecimal> billing = new HashMap<>();
        for (Map<String, Object> r : Sql.list("SELECT competencia, SUM(valor) AS v FROM lancamentos WHERE tipo = 'receber' AND status <> 'cancelado' "
                + "AND competencia BETWEEN ? AND ? GROUP BY competencia", first.toString(), last.toString())) {
            billing.put(String.valueOf(r.get("competencia")), dec(r.get("v")));
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (YearMonth ym = first; !ym.isAfter(last); ym = ym.plusMonths(1)) {
            String key = ym.toString();
            Map<String, Object> r = rows.get(key);
            BigDecimal clt = r == null ? BigDecimal.ZERO : dec(r.get("clt"));
            BigDecimal pj = r == null ? BigDecimal.ZERO : dec(r.get("pj"));
            BigDecimal charges = money(clt.multiply(FGTS.add(PROVISIONS)));
            BigDecimal bill = billing.getOrDefault(key, BigDecimal.ZERO);
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("competencia", key);
            p.put("gerada", r != null);
            p.put("qtd", r == null ? 0 : ((Number) r.get("qtd")).intValue());
            p.put("clt", money(clt));
            p.put("pj", money(pj));
            p.put("encargos", charges);
            p.put("custo_empresa", money(clt.add(pj).add(charges)));
            p.put("liquido", r == null ? BigDecimal.ZERO : money(dec(r.get("liquido"))));
            p.put("faturamento", money(bill));
            p.put("folha_sobre_faturamento_pct", r == null ? null : pct(clt.add(pj).add(charges), bill));
            out.add(p);
        }
        return out;
    }

    /**
     * Next month's payroll from today's pay settings: CLT salaries of the active staff plus the
     * average of the last additions, and each PJ doctor's share over their average billing in the
     * last closed months that had any billing.
     */
    Map<String, Object> forecast(YearMonth target) {
        YearMonth lastClosed = YearMonth.from(Patient.today()).minusMonths(1);
        if (lastClosed.isAfter(target.minusMonths(1))) {
            lastClosed = target.minusMonths(1);
        }
        // Months far below the best one (implantation, a closed month) would drag the average down.
        Map<String, BigDecimal> window = new LinkedHashMap<>();
        for (int i = 0; i < FORECAST_BASE_MONTHS; i++) {
            String key = lastClosed.minusMonths(i).toString();
            window.put(key, billed(key));
        }
        BigDecimal best = window.values().stream().max(Comparator.naturalOrder()).orElse(BigDecimal.ZERO);
        BigDecimal floor = best.multiply(MIN_ACTIVITY);
        List<String> base = new ArrayList<>(window.entrySet().stream()
                .filter(e -> e.getValue().signum() > 0 && e.getValue().compareTo(floor) >= 0).map(Map.Entry::getKey).toList());
        BigDecimal months = BigDecimal.valueOf(Math.max(1, base.size()));
        String in = base.isEmpty() ? "''" : String.join(",", base.stream().map(b -> "'" + b + "'").toList());

        BigDecimal cltSalaries = dec(Sql.one("SELECT COALESCE(SUM(salario_base), 0) AS v FROM profissionais WHERE ativo = 1 AND vinculo = 'clt'").get("v"));
        long cltCount = Sql.number("SELECT COUNT(*) FROM profissionais WHERE ativo = 1 AND vinculo = 'clt' AND salario_base > 0");
        BigDecimal cltAdditions = dec(Sql.one("SELECT COALESCE(SUM(adicionais), 0) AS v FROM folha_pagamento WHERE vinculo = 'clt' AND competencia IN (" + in + ")").get("v"))
                .divide(months, 2, RoundingMode.HALF_UP);
        BigDecimal pjFixed = dec(Sql.one("SELECT COALESCE(SUM(salario_base), 0) AS v FROM profissionais WHERE ativo = 1 AND vinculo = 'pj'").get("v"));
        // Months are validated YearMonth strings, so the IN list is safe to inline.
        Map<String, Object> pjRow = Sql.one("SELECT COALESCE(SUM(p.repasse_pct / 100 * x.faturado), 0) AS repasse, COUNT(*) AS medicos FROM profissionais p JOIN ("
                + "SELECT c.id_medico, SUM(l.valor) AS faturado FROM lancamentos l JOIN consultas c ON c.id_consulta = l.id_origem "
                + "WHERE l.origem = 'consulta' AND l.tipo = 'receber' AND l.status <> 'cancelado' AND l.competencia IN (" + in + ") GROUP BY c.id_medico) x "
                + "ON x.id_medico = p.id_profissional WHERE p.ativo = 1 AND p.repasse_pct > 0");
        BigDecimal pjShare = dec(pjRow.get("repasse")).divide(months, 2, RoundingMode.HALF_UP);
        BigDecimal billingAvg = BigDecimal.ZERO;
        for (String b : base) {
            billingAvg = billingAvg.add(billed(b));
        }
        billingAvg = billingAvg.divide(months, 2, RoundingMode.HALF_UP);

        BigDecimal cltGross = cltSalaries.add(cltAdditions);
        BigDecimal pjGross = pjFixed.add(pjShare);
        BigDecimal deductions = money(cltSalaries.multiply(PayrollItem.CLT_DEDUCTION));
        Map<String, Object> r = totals(cltGross, pjGross, billingAvg,
                Map.of("clt_qtd", cltCount, "pj_qtd", ((Number) pjRow.get("medicos")).intValue()),
                cltSalaries.add(pjFixed), pjShare, cltAdditions, deductions, cltGross.add(pjGross).subtract(deductions), BigDecimal.ZERO);
        r.remove("pago");
        r.remove("a_pagar");
        r.put("competencia", target.toString());
        r.put("meses_base", base);
        r.put("vencimento", target.plusMonths(1).atDay(5));
        r.put("explicacao", base.isEmpty()
                ? "Sem faturamento nos últimos meses fechados: a previsão considera só os salários CLT cadastrados."
                : String.format(Locale.forLanguageTag("pt-BR"), "Salários CLT cadastrados hoje (%d pessoa(s)) e média de adicionais, mais o repasse de cada médico PJ "
                        + "sobre a média do que ele faturou em %s (meses fechados com movimento normal). Pagamento previsto até %s.", cltCount,
                        String.join(", ", base.stream().map(b -> b.substring(5) + "/" + b.substring(0, 4)).toList()),
                        target.plusMonths(1).atDay(5).format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))));
        return r;
    }

    // ---- pay statement -------------------------------------------------------------------

    public Optional<Map<String, Object>> statement(long id) {
        Optional<PayrollItem> found = new PayrollDAO().findById(id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        PayrollItem f = found.get();
        Map<String, Object> pro = Sql.one("SELECT repasse_pct FROM profissionais WHERE id_profissional = ?", f.getProfessionalId());
        List<Map<String, Object>> lines = new ArrayList<>();
        boolean clt = "clt".equals(f.getContract());
        if (f.getBaseSalary().signum() > 0) {
            lines.add(line(clt ? "Salário base" : "Valor fixo do contrato", "30 dias", f.getBaseSalary(), null));
        }

        List<Map<String, Object>> production = new ArrayList<>();
        if (f.getShare().signum() > 0) {
            List<Map<String, Object>> days = Sql.list("SELECT DATE(c.data_hora) AS dia, e.nome AS especialidade, COUNT(DISTINCT c.id_consulta) AS consultas, "
                    + "SUM(l.valor) AS faturado FROM lancamentos l JOIN consultas c ON c.id_consulta = l.id_origem JOIN especialidades e ON e.id_especialidade = c.id_especialidade "
                    + "WHERE l.origem = 'consulta' AND l.tipo = 'receber' AND l.status <> 'cancelado' AND c.id_medico = ? AND l.competencia = ? "
                    + "GROUP BY DATE(c.data_hora), e.nome ORDER BY dia, especialidade", f.getProfessionalId(), f.getCompetence());
            BigDecimal billedTotal = days.stream().map(d -> dec(d.get("faturado"))).reduce(BigDecimal.ZERO, BigDecimal::add);
            long visits = days.stream().mapToLong(d -> ((Number) d.get("consultas")).longValue()).sum();
            BigDecimal given = BigDecimal.ZERO;
            for (int i = 0; i < days.size(); i++) {
                Map<String, Object> d = new LinkedHashMap<>(days.get(i));
                // Shares follow the billed value of each day; the last row takes the rounding rest.
                BigDecimal part = i == days.size() - 1 ? f.getShare().subtract(given)
                        : money(f.getShare().multiply(dec(d.get("faturado"))).divide(billedTotal, 10, RoundingMode.HALF_UP));
                given = given.add(part);
                d.put("repasse", part);
                production.add(d);
            }
            String ref = billedTotal.signum() > 0
                    ? String.format(Locale.forLanguageTag("pt-BR"), "%s%% de R$ %,.2f · %d atendimento(s)", dec(pro.get("repasse_pct")).stripTrailingZeros().toPlainString(), billedTotal, visits)
                    : "";
            lines.add(line("Repasse por produção", ref, f.getShare(), null));
        }
        if (f.getAdditions().signum() > 0) {
            lines.add(line("Adicionais (plantões, horas extras)", "", f.getAdditions(), null));
        }
        BigDecimal rest = f.getDeductions();
        if (clt && rest.signum() > 0) {
            BigDecimal inss = money(f.getBaseSalary().multiply(PayrollItem.CLT_DEDUCTION)).min(rest);
            lines.add(line("INSS (desconto simplificado)", "11%", null, inss));
            rest = rest.subtract(inss);
        }
        if (rest.signum() > 0) {
            lines.add(line(clt ? "Outros descontos (faltas, adiantamentos)" : "Descontos e retenções", "", null, rest));
        }

        Map<String, Object> due = Sql.one("SELECT vencimento FROM lancamentos WHERE origem = 'folha' AND id_origem = ?", id);
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> item = f.toMap();
        item.put("repasse_pct", pro == null ? null : pro.get("repasse_pct"));
        out.put("item", item);
        out.put("linhas", lines);
        out.put("producao", production);
        out.put("vencimento", due == null || due.isEmpty() ? YearMonth.parse(f.getCompetence()).plusMonths(1).atDay(5) : due.get("vencimento"));
        out.put("fgts", clt ? money(f.getBaseSalary().add(f.getAdditions()).multiply(FGTS)) : BigDecimal.ZERO);
        out.put("proventos", money(f.getBaseSalary().add(f.getShare()).add(f.getAdditions())));
        return Optional.of(out);
    }

    private static Map<String, Object> line(String description, String reference, BigDecimal earning, BigDecimal deduction) {
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("descricao", description);
        l.put("referencia", reference);
        l.put("provento", earning == null ? BigDecimal.ZERO : money(earning));
        l.put("desconto", deduction == null ? BigDecimal.ZERO : money(deduction));
        return l;
    }
}
