package controllers;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import models.Appointments;
import models.ExamSchedule;
import models.Notifications;
import utils.RequestHelper;
import utils.Sanitize;
import utils.Validation;

@WebServlet(name = "ExamScheduleController", urlPatterns = {"/api/exams", "/api/exams/*", "/api/exam-catalog", "/api/exam-catalog/*"})
@javax.servlet.annotation.MultipartConfig(fileSizeThreshold = 512 * 1024, maxFileSize = 3 * 1024 * 1024, maxRequestSize = 4 * 1024 * 1024)
public class ExamScheduleController extends Controller {

    private static final long serialVersionUID = 1L;

    public void day(HttpServletRequest request, HttpServletResponse response) throws IOException {
        LocalDate day = AppointmentController.dateParam(request);
        ExamSchedule schedule = new ExamSchedule();
        List<Map<String, Object>> exams = new ArrayList<>();
        for (Map<String, Object> x : schedule.ofDay(day)) {
            exams.add(Appointments.withTime(x));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("date", day);
        data.put("exams", exams);
        data.put("locations", schedule.activeLocations());
        jsonSuccess(response, data, null);
    }

    public void options(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("types", new ExamSchedule().activeTypes());
        Object patient = AppointmentController.patientFromParameter(request);
        data.put("patient", patient);
        int patientId = Sanitize.intVal(RequestHelper.getParam(request, "patient", "0"), 0);
        data.put("open_requests", patientId > 0 ? new models.PatientPortal().openRequests(patientId) : java.util.List.of());
        data.put("today", Appointments.now().toLocalDate());
        jsonSuccess(response, data, null);
    }

    public void slots(HttpServletRequest request, HttpServletResponse response) throws IOException {
        int type = Sanitize.intVal(RequestHelper.getParam(request, "type", "0"), 0);
        LocalDate day = Validation.date(RequestHelper.getParam(request, "date", ""));
        if (type <= 0 || day == null) {
            jsonError(response, 400, "ERR_VALIDATION", "Escolha o exame e a data.");
            return;
        }
        jsonSuccess(response, AppointmentController.slotsJson(new ExamSchedule().slots(type, day)), null);
    }

    public void book(HttpServletRequest request, HttpServletResponse response) throws IOException {
        int userId = RequestHelper.getSessionUserId(request);
        int patient = Sanitize.intVal(RequestHelper.getParam(request, "id_paciente", "0"), 0);
        int type = Sanitize.intVal(RequestHelper.getParam(request, "id_tipo_exame", "0"), 0);
        LocalDateTime when = AppointmentController.dateTime(request);
        if (patient <= 0 || type <= 0 || when == null) {
            jsonError(response, 400, "ERR_VALIDATION", "Preencha paciente, exame, data e horário.");
            return;
        }
        int requestId = Sanitize.intVal(RequestHelper.getParam(request, "id_solicitacao", "0"), 0);
        Appointments.Result r = new ExamSchedule().book(patient, type, when, requestId > 0 ? requestId : null, userId);
        if (!r.ok()) {
            jsonError(response, 409, "ERR_SCHEDULE", r.error());
            return;
        }
        Notifications.scheduledExam(new ExamSchedule().noticeSummary(r.id()), userId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id_exame_agendado", r.id());
        data.put("date", when.toLocalDate());
        jsonSuccess(response, data, "Exame agendado.");
    }

    public void cancel(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Appointments.Result r = new ExamSchedule().cancel(PatientController.routeId(request),
                RequestHelper.getParam(request, "reason", ""), RequestHelper.getSessionUserId(request));
        respond(response, r, "Exame cancelado.");
    }

    public void status(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String s = RequestHelper.getParam(request, "status", "");
        Appointments.Result r = new ExamSchedule().recordStatus(PatientController.routeId(request), s,
                RequestHelper.getSessionUserId(request));
        respond(response, r, "realizado".equals(s) ? "Exame marcado como realizado." : "Ausência registrada.");
    }

    private void respond(HttpServletResponse response, Appointments.Result r, String message) throws IOException {
        if (r.ok()) {
            jsonSuccess(response, null, message);
        } else {
            jsonError(response, 409, "ERR_SCHEDULE", r.error());
        }
    }

    public void catalogList(HttpServletRequest request, HttpServletResponse response) throws IOException {
        models.ExamCatalog c = new models.ExamCatalog();
        Map<String, Object> data = new LinkedHashMap<>(c.options());
        data.put("items", c.all());
        jsonSuccess(response, data, null);
    }

    public void catalogCreate(HttpServletRequest request, HttpServletResponse response) throws IOException {
        catalogSave(request, response, 0);
    }

    public void catalogUpdate(HttpServletRequest request, HttpServletResponse response) throws IOException {
        int id = PatientController.routeId(request);
        if (id <= 0 || !new models.ExamCatalog().exists(id)) {
            notFound(response, "Exame não encontrado no catálogo.");
            return;
        }
        catalogSave(request, response, id);
    }

    public void catalogStatus(HttpServletRequest request, HttpServletResponse response) throws IOException {
        int id = PatientController.routeId(request);
        if (id <= 0 || !new models.ExamCatalog().exists(id)) {
            notFound(response, "Exame não encontrado no catálogo.");
            return;
        }
        boolean active = "1".equals(RequestHelper.getParam(request, "active", "0"));
        new models.ExamCatalog().setActive(id, active, RequestHelper.getSessionUserId(request));
        jsonSuccess(response, null, active ? "Exame reativado no catálogo." : "Exame desativado: não aparece mais para agendar ou solicitar.");
    }

    /**
     * Create/update. Accepts multipart/form-data (FormData with the fields and an optional "imagem"
     * part) or JSON (optional "imagem_base64"). "remover_imagem=1" drops the current image.
     */
    private void catalogSave(HttpServletRequest request, HttpServletResponse response, int id) throws IOException {
        Map<String, Object> payload = getPayload(request);
        byte[] image;
        try {
            image = imageFrom(request, payload);
        } catch (utils.Uploads.TooLarge | IllegalArgumentException e) {
            PatientController.respondErrors(response, Map.of("imagem", e instanceof utils.Uploads.TooLarge
                    ? "A imagem pode ter até 3 MB." : "Imagem corrompida."));
            return;
        }
        String imageError = image == null ? null : models.ExamCatalog.imageType(image) == null ? "Envie uma imagem JPG, PNG ou WEBP."
                : image.length > models.ExamCatalog.MAX_IMAGE_BYTES ? "A imagem pode ter até 3 MB." : null;
        if (imageError != null) {
            PatientController.respondErrors(response, Map.of("imagem", imageError));
            return;
        }
        int userId = RequestHelper.getSessionUserId(request);
        models.ExamCatalog catalog = new models.ExamCatalog();
        models.ExamCatalog.Result r = catalog.save(id, payload, userId);
        if (!r.ok()) {
            PatientController.respondErrors(response, r.errors());
            return;
        }
        if (image != null) {
            catalog.saveImage((int) r.id(), image, userId);
        } else if ("1".equals(String.valueOf(payload.get("remover_imagem")))) {
            catalog.removeImage((int) r.id(), userId);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id_tipo_exame", r.id());
        utils.JsonResponse.success(response, data, id > 0 ? "Exame atualizado." : "Exame cadastrado no catálogo.", id > 0 ? 200 : 201);
    }

    private static byte[] imageFrom(HttpServletRequest request, Map<String, Object> payload) throws IOException {
        utils.Uploads.FilePart part = utils.Uploads.file(request, "imagem", models.ExamCatalog.MAX_IMAGE_BYTES);
        if (part != null) {
            return part.bytes();
        }
        Object b64 = payload.get("imagem_base64");
        if (b64 == null || String.valueOf(b64).isBlank()) {
            return null;
        }
        return java.util.Base64.getMimeDecoder().decode(utils.Base64Files.stripDataUriPrefix(String.valueOf(b64).trim()));
    }

    public void catalogDelete(HttpServletRequest request, HttpServletResponse response) throws IOException {
        int id = PatientController.routeId(request);
        if (id <= 0 || !new models.ExamCatalog().exists(id)) {
            notFound(response, "Exame não encontrado no catálogo.");
            return;
        }
        String error = new models.ExamCatalog().delete(id, RequestHelper.getSessionUserId(request));
        if (error != null) {
            jsonError(response, 409, "ERR_IN_USE", error);
            return;
        }
        jsonSuccess(response, null, "Exame excluído do catálogo.");
    }

    /**
     * FileServlet of the catalog: any signed-in user (the SessionFilter already checked the session)
     * gets the bytes; the file itself lives under WEB-INF and has no public URL.
     */
    public void catalogImage(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (RequestHelper.getSessionUserId(request) <= 0) {
            jsonError(response, 401, "ERR_UNAUTHORIZED", "Faça login para ver as imagens do catálogo.");
            return;
        }
        models.ExamCatalog.Image img = new models.ExamCatalog().image(PatientController.routeId(request));
        if (img == null) {
            notFound(response, "Este exame não tem imagem.");
            return;
        }
        response.setContentType(img.mime());
        response.setContentLength(img.bytes().length);
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Cache-Control", "private, max-age=300");
        response.getOutputStream().write(img.bytes());
        response.getOutputStream().flush();
    }
}
