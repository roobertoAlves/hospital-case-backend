package models;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Replenishment forecast of one material, from its daily usage in the last 90 days.
 *
 * <ul>
 *   <li><b>Expected daily demand</b>: weighted average that follows recent change without
 *       overreacting to one busy week: 50% of the last 7 days, 30% of the last 30, 20% of the last 90.</li>
 *   <li><b>Safety stock</b>: z × σ × √lead time, with z = 1.65 (about 95% of the days without running
 *       out) and σ the standard deviation of the daily usage in the last 30 days; never below the
 *       manual minimum of the item.</li>
 *   <li><b>Reorder point</b>: demand during the lead time + safety stock. At or below it, order now.</li>
 *   <li><b>Suggested purchase</b>: enough for the lead time plus the target coverage, plus the safety
 *       stock, minus what is on the shelf.</li>
 * </ul>
 * Pure calculation (no database): {@link Stock} feeds it and tests call it directly.
 */
public final class StockForecast {

    public static final int HISTORY_DAYS = 90;
    /** Service level of about 95%: the stock should cover 95 out of 100 replenishment cycles. */
    public static final double Z = 1.65;

    public enum Status {
        SEM_ESTOQUE("sem_estoque"), CRITICO("critico"), REPOR("repor"), ATENCAO("atencao"), OK("ok"), SEM_CONSUMO("sem_consumo");

        public final String code;

        Status(String code) {
            this.code = code;
        }
    }

    public record Result(double used7, double used30, double used90, double avg7, double avg30, double avg90,
                         double demand, double trendPct, double stdDev, double safetyStock, double reorderPoint,
                         Double coverageDays, LocalDate stockoutDate, LocalDate orderBy, double suggestedQty,
                         BigDecimal suggestedCost, BigDecimal cost30Days, Status status, String explanation) {

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("consumo_7d", round(used7));
            m.put("consumo_30d", round(used30));
            m.put("consumo_90d", round(used90));
            m.put("media_7d", round(avg7));
            m.put("media_30d", round(avg30));
            m.put("media_90d", round(avg90));
            m.put("demanda_diaria", round(demand));
            m.put("tendencia_pct", Math.round(trendPct * 10) / 10.0);
            m.put("desvio_padrao", round(stdDev));
            m.put("estoque_seguranca", Math.ceil(safetyStock));
            m.put("ponto_pedido", Math.ceil(reorderPoint));
            m.put("dias_cobertura", coverageDays == null ? null : Math.floor(coverageDays * 10) / 10.0);
            m.put("data_ruptura", stockoutDate);
            m.put("pedir_ate", orderBy);
            m.put("compra_sugerida", suggestedQty);
            m.put("custo_compra_sugerida", suggestedCost);
            m.put("custo_previsto_30d", cost30Days);
            m.put("situacao", status.code);
            m.put("explicacao", explanation);
            return m;
        }
    }

    private StockForecast() {
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }

    /**
     * @param daily usage per day, oldest first; the last element is today. Missing days count as zero.
     */
    public static Result compute(double[] daily, double stock, double minStock, int leadDays, int coverageDays,
                                 BigDecimal unitCost, String unit, LocalDate today) {
        double[] d = lastDays(daily, HISTORY_DAYS);
        double used7 = sum(d, 7);
        double used30 = sum(d, 30);
        double used90 = sum(d, 90);
        double prev30 = sum(d, 60) - used30;
        double avg7 = used7 / 7;
        double avg30 = used30 / 30;
        double avg90 = used90 / 90;
        double demand = 0.5 * avg7 + 0.3 * avg30 + 0.2 * avg90;
        double trend = prev30 > 0 ? (used30 / prev30 - 1) * 100 : 0;
        double sigma = stdDev(d, 30);
        int lead = Math.max(1, leadDays);
        double safety = Math.max(Z * sigma * Math.sqrt(lead), Math.max(0, minStock));
        double reorder = demand * lead + safety;
        BigDecimal cost = unitCost == null ? BigDecimal.ZERO : unitCost;
        BigDecimal cost30 = cost.multiply(BigDecimal.valueOf(demand * 30)).setScale(2, RoundingMode.HALF_UP);
        String u = unit == null || unit.isBlank() ? "un" : unit;

        if (demand <= 0.0001) {
            Status status = stock <= 0 && minStock > 0 ? Status.SEM_ESTOQUE : Status.SEM_CONSUMO;
            double qty = status == Status.SEM_ESTOQUE ? Math.ceil(minStock) : 0;
            return new Result(used7, used30, used90, avg7, avg30, avg90, 0, 0, 0, safety, safety, null, null,
                    status == Status.SEM_ESTOQUE ? today : null, qty, cost.multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP),
                    BigDecimal.ZERO.setScale(2), status, status == Status.SEM_ESTOQUE
                            ? "Sem estoque e com mínimo definido de " + fmt(minStock) + " " + u + ". Reponha o mínimo."
                            : "Sem consumo nos últimos 90 dias. Não há o que prever; avalie se o item ainda é necessário.");
        }

        double coverage = Math.max(0, stock) / demand;
        LocalDate stockout = today.plusDays((long) Math.floor(coverage));
        double slack = (stock - reorder) / demand;
        LocalDate orderBy = slack <= 0 ? today : today.plusDays((long) Math.floor(slack));
        double needed = demand * (lead + Math.max(7, coverageDays)) + safety - stock;
        double suggested = needed > 0 ? Math.ceil(needed) : 0;

        Status status;
        if (stock <= 0) {
            status = Status.SEM_ESTOQUE;
        } else if (stock <= safety || coverage < lead) {
            status = Status.CRITICO;
        } else if (stock <= reorder) {
            status = Status.REPOR;
        } else if (slack <= 7) {
            status = Status.ATENCAO;
        } else {
            status = Status.OK;
        }
        if (status == Status.OK) {
            suggested = 0;
        }

        StringBuilder why = new StringBuilder();
        why.append("Consumo esperado de ").append(fmt(demand)).append(' ').append(u).append("/dia");
        if (Math.abs(trend) >= 5) {
            why.append(" (").append(trend > 0 ? "alta" : "queda").append(" de ").append(fmt(Math.abs(trend))).append("% em relação aos 30 dias anteriores)");
        }
        why.append(". ");
        if (status == Status.SEM_ESTOQUE) {
            why.append("O item está em falta: compre já ").append(fmt(suggested)).append(' ').append(u).append('.');
        } else {
            why.append("O estoque de ").append(fmt(stock)).append(' ').append(u).append(" dura cerca de ").append(fmt(Math.floor(coverage)))
                    .append(" dia(s) e a reposição leva ").append(lead).append(" dia(s)");
            switch (status) {
                case CRITICO -> why.append(": vai faltar antes de a compra chegar. Peça hoje ").append(fmt(suggested)).append(' ').append(u).append('.');
                case REPOR -> why.append(". Já passou do ponto de pedido (").append(fmt(Math.ceil(reorder))).append(' ').append(u)
                        .append("): peça ").append(fmt(suggested)).append(' ').append(u).append('.');
                case ATENCAO -> why.append(". Peça até ").append(fmtDate(orderBy)).append(" (").append(fmt(suggested)).append(' ').append(u).append(").");
                default -> why.append(". Próximo pedido por volta de ").append(fmtDate(orderBy)).append('.');
            }
        }
        return new Result(used7, used30, used90, avg7, avg30, avg90, demand, trend, sigma, safety, reorder, coverage,
                stockout, orderBy, suggested, cost.multiply(BigDecimal.valueOf(suggested)).setScale(2, RoundingMode.HALF_UP), cost30, status,
                why.toString());
    }

    static double[] lastDays(double[] daily, int n) {
        double[] out = new double[n];
        if (daily == null) {
            return out;
        }
        int from = Math.max(0, daily.length - n);
        System.arraycopy(daily, from, out, n - (daily.length - from), daily.length - from);
        return out;
    }

    /** Sum of the last {@code n} days. */
    static double sum(double[] d, int n) {
        double s = 0;
        for (int i = Math.max(0, d.length - n); i < d.length; i++) {
            s += d[i];
        }
        return s;
    }

    /** Population standard deviation of the last {@code n} days. */
    static double stdDev(double[] d, int n) {
        int from = Math.max(0, d.length - n);
        int count = d.length - from;
        if (count == 0) {
            return 0;
        }
        double mean = sum(d, n) / count;
        double acc = 0;
        for (int i = from; i < d.length; i++) {
            acc += (d[i] - mean) * (d[i] - mean);
        }
        return Math.sqrt(acc / count);
    }

    private static String fmt(double v) {
        java.text.NumberFormat f = java.text.NumberFormat.getNumberInstance(java.util.Locale.forLanguageTag("pt-BR"));
        f.setMaximumFractionDigits(v >= 10 ? 0 : 1);
        return f.format(v);
    }

    private static String fmtDate(LocalDate d) {
        return d.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM"));
    }
}
