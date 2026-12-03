package utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class OpenApiTest {

    @AfterEach
    void clear() {
        Config.reset();
        Router.clearRouteCache();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> op(Map<String, Object> doc, String path, String method) {
        Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
        Map<String, Object> item = (Map<String, Object>) paths.get(path);
        assertNotNull(item, "rota ausente no Swagger: " + path);
        return (Map<String, Object>) item.get(method);
    }

    @Test
    @SuppressWarnings("unchecked")
    void everyRouteOfRoutesJsonIsDocumentedWithUniqueIds() throws Exception {
        Map<String, Object> doc = OpenApi.build("/app");
        assertEquals("3.0.3", doc.get("openapi"));
        assertEquals("/app", ((Map<String, Object>) ((List<Object>) doc.get("servers")).get(0)).get("url"));

        Map<String, Map<String, Map<String, Object>>> routes = new Router().getRoutes();
        Set<String> ids = new HashSet<>();
        int count = 0;
        for (Map.Entry<String, Map<String, Map<String, Object>>> r : routes.entrySet()) {
            for (String method : r.getValue().keySet()) {
                Map<String, Object> o = op(doc, r.getKey(), method.toLowerCase());
                assertNotNull(o, method + " " + r.getKey());
                assertTrue(ids.add(String.valueOf(o.get("operationId"))), "operationId repetido: " + o.get("operationId"));
                assertFalse(String.valueOf(o.get("summary")).matches("^\\w+\\.\\w+$"), "sem resumo em português: " + method + " " + r.getKey());
                count++;
            }
        }
        assertTrue(count > 150);
    }

    @Test
    @SuppressWarnings("unchecked")
    void accessRulesAndMultipartBodiesComeThrough() throws Exception {
        Map<String, Object> doc = OpenApi.build("/app");

        Map<String, Object> login = op(doc, "/api/auth/login", "post");
        assertEquals(List.of(), login.get("security"), "login é público");

        Map<String, Object> create = op(doc, "/api/exam-catalog", "post");
        String description = String.valueOf(create.get("description"));
        assertTrue(description.contains("`admin`") && description.contains("estrito") && description.contains("exames.catalogo.manage"));
        assertEquals("#/components/requestBodies/ExamCatalogForm", ((Map<String, Object>) create.get("requestBody")).get("$ref"));
        assertTrue(((Map<String, Object>) create.get("responses")).containsKey("201"));
        assertTrue(((Map<String, Object>) create.get("responses")).containsKey("403"));

        Map<String, Object> upload = op(doc, "/api/exam-results", "post");
        Map<String, Object> content = (Map<String, Object>) ((Map<String, Object>) upload.get("requestBody")).get("content");
        assertTrue(content.containsKey("multipart/form-data"));

        Map<String, Object> image = op(doc, "/api/exam-catalog/{id}/image", "get");
        Map<String, Object> ok = (Map<String, Object>) ((Map<String, Object>) image.get("responses")).get("200");
        assertTrue(((Map<String, Object>) ok.get("content")).containsKey("image/jpeg"));
    }
}
