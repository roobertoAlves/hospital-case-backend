package models;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import database.Sql;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import support.TestDatabase;

class VerificationIntegrationTest {

    private static String testDb;

    @BeforeAll
    static void prepare() {
        assumeTrue(TestDatabase.available(), "Database unavailable");
        testDb = TestDatabase.useTemporaryDatabase("hospital_verificacao");
    }

    @AfterAll
    static void cleanUp() throws Exception {
        if (testDb != null) {
            TestDatabase.discardTemporaryDatabase(testDb);
        }
    }

    @Test
    void codesAreStableRandomAndRevealNoClinicalData() {
        assertEquals("M. S. S.", DocumentVerification.initials("Maria da Silva Souza"));
        assertEquals("ABCD-2345-EFGH", DocumentVerification.format("ABCD2345EFGH"));
        assertNotEquals(DocumentVerification.newCode(), DocumentVerification.newCode());
        assertTrue(DocumentVerification.newCode().matches("[" + DocumentVerification.ALPHABET + "]{12}"));

        Map<String, Object> rx = Sql.one("SELECT id_receita FROM receitas WHERE status = 'emitida' ORDER BY id_receita LIMIT 1");
        assumeTrue(rx != null, "demo prescription");
        long id = ((Number) rx.get("id_receita")).longValue();
        String code = DocumentVerification.codeFor("receita", id);
        assertEquals(code, DocumentVerification.codeFor("receita", id), "same document, same code");
        assertEquals(1, Sql.number("SELECT COUNT(*) FROM documentos_verificacao WHERE tipo = 'receita' AND id_referencia = ?", id));

        DocumentVerification v = new DocumentVerification();
        Map<String, Object> r = v.verify(code.toLowerCase().replace("-", " ")).orElseThrow();
        assertEquals("receita", r.get("tipo"));
        assertEquals(Boolean.TRUE, r.get("valido"));
        assertTrue(String.valueOf(r.get("paciente")).matches("([A-ZÀ-Ú]\\. ?)+"), "only initials: " + r.get("paciente"));
        String all = r.toString().toLowerCase();
        assertFalse(all.contains("cpf") || all.contains("cid") || all.contains("medicamento") || all.contains("posologia"));
        assertEquals(1L, ((Number) v.verify(code).orElseThrow().get("consultas_anteriores")).longValue(), "counts checks");

        Sql.execute("UPDATE receitas SET status = 'cancelada', cancelada_em = NOW(), motivo_cancelamento = 'teste' WHERE id_receita = ?", id);
        assertEquals(Boolean.FALSE, v.verify(code).orElseThrow().get("valido"), "cancelled documents show as invalid");

        assertTrue(v.verify("AAAA-AAAA-AAAA").isEmpty());
        assertTrue(v.verify("curto").isEmpty());
        assertTrue(v.verify(null).isEmpty());

        Map<String, Object> cert = Sql.one("SELECT a.id_atestado, c.id_paciente FROM atestados a JOIN consultas c ON c.id_consulta = a.id_consulta LIMIT 1");
        if (cert != null) {
            Map<String, Object> printed = new Certificate().forPatientPrint(((Number) cert.get("id_atestado")).intValue(), ((Number) cert.get("id_paciente")).intValue());
            Map<String, Object> checked = v.verify(String.valueOf(printed.get("codigo_verificacao"))).orElseThrow();
            assertEquals("atestado", checked.get("tipo"));
            assertFalse(checked.toString().contains(String.valueOf(printed.get("cid10"))) && printed.get("cid10") != null, "no CID");
            assertTrue(((List<?>) checked.get("detalhes")).size() >= 1);
        }
    }
}
