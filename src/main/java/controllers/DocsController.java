package controllers;

import java.io.IOException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import utils.Config;
import utils.OpenApi;

/**
 * OpenAPI document read by Swagger UI (/swagger/). It is the raw OpenAPI JSON, not the
 * {status, data} envelope, because that is the format Swagger tools expect.
 */
@WebServlet(name = "DocsController", urlPatterns = {"/api/docs", "/api/docs/*"})
public class DocsController extends Controller {

    private static final long serialVersionUID = 1L;

    public void openapi(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (!Config.getBoolean("docs.enabled", true)) {
            notFound(response, "Documentação da API desativada.");
            return;
        }
        String json = new com.google.gson.GsonBuilder().disableHtmlEscaping().create()
                .toJson(OpenApi.build(request.getContextPath()));
        byte[] body = json.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        response.setContentType("application/json;charset=UTF-8");
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
    }
}
