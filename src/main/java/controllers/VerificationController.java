package controllers;

import java.io.IOException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import models.DocumentVerification;
import utils.RequestHelper;

/** Public check of a document code (no session): minimal data only, never clinical content. */
@WebServlet(name = "VerificationController", urlPatterns = {"/api/public/verify/*"})
public class VerificationController extends Controller {

    private static final long serialVersionUID = 1L;

    public void verify(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String code = RequestHelper.getRouteParams(request).get("codigo");
        var found = new DocumentVerification().verify(code);
        if (found.isEmpty()) {
            notFound(response, "Código não encontrado. Confira os 12 caracteres impressos no documento.");
            return;
        }
        jsonSuccess(response, found.get(), null);
    }
}
