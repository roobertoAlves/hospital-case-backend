package dao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import domain.Specialty;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import support.TestDatabase;

class SpecialtyDAOIntegrationTest {

    private static String testDb;
    private final SpecialtyDAO dao = new SpecialtyDAO();

    @BeforeAll
    static void prepare() {
        assumeTrue(TestDatabase.available(), "Database unavailable");
        testDb = TestDatabase.useTemporaryDatabase("hospital_dao");
    }

    @AfterAll
    static void cleanUp() throws Exception {
        if (testDb != null) {
            TestDatabase.discardTemporaryDatabase(testDb);
        }
    }

    @Test
    void beanValidatesItsOwnFields() {
        Specialty s = new Specialty();
        s.setName("  ab ");
        assertTrue(s.validate().containsKey("nome"));
        s.setName("Medicina do Sono");
        assertTrue(s.validate().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> s.setId(-1L));
    }

    @Test
    void crudThroughGenericDao() {
        GenericDAO<Specialty, Long> generic = dao;
        Specialty s = new Specialty();
        s.setName("Teste DAO " + System.nanoTime());
        s.setDescription("criada pelo teste");
        generic.insert(s);
        assertFalse(s.isNew());

        Specialty read = generic.findById(s.getId()).orElseThrow();
        assertEquals(s.getName(), read.getName());
        assertTrue(dao.nameTaken(s.getName(), 0));
        assertFalse(dao.nameTaken(s.getName(), s.getId()));

        read.setDescription("alterada");
        assertTrue(generic.update(read));
        assertEquals("alterada", generic.findById(s.getId()).orElseThrow().getDescription());

        dao.setActive(s.getId(), false);
        assertFalse(dao.findActive().stream().anyMatch(x -> x.getId().equals(s.getId())));

        assertTrue(generic.delete(s.getId()));
        assertTrue(generic.findById(s.getId()).isEmpty());
    }
}
