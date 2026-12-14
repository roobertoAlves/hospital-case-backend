package domain;

import java.util.LinkedHashMap;
import java.util.Map;

/** Health plan (convênio) that pays part of the procedures of its members. */
public class Insurer extends Entity {

    private String name;
    private String ansCode;
    private String cnpj;
    private int paymentDays = 30;
    private boolean active = true;

    @Override
    public Map<String, String> validate() {
        Map<String, String> e = errors();
        if (blank(name) || name.length() < 3 || name.length() > 120) {
            e.put("nome", "Nome entre 3 e 120 caracteres.");
        }
        if (!blank(ansCode) && !ansCode.matches("\\d{6}")) {
            e.put("registro_ans", "Registro ANS tem 6 dígitos.");
        }
        if (!blank(cnpj) && !validCnpj(cnpj)) {
            e.put("cnpj", "CNPJ inválido.");
        }
        if (paymentDays < 0 || paymentDays > 180) {
            e.put("prazo_pagamento_dias", "Prazo entre 0 e 180 dias.");
        }
        return e;
    }

    /** CNPJ check digits (mod 11). */
    public static boolean validCnpj(String raw) {
        String c = raw == null ? "" : raw.replaceAll("\\D", "");
        if (c.length() != 14 || c.chars().distinct().count() == 1) {
            return false;
        }
        int[] w1 = {5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2};
        int[] w2 = {6, 5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2};
        return digit(c, w1) == c.charAt(12) - '0' && digit(c, w2) == c.charAt(13) - '0';
    }

    private static int digit(String c, int[] w) {
        int sum = 0;
        for (int i = 0; i < w.length; i++) {
            sum += (c.charAt(i) - '0') * w[i];
        }
        int r = sum % 11;
        return r < 2 ? 0 : 11 - r;
    }

    @Override
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id_convenio", getId());
        m.put("nome", name);
        m.put("registro_ans", ansCode);
        m.put("cnpj", cnpj);
        m.put("prazo_pagamento_dias", paymentDays);
        m.put("ativo", active);
        return m;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = clean(name);
    }

    public String getAnsCode() {
        return ansCode;
    }

    public void setAnsCode(String ansCode) {
        this.ansCode = blank(ansCode) ? null : ansCode.replaceAll("\\D", "");
    }

    public String getCnpj() {
        return cnpj;
    }

    public void setCnpj(String cnpj) {
        this.cnpj = blank(cnpj) ? null : cnpj.replaceAll("\\D", "");
    }

    public int getPaymentDays() {
        return paymentDays;
    }

    public void setPaymentDays(int paymentDays) {
        this.paymentDays = paymentDays;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }
}
