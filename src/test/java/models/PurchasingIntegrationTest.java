package models;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import database.Sql;
import java.math.BigDecimal;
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
import utils.Page;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PurchasingIntegrationTest {

    private static String testDb;
    private static final int FINANCE = 22;
    private static final int DOCTOR = 32;
    private final Purchasing purchasing = new Purchasing();

    @BeforeAll
    static void prepare() {
        assumeTrue(TestDatabase.available(), "Database unavailable");
        testDb = TestDatabase.useTemporaryDatabase("hospital_compras");
    }

    @AfterAll
    static void cleanUp() throws Exception {
        if (testDb != null) {
            TestDatabase.discardTemporaryDatabase(testDb);
        }
    }

    private static int portalUser() {
        return (int) Sql.number("SELECT id_usuario FROM usuarios WHERE email = 'fornecedor@hospital.local'");
    }

    private static BigDecimal dec(Object v) {
        return new BigDecimal(v.toString());
    }

    private static Map<String, Object> checklist(boolean all) {
        Map<String, Object> c = new HashMap<>();
        for (Object[] item : Purchasing.CHECKLIST) {
            c.put((String) item[0], all || !"afe_anvisa".equals(item[0]));
        }
        return c;
    }

    @Test
    @Order(1)
    void cnpjAndPermissions() {
        assertTrue(Purchasing.validCnpj("12.345.678/0001-95"));
        assertFalse(Purchasing.validCnpj("12345678000196"));
        assertFalse(Purchasing.validCnpj("11111111111111"));
        assertEquals(1, Sql.number("SELECT COUNT(*) FROM grupos g JOIN grupos_permissoes gp ON gp.id_grupo = g.id_grupo JOIN permissoes p "
                + "ON p.id_permissao = gp.id_permissao WHERE g.nome = 'fornecedor'"), "the supplier group sees only its portal");
        assertEquals(2, Sql.number("SELECT COUNT(*) FROM grupos g JOIN grupos_permissoes gp ON gp.id_grupo = g.id_grupo JOIN permissoes p "
                + "ON p.id_permissao = gp.id_permissao WHERE p.codigo = 'compras.solicitar'"));
    }

    @Test
    @Order(2)
    @SuppressWarnings("unchecked")
    void supplierQualificationByInspection() {
        Map<String, Object> p = new HashMap<>(Map.of("razao_social", "Teste Suprimentos Ltda.", "cnpj", "11.222.333/0001-81",
                "email", "teste@suprimentos.exemplo", "uf", "SP"));
        Finance.Result created = purchasing.saveSupplier(null, p, FINANCE);
        assertTrue(created.ok(), String.valueOf(created.errors()));
        long id = created.id();
        assertTrue(purchasing.saveSupplier(null, p, FINANCE).errors().containsKey("cnpj"), "CNPJ is unique");

        Map<String, Object> order = new HashMap<>(Map.of("id_fornecedor", id, "itens", List.of(Map.of("id_material", 11, "quantidade", 10, "preco_unitario", "5.00"))));
        assertTrue(purchasing.createOrder(order, FINANCE).errors().containsKey("id_fornecedor"), "pending supplier gets no orders");

        assertTrue(purchasing.inspect(id, Map.of("checklist", checklist(false)), FINANCE).errors().containsKey("observacoes"), "gaps need a note");
        assertTrue(purchasing.inspect(id, Map.of("checklist", checklist(false), "observacoes", "Falta a AFE."), FINANCE).ok());
        assertEquals("em_vistoria", purchasing.supplier(id).orElseThrow().get("status"));
        assertTrue(purchasing.setStatus(id, "habilitado", "", FINANCE).error() != null, "no valid approved inspection");

        assertTrue(purchasing.inspect(id, Map.of("checklist", checklist(true)), FINANCE).ok());
        Map<String, Object> s = purchasing.supplier(id).orElseThrow();
        assertEquals("habilitado", s.get("status"));
        assertEquals(Boolean.TRUE, s.get("apto"));
        assertEquals(2, ((List<?>) s.get("vistorias")).size());
        assertEquals(Boolean.TRUE, ((Map<String, Object>) ((List<Map<String, Object>>) s.get("vistorias")).get(0).get("checklist")).get("afe_anvisa"));

        assertTrue(purchasing.setStatus(id, "suspenso", "Atraso", FINANCE).ok());
        assertTrue(purchasing.createOrder(order, FINANCE).errors().containsKey("id_fornecedor"), "suspended supplier gets no orders");
        assertTrue(purchasing.setStatus(id, "habilitado", "", FINANCE).ok());

        Purchasing.Access a = purchasing.createAccess(id, FINANCE);
        assertTrue(a.result().ok());
        assertEquals(12, a.password().length());
        assertEquals(1, Sql.number("SELECT COUNT(*) FROM usuarios_grupos ug JOIN grupos g ON g.id_grupo = ug.id_grupo WHERE ug.id_usuario = ? AND g.nome = 'fornecedor'",
                a.result().id()));
        assertEquals(id, Purchasing.supplierOf((int) a.result().id()));
        assertTrue(purchasing.createAccess(id, FINANCE).result().error() != null, "only one access per supplier");
    }

    @Test
    @Order(3)
    @SuppressWarnings("unchecked")
    void orderNegotiationFeeAndReceiving() {
        long supplier = 1;
        long stockBefore = dec(Sql.one("SELECT estoque_atual FROM materiais WHERE id_material = 7").get("estoque_atual")).longValue();
        Map<String, Object> request = new HashMap<>(Map.of("id_material", 7, "quantidade", 50, "urgencia", "cirurgia", "motivo", "Cirurgia eletiva",
                "necessario_ate", Patient.today().plusDays(10).toString()));
        Finance.Result req = purchasing.createRequest(request, DOCTOR);
        assertTrue(req.ok(), String.valueOf(req.errors()));
        request.remove("necessario_ate");
        assertTrue(purchasing.createRequest(request, DOCTOR).errors().containsKey("necessario_ate"), "surgery needs a date");

        Map<String, Object> p = new HashMap<>(Map.of("id_fornecedor", supplier, "solicitacoes", List.of(req.id()),
                "itens", List.of(Map.of("id_material", 7, "quantidade", 100, "preco_unitario", "4.00"), Map.of("id_material", 12, "quantidade", 50, "preco_unitario", "2.00"))));
        Finance.Result created = purchasing.createOrder(p, FINANCE);
        assertTrue(created.ok(), String.valueOf(created.errors()));
        long id = created.id();
        assertEquals("em_compra", Sql.one("SELECT status FROM solicitacoes_materiais WHERE id_solicitacao = ?", req.id()).get("status"));
        assertTrue(purchasing.order(id, supplier).isEmpty(), "supplier does not see drafts");
        assertTrue(purchasing.message(id, null, "Oi", FINANCE).error() != null, "no chat on drafts");
        assertTrue(purchasing.send(id, FINANCE).ok());
        assertTrue(purchasing.order(id, 2L).isEmpty(), "other suppliers do not see it");

        Map<String, Object> o = purchasing.order(id, supplier).orElseThrow();
        List<Map<String, Object>> items = (List<Map<String, Object>>) o.get("itens_lista");
        Object soro = items.stream().filter(i -> ((Number) i.get("id_material")).intValue() == 7).findFirst().orElseThrow().get("id_item");
        assertTrue(purchasing.supplierPropose(supplier, id, Map.of("itens", List.of(Map.of("id_item", soro, "preco_proposto", "4.50")), "mensagem",
                "Reajuste do fabricante.", "prazo_entrega_dias", 3), portalUser()).ok());
        o = purchasing.order(id, null).orElseThrow();
        assertEquals("em_negociacao", o.get("status"));
        assertEquals(0, dec(o.get("valor_proposto")).compareTo(new BigDecimal("550.00")));
        assertTrue(purchasing.message(id, null, "Fechamos em 4,50.", FINANCE).ok());
        assertTrue(purchasing.receive(id, Map.of(), FINANCE).error() != null, "cannot receive before acceptance");

        assertTrue(purchasing.acceptProposal(id, FINANCE).ok());
        o = purchasing.order(id, null).orElseThrow();
        assertEquals("aceito", o.get("status"));
        assertEquals(0, dec(o.get("valor_total")).compareTo(new BigDecimal("550.00")));
        assertEquals(0, dec(o.get("valor_taxa")).compareTo(new BigDecimal("5.50")), "1% platform fee paid by the supplier");
        assertEquals(Patient.today().plusDays(3).toString(), String.valueOf(o.get("entrega_prevista")).substring(0, 10));
        assertEquals(5, ((List<?>) o.get("mensagens")).size(), "sent, counter-offer (message + note), clinic reply, accepted");

        assertTrue(purchasing.receive(id, Map.of("documento", "NF 123"), FINANCE).ok());
        assertEquals(stockBefore + 100, dec(Sql.one("SELECT estoque_atual FROM materiais WHERE id_material = 7").get("estoque_atual")).longValue());
        Map<String, Object> entry = Sql.one("SELECT l.tipo, l.valor, l.categoria, l.status FROM lancamentos l JOIN pedidos_compra o ON o.id_lancamento = l.id_lancamento "
                + "WHERE o.id_pedido = ?", id);
        assertNotNull(entry);
        assertEquals("pagar", entry.get("tipo"));
        assertEquals(0, dec(entry.get("valor")).compareTo(new BigDecimal("550.00")));
        assertEquals("atendida", Sql.one("SELECT status FROM solicitacoes_materiais WHERE id_solicitacao = ?", req.id()).get("status"));
        assertEquals(1, Sql.number("SELECT COUNT(*) FROM estoque_movimentos WHERE id_material = 7 AND tipo = 'entrada' AND motivo = ?", "Pedido de compra #" + id));
        assertTrue(purchasing.receive(id, Map.of(), FINANCE).error() != null, "received only once");
    }

    @Test
    @Order(4)
    void supplierRefusalAndRequests() {
        Map<String, Object> o = purchasing.order(2, 2L).orElseThrow();
        assertEquals("enviado", o.get("status"));
        assertTrue(purchasing.supplierRefuse(2, 2, "no", portalUser()).errors().containsKey("motivo"));
        assertTrue(purchasing.supplierRefuse(2, 2, "Sem estoque do item.", portalUser()).ok());
        assertTrue(purchasing.supplierAccept(2, 2, portalUser()).error() != null, "refused orders are closed");

        Map<String, Object> mine = purchasing.requests(Map.of(), Page.of(1, 10), DOCTOR);
        assertTrue(((Number) ((Map<?, ?>) mine.get("lista")).get("total")).intValue() >= 1);
        long open = Sql.number("SELECT id_solicitacao FROM solicitacoes_materiais WHERE status = 'aberta' ORDER BY id_solicitacao LIMIT 1");
        assertTrue(purchasing.answerRequest(open, Map.of("decisao", "recusada"), FINANCE).errors().containsKey("resposta"));
        assertTrue(purchasing.answerRequest(open, Map.of("decisao", "recusada", "resposta", "Temos no estoque central."), FINANCE).ok());
        assertTrue(purchasing.answerRequest(open, Map.of("decisao", "aprovada"), FINANCE).error() != null, "answered requests are closed");
    }
}
