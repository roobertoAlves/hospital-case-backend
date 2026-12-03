package models;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import database.Sql;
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
class ConnectedRecordIntegrationTest {

    private static final int PATIENT = 1;
    private static final int ADMIN_USER = 1;
    private static String testDb;
    private static int outsideDoctor;
    private static int outsideDoctorUser;
    private static long emergencyId;

    @BeforeAll
    static void prepare() {
        assumeTrue(TestDatabase.available(), "Database unavailable");
        testDb = TestDatabase.useTemporaryDatabase("hospital_prontuario");
        Map<String, Object> d = Sql.one("SELECT p.id_profissional, p.id_usuario FROM medicos m JOIN profissionais p ON p.id_profissional = m.id_profissional "
                + "WHERE p.id_usuario IS NOT NULL AND NOT EXISTS (SELECT 1 FROM consultas c WHERE c.id_medico = m.id_profissional "
                + "AND c.id_paciente = ?) ORDER BY p.id_profissional LIMIT 1", PATIENT);
        outsideDoctor = ((Number) d.get("id_profissional")).intValue();
        outsideDoctorUser = ((Number) d.get("id_usuario")).intValue();
    }

    @AfterAll
    static void cleanUp() throws Exception {
        if (testDb != null) {
            TestDatabase.discardTemporaryDatabase(testDb);
        }
    }

    @Test
    @Order(1)
    void demoRecordHasEntriesFromOtherProfessionals() {
        List<Map<String, Object>> entries = new ClinicalRecord().entriesOf(PATIENT);
        assertTrue(entries.size() >= 2);
        assertTrue(entries.stream().anyMatch(e -> "medicamento".equals(e.get("tipo")) && "enfermeiro".equals(e.get("autor_tipo"))));
    }

    @Test
    @Order(2)
    void doctorWithoutLinkCannotRecord() {
        assertFalse(ClinicalAccess.doctorCanAccessPatient(outsideDoctor, PATIENT));
        assertFalse(ClinicalRecord.canRecord("medico", outsideDoctor, PATIENT));
    }

    @Test
    @Order(3)
    void emergencyAccessNeedsAReason() {
        ClinicalRecord.Result r = new ClinicalRecord().openEmergency(outsideDoctor, PATIENT, "urgente", outsideDoctorUser, "127.0.0.1");
        assertFalse(r.ok());
        assertTrue(r.errors().containsKey("justificativa"));
    }

    @Test
    @Order(4)
    void emergencyAccessOpensTheRecordAndIsAudited() {
        ClinicalRecord.Result r = new ClinicalRecord().openEmergency(outsideDoctor, PATIENT,
                "Paciente inconsciente no pronto-socorro, preciso das alergias", outsideDoctorUser, "127.0.0.1");
        assertTrue(r.ok(), String.valueOf(r.error()));
        emergencyId = r.id();
        assertTrue(ClinicalAccess.doctorCanAccessPatient(outsideDoctor, PATIENT));
        assertFalse(ClinicalAccess.doctorHasCareLink(outsideDoctor, PATIENT));
        assertNotNull(new ClinicalRecord().activeEmergency(outsideDoctor, PATIENT));
        assertTrue(new ClinicalRecord().accessLog(PATIENT, null, 0, true).stream()
                .anyMatch(a -> Boolean.TRUE.equals(a.get("emergencia"))));
        assertTrue(Sql.number("SELECT COUNT(*) FROM notificacoes WHERE tipo = 'prontuario.quebra_de_vidro'") > 0,
                "administrators are notified");
    }

    @Test
    @Order(5)
    void anyProfessionalInTheCareAddsEntriesThatCannotChange() {
        Map<String, Object> data = new HashMap<>();
        data.put("tipo", "medicamento");
        data.put("titulo", "Adrenalina na emergência");
        data.put("medicamento", "Adrenalina");
        data.put("dose", "0,5 mg");
        data.put("via", "Intramuscular");
        data.put("origem", "emergencia");
        ClinicalRecord.Result r = new ClinicalRecord().addEntry(PATIENT, outsideDoctor, data, outsideDoctorUser);
        assertTrue(r.ok(), String.valueOf(r.errors()));
        assertThrows(RuntimeException.class,
                () -> Sql.execute("UPDATE registros_clinicos SET titulo = 'x' WHERE id_registro = ?", r.id()));
        assertThrows(RuntimeException.class,
                () -> Sql.execute("DELETE FROM registros_clinicos WHERE id_registro = ?", r.id()));
        assertEquals(1, new ClinicalRecord().accessLog(PATIENT, "registros_clinicos", r.id(), true).size());
    }

    @Test
    @Order(6)
    void medicationEntryNeedsTheDrugName() {
        Map<String, Object> data = new HashMap<>();
        data.put("tipo", "medicamento");
        data.put("titulo", "Sem nome");
        ClinicalRecord.Result r = new ClinicalRecord().addEntry(PATIENT, outsideDoctor, data, outsideDoctorUser);
        assertTrue(r.errors().containsKey("medicamento"));
    }

    @Test
    @Order(7)
    void adminReviewsTheEmergencyOnce() {
        assertTrue(new ClinicalRecord().emergencies("pendente").stream()
                .anyMatch(a -> ((Number) a.get("id_acesso")).longValue() == emergencyId));
        assertEquals(null, new ClinicalRecord().review((int) emergencyId, "justificado", ADMIN_USER));
        assertNotNull(new ClinicalRecord().review((int) emergencyId, "indevido", ADMIN_USER));
    }

    @Test
    @Order(8)
    void patientViewHidesIpAndDetails() {
        Map<String, Object> first = new ClinicalRecord().accessLog(PATIENT, null, 0, false).get(0);
        assertFalse(first.containsKey("ip"));
        assertFalse(first.containsKey("detalhes"));
    }
}
