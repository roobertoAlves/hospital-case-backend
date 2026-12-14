package models;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class StockForecastTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 3);

    private static double[] flat(double perDay) {
        double[] d = new double[90];
        Arrays.fill(d, perDay);
        return d;
    }

    private static StockForecast.Result run(double[] daily, double stock, int lead) {
        return StockForecast.compute(daily, stock, 0, lead, 30, new BigDecimal("2.00"), "un", TODAY);
    }

    @Test
    void steadyUsageHasNoSafetyStockAndExactDates() {
        StockForecast.Result r = run(flat(10), 300, 7);
        assertEquals(10, r.demand(), 1e-9);
        assertEquals(0, r.stdDev(), 1e-9, "constant usage has no variation");
        assertEquals(70, r.reorderPoint(), 1e-9, "10/day during 7 days");
        assertEquals(30, r.coverageDays(), 1e-9);
        assertEquals(TODAY.plusDays(30), r.stockoutDate());
        assertEquals(TODAY.plusDays(23), r.orderBy(), "(300 - 70) / 10 days from today");
        assertEquals(StockForecast.Status.OK, r.status());
        assertEquals(0, r.suggestedQty());
        assertEquals(0, new BigDecimal("600.00").compareTo(r.cost30Days()), "10/day x 30 x R$ 2");
    }

    @Test
    void statusFollowsTheStockLevel() {
        assertEquals(StockForecast.Status.SEM_ESTOQUE, run(flat(10), 0, 7).status());
        assertEquals(StockForecast.Status.CRITICO, run(flat(10), 50, 7).status(), "runs out (5 days) before the 7-day delivery");
        assertEquals(StockForecast.Status.REPOR, run(flat(10), 70, 7).status(), "at the reorder point (lasts exactly the lead time)");
        assertEquals(StockForecast.Status.ATENCAO, run(flat(10), 110, 7).status(), "order within a week");
        StockForecast.Result critical = run(flat(10), 50, 7);
        assertEquals(320, critical.suggestedQty(), 1e-9, "10 x (7 + 30) - 50");
        assertEquals(0, new BigDecimal("640.00").compareTo(critical.suggestedCost()));
        assertEquals(TODAY, critical.orderBy(), "late: order today");
    }

    @Test
    void variableUsageCreatesSafetyStock() {
        double[] d = new double[90];
        for (int i = 0; i < 90; i++) {
            d[i] = i % 2 == 0 ? 5 : 15;
        }
        StockForecast.Result r = run(d, 500, 9);
        assertEquals(5, r.stdDev(), 1e-9);
        assertEquals(StockForecast.Z * 5 * 3, r.safetyStock(), 1e-9, "z x sigma x sqrt(9)");
        assertEquals(r.demand() * 9 + StockForecast.Z * 15, r.reorderPoint(), 1e-9, "demand during the lead time + safety stock");
        assertEquals(0.5 * 75 / 7 + 0.3 * 10 + 0.2 * 10, r.demand(), 1e-9, "the last 7 days (15,5,15,5,15,5,15) weigh half");
    }

    @Test
    void recentGrowthRaisesDemandAndShowsTrend() {
        double[] d = flat(10);
        for (int i = 60; i < 90; i++) {
            d[i] = 20;
        }
        StockForecast.Result r = run(d, 1000, 7);
        assertEquals(100, r.trendPct(), 1e-9, "last 30 days doubled the previous 30");
        assertEquals(0.5 * 20 + 0.3 * 20 + 0.2 * (10 * 60 + 20 * 30) / 90.0, r.demand(), 1e-9);
        assertTrue(r.explanation().contains("alta de 100%"), r.explanation());
    }

    @Test
    void minimumStockAndNoUsage() {
        StockForecast.Result idle = StockForecast.compute(new double[90], 12, 0, 7, 30, BigDecimal.ONE, "cx", TODAY);
        assertEquals(StockForecast.Status.SEM_CONSUMO, idle.status());
        assertNull(idle.coverageDays());
        StockForecast.Result floor = StockForecast.compute(flat(1), 30, 40, 7, 30, BigDecimal.ONE, "frasco", TODAY);
        assertEquals(40, floor.safetyStock(), 1e-9, "manual minimum wins over the computed safety stock");
        assertEquals(StockForecast.Status.CRITICO, floor.status());
        StockForecast.Result missing = StockForecast.compute(new double[90], 0, 40, 7, 30, BigDecimal.ONE, "frasco", TODAY);
        assertEquals(StockForecast.Status.SEM_ESTOQUE, missing.status());
        assertEquals(40, missing.suggestedQty());
    }

    @Test
    void shortHistoryIsPaddedWithZeros() {
        StockForecast.Result r = run(new double[] {10, 10, 10, 10, 10, 10, 10}, 100, 7);
        assertEquals(70, r.used7(), 1e-9);
        assertEquals(0.5 * 10 + 0.3 * 70 / 30 + 0.2 * 70 / 90, r.demand(), 1e-9);
    }
}
