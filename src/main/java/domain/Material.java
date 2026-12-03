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
        return e;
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
        return m;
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
