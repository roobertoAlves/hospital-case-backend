package controllers;

import java.io.IOException;
import java.util.Map;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import models.Finance;
import utils.JsonResponse;
import utils.RequestHelper;

/** Financeiro profile. Every route is limited to the financeiro group (strict) in routes.json. */
@WebServlet(name = "FinanceController", urlPatterns = {"/api/finance", "/api/finance/*"})
public class FinanceController extends Controller {

    private static final long serialVersionUID = 1L;

    private static Integer user(HttpServletRequest request) {
        int id = RequestHelper.getSessionUserId(request);
        return id > 0 ? id : null;
    }

    private static String month(HttpServletRequest request) {
        return RequestHelper.getParam(request, "competencia", "");
    }

    private void reply(HttpServletResponse response, Finance.Result r, String message) throws IOException {
        if (!r.errors().isEmpty()) {
            JsonResponse.error(response, 422, "ERR_VALIDATION", r.error(), r.errors());
        } else if (r.error() != null) {
            jsonError(response, 409, "ERR_FINANCE", r.error());
        } else {
            jsonSuccess(response, Map.of("id", r.id()), message);
        }
    }

    public void dashboard(HttpServletRequest request, HttpServletResponse response) throws IOException {
        jsonSuccess(response, new Finance().dashboard(month(request)), null);
    }

    public void bill(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Object raw = getPayload(request).get("competencia");
        int created = new Finance().bill(raw == null ? "" : raw.toString(), user(request));
        jsonSuccess(response, Map.of("criados", created), created == 0 ? "Nada novo para faturar nesta competência."
                : created + " lançamento(s) a receber criados a partir dos atendimentos realizados.");
    }

    public void prices(HttpServletRequest request, HttpServletResponse response) throws IOException {
        jsonSuccess(response, new Finance().prices(), null);
    }

    public void savePrice(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new Finance().savePrice(getPayload(request), user(request)), "Preço atualizado.");
    }

    public void insurers(HttpServletRequest request, HttpServletResponse response) throws IOException {
        jsonSuccess(response, Map.of("convenios", new Finance().insurers()), null);
    }

    public void createInsurer(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new Finance().saveInsurer(null, getPayload(request), user(request)), "Convênio cadastrado.");
    }

    public void updateInsurer(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new Finance().saveInsurer((long) PatientController.routeId(request), getPayload(request), user(request)), "Convênio atualizado.");
    }

    public void entries(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String insurer = RequestHelper.getParam(request, "id_convenio", "");
        Long insurerId = insurer.matches("\\d+") ? Long.parseLong(insurer) : null;
        jsonSuccess(response, new Finance().entries(RequestHelper.getParam(request, "tipo", ""),
                RequestHelper.getParam(request, "status", ""), month(request), insurerId, RequestHelper.getParam(request, "q", ""), page(request)), null);
    }

    public void cashflow(HttpServletRequest request, HttpServletResponse response) throws IOException {
        jsonSuccess(response, new models.CashFlow().forecast(RequestHelper.getParam(request, "saldo_inicial", "")), null);
    }

    public void createEntry(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new Finance().createEntry(getPayload(request), user(request)), "Lançamento criado.");
    }

    public void payEntry(HttpServletRequest request, HttpServletResponse response) throws IOException {
        long id = PatientController.routeId(request);
        Finance finance = new Finance();
        Finance.Result r = finance.pay(id, getPayload(request), user(request));
        String message = r.ok() ? finance.remainderOf(id).map(rest -> "Baixa parcial registrada. O saldo de R$ " + rest.get("valor")
                + " continua em aberto em um novo lançamento.").orElse("Baixa registrada.") : null;
        reply(response, r, message);
    }

    public void cancelEntry(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Object reason = getPayload(request).get("motivo");
        reply(response, new Finance().cancel(PatientController.routeId(request), reason == null ? "" : reason.toString(), user(request)),
                "Lançamento cancelado.");
    }

    static utils.Page page(HttpServletRequest request) {
        return utils.Page.of(RequestHelper.getParam(request, "pagina", "1"), RequestHelper.getParam(request, "por_pagina", ""));
    }

    static Map<String, String> filters(HttpServletRequest request, String... names) {
        Map<String, String> f = new java.util.HashMap<>();
        for (String n : names) {
            f.put(n, RequestHelper.getParam(request, n, "").trim());
        }
        return f;
    }

    public void materials(HttpServletRequest request, HttpServletResponse response) throws IOException {
        jsonSuccess(response, new Finance().materials(month(request), filters(request, "q", "categoria", "situacao", "ordem"), page(request)), null);
    }

    public void material(HttpServletRequest request, HttpServletResponse response) throws IOException {
        var found = new models.Stock().detail(PatientController.routeId(request), page(request));
        if (found.isEmpty()) {
            notFound(response, "Material não encontrado.");
            return;
        }
        jsonSuccess(response, found.get(), null);
    }

    public void stockMovements(HttpServletRequest request, HttpServletResponse response) throws IOException {
        jsonSuccess(response, new models.Stock().movements(PatientController.routeId(request), page(request)), null);
    }

    public void stockEntry(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new models.Stock().entry(PatientController.routeId(request), getPayload(request), user(request)),
                "Entrada registrada. O estoque e o custo médio foram atualizados.");
    }

    public void stockInventory(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Finance.Result r = new models.Stock().inventory(PatientController.routeId(request), getPayload(request), user(request));
        reply(response, r, r.ok() && r.id() == 0 ? "A contagem confere com o saldo: nada a ajustar." : "Inventário registrado e saldo ajustado.");
    }

    public void createMaterial(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new Finance().saveMaterial(null, getPayload(request), user(request)), "Material cadastrado.");
    }

    public void updateMaterial(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new Finance().saveMaterial((long) PatientController.routeId(request), getPayload(request), user(request)), "Material atualizado.");
    }

    public void recordUsage(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new Finance().recordUsage(getPayload(request), user(request)), "Consumo registrado.");
    }

    public void staff(HttpServletRequest request, HttpServletResponse response) throws IOException {
        jsonSuccess(response, Map.of("profissionais", new Finance().staff()), null);
    }

    public void saveCompensation(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new Finance().saveCompensation(PatientController.routeId(request), getPayload(request), user(request)),
                "Remuneração atualizada. Vale a partir da próxima folha gerada.");
    }

    public void payroll(HttpServletRequest request, HttpServletResponse response) throws IOException {
        jsonSuccess(response, new Finance().payroll(month(request), filters(request, "q", "vinculo", "status", "ordem"), page(request)), null);
    }

    public void payrollStatement(HttpServletRequest request, HttpServletResponse response) throws IOException {
        var found = new models.Payroll().statement(PatientController.routeId(request));
        if (found.isEmpty()) {
            notFound(response, "Item da folha não encontrado.");
            return;
        }
        jsonSuccess(response, found.get(), null);
    }

    public void generatePayroll(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Object raw = getPayload(request).get("competencia");
        Finance.Result r = new Finance().generatePayroll(raw == null ? "" : raw.toString(), user(request));
        reply(response, r, r.ok() ? (r.id() == 0 ? "A folha desta competência já estava gerada." : r.id() + " item(ns) gerados na folha.") : null);
    }

    public void adjustPayroll(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new Finance().adjustPayroll(PatientController.routeId(request), getPayload(request), user(request)), "Folha ajustada.");
    }

    public void payPayroll(HttpServletRequest request, HttpServletResponse response) throws IOException {
        reply(response, new Finance().payPayroll(PatientController.routeId(request), user(request)), "Pagamento registrado.");
    }
}
