package domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/** One professional's pay for a month: CLT salary (with deductions) or the doctor's PJ share. */
public class PayrollItem extends Entity {

    /** Simplified employee social security deduction used in the demo (documented in the README). */
    public static final BigDecimal CLT_DEDUCTION = new BigDecimal("0.11");

    private long professionalId;
    private String professionalName;
    private String professionalType;
    private String competence;
    private String contract;
    private BigDecimal baseSalary = BigDecimal.ZERO;
    private BigDecimal share = BigDecimal.ZERO;
    private BigDecimal additions = BigDecimal.ZERO;
    private BigDecimal deductions = BigDecimal.ZERO;
    private String status = "aberta";
    private LocalDate paidOn;

    public BigDecimal getNet() {
        return baseSalary.add(share).add(additions).subtract(deductions);
    }

    @Override
    public Map<String, String> validate() {
        Map<String, String> e = errors();
        if (competence == null || !competence.matches("\\d{4}-(0[1-9]|1[0-2])")) {
            e.put("competencia", "Competência no formato AAAA-MM.");
        }
        if (additions.signum() < 0 || deductions.signum() < 0) {
            e.put("adicionais", "Adicionais e descontos não podem ser negativos.");
        }
        if (getNet().signum() < 0) {
            e.put("descontos", "Descontos maiores que o valor bruto.");
        }
        return e;
    }

    @Override
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id_folha", getId());
        m.put("id_profissional", professionalId);
        m.put("profissional", professionalName);
        m.put("tipo_profissional", professionalType);
        m.put("competencia", competence);
        m.put("vinculo", contract);
        m.put("salario_base", baseSalary);
        m.put("repasse", share);
        m.put("adicionais", additions);
        m.put("descontos", deductions);
        m.put("liquido", getNet());
        m.put("status", status);
        m.put("pago_em", paidOn);
        return m;
    }

    public long getProfessionalId() {
        return professionalId;
    }

    public void setProfessionalId(long professionalId) {
        this.professionalId = professionalId;
    }

    public String getProfessionalName() {
        return professionalName;
    }

    public void setProfessionalName(String professionalName) {
        this.professionalName = professionalName;
    }

    public String getProfessionalType() {
        return professionalType;
    }

    public void setProfessionalType(String professionalType) {
        this.professionalType = professionalType;
    }

    public String getCompetence() {
        return competence;
    }

    public void setCompetence(String competence) {
        this.competence = competence;
    }

    public String getContract() {
        return contract;
    }

    public void setContract(String contract) {
        this.contract = contract;
    }

    public BigDecimal getBaseSalary() {
        return baseSalary;
    }

    public void setBaseSalary(BigDecimal baseSalary) {
        this.baseSalary = baseSalary;
    }

    public BigDecimal getShare() {
        return share;
    }

    public void setShare(BigDecimal share) {
        this.share = share;
    }

    public BigDecimal getAdditions() {
        return additions;
    }

    public void setAdditions(BigDecimal additions) {
        this.additions = additions;
    }

    public BigDecimal getDeductions() {
        return deductions;
    }

    public void setDeductions(BigDecimal deductions) {
        this.deductions = deductions;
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
}
