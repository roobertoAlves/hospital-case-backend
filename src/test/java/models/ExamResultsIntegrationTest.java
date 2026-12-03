package models;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import database.Sql;
import domain.ExamAttachment;
import java.util.Base64;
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
class ExamResultsIntegrationTest {

    private static final int PATIENT = 1;
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 13};
    private static String testDb;
    private static int performer;
    private static int performerUser;
    private static int pendingExam;
    private static long resultId;

    @BeforeAll
    static void prepare() {
        assumeTrue(TestDatabase.available(), "Database unavailable");
        testDb = TestDatabase.useTemporaryDatabase("hospital_resultados");
        Map<String, Object> d = Sql.one("SELECT p.id_profissional, p.id_usuario FROM medicos m JOIN profissionais p ON p.id_profissional = m.id_profissional "
                + "WHERE p.id_usuario IS NOT NULL AND NOT EXISTS (SELECT 1 FROM consultas c WHERE c.id_medico = m.id_profissional AND c.id_paciente = ?) "
                + "AND NOT EXISTS (SELECT 1 FROM exames_agendados x WHERE x.id_executante = m.id_profissional) ORDER BY p.id_profissional LIMIT 1", PATIENT);
        performer = ((Number) d.get("id_profissional")).intValue();
        performerUser = ((Number) d.get("id_usuario")).intValue();
        pendingExam = ((Number) Sql.one("SELECT id_exame_agendado FROM exames_agendados WHERE id_paciente = ? AND status = 'agendado' "
                + "AND id_tipo_exame = 6", PATIENT).get("id_exame_agendado")).intValue();
    }

    @AfterAll
    static void cleanUp() throws Exception {
        if (testDb != null) {
            TestDatabase.discardTemporaryDatabase(testDb);
        }
    }

    private static Map<String, Object> payload(String report, byte[] file, String name) {
        Map<String, Object> m = new HashMap<>();
        m.put("id_exame_agendado", pendingExam);
        m.put("laudo", report);
        m.put("conclusao", "Ritmo sinusal, sem alterações.");
        if (file != null) {
            m.put("anexos", List.of(Map.of("nome", name, "base64", "data:image/png;base64," + Base64.getEncoder().encodeToString(file))));
        }
        return m;
    }

    @Test
    @Order(1)
    void demoDataHasResultsWithAttachmentsAndAHeldOne() {
        List<Map<String, Object>> all = new ExamResults().ofPatient(PATIENT);
        assertTrue(all.size() >= 3);
        assertTrue(all.stream().anyMatch(r -> !((List<?>) r.get("anexos")).isEmpty()));
        List<Map<String, Object>> portal = new ExamResults().forPortal(PATIENT);
        assertEquals(all.size() - 1, portal.size(), "a sorologia fica retida até o médico liberar");
    }

    @Test
    @Order(2)
    void fileTypeComesFromContentNotFromName() {
        assertEquals("image/png", ExamAttachment.detectType(PNG));
        assertEquals("application/pdf", ExamAttachment.detectType("%PDF-1.4".getBytes()));
        assertEquals(null, ExamAttachment.detectType("MZ executable".getBytes()));
        ExamResults.Result r = new ExamResults().register(performer, payload("Traçado de 12 derivações.", "MZ fake".getBytes(), "ecg.png"), performerUser);
        assertFalse(r.ok());
        assertTrue(r.errors().containsKey("anexos"));
    }

    @Test
    @Order(3)
    void performerWithoutLinkRegistersAndGainsAccess() {
        assertFalse(ClinicalAccess.doctorCanAccessPatient(performer, PATIENT));
        ExamResults.Result r = new ExamResults().register(performer, payload("Traçado de 12 derivações, FC 72 bpm.", PNG, "ecg.png"), performerUser);
        assertTrue(r.ok(), String.valueOf(r.error()) + r.errors());
        resultId = r.id();
        assertTrue(ClinicalAccess.doctorCanAccessPatient(performer, PATIENT));
        Map<String, Object> exam = Sql.one("SELECT status, id_executante FROM exames_agendados WHERE id_exame_agendado = ?", pendingExam);
        assertEquals("realizado", exam.get("status"));
        assertEquals(performer, ((Number) exam.get("id_executante")).intValue());
        assertEquals(1L, Sql.number("SELECT COUNT(*) FROM registros_clinicos WHERE id_exame_agendado = ? AND tipo = 'resultado_exame'", pendingExam));
        assertEquals(1L, Sql.number("SELECT COUNT(*) FROM auditoria WHERE acao = 'exame.resultado.anexado' AND id_entidade = ?", resultId));
    }

    @Test
    @Order(4)
    void attachmentIsStoredIntactWithHash() {
        Map<String, Object> result = new ExamResults().ofPatient(PATIENT).stream()
                .filter(x -> ((Number) x.get("id_resultado")).longValue() == resultId).findFirst().orElseThrow();
        Map<?, ?> meta = (Map<?, ?>) ((List<?>) result.get("anexos")).get(0);
        ExamAttachment a = new ExamResults().attachment(((Number) meta.get("id_anexo")).longValue()).orElseThrow();
        assertArrayEquals(PNG, a.getContent());
        assertEquals(ExamAttachment.sha256(PNG), a.getSha256());
        assertEquals(PATIENT, a.getPatientId());
    }

    @Test
    @Order(5)
    void secondMainReportIsRefusedButComplementIsAccepted() {
        ExamResults.Result again = new ExamResults().register(performer, payload("Outro laudo para o mesmo exame.", null, null), performerUser);
        assertFalse(again.ok());
        Map<String, Object> p = payload("Complemento: comparado com ECG anterior, sem mudanças.", null, null);
        p.put("complementa_id", resultId);
        ExamResults.Result complement = new ExamResults().register(performer, p, performerUser);
        assertTrue(complement.ok(), String.valueOf(complement.error()));
    }

    @Test
    @Order(6)
    void anotherProfessionalCannotReportAnExamDoneBySomeoneElse() {
        int other = ((Number) Sql.one("SELECT id_profissional FROM medicos WHERE id_profissional <> ? LIMIT 1", performer)
                .get("id_profissional")).intValue();
        Map<String, Object> p = payload("Laudo de quem não fez o exame.", null, null);
        p.put("complementa_id", resultId);
        assertFalse(new ExamResults().register(other, p, 1).ok());
    }

    @Test
    @Order(7)
    void heldResultIsReleasedOnlyByRequesterOrPerformer() {
        Map<String, Object> held = Sql.one("SELECT id_resultado, id_executante FROM resultados_exame WHERE liberado_portal = 0 AND id_paciente = ?", PATIENT);
        assertNotNull(held);
        int heldId = ((Number) held.get("id_resultado")).intValue();
        assertFalse(new ExamResults().release(heldId, performer, performerUser).ok());
        ExamResults.Result ok = new ExamResults().release(heldId, ((Number) held.get("id_executante")).intValue(), 1);
        assertTrue(ok.ok(), String.valueOf(ok.error()));
        assertTrue(ExamResults.releasedToPatient(heldId));
        assertFalse(new ExamResults().release(heldId, ((Number) held.get("id_executante")).intValue(), 1).ok());
    }

    @Test
    @Order(8)
    void resultsAndAttachmentsAreProtectedByTriggers() {
        assertThrows(RuntimeException.class, () -> Sql.execute("DELETE FROM resultados_exame WHERE id_resultado = ?", resultId));
        assertThrows(RuntimeException.class, () -> Sql.execute("UPDATE anexos_exame SET nome_original = 'x' WHERE id_resultado = ?", resultId));
    }

    @Test
    @Order(9)
    void futureExamCannotHaveAResult() {
        Map<String, Object> p = new HashMap<>();
        long future = Sql.number("SELECT COUNT(*) FROM exames_agendados WHERE data_hora > NOW() + INTERVAL 1 DAY AND status = 'agendado'");
        assumeTrue(future > 0, "no future exam in demo data");
        p.put("id_exame_agendado", Sql.one("SELECT id_exame_agendado FROM exames_agendados WHERE data_hora > NOW() + INTERVAL 1 DAY "
                + "AND status = 'agendado' LIMIT 1").get("id_exame_agendado"));
        p.put("laudo", "Laudo antecipado não é permitido.");
        assertFalse(new ExamResults().register(performer, p, performerUser).ok());
    }
}
