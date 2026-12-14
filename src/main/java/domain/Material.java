package domain;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/** Material used in care (gloves, syringes, medication). Finance keeps its unit cost. */
public class Material extends Entity {

    private String name;
    private String category = "Consumo";
    private String unit = "un";
    private BigDecimal unitCost;
    private boolean active = true;
    private BigDecimal usedQuantity = BigDecimal.ZERO;
    private BigDecimal usedCost = BigDecimal.ZERO;
    private BigDecimal stock = BigDecimal.ZERO;
    private BigDecimal minStock = BigDecimal.ZERO;
    private int leadTimeDays = 7;
    private int targetCoverageDays = 30;

    @Override
    public Map<String, String> validate() {
        Map<String, String> e = errors();
        if (blank(name) || name.length() < 3 || name.length() > 120) {
            e.put("nome", "Nome entre 3 e 120 caracteres.");
        }
        if (blank(unit) || unit.length() > 20) {
            e.put("unidade", "Informe a unidade (até 20 caracteres).");
        }
        if (unitCost == null || unitCost.signum() < 0) {
            e.put("custo_unitario", "Custo não pode ser negativo.");
        }
        if (minStock == null || minStock.signum() < 0 || minStock.compareTo(BigDecimal.valueOf(1_000_000)) > 0) {
            e.put("estoque_minimo", "Estoque mínimo entre 0 e 1.000.000.");
        }
        if (leadTimeDays < 1 || leadTimeDays > 180) {
            e.put("prazo_reposicao_dias", "Prazo de reposição entre 1 e 180 dias.");
        }
        if (targetCoverageDays < 7 || targetCoverageDays > 365) {
            e.put("cobertura_alvo_dias", "Cobertura entre 7 e 365 dias.");
        }
        return e;
    }

    /** Value of what is on the shelf at the current unit cost. */
    public BigDecimal getStockValue() {
        return stock.multiply(unitCost == null ? BigDecimal.ZERO : unitCost).setScale(2, java.math.RoundingMode.HALF_UP);
    }

    @Override
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id_material", getId());
        m.put("nome", name);
        m.put("categoria", category);
        m.put("unidade", unit);
        m.put("custo_unitario", unitCost);
        m.put("ativo", active);
        m.put("quantidade_usada", usedQuantity);
        m.put("custo_usado", usedCost);
        m.put("estoque_atual", stock);
        m.put("valor_estoque", getStockValue());
        m.put("estoque_minimo", minStock);
        m.put("prazo_reposicao_dias", leadTimeDays);
        m.put("cobertura_alvo_dias", targetCoverageDays);
        return m;
    }

    public BigDecimal getStock() {
        return stock;
    }

    public void setStock(BigDecimal stock) {
        this.stock = stock == null ? BigDecimal.ZERO : stock;
    }

    public BigDecimal getMinStock() {
        return minStock;
    }

    public void setMinStock(BigDecimal minStock) {
        this.minStock = minStock;
    }

    public int getLeadTimeDays() {
        return leadTimeDays;
    }

    public void setLeadTimeDays(int leadTimeDays) {
        this.leadTimeDays = leadTimeDays;
    }

    public int getTargetCoverageDays() {
        return targetCoverageDays;
    }

    public void setTargetCoverageDays(int targetCoverageDays) {
        this.targetCoverageDays = targetCoverageDays;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = clean(name);
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = blank(category) ? "Consumo" : clean(category);
    }

    public String getUnit() {
        return unit;
    }

    public void setUnit(String unit) {
        this.unit = clean(unit);
    }

    public BigDecimal getUnitCost() {
        return unitCost;
    }

    public void setUnitCost(BigDecimal unitCost) {
        this.unitCost = unitCost;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public BigDecimal getUsedQuantity() {
        return usedQuantity;
    }

    public void setUsedQuantity(BigDecimal usedQuantity) {
        this.usedQuantity = usedQuantity;
    }

    public BigDecimal getUsedCost() {
        return usedCost;
    }

    public void setUsedCost(BigDecimal usedCost) {
        this.usedCost = usedCost;
    }
}
