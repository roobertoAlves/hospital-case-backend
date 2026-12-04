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
        assertFalse(finance.recordUsage(Map.of("id_material", mat.id(), "quantidade", "3"), null).ok(), "no stock yet");
        Stock stock = new Stock();
        assertTrue(stock.entry(mat.id(), Map.of("quantidade", "10", "gerar_conta", "false"), null).ok());
        assertTrue(finance.recordUsage(Map.of("id_material", mat.id(), "quantidade", "3"), null).ok());
        List<Map<String, Object>> month = finance.materialsOfMonth(YearMonth.from(Patient.today()).toString());
        assertTrue(month.stream().anyMatch(x -> "Compressa cirúrgica".equals(x.get("nome"))
                && dec(x.get("custo_usado")).compareTo(new BigDecimal("14.25")) == 0 && dec(x.get("estoque_atual")).compareTo(BigDecimal.valueOf(7)) == 0));
    }

    @Test
    @Order(8)
    void stockMovementsExplainTheBalance() {
        long id = Sql.number("SELECT id_material FROM materiais WHERE nome = 'Compressa cirúrgica'");
        Stock stock = new Stock();
        Finance.Result entry = stock.entry(id, Map.of("quantidade", "10", "custo_unitario", "5,75", "fornecedor", "Distribuidora Teste",
                "documento", "123", "vencimento", Patient.today().plusDays(20).toString()), null);
        assertTrue(entry.ok(), String.valueOf(entry.errors()));
        Map<String, Object> mat = Sql.one("SELECT estoque_atual, custo_unitario FROM materiais WHERE id_material = ?", id);
        assertEquals(0, BigDecimal.valueOf(17).compareTo(dec(mat.get("estoque_atual"))));
        assertEquals(0, new BigDecimal("5.34").compareTo(dec(mat.get("custo_unitario"))), "weighted average: (7 x 4.75 + 10 x 5.75) / 17");
        Map<String, Object> payable = Sql.one("SELECT l.valor, l.categoria, l.status FROM estoque_movimentos e JOIN lancamentos l ON l.id_lancamento = e.id_lancamento "
                + "WHERE e.id_movimento = ?", entry.id());
        assertEquals(0, new BigDecimal("57.50").compareTo(dec(payable.get("valor"))));
        assertEquals("material", payable.get("categoria"));

        assertFalse(stock.inventory(id, Map.of("quantidade_contada", "15", "motivo", "x"), null).ok(), "reason required");
        assertTrue(stock.inventory(id, Map.of("quantidade_contada", "15", "motivo", "Duas unidades vencidas descartadas"), null).ok());
        assertEquals(0, stock.inventory(id, Map.of("quantidade_contada", "15", "motivo", "Contagem igual ao saldo"), null).id(), "nothing to adjust");
        assertFalse(finance.recordUsage(Map.of("id_material", id, "quantidade", "16"), null).ok(), "cannot use more than the shelf has");

        BigDecimal sum = dec(Sql.one("SELECT COALESCE(SUM(quantidade), 0) AS s FROM estoque_movimentos WHERE id_material = ?", id).get("s"));
        assertEquals(0, BigDecimal.valueOf(15).compareTo(sum), "movements add up to the balance");
        Map<String, Object> last = Sql.one("SELECT saldo_apos FROM estoque_movimentos WHERE id_material = ? ORDER BY id_movimento DESC LIMIT 1", id);
        assertEquals(0, BigDecimal.valueOf(15).compareTo(dec(last.get("saldo_apos"))));
    }

    @Test
    @Order(9)
    void demoStockHasHistoryAndEveryForecastSituation() {
        assertTrue(Sql.number("SELECT COUNT(DISTINCT DATE(registrado_em)) FROM consumo_materiais WHERE registrado_em >= CURDATE() - INTERVAL 90 DAY") >= 80,
                "about four months of daily usage for the forecast");
        assertEquals(0, Sql.number("SELECT COUNT(*) FROM materiais m WHERE m.estoque_atual <> (SELECT COALESCE(SUM(e.quantidade), 0) "
                + "FROM estoque_movimentos e WHERE e.id_material = m.id_material)"), "every balance is explained by its movements");

        Map<String, Object> page1 = finance.materials("", Map.of("ordem", "urgencia"), utils.Page.of(1, 10));
        @SuppressWarnings("unchecked")
        Map<String, Object> list = (Map<String, Object>) page1.get("lista");
        assertEquals(10, ((List<?>) list.get("itens")).size());
        assertTrue(((Number) list.get("total")).intValue() > 10);
        assertEquals(2, list.get("paginas"));
        @SuppressWarnings("unchecked")
        Map<String, Integer> byStatus = (Map<String, Integer>) ((Map<String, Object>) page1.get("resumo")).get("por_situacao");
        for (String s : List.of("sem_estoque", "critico", "ok")) {
            assertTrue(byStatus.get(s) > 0, "demo shows " + s + ": " + byStatus);
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> first = ((List<Map<String, Object>>) list.get("itens")).get(0);
        assertEquals("sem_estoque", first.get("situacao"), "most urgent first");

        Map<String, Object> toBuy = finance.materials("", Map.of("situacao", "comprar"), utils.Page.of(1, 100));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) ((Map<String, Object>) toBuy.get("lista")).get("itens");
        assertTrue(items.stream().allMatch(i -> Stock.TO_BUY.contains(i.get("situacao")) && ((Number) i.get("compra_sugerida")).doubleValue() > 0));

        long id = ((Number) first.get("id_material")).longValue();
        Map<String, Object> detail = new Stock().detail(id, utils.Page.of(1, 10)).orElseThrow();
        assertEquals(90, ((List<?>) detail.get("serie_diaria")).size());
        assertEquals(13, ((List<?>) detail.get("serie_semanal")).size());
        assertEquals(31, ((List<?>) detail.get("projecao_saldo")).size());
    }

    @Test
    @Order(10)
    @SuppressWarnings("unchecked")
    void payrollAnalysisAddsUpAndStatementsExplainTheNet() {
        String m = YearMonth.from(Patient.today()).toString();
        Map<String, Object> all = finance.payroll(m, Map.of(), utils.Page.of(1, 10));
        Map<String, Object> r = (Map<String, Object>) all.get("resumo");
        long count = Sql.number("SELECT COUNT(*) FROM folha_pagamento WHERE competencia = ?", m);
        assertTrue(count > 0);
        Map<String, Object> list = (Map<String, Object>) all.get("lista");
        assertEquals(count, ((Number) list.get("total")).longValue());
        assertEquals(Math.min(10, count), ((List<?>) list.get("itens")).size(), "paged");
        assertEquals(0, dec(r.get("liquido")).compareTo(dec(Sql.one("SELECT SUM(liquido) AS v FROM folha_pagamento WHERE competencia = ?", m).get("v"))));
        assertEquals(0, dec(r.get("fgts")).compareTo(dec(r.get("bruto_clt")).multiply(Payroll.FGTS).setScale(2, java.math.RoundingMode.HALF_UP)));
        assertEquals(0, dec(r.get("custo_empresa")).compareTo(dec(r.get("bruto")).add(dec(r.get("fgts"))).add(dec(r.get("provisoes")))),
                "cost = gross + FGTS + provisions");
        assertEquals(0, dec(r.get("liquido")).compareTo(dec(r.get("pago")).add(dec(r.get("a_pagar")))));

        List<Map<String, Object>> trend = (List<Map<String, Object>>) all.get("serie");
        assertEquals(Payroll.TREND_MONTHS, trend.size());
        assertEquals(0, dec(trend.get(trend.size() - 1).get("custo_empresa")).compareTo(dec(r.get("custo_empresa"))), "last trend point is this month");
        Map<String, Object> next = (Map<String, Object>) all.get("previsao");
        assertEquals(YearMonth.parse(m).plusMonths(1).toString(), next.get("competencia"));
        assertTrue(dec(next.get("custo_empresa")).signum() > 0);

        Map<String, Object> clt = finance.payroll(m, Map.of("vinculo", "clt"), utils.Page.of(1, 100));
        List<Map<String, Object>> cltItems = (List<Map<String, Object>>) ((Map<String, Object>) clt.get("lista")).get("itens");
        assertTrue(!cltItems.isEmpty() && cltItems.stream().allMatch(i -> "clt".equals(i.get("vinculo"))));
        String name = String.valueOf(cltItems.get(0).get("profissional"));
        Map<String, Object> byName = finance.payroll(m, Map.of("q", name.substring(0, 5).toUpperCase()), utils.Page.of(1, 100));
        assertTrue(((Number) ((Map<String, Object>) byName.get("lista")).get("total")).intValue() >= 1, "search ignores case");

        for (Map<String, Object> row : Sql.list("SELECT id_folha FROM folha_pagamento WHERE competencia = ? ORDER BY vinculo, repasse DESC", m)) {
            Map<String, Object> s = new Payroll().statement(((Number) row.get("id_folha")).longValue()).orElseThrow();
            Map<String, Object> item = (Map<String, Object>) s.get("item");
            BigDecimal net = BigDecimal.ZERO;
            for (Map<String, Object> l : (List<Map<String, Object>>) s.get("linhas")) {
                net = net.add(dec(l.get("provento"))).subtract(dec(l.get("desconto")));
            }
            assertEquals(0, net.compareTo(dec(item.get("liquido"))), "statement lines add up to the net of " + item.get("profissional"));
            BigDecimal shares = ((List<Map<String, Object>>) s.get("producao")).stream().map(p -> dec(p.get("repasse"))).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (dec(item.get("repasse")).signum() > 0) {
                assertEquals(0, shares.compareTo(dec(item.get("repasse"))), "production explains the doctor share");
            }
            assertEquals("clt".equals(item.get("vinculo")), dec(s.get("fgts")).signum() > 0);
        }
        assertTrue(new Payroll().statement(999_999).isEmpty());
    }

    @Test
    @Order(11)
    @SuppressWarnings("unchecked")
    void auditFixesPartialPaymentZeroPayrollAndPagedEntries() {
        // Partial payment keeps the rest open in a linked entry.
        Map<String, Object> p = new HashMap<>(Map.of("tipo", "pagar", "categoria", "servico", "descricao", "Manutenção do autoclave",
                "valor", "1000", "vencimento", Patient.today().toString()));
        Finance.Result r = finance.createEntry(p, null);
        assertTrue(r.ok());
        assertTrue(finance.pay(r.id(), Map.of("forma_pagamento", "pix", "valor_pago", "400"), null).ok());
        Map<String, Object> rest = finance.remainderOf(r.id()).orElseThrow();
        assertEquals(0, dec(rest.get("valor")).compareTo(new BigDecimal("600.00")));
        assertEquals("aberto", Sql.one("SELECT status FROM lancamentos WHERE id_lancamento = ?", rest.get("id_lancamento")).get("status"));
        assertTrue(finance.remainderOf(((Number) rest.get("id_lancamento")).longValue()).isEmpty());

        // A payroll item adjusted to zero cancels its payable; raising it again reopens it.
        String m = YearMonth.from(Patient.today()).toString();
        Map<String, Object> clt = Sql.one("SELECT f.id_folha, f.salario_base, f.repasse FROM folha_pagamento f WHERE f.competencia = ? AND f.status = 'aberta' "
                + "AND f.vinculo = 'clt' LIMIT 1", m);
        long item = ((Number) clt.get("id_folha")).longValue();
        String gross = dec(clt.get("salario_base")).add(dec(clt.get("repasse"))).toPlainString();
        assertTrue(finance.adjustPayroll(item, Map.of("adicionais", "0", "descontos", gross), null).ok());
        assertEquals("cancelado", Sql.one("SELECT status FROM lancamentos WHERE origem = 'folha' AND id_origem = ?", item).get("status"));
        assertFalse(finance.payPayroll(item, null).ok(), "nothing to pay");
        assertTrue(finance.adjustPayroll(item, Map.of("descontos", "100"), null).ok());
        Map<String, Object> back = Sql.one("SELECT status, valor FROM lancamentos WHERE origem = 'folha' AND id_origem = ?", item);
        assertEquals("aberto", back.get("status"));
        assertEquals(0, dec(back.get("valor")).compareTo(dec(Sql.one("SELECT liquido FROM folha_pagamento WHERE id_folha = ?", item).get("liquido"))));

        // Entries are paged and the totals cover the whole filter.
        Map<String, Object> page = finance.entries("", "", "", null, "", utils.Page.of(1, 10));
        Map<String, Object> list = (Map<String, Object>) page.get("lista");
        assertEquals(10, ((List<?>) list.get("itens")).size());
        assertEquals(Sql.number("SELECT COUNT(*) FROM lancamentos"), ((Number) list.get("total")).longValue());
        Map<String, Object> totals = (Map<String, Object>) page.get("totais");
        assertEquals(0, dec(totals.get("pagar")).compareTo(dec(Sql.one("SELECT SUM(valor) AS v FROM lancamentos WHERE tipo = 'pagar' AND status <> 'cancelado'").get("v"))));
        Map<String, Object> last = (Map<String, Object>) finance.entries("", "", "", null, "", utils.Page.of(9999, 10)).get("lista");
        assertEquals(last.get("paginas"), last.get("pagina"), "a page past the end serves the last one");
    }

    @Test
    @Order(12)
    @SuppressWarnings("unchecked")
    void cashFlowForecastAddsUp() {
        Map<String, Object> f = new CashFlow().forecast("10.000,00");
        assertEquals(0, dec(f.get("saldo_inicial")).compareTo(new BigDecimal("10000.00")));
        List<Map<String, Object>> h = (List<Map<String, Object>>) f.get("horizontes");
        assertEquals(3, h.size());
        for (Map<String, Object> x : h) {
            assertEquals(0, dec(x.get("saldo_final")).compareTo(new BigDecimal("10000.00").add(dec(x.get("entradas"))).subtract(dec(x.get("saidas")))));
            assertTrue(dec(x.get("menor_saldo")).compareTo(dec(x.get("saldo_final"))) <= 0);
        }
        List<Map<String, Object>> parts = (List<Map<String, Object>>) f.get("componentes");
        BigDecimal in = parts.stream().filter(c -> Boolean.TRUE.equals(c.get("entrada"))).map(c -> dec(c.get("d90"))).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, in.subtract(dec(h.get(2).get("entradas"))).abs().compareTo(new BigDecimal("0.05")) <= 0 ? 0 : 1, "components explain the inflow");
        List<Map<String, Object>> weeks = (List<Map<String, Object>>) f.get("semanas");
        assertEquals(13, weeks.size());
        assertEquals(CashFlow.HORIZON + 1, ((List<?>) f.get("diario")).size());
        assertTrue(dec(parts.stream().filter(c -> "folha".equals(c.get("chave")) || "fgts".equals(c.get("chave"))).map(c -> dec(c.get("d90")))
                .reduce(BigDecimal.ZERO, BigDecimal::add)).signum() > 0, "payroll is part of the forecast");
        assertFalse(((List<?>) f.get("premissas")).isEmpty());
        assertFalse((Boolean) new CashFlow().forecast("").get("saldo_informado"));
    }
}
