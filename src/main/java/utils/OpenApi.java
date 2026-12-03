package utils;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds the OpenAPI 3 document shown by Swagger UI. Paths, methods, session, groups and
 * permissions come from routes.json, so the documentation always matches what the Router
 * enforces; WEB-INF/etc/openapi-docs.json only adds Portuguese summaries and the request
 * bodies of the main endpoints.
 */
public final class OpenApi {

    private static final Gson GSON = new Gson();
    private static final Type MAP = new TypeToken<LinkedHashMap<String, Object>>() {}.getType();
    private static final Type ROUTES = new TypeToken<LinkedHashMap<String, LinkedHashMap<String, LinkedHashMap<String, Object>>>>() {}.getType();
    private static final Pattern PATH_PARAM = Pattern.compile("\\{(\\w+)}");

    private OpenApi() {
    }

    public static Map<String, Object> build(String serverUrl) throws IOException {
        Map<String, Map<String, Map<String, Object>>> routes = GSON.fromJson(
                Config.readResourceText(Config.getString("paths.routes", "WEB-INF/etc/routes.json")), ROUTES);
        Map<String, Object> docs = GSON.fromJson(Config.readResourceText("WEB-INF/etc/openapi-docs.json"), MAP);
        return build(routes, docs, serverUrl);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> build(Map<String, Map<String, Map<String, Object>>> routes, Map<String, Object> docs, String serverUrl) {
        Map<String, Object> tags = map(docs.get("tags"));
        Map<String, Object> summaries = map(docs.get("summaries"));
        Map<String, Object> overrides = map(docs.get("operations"));
        Set<String> binary = new HashSet<>(docs.get("binary") instanceof Collection<?> c ? (Collection<String>) c : List.of());

        Map<String, Object> paths = new TreeMap<>();
        Map<String, String> usedTags = new LinkedHashMap<>();
        Set<String> operationIds = new HashSet<>();
        for (Map.Entry<String, Map<String, Map<String, Object>>> route : routes.entrySet()) {
            Map<String, Object> item = new LinkedHashMap<>();
            for (Map.Entry<String, Map<String, Object>> method : route.getValue().entrySet()) {
                String verb = method.getKey().toLowerCase();
                Map<String, Object> cfg = method.getValue();
                String controller = String.valueOf(cfg.getOrDefault("controller", "")).replace("Controller", "");
                String action = String.valueOf(cfg.getOrDefault("action", ""));
                String key = controller + "." + action;
                List<String> tag = tagOf(tags, controller);
                usedTags.putIfAbsent(tag.get(0), tag.get(1));

                Map<String, Object> op = new LinkedHashMap<>();
                op.put("tags", List.of(tag.get(0)));
                op.put("summary", String.valueOf(summaries.getOrDefault(key, key)));
                op.put("operationId", uniqueId(operationIds, (controller.isEmpty() ? "query" : controller) + "_" + (action.isEmpty() ? "declarative" : action)));
                op.put("description", access(cfg));
                List<Object> params = pathParams(route.getKey());
                if (!params.isEmpty()) {
                    op.put("parameters", params);
                }
                boolean session = session(cfg);
                if ("post".equals(verb)) {
                    op.put("requestBody", Map.of("content", Map.of("application/json",
                            Map.of("schema", Map.of("type", "object", "additionalProperties", true)))));
                }
                op.put("responses", responses(session, "post".equals(verb), binary.contains(key) || "file".equals(cfg.get("responseType"))));
                if (!session) {
                    op.put("security", List.of());
                } else if ("post".equals(verb)) {
                    op.put("security", List.of(Map.of("sessionCookie", List.of(), "csrfToken", List.of())));
                }
                Object extra = overrides.get(verb.toUpperCase() + " " + route.getKey());
                if (extra instanceof Map<?, ?> m) {
                    merge(op, (Map<String, Object>) m);
                }
                item.put(verb, op);
            }
            paths.put(route.getKey(), item);
        }

        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("openapi", "3.0.3");
        doc.put("info", docs.get("info"));
        doc.put("servers", List.of(Map.of("url", serverUrl, "description", "Este servidor")));
        List<Object> tagList = new ArrayList<>();
        usedTags.forEach((name, description) -> tagList.add(Map.of("name", name, "description", description)));
        doc.put("tags", tagList);
        doc.put("paths", paths);
        doc.put("components", components());
        doc.put("security", List.of(Map.of("sessionCookie", List.of())));
        return doc;
    }

    private static List<String> tagOf(Map<String, Object> tags, String controller) {
        Object t = tags.get(controller);
        if (t instanceof List<?> l && l.size() == 2) {
            return List.of(String.valueOf(l.get(0)), String.valueOf(l.get(1)));
        }
        return List.of(controller.isEmpty() ? "Outros" : controller, "");
    }

    private static String uniqueId(Set<String> used, String base) {
        String id = base;
        for (int i = 2; !used.add(id); i++) {
            id = base + "_" + i;
        }
        return id;
    }

    private static boolean session(Map<String, Object> cfg) {
        return cfg.get("session") instanceof Map<?, ?> s && Boolean.TRUE.equals(s.get("required"));
    }

    /** Human-readable access rule, taken from the same keys the Router checks. */
    private static String access(Map<String, Object> cfg) {
        if (!session(cfg)) {
            return "**Acesso:** público (não exige sessão).";
        }
        StringBuilder sb = new StringBuilder("**Acesso:** exige sessão");
        List<String> groups = strings(cfg.get("groups"));
        if (!groups.isEmpty()) {
            sb.append("; grupos: `").append(String.join("`, `", groups)).append('`');
            sb.append(Boolean.TRUE.equals(cfg.get("strictGroup")) ? " (estrito: nem o admin passa sem pertencer ao grupo)" : "");
        } else {
            sb.append("; qualquer perfil logado");
        }
        List<String> perms = strings(cfg.get("permissions"));
        if (!perms.isEmpty()) {
            sb.append("; permissão: `").append(String.join("`, `", perms)).append('`');
        }
        return sb.append(". Sem o perfil exigido a resposta é **403** em JSON.").toString();
    }

    private static List<Object> pathParams(String path) {
        List<Object> out = new ArrayList<>();
        Matcher m = PATH_PARAM.matcher(path);
        while (m.find()) {
            String name = m.group(1);
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("name", name);
            p.put("in", "path");
            p.put("required", true);
            p.put("schema", "hash".equals(name) ? Map.of("type", "string") : Map.of("type", "integer"));
            out.add(p);
        }
        return out;
    }

    private static Map<String, Object> responses(boolean session, boolean post, boolean binaryBody) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("200", binaryBody
                ? Map.of("description", "Bytes do arquivo com o Content-Type real", "content",
                        Map.of("application/octet-stream", Map.of("schema", Map.of("type", "string", "format", "binary"))))
                : Map.of("description", "Sucesso", "content", Map.of("application/json", Map.of("schema", ref("Success")))));
        if (post) {
            r.put("422", errorRef("Validação: `details` traz a mensagem de cada campo"));
        }
        if (session) {
            r.put("401", errorRef("Sem sessão ou sessão expirada"));
            r.put("403", errorRef("Perfil sem permissão ou token CSRF inválido"));
        }
        r.put("404", errorRef("Não encontrado"));
        return r;
    }

    private static Map<String, Object> errorRef(String description) {
        return Map.of("description", description, "content", Map.of("application/json", Map.of("schema", ref("Error"))));
    }

    private static Map<String, Object> ref(String schema) {
        return Map.of("$ref", "#/components/schemas/" + schema);
    }

    private static Map<String, Object> components() {
        Map<String, Object> schemas = new LinkedHashMap<>();
        schemas.put("Success", Map.of("type", "object", "properties", Map.of(
                "status", Map.of("type", "string", "example", "success"),
                "code", Map.of("type", "integer", "example", 200),
                "message", Map.of("type", "string", "nullable", true, "example", "Operação realizada com sucesso."),
                "data", Map.of("nullable", true, "description", "Conteúdo da resposta"))));
        schemas.put("Error", Map.of("type", "object", "properties", Map.of(
                "status", Map.of("type", "string", "example", "error"),
                "code", Map.of("type", "integer", "example", 403),
                "error", Map.of("type", "string", "example", "ERR_FORBIDDEN_GROUP"),
                "message", Map.of("type", "string", "example", "Você não pertence ao grupo autorizado para acessar esta funcionalidade."),
                "details", Map.of("type", "object", "nullable", true, "additionalProperties", Map.of("type", "string")))));

        Map<String, Object> catalogProps = new LinkedHashMap<>();
        catalogProps.put("nome", Map.of("type", "string", "example", "Raio-X de punho"));
        catalogProps.put("codigo", Map.of("type", "string", "example", "IMG-099"));
        catalogProps.put("categoria", Map.of("type", "string", "example", "imagem"));
        catalogProps.put("id_local", Map.of("type", "integer", "example", 1));
        catalogProps.put("duracao_min", Map.of("type", "integer", "example", 15));
        catalogProps.put("preparo", Map.of("type", "string"));
        catalogProps.put("descricao", Map.of("type", "string"));
        catalogProps.put("exige_pedido", Map.of("type", "string", "enum", List.of("0", "1")));
        catalogProps.put("imagem", Map.of("type", "string", "format", "binary", "description", "JPG, PNG ou WEBP até 3 MB (conferido pelo conteúdo)"));
        catalogProps.put("remover_imagem", Map.of("type", "string", "enum", List.of("0", "1")));
        Map<String, Object> bodies = Map.of("ExamCatalogForm", Map.of("required", true, "content", Map.of("multipart/form-data",
                Map.of("schema", Map.of("type", "object", "required", List.of("nome", "codigo", "categoria", "id_local", "duracao_min"),
                        "properties", catalogProps)))));

        Map<String, Object> security = new LinkedHashMap<>();
        security.put("sessionCookie", Map.of("type", "apiKey", "in", "cookie", "name", "JSESSIONID",
                "description", "Criado pelo login. O navegador envia sozinho."));
        security.put("csrfToken", Map.of("type", "apiKey", "in", "header", "name", "X-CSRF-Token",
                "description", "Exigido em todo POST. Esta página busca o token em /api/auth/session e o envia sozinha."));

        Map<String, Object> c = new LinkedHashMap<>();
        c.put("schemas", schemas);
        c.put("requestBodies", bodies);
        c.put("securitySchemes", security);
        return c;
    }

    @SuppressWarnings("unchecked")
    private static void merge(Map<String, Object> target, Map<String, Object> extra) {
        for (Map.Entry<String, Object> e : extra.entrySet()) {
            Object current = target.get(e.getKey());
            if ("responses".equals(e.getKey()) && current instanceof Map<?, ?> cur && e.getValue() instanceof Map<?, ?> add) {
                Map<String, Object> merged = new LinkedHashMap<>((Map<String, Object>) cur);
                merged.putAll((Map<String, Object>) add);
                target.put("responses", merged);
            } else if ("description".equals(e.getKey()) && current != null) {
                target.put("description", e.getValue() + "\n\n" + current);
            } else {
                target.put(e.getKey(), e.getValue());
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private static List<String> strings(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof Collection<?> c) {
            c.forEach(v -> out.add(String.valueOf(v)));
        }
        return out;
    }
}
