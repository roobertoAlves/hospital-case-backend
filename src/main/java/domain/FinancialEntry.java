package domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Account receivable or payable. Paid and cancelled entries are never edited again. */
public class FinancialEntry extends Entity {

    public static final List<String> TYPES = List.of("receber", "pagar");
    public static final List<String> CATEGORIES = List.of("consulta", "exame", "vacina", "convenio", "folha", "material",
            "fornecedor", "imposto", "aluguel", "servico", "outro");
    public static final List<String> PAYMENT_METHODS = List.of("pix", "cartao", "dinheiro", "boleto", "transferencia");

    private String type;
    private String category;
    private String description;
    private BigDecimal amount;
    private LocalDate dueDate;
    private String status = "aberto";
    private LocalDate paidOn;
    private BigDecimal paidAmount;
    private String paymentMethod;
    private Long insurerId;
    private String insurerName;
    private Long patientId;
    private String patientName;
    private String origin = "manual";
    private String competence;
    private String cancelReason;
    private Integer createdBy;

    public Integer getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(Integer createdBy) {
        this.createdBy = createdBy;
    }

    @Override
    public Map<String, String> validate() {
        Map<String, String> e = errors();
        if (!TYPES.contains(type)) {
            e.put("tipo", "Escolha receber ou pagar.");
        }
        if (!CATEGORIES.contains(category)) {
            e.put("categoria", "Escolha a categoria.");
        }
        if (blank(description) || description.length() < 3 || description.length() > 200) {
            e.put("descricao", "Descrição entre 3 e 200 caracteres.");
        }
        if (amount == null || amount.signum() <= 0) {
            e.put("valor", "Informe um valor maior que zero.");
        } else if (amount.compareTo(new BigDecimal("99999999.99")) > 0) {
            e.put("valor", "Valor alto demais.");
        }
        if (dueDate == null) {
            e.put("vencimento", "Informe o vencimento.");
        }
        return e;
    }

    public boolean isOverdue(LocalDate today) {
        return "aberto".equals(status) && dueDate != null && dueDate.isBefore(today);
    }

    @Override
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id_lancamento", getId());
        m.put("tipo", type);
        m.put("categoria", category);
        m.put("descricao", description);
        m.put("valor", amount);
        m.put("vencimento", dueDate);
        m.put("status", status);
        m.put("pago_em", paidOn);
        m.put("valor_pago", paidAmount);
        m.put("forma_pagamento", paymentMethod);
        m.put("id_convenio", insurerId);
        m.put("convenio", insurerName);
        m.put("id_paciente", patientId);
        m.put("paciente", patientName);
        m.put("origem", origin);
        m.put("competencia", competence);
        m.put("motivo_cancelamento", cancelReason);
        return m;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = clean(description);
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public void setDueDate(LocalDate dueDate) {
        this.dueDate = dueDate;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public LocalDate getPaidOn() {
        return paidOn;
    }

    public void setPaidOn(LocalDate paidOn) {
        this.paidOn = paidOn;
    }

    public BigDecimal getPaidAmount() {
        return paidAmount;
    }

    public void setPaidAmount(BigDecimal paidAmount) {
        this.paidAmount = paidAmount;
    }

    public String getPaymentMethod() {
        return paymentMethod;
    }

    public void setPaymentMethod(String paymentMethod) {
        this.paymentMethod = paymentMethod;
    }

    public Long getInsurerId() {
        return insurerId;
    }

    public void setInsurerId(Long insurerId) {
        this.insurerId = insurerId;
    }

    public String getInsurerName() {
        return insurerName;
    }

    public void setInsurerName(String insurerName) {
        this.insurerName = insurerName;
    }

    public Long getPatientId() {
        return patientId;
    }

    public void setPatientId(Long patientId) {
        this.patientId = patientId;
    }

    public String getPatientName() {
        return patientName;
    }

    public void setPatientName(String patientName) {
        this.patientName = patientName;
    }

    public String getOrigin() {
        return origin;
    }

    public void setOrigin(String origin) {
        this.origin = origin;
    }

    public String getCompetence() {
        return competence;
    }

    public void setCompetence(String competence) {
        this.competence = competence;
    }

    public String getCancelReason() {
        return cancelReason;
    }

    public void setCancelReason(String cancelReason) {
        this.cancelReason = cancelReason;
    }
}
