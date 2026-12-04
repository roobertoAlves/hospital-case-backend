package models;

import dao.PayrollDAO;
import database.Sql;
import domain.PayrollItem;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import utils.Page;

/**
 * Cash forecast for the next 30, 60 and 90 days. Each day gets what is already registered (open
 * receivables, discounted by the historical default rate, and open payables) plus what is still
 * to come: revenue of the care not delivered yet, payroll and FGTS, recurring costs and the
 * material purchases the stock forecast asks for. Every estimate is listed in {@code premissas}.
 */
public class CashFlow {

    public static final int HORIZON = 90;
    static final List<String> RECURRING = List.of("aluguel", "servico", "imposto", "fornecedor", "outro");
    private static final DateTimeFormatter BR = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    /** Components in display order: key, label, true = money in. */
    static final List<Object[]> PARTS = List.of(
            new Object[] {"receber", "Contas a receber lançadas", true},
            new Object[] {"receita_estimada", "Receita dos próximos atendimentos", true},
            new Object[] {"pagar_atrasado", "Contas a pagar vencidas", false},
            new Object[] {"pagar", "Contas a pagar lançadas", false},
            new Object[] {"folha", "Folha e repasses (estimada)", false},
            new Object[] {"fgts", "FGTS (estimado)", false},
            new Object[] {"recorrentes", "Custos recorrentes (estimados)", false},
            new Object[] {"compras", "Compras de materiais (previsão do estoque)", false});

    private record Event(LocalDate day, String key, BigDecimal value) {
    }

    private static BigDecimal dec(Object v) {
        return v == null ? BigDecimal.ZERO : new BigDecimal(v.toString());
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    /** Share of receivables due 30 to 180 days ago that is still open, by part (patient, convênio). */
    Map<String, BigDecimal> defaultRates(LocalDate today) {
        Map<String, BigDecimal> rates = new HashMap<>();
        for (Map<String, Object> r : Sql.list("SELECT IF(parte = 'convenio', 'convenio', 'paciente') AS parte, SUM(valor) AS total, SUM(IF(status = 'aberto', valor, 0)) AS aberto "
                + "FROM lancamentos WHERE tipo = 'receber' AND status <> 'cancelado' AND vencimento BETWEEN ? AND ? GROUP BY 1", today.minusDays(180), today.minusDays(30))) {
            BigDecimal total = dec(r.get("total"));
            rates.put(String.valueOf(r.get("parte")), total.signum() == 0 ? BigDecimal.ZERO : dec(r.get("aberto")).divide(total, 4, RoundingMode.HALF_UP));
        }
        rates.putIfAbsent("paciente", BigDecimal.ZERO);
        rates.putIfAbsent("convenio", BigDecimal.ZERO);
        return rates;
    }

    public Map<String, Object> forecast(String openingRaw) {
        LocalDate today = Patient.today();
        LocalDate end = today.plusDays(HORIZON);
        BigDecimal opening = BigDecimal.ZERO;
        boolean informed = false;
        try {
            if (openingRaw != null && !openingRaw.isBlank()) {
                String raw = openingRaw.trim();
                // "10.000,50" (Brazilian) or "10000.50"
                raw = raw.contains(",") ? raw.replace(".", "").replace(",", ".") : raw;
                opening = new BigDecimal(raw).setScale(2, RoundingMode.HALF_UP);
                informed = true;
            }
        } catch (NumberFormatException e) {
            informed = false;
        }
        Map<String, BigDecimal> rates = defaultRates(today);
        List<Event> events = new ArrayList<>();
        List<String> assumptions = new ArrayList<>();
        List<String> alerts = new ArrayList<>();

        // 1. Registered receivables, discounted by the default rate of their part.
        for (Map<String, Object> r : Sql.list("SELECT vencimento, IF(parte = 'convenio', 'convenio', 'paciente') AS parte, SUM(valor) AS v FROM lancamentos "
                + "WHERE tipo = 'receber' AND status = 'aberto' AND vencimento BETWEEN ? AND ? GROUP BY vencimento, 2", today, end)) {
            BigDecimal keep = BigDecimal.ONE.subtract(rates.get(String.valueOf(r.get("parte"))));
            events.add(new Event(LocalDate.parse(r.get("vencimento").toString()), "receber", dec(r.get("v")).multiply(keep)));
        }
        Map<String, Object> overdue = Sql.one("SELECT COUNT(*) AS qtd, COALESCE(SUM(valor), 0) AS total FROM lancamentos WHERE tipo = 'receber' AND status = 'aberto' AND vencimento < ?", today);

        // 2. Registered payables; the overdue ones are due today.
        Map<String, Object> late = Sql.one("SELECT COUNT(*) AS qtd, COALESCE(SUM(valor), 0) AS total FROM lancamentos WHERE tipo = 'pagar' AND status = 'aberto' AND vencimento < ?", today);
        if (dec(late.get("total")).signum() > 0) {
            events.add(new Event(today, "pagar_atrasado", dec(late.get("total"))));
            alerts.add(String.format("%s conta(s) a pagar vencida(s), R$ %s: entram como saída de hoje.", late.get("qtd"), brl(dec(late.get("total")))));
        }
        for (Map<String, Object> r : Sql.list("SELECT vencimento, SUM(valor) AS v FROM lancamentos WHERE tipo = 'pagar' AND status = 'aberto' AND vencimento BETWEEN ? AND ? "
                + "GROUP BY vencimento", today, end)) {
            events.add(new Event(LocalDate.parse(r.get("vencimento").toString()), "pagar", dec(r.get("v"))));
        }

        // 3. Base months: last closed months with normal activity (same rule as the payroll forecast).
        List<String> base = baseMonths(today);
        BigDecimal months = BigDecimal.valueOf(Math.max(1, base.size()));
        String in = base.isEmpty() ? "''" : String.join(",", base.stream().map(b -> "'" + b + "'").toList());

        // 4. Revenue of future care: average monthly billing per part, patient part on the day, convênio after its term.
        Map<String, BigDecimal> billed = new HashMap<>();
        for (Map<String, Object> r : Sql.list("SELECT IF(parte = 'convenio', 'convenio', 'paciente') AS parte, SUM(valor) AS v FROM lancamentos WHERE tipo = 'receber' "
                + "AND status <> 'cancelado' AND origem IN ('consulta', 'exame', 'vacina') AND competencia IN (" + in + ") GROUP BY 1")) {
            billed.put(String.valueOf(r.get("parte")), dec(r.get("v")).divide(months, 2, RoundingMode.HALF_UP));
        }
        int term = (int) Math.round(dec(Sql.one("SELECT COALESCE(AVG(prazo_pagamento_dias), 30) AS d FROM convenios WHERE ativo = 1").get("d")).doubleValue());
        BigDecimal patientDaily = billed.getOrDefault("paciente", BigDecimal.ZERO).divide(BigDecimal.valueOf(30), 4, RoundingMode.HALF_UP)
                .multiply(BigDecimal.ONE.subtract(rates.get("paciente")));
        BigDecimal insurerDaily = billed.getOrDefault("convenio", BigDecimal.ZERO).divide(BigDecimal.valueOf(30), 4, RoundingMode.HALF_UP)
                .multiply(BigDecimal.ONE.subtract(rates.get("convenio")));
        for (int d = 1; d <= HORIZON; d++) {
            events.add(new Event(today.plusDays(d), "receita_estimada", patientDaily));
            if (d + term <= HORIZON) {
                events.add(new Event(today.plusDays(d + term), "receita_estimada", insurerDaily));
            }
        }

        // 5. Payroll paid on the 5th and FGTS on the 7th of the month after the competence.
        Payroll payroll = new Payroll();
        for (YearMonth pay = YearMonth.from(today); !pay.atDay(5).isAfter(end); pay = pay.plusMonths(1)) {
            YearMonth comp = pay.minusMonths(1);
            List<PayrollItem> items = new PayrollDAO().ofCompetence(comp.toString());
            BigDecimal fgts;
            if (items.isEmpty()) {
                Map<String, Object> f = payroll.forecast(comp);
                if (!pay.atDay(5).isBefore(today)) {
                    events.add(new Event(pay.atDay(5), "folha", dec(f.get("liquido"))));
                }
                fgts = dec(f.get("fgts"));
            } else {
                // Generated payroll is already in the payables; only FGTS is not.
                fgts = dec(Payroll.summary(items, BigDecimal.ZERO).get("fgts"));
            }
            if (!pay.atDay(7).isBefore(today) && !pay.atDay(7).isAfter(end)) {
                events.add(new Event(pay.atDay(7), "fgts", fgts));
            }
        }

        // 6. Recurring costs: monthly average per category, minus what is already registered for that month.
        Map<String, BigDecimal> recurring = new LinkedHashMap<>();
        for (Map<String, Object> r : Sql.list("SELECT categoria, SUM(valor) AS v FROM lancamentos WHERE tipo = 'pagar' AND status <> 'cancelado' "
                + "AND categoria IN ('aluguel', 'servico', 'imposto', 'fornecedor', 'outro') AND competencia IN (" + in + ") GROUP BY categoria")) {
            recurring.put(String.valueOf(r.get("categoria")), dec(r.get("v")).divide(months, 2, RoundingMode.HALF_UP));
        }
        for (YearMonth m = YearMonth.from(today); !m.atDay(1).isAfter(end); m = m.plusMonths(1)) {
            LocalDate due = m.atDay(10).isBefore(today) ? today : m.atDay(10);
            if (due.isAfter(end)) {
                continue;
            }
            for (Map.Entry<String, BigDecimal> c : recurring.entrySet()) {
                BigDecimal registered = dec(Sql.one("SELECT COALESCE(SUM(valor), 0) AS v FROM lancamentos WHERE tipo = 'pagar' AND status <> 'cancelado' "
                        + "AND categoria = ? AND competencia = ?", c.getKey(), m.toString()).get("v"));
                BigDecimal missing = c.getValue().subtract(registered);
                if (missing.signum() > 0) {
                    events.add(new Event(due, "recorrentes", missing));
                }
            }
        }

        // 7. Materials: suggested purchases now (paid in 30 days) and the expected usage after that.
        Map<String, Object> stock = new Stock().overview("", Map.of(), Page.of(1, 10));
        @SuppressWarnings("unchecked")
        Map<String, Object> s = (Map<String, Object>) stock.get("resumo");
        BigDecimal suggested = dec(s.get("compras_sugeridas_valor"));
        BigDecimal monthlyUse = dec(s.get("custo_previsto_30d"));
        events.add(new Event(today.plusDays(30), "compras", suggested));
        events.add(new Event(today.plusDays(60), "compras", monthlyUse));
        events.add(new Event(today.plusDays(90), "compras", monthlyUse));
        if (dec(s.get("compras_sugeridas_itens")).signum() > 0) {
            alerts.add(String.format("%s material(is) precisam de compra agora (R$ %s).", s.get("compras_sugeridas_itens"), brl(suggested)));
        }

        // ---- assemble -----------------------------------------------------------------------
        events.sort(Comparator.comparing(Event::day));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("hoje", today);
        out.put("saldo_inicial", opening);
        out.put("saldo_informado", informed);
        out.put("taxas_inadimplencia", Map.of("paciente", rates.get("paciente").multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP),
                "convenio", rates.get("convenio").multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP)));
        out.put("receber_vencido", overdue);
        out.put("horizontes", horizons(events, today, opening, alerts));
        out.put("componentes", components(events, today));
        out.put("semanas", weeks(events, today, opening));
        out.put("diario", daily(events, today, opening));

        assumptions.add(String.format("Inadimplência histórica (vencidos há 30 a 180 dias e ainda em aberto): pacientes %s%%, convênios %s%%. Os valores a receber já são descontados por ela.",
                pct(rates.get("paciente")), pct(rates.get("convenio"))));
        assumptions.add(base.isEmpty() ? "Sem meses fechados com movimento normal: receita futura e custos recorrentes não estimados."
                : "Receita futura e custos recorrentes pela média de " + String.join(", ", base.stream().map(b -> b.substring(5) + "/" + b.substring(0, 4)).toList())
                        + ". Parte do paciente entra no dia do atendimento e a do convênio após " + term + " dias (prazo médio dos convênios).");
        assumptions.add("Folha paga no dia 5 e FGTS no dia 7 do mês seguinte à competência; folha ainda não gerada usa a previsão da aba Folha.");
        assumptions.add("Materiais: compras sugeridas pelo estoque pagas em 30 dias e, depois, o custo previsto de consumo a cada 30 dias.");
        assumptions.add("Recebíveis já vencidos (R$ " + brl(dec(overdue.get("total"))) + ") não entram na previsão: são uma recuperação incerta.");
        if (!informed) {
            assumptions.add("Saldo inicial não informado: o gráfico mostra a variação de caixa a partir de zero.");
        }
        out.put("premissas", assumptions);
        out.put("alertas", alerts);
        return out;
    }

    private static String pct(BigDecimal rate) {
        return rate.multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP).toPlainString().replace('.', ',');
    }

    private static String brl(BigDecimal v) {
        return String.format(java.util.Locale.forLanguageTag("pt-BR"), "%,.2f", v);
    }

    private static boolean isIn(String key) {
        return PARTS.stream().filter(p -> p[0].equals(key)).findFirst().map(p -> (Boolean) p[2]).orElse(false);
    }

    /** Last 3 closed months that billed at least 20% of the best of them. */
    static List<String> baseMonths(LocalDate today) {
        Map<String, BigDecimal> window = new LinkedHashMap<>();
        YearMonth last = YearMonth.from(today).minusMonths(1);
        for (int i = 0; i < 3; i++) {
            String key = last.minusMonths(i).toString();
            window.put(key, Payroll.billed(key));
        }
        BigDecimal best = window.values().stream().max(Comparator.naturalOrder()).orElse(BigDecimal.ZERO);
        BigDecimal floor = best.multiply(new BigDecimal("0.20"));
        return new ArrayList<>(window.entrySet().stream().filter(e -> e.getValue().signum() > 0 && e.getValue().compareTo(floor) >= 0).map(Map.Entry::getKey).toList());
    }

    private List<Map<String, Object>> horizons(List<Event> events, LocalDate today, BigDecimal opening, List<String> alerts) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (int days : new int[] {30, 60, 90}) {
            LocalDate end = today.plusDays(days);
            BigDecimal in = BigDecimal.ZERO;
            BigDecimal outflow = BigDecimal.ZERO;
            BigDecimal balance = opening;
            BigDecimal min = opening;
            LocalDate minOn = today;
            LocalDate firstNegative = null;
            for (Event e : events) {
                if (e.day().isAfter(end)) {
                    break;
                }
                if (isIn(e.key())) {
                    in = in.add(e.value());
                    balance = balance.add(e.value());
                } else {
                    outflow = outflow.add(e.value());
                    balance = balance.subtract(e.value());
                }
                if (balance.compareTo(min) < 0) {
                    min = balance;
                    minOn = e.day();
                }
                if (firstNegative == null && balance.signum() < 0) {
                    firstNegative = e.day();
                }
            }
            Map<String, Object> h = new LinkedHashMap<>();
            h.put("dias", days);
            h.put("ate", end);
            h.put("entradas", money(in));
            h.put("saidas", money(outflow));
            h.put("resultado", money(in.subtract(outflow)));
            h.put("saldo_final", money(balance));
            h.put("menor_saldo", money(min));
            h.put("menor_saldo_em", minOn);
            h.put("fica_negativo_em", firstNegative);
            out.add(h);
            if (days == 90 && firstNegative != null) {
                alerts.add(0, "O caixa previsto fica negativo em " + firstNegative.format(BR) + " (menor saldo R$ " + brl(min) + " em " + minOn.format(BR)
                        + "). Antecipe recebíveis, renegocie prazos ou adie compras não urgentes.");
            }
        }
        return out;
    }

    private List<Map<String, Object>> components(List<Event> events, LocalDate today) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object[] p : PARTS) {
            BigDecimal[] sums = {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (Event e : events) {
                if (!e.key().equals(p[0])) {
                    continue;
                }
                for (int i = 0; i < 3; i++) {
                    if (!e.day().isAfter(today.plusDays(30L * (i + 1)))) {
                        sums[i] = sums[i].add(e.value());
                    }
                }
            }
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("chave", p[0]);
            c.put("rotulo", p[1]);
            c.put("entrada", p[2]);
            c.put("d30", money(sums[0]));
            c.put("d60", money(sums[1]));
            c.put("d90", money(sums[2]));
            out.add(c);
        }
        return out;
    }

    private List<Map<String, Object>> weeks(List<Event> events, LocalDate today, BigDecimal opening) {
        List<Map<String, Object>> out = new ArrayList<>();
        BigDecimal balance = opening;
        int idx = 0;
        for (int w = 0; w < (HORIZON + 6) / 7; w++) {
            LocalDate from = today.plusDays(7L * w);
            LocalDate to = from.plusDays(6);
            BigDecimal in = BigDecimal.ZERO;
            BigDecimal outflow = BigDecimal.ZERO;
            while (idx < events.size() && !events.get(idx).day().isAfter(to)) {
                Event e = events.get(idx++);
                if (isIn(e.key())) {
                    in = in.add(e.value());
                } else {
                    outflow = outflow.add(e.value());
                }
            }
            balance = balance.add(in).subtract(outflow);
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("inicio", from);
            r.put("fim", to);
            r.put("entradas", money(in));
            r.put("saidas", money(outflow));
            r.put("saldo", money(balance));
            out.add(r);
        }
        return out;
    }

    private List<Map<String, Object>> daily(List<Event> events, LocalDate today, BigDecimal opening) {
        List<Map<String, Object>> out = new ArrayList<>();
        BigDecimal balance = opening;
        int idx = 0;
        for (int d = 0; d <= HORIZON; d++) {
            LocalDate day = today.plusDays(d);
            while (idx < events.size() && !events.get(idx).day().isAfter(day)) {
                Event e = events.get(idx++);
                balance = isIn(e.key()) ? balance.add(e.value()) : balance.subtract(e.value());
            }
            out.add(Map.of("dia", day, "saldo", money(balance)));
        }
        return out;
    }
}
