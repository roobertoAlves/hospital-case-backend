package controllers;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import models.Finance;
import models.Notifications;
import models.Purchasing;
import utils.JsonResponse;
import utils.RequestHelper;

/**
 * Suppliers and purchasing. Three audiences, each limited in routes.json:
 * Finance ({@code /api/purchasing/*}), clinicians asking for materials ({@code /api/material-requests})
 * and the supplier portal ({@code /api/supplier/*}, scoped to the supplier of the signed-in user).
 */
@WebServlet(name = "PurchasingController", urlPatterns = {"/api/purchasing/*", "/api/material-requests", "/api/material-requests/*", "/api/supplier/*"})
public class PurchasingController extends Controller {

    private static final long serialVersionUID = 1L;

    private static Integer user(HttpServletRequest request) {
        int id = RequestHelper.getSessionUserId(request);
        return id > 0 ? id : null;
    }

    private static long id(HttpServletRequest request) {
        return PatientController.routeId(request);
    }

    private static String text(Map<String, Object> payload, String key) {
        Object v = payload.get(key);
        return v == null ? "" : v.toString();
    }

    private void reply(HttpServletResponse response, Finance.Result r, String message) throws IOException {
        if (!r.errors().isEmpty()) {
            JsonResponse.error(response, 422, "ERR_VALIDATION", r.error(), r.errors());
        } else if (r.error() != null) {
            jsonError(response, 409, "ERR_PURCHASING", r.error());
        } else {
            jsonSuccess(response, Map.of("id", r.id()), message);
        }
    }

    // ---- Finance: suppliers ----

    public void suppliers(HttpServletRequest request, HttpServletResponse response) throws IOException {
        jsonSuccess(response, new Purchasing().suppliers(FinanceController.filters(request, "q", "status"), FinanceController.page(request)), null);
    }

    public void supplier(HttpServletRequest request, HttpServletResponse response) throws IOException {
        var found = new Purchasing().supplier(id(request));
        if (found.isEmpty()) {
            notFound(response, "Fornecedor não encontrado.");
            return;
        }
        jsonSuccess(response, found.get(), null);
    }

    public void createSupplier(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new Purchasing().saveSupplier(null, getPayload(request), user(request)),
                "Fornecedor cadastrado. Registre a vistoria para habilitá-lo a receber pedidos.");
    }

    public void updateSupplier(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new Purchasing().saveSupplier(id(request), getPayload(request), user(request)), "Fornecedor atualizado.");
    }

    public void inspect(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Purchasing purchasing = new Purchasing();
        long supplierId = id(request);
        Finance.Result r = purchasing.inspect(supplierId, getPayload(request), user(request));
        String message = null;
        if (r.ok()) {
            Object status = purchasing.supplier(supplierId).map(s -> s.get("status")).orElse("");
            message = switch (String.valueOf(status)) {
                case "habilitado" -> "Vistoria aprovada. Fornecedor habilitado por " + Purchasing.QUALIFICATION_MONTHS + " meses.";
                case "em_vistoria" -> "Vistoria com pendências. O fornecedor só recebe pedidos depois de resolvê-las.";
                default -> "Vistoria reprovada. O fornecedor não pode receber pedidos.";
            };
        }
        reply(response, r, message);
    }

    public void supplierStatus(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Map<String, Object> p = getPayload(request);
        String status = text(p, "status");
        reply(response, new Purchasing().setStatus(id(request), status, text(p, "motivo"), user(request)),
                "suspenso".equals(status) ? "Fornecedor suspenso: novos pedidos ficam bloqueados." : "Fornecedor habilitado novamente.");
    }

    public void supplierAccess(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Purchasing.Access a = new Purchasing().createAccess(id(request), user(request));
        if (!a.result().ok()) {
            reply(response, a.result(), null);
            return;
        }
        Integer by = user(request);
        Notifications.createdAccess(a.email(), a.name(), "Fornecedor", a.password(), by == null ? 0 : by);
        jsonSuccess(response, Map.of("id", a.result().id()), "Acesso ao portal criado. A senha temporária foi enviada para " + a.email() + ".");
    }

    // ---- Finance: requests and orders ----

    public void requests(HttpServletRequest request, HttpServletResponse response) throws IOException {
        jsonSuccess(response, new Purchasing().requests(FinanceController.filters(request, "status", "urgencia"), FinanceController.page(request), null), null);
    }

    public void answerRequest(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Map<String, Object> p = getPayload(request);
        String decision = text(p, "decisao");
        reply(response, new Purchasing().answerRequest(id(request), p, user(request)), switch (decision) {
            case "aprovada" -> "Solicitação aprovada. Inclua-a em um pedido de compra.";
            case "atendida" -> "Solicitação marcada como atendida.";
            default -> "Solicitação recusada.";
        });
    }

    public void orders(HttpServletRequest request, HttpServletResponse response) throws IOException {
        jsonSuccess(response, new Purchasing().orders(FinanceController.filters(request, "status", "id_fornecedor"), FinanceController.page(request), null), null);
    }

    public void order(HttpServletRequest request, HttpServletResponse response) throws IOException {
        var found = new Purchasing().order(id(request), null);
        if (found.isEmpty()) {
            notFound(response, "Pedido não encontrado.");
            return;
        }
        jsonSuccess(response, found.get(), null);
    }

    public void createOrder(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Map<String, Object> p = getPayload(request);
        boolean send = Boolean.parseBoolean(text(p, "enviar"));
        reply(response, new Purchasing().createOrder(p, user(request)), send ? "Pedido enviado ao fornecedor." : "Pedido salvo como rascunho.");
    }

    public void sendOrder(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new Purchasing().send(id(request), user(request)), "Pedido enviado ao fornecedor.");
    }

    public void acceptProposal(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new Purchasing().acceptProposal(id(request), user(request)), "Contraproposta aceita. Pedido fechado com o fornecedor.");
    }

    public void cancelOrder(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new Purchasing().cancel(id(request), text(getPayload(request), "motivo"), user(request)), "Pedido cancelado.");
    }

    public void receiveOrder(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new Purchasing().receive(id(request), getPayload(request), user(request)),
                "Recebimento registrado: estoque atualizado e conta a pagar criada.");
    }

    public void orderMessage(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new Purchasing().message(id(request), null, text(getPayload(request), "texto"), user(request)), "Mensagem enviada.");
    }

    public void materials(HttpServletRequest request, HttpServletResponse response) throws IOException {
        jsonSuccess(response, Map.of("materiais", new Purchasing().materialOptions(true)), null);
    }

    // ---- clinicians ----

    public void myRequests(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Purchasing purchasing = new Purchasing();
        Map<String, Object> data = new LinkedHashMap<>(purchasing.requests(FinanceController.filters(request, "status", "urgencia"),
                FinanceController.page(request), user(request)));
        data.put("materiais", purchasing.materialOptions(false));
        jsonSuccess(response, data, null);
    }

    public void createRequest(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new Purchasing().createRequest(getPayload(request), user(request)), "Solicitação enviada ao financeiro.");
    }

    // ---- supplier portal ----

    /** Supplier of the signed-in user; answers 403 when the user is not linked to one. */
    private static Long supplierId(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Integer uid = user(request);
        Long id = uid == null ? null : Purchasing.supplierOf(uid);
        if (id == null) {
            JsonResponse.error(response, 403, "ERR_FORBIDDEN", "Usuário sem fornecedor vinculado.", Map.of());
        }
        return id;
    }

    public void portalSummary(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Long sid = supplierId(request, response);
        if (sid != null) {
            jsonSuccess(response, new Purchasing().portalSummary(sid), null);
        }
    }

    public void portalOrders(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Long sid = supplierId(request, response);
        if (sid != null) {
            jsonSuccess(response, new Purchasing().orders(FinanceController.filters(request, "status"), FinanceController.page(request), sid), null);
        }
    }

    public void portalOrder(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Long sid = supplierId(request, response);
        if (sid == null) {
            return;
        }
        var found = new Purchasing().order(id(request), sid);
        if (found.isEmpty()) {
            notFound(response, "Pedido não encontrado.");
            return;
        }
        jsonSuccess(response, found.get(), null);
    }

    public void portalAccept(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Long sid = supplierId(request, response);
        if (sid != null) {
            reply(response, new Purchasing().supplierAccept(sid, id(request), user(request)),
                    "Pedido aceito. A taxa de intermediação da plataforma foi registrada.");
        }
    }

    public void portalRefuse(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Long sid = supplierId(request, response);
        if (sid != null) {
            reply(response, new Purchasing().supplierRefuse(sid, id(request), text(getPayload(request), "motivo"), user(request)), "Pedido recusado.");
        }
    }

    public void portalPropose(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Long sid = supplierId(request, response);
        if (sid != null) {
            reply(response, new Purchasing().supplierPropose(sid, id(request), getPayload(request), user(request)),
                    "Contraproposta enviada. A clínica vai analisar.");
        }
    }

    public void portalMessage(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Long sid = supplierId(request, response);
        if (sid != null) {
            reply(response, new Purchasing().message(id(request), sid, text(getPayload(request), "texto"), user(request)), "Mensagem enviada.");
        }
    }
}
