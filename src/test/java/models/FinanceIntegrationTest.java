package models;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import database.Sql;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import support.TestDatabase;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class FinanceIntegrationTest {

    private static String testDb;
    private final Finance finance = new Finance();

    @BeforeAll
    static void prepare() {
        assumeTrue(TestDatabase.available(), "Database unavailable");
        testDb = TestDatabase.useTemporaryDatabase("hospital_financeiro");
    }

    @AfterAll
    static void cleanUp() throws Exception {
        if (testDb != null) {
            TestDatabase.discardTemporaryDatabase(testDb);
        }
    }

    private static BigDecimal dec(Object v) {
        return new BigDecimal(v.toString());
    }

    @Test
    @Order(1)
    void financeGroupHasNoClinicalAccessAndAdminHasNoFinance() {
        long clinical = Sql.number("SELECT COUNT(*) FROM grupos g JOIN grupos_permissoes gp ON gp.id_grupo = g.id_grupo "
                + "JOIN permissoes p ON p.id_permissao = gp.id_permissao WHERE g.nome = 'financeiro' "
                + "AND (p.codigo LIKE 'prontuario.%' OR p.codigo LIKE 'historico.%' OR p.codigo LIKE 'exames.resultado.%' OR p.codigo = 'pacientes.view')");
        assertEquals(0, clinical, "financeiro must not read clinical data");
        assertEquals(5, Sql.number("SELECT COUNT(*) FROM grupos g JOIN grupos_permissoes gp ON gp.id_grupo = g.id_grupo "
                + "JOIN permissoes p ON p.id_permissao = gp.id_permissao WHERE g.nome = 'financeiro' AND p.codigo LIKE 'financeiro.%'"));
        assertEquals(0, Sql.number("SELECT COUNT(*) FROM grupos g JOIN grupos_permissoes gp ON gp.id_grupo = g.id_grupo "
                + "JOIN permissoes p ON p.id_permissao = gp.id_permissao WHERE g.nome = 'admin' AND p.codigo IN "
                + "('financeiro.lancamentos', 'financeiro.precos', 'financeiro.folha', 'financeiro.materiais')"));
    }

    @Test
    @Order(2)
    void demoDataCoversEveryArea() {
        assertEquals(4, Sql.number("SELECT COUNT(*) FROM convenios"));
        assertEquals(32, Sql.number("SELECT COUNT(*) FROM pacientes WHERE id_paciente <= 40 AND id_convenio IS NOT NULL"),
                "free-text convênio of the demo patients is linked to the registry");
        assertEquals(0, Sql.number("SELECT COUNT(*) FROM pacientes p JOIN convenios c ON c.id_convenio = p.id_convenio WHERE p.convenio <> c.nome"));
        assertTrue(Sql.number("SELECT COUNT(*) FROM precos WHERE id_convenio IS NULL") >= 10);
        assertTrue(Sql.number("SELECT COUNT(*) FROM precos WHERE id_convenio IS NOT NULL AND coparticipacao_pct > 0") > 0);
        assertTrue(Sql.number("SELECT COUNT(*) FROM lancamentos WHERE tipo = 'receber' AND parte = 'convenio'") > 0);
        assertTrue(Sql.number("SELECT COUNT(*) FROM lancamentos WHERE tipo = 'receber' AND status = 'aberto' AND vencimento < CURDATE()") > 0,
                "some overdue receivables for the demo");
        assertTrue(Sql.number("SELECT COUNT(*) FROM folha_pagamento WHERE vinculo = 'pj' AND repasse > 0") > 0);
        assertTrue(Sql.number("SELECT COUNT(*) FROM consumo_materiais") > 0);
        assertEquals(0, Sql.number("SELECT COUNT(*) FROM precos p JOIN tipos_exame t ON t.id_tipo_exame = p.id_referencia "
                + "WHERE p.tipo = 'exame' AND p.id_convenio = 3 AND t.categoria = 'Genetica'"), "CoopMed does not cover genetic exams");
    }

    @Test
    @Order(3)
    void billingSplitsCoPaymentAndIsIdempotent() {
        Map<String, Object> c = Sql.one("SELECT c.id_consulta, DATE_FORMAT(c.data_hora, '%Y-%m') AS m, pc.valor, pc.coparticipacao_pct FROM consultas c "
                + "JOIN pacientes pa ON pa.id_paciente = c.id_paciente JOIN precos pc ON pc.tipo = 'consulta' AND pc.id_referencia = c.id_especialidade "
                + "AND pc.id_convenio = pa.id_convenio WHERE c.status = 'realizada' AND pc.coparticipacao_pct > 0 ORDER BY c.id_consulta LIMIT 1");
        assertNotNull(c, "demo has a co-payment consultation");
        long id = ((Number) c.get("id_consulta")).longValue();
        Sql.execute("DELETE FROM lancamentos WHERE origem = 'consulta' AND id_origem = ?", id);
        assertTrue(finance.bill((String) c.get("m"), null) >= 2);
        BigDecimal price = dec(c.get("valor"));
        BigDecimal pct = dec(c.get("coparticipacao_pct"));
        BigDecimal patient = dec(Sql.one("SELECT valor FROM lancamentos WHERE origem = 'consulta' AND id_origem = ? AND parte = 'paciente'", id).get("valor"));
        BigDecimal insurer = dec(Sql.one("SELECT valor FROM lancamentos WHERE origem = 'consulta' AND id_origem = ? AND parte = 'convenio'", id).get("valor"));
        assertEquals(0, price.multiply(pct).divide(BigDecimal.valueOf(100)).setScale(2, java.math.RoundingMode.HALF_UP).compareTo(patient));
        assertEquals(0, price.compareTo(patient.add(insurer)), "parts add up to the convênio price");
        assertEquals(0, finance.bill((String) c.get("m"), null), "second run creates nothing");
    }

    @Test
    @Order(4)
    void pricesValidateAndUpsert() {
        Map<String, Object> p = new HashMap<>(Map.of("tipo", "consulta", "id_referencia", 1, "id_convenio", 2, "valor", "199.90", "coparticipacao_pct", "150"));
        assertFalse(finance.savePrice(p, null).ok());
        p.put("coparticipacao_pct", "25");
        assertTrue(finance.savePrice(p, null).ok());
        assertEquals("199.90", Sql.one("SELECT valor FROM precos WHERE tipo = 'consulta' AND id_referencia = 1 AND id_convenio = 2").get("valor").toString());
        Map<String, Object> particular = new HashMap<>(Map.of("tipo", "consulta", "id_referencia", 1, "valor", "", "coparticipacao_pct", "0"));
        assertFalse(finance.savePrice(particular, null).ok(), "particular price is required");
        p.put("valor", "");
        assertTrue(finance.savePrice(p, null).ok(), "empty convênio price removes coverage");
        assertEquals(0, Sql.number("SELECT COUNT(*) FROM precos WHERE tipo = 'consulta' AND id_referencia = 1 AND id_convenio = 2"));
    }

    @Test
    @Order(5)
    void entriesPayAndCancelRules() {
        Map<String, Object> e = new HashMap<>(Map.of("tipo", "pagar", "categoria", "servico", "descricao", "Manutenção do autoclave",
                "valor", "850,00", "vencimento", YearMonth.now().atDay(10).toString()));
        Finance.Result r = finance.createEntry(e, null);
        assertTrue(r.ok(), String.valueOf(r.errors()));
        assertFalse(finance.cancel(r.id(), "x", null).ok(), "reason required");
        assertFalse(finance.pay(r.id(), Map.of("forma_pagamento", "cheque"), null).ok(), "unknown method");
        assertTrue(finance.pay(r.id(), Map.of("forma_pagamento", "boleto"), null).ok());
        assertEquals("pago", Sql.one("SELECT status FROM lancamentos WHERE id_lancamento = ?", r.id()).get("status"));
        assertFalse(finance.cancel(r.id(), "Lançado em duplicidade", null).ok(), "paid entries are final");
        assertFalse(finance.pay(r.id(), Map.of("forma_pagamento", "pix"), null).ok(), "cannot pay twice");
        assertFalse(finance.createEntry(Map.of("tipo", "receber", "categoria", "outro", "descricao", "x", "valor", "-1"), null).ok());
    }

    @Test
    @Order(6)
    void payrollUsesDoctorShareAndCltDeduction() {
        String m = YearMonth.from(Patient.today()).toString();
        Sql.execute("DELETE l FROM lancamentos l JOIN folha_pagamento f ON l.origem = 'folha' AND l.id_origem = f.id_folha WHERE f.competencia = ?", m);
        Sql.execute("DELETE FROM folha_pagamento WHERE competencia = ?", m);
        Finance.Result r = finance.generatePayroll(m, null);
        assertTrue(r.ok() && r.id() > 0);
        assertEquals(0, finance.generatePayroll(m, null).id(), "second run creates nothing");
        assertEquals(0, Sql.number("SELECT COUNT(*) FROM folha_pagamento WHERE salario_base + repasse = 0"), "no empty items for PJ without production");
        assertFalse(finance.generatePayroll(YearMonth.from(Patient.today()).plusMonths(1).toString(), null).ok(), "no future payroll");

        Map<String, Object> clt = Sql.one("SELECT f.id_folha, f.salario_base, f.descontos FROM folha_pagamento f WHERE f.competencia = ? AND f.vinculo = 'clt' LIMIT 1", m);
        assertEquals(0, dec(clt.get("salario_base")).multiply(new BigDecimal("0.11")).setScale(2, java.math.RoundingMode.HALF_UP).compareTo(dec(clt.get("descontos"))));
        Map<String, Object> pj = Sql.one("SELECT f.id_profissional, f.repasse, p.repasse_pct FROM folha_pagamento f JOIN profissionais p ON p.id_profissional = f.id_profissional "
                + "WHERE f.competencia = ? AND f.vinculo = 'pj' AND f.repasse > 0 LIMIT 1", m);
        if (pj != null) {
            BigDecimal billed = dec(Sql.one("SELECT COALESCE(SUM(l.valor), 0) AS v FROM lancamentos l JOIN consultas c ON c.id_consulta = l.id_origem "
                    + "WHERE l.origem = 'consulta' AND l.tipo = 'receber' AND l.status <> 'cancelado' AND c.id_medico = ? AND l.competencia = ?",
                    pj.get("id_profissional"), m).get("v"));
            assertEquals(0, billed.multiply(dec(pj.get("repasse_pct"))).divide(BigDecimal.valueOf(100)).setScale(2, java.math.RoundingMode.HALF_UP)
                    .compareTo(dec(pj.get("repasse"))));
        }

        long item = ((Number) clt.get("id_folha")).longValue();
        assertTrue(finance.adjustPayroll(item, Map.of("adicionais", "300"), null).ok());
        Map<String, Object> f = Sql.one("SELECT liquido FROM folha_pagamento WHERE id_folha = ?", item);
        assertEquals(0, dec(f.get("liquido")).compareTo(dec(Sql.one("SELECT valor FROM lancamentos WHERE origem = 'folha' AND id_origem = ?", item).get("valor"))),
                "payable follows the adjusted net");
        assertTrue(finance.payPayroll(item, null).ok());
        assertEquals("pago", Sql.one("SELECT status FROM lancamentos WHERE origem = 'folha' AND id_origem = ?", item).get("status"));
        assertFalse(finance.adjustPayroll(item, Map.of("descontos", "10"), null).ok(), "paid payroll is final");
        assertFalse(finance.payPayroll(item, null).ok());
    }

    @Test
    @Order(7)
    void dashboardAndMaterials() {
        String m = YearMonth.from(Patient.today()).minusMonths(1).toString();
        Map<String, Object> d = finance.dashboard(m);
        assertTrue(dec(d.get("faturado")).signum() > 0);
        assertTrue(dec(d.get("despesas")).signum() > 0);
        assertEquals(6, ((List<?>) d.get("serie")).size());
        assertFalse(((List<?>) d.get("por_fonte")).isEmpty());

        Finance.Result mat = finance.saveMaterial(null, Map.of("nome", "Compressa cirúrgica", "categoria", "Cirúrgico", "unidade", "pct", "custo_unitario", "4,75"), null);
        assertTrue(mat.ok(), String.valueOf(mat.errors()));
        assertFalse(finance.saveMaterial(null, Map.of("nome", "Compressa cirúrgica", "custo_unitario", "1"), null).ok(), "unique name");
        assertTrue(finance.recordUsage(Map.of("id_material", mat.id(), "quantidade", "3"), null).ok());
        Map<String, Object> usage = finance.materials(YearMonth.from(Patient.today()).toString());
        assertTrue(((List<?>) usage.get("materiais")).stream().anyMatch(x -> "Compressa cirúrgica".equals(((Map<?, ?>) x).get("nome"))
                && dec(((Map<?, ?>) x).get("custo_usado")).compareTo(new BigDecimal("14.25")) == 0));
    }
}
