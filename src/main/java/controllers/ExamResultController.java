package controllers;

import domain.ExamAttachment;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import models.ClinicalAccess;
import models.ExamResults;
import models.PatientPortal;
import utils.JsonResponse;
import utils.RequestHelper;

/**
 * Exam results and their attachments. Staff routes live under /api/exam-results; the patient
 * routes (/api/portal/exam-results) reach this controller through the portal servlet.
 */
@WebServlet(name = "ExamResultController", urlPatterns = {"/api/exam-results", "/api/exam-results/*"})
@javax.servlet.annotation.MultipartConfig(fileSizeThreshold = 1024 * 1024, maxFileSize = 10 * 1024 * 1024, maxRequestSize = 62 * 1024 * 1024)
public class ExamResultController extends Controller {

    private static final long serialVersionUID = 1L;

    public void worklist(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("exams", new ExamResults().worklist(RequestHelper.getParam(request, "filter", "")));
        data.put("days", ExamResults.WORKLIST_DAYS);
        jsonSuccess(response, data, null);
    }

    public void register(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String[] who = ClinicalRecordController.professional(request);
        int professionalId = Integer.parseInt(who[1]);
        if (professionalId <= 0) {
            forbidden(response, "Só médicos e enfermagem cadastrados como profissionais registram resultados.");
            return;
        }
        Map<String, Object> payload = getPayload(request);
        if (utils.Uploads.isMultipart(request)) {
            // FormData: text fields come as parameters, files as parts named "anexos"
            try {
                payload.put("anexos", utils.Uploads.files(request, "anexos", ExamAttachment.MAX_BYTES).stream()
                        .map(utils.Uploads.FilePart::asJson).toList());
            } catch (utils.Uploads.TooLarge e) {
                JsonResponse.error(response, 413, "ERR_VALIDATION", "Cada arquivo pode ter até 10 MB.", Map.of("anexos", e.getMessage()));
                return;
            }
        }
        ExamResults.Result r = new ExamResults().register(professionalId, payload, RequestHelper.getSessionUserId(request));
        if (!r.errors().isEmpty()) {
            JsonResponse.error(response, 422, "ERR_VALIDATION", r.error(), r.errors());
        } else if (r.error() != null) {
            jsonError(response, 409, "ERR_EXAM_RESULT", r.error());
        } else {
            jsonSuccess(response, Map.of("id", r.id()), "Resultado registrado no prontuário. O médico que pediu o exame"
                    + " (quando houver pedido no sistema) e o paciente, se o resultado foi liberado, recebem aviso por e-mail.");
        }
    }

    public void release(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String[] who = ClinicalRecordController.professional(request);
        ExamResults.Result r = new ExamResults().release(PatientController.routeId(request), Integer.parseInt(who[1]),
                RequestHelper.getSessionUserId(request));
        if (r.ok()) {
            jsonSuccess(response, Map.of("id", r.id()), "Resultado liberado no portal. O paciente foi avisado.");
        } else {
            jsonError(response, 409, "ERR_EXAM_RESULT", r.error());
        }
    }

    /** Staff download: needs a care link (or active emergency access) with the patient. */
    public void attachment(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Optional<ExamAttachment> a = new ExamResults().attachment(PatientController.routeId(request));
        if (a.isEmpty()) {
            notFound(response, "Anexo não encontrado.");
            return;
        }
        int patientId = (int) a.get().getPatientId();
        String[] who = ClinicalRecordController.professional(request);
        int professionalId = Integer.parseInt(who[1]);
        boolean allowed = ("medico".equals(who[0]) && ClinicalAccess.doctorCanAccessPatient(professionalId, patientId))
                || ("enfermeiro".equals(who[0]) && ClinicalAccess.nurseCanAccessPatient(professionalId, patientId));
        if (!allowed) {
            audit(request, "exame.anexo.negado", "anexos_exame", a.get().getId(), patientId, null);
            JsonResponse.error(response, 403, "ERR_NO_CARE_LINK", "Você não tem vínculo de atendimento com este paciente.",
                    Map.of("emergency_access", "medico".equals(who[0])));
            return;
        }
        send(request, response, a.get());
    }

    public void portalList(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Integer patientId = PatientPortal.userPatient(RequestHelper.getSessionUserId(request));
        if (patientId == null) {
            jsonError(response, 409, "ERR_NO_PATIENT_RECORD", "Sua conta ainda não está ligada a uma ficha.");
            return;
        }
        audit(request, "portal.resultados", "pacientes", patientId, patientId, null);
        jsonSuccess(response, Map.of("results", new ExamResults().forPortal(patientId)), null);
    }

    /** Patient download: own results released to the portal only. */
    public void portalAttachment(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Integer patientId = PatientPortal.userPatient(RequestHelper.getSessionUserId(request));
        Optional<ExamAttachment> a = new ExamResults().attachment(PatientController.routeId(request));
        if (patientId == null || a.isEmpty() || a.get().getPatientId() != patientId
                || !ExamResults.releasedToPatient(a.get().getResultId())) {
            notFound(response, "Anexo não encontrado.");
            return;
        }
        send(request, response, a.get());
    }

    private void send(HttpServletRequest request, HttpServletResponse response, ExamAttachment a) throws IOException {
        audit(request, "exame.anexo.leitura", "anexos_exame", a.getId(), (int) a.getPatientId(), a.getOriginalName());
        byte[] body = a.getContent();
        boolean download = "1".equals(RequestHelper.getParam(request, "download", "0"));
        response.setContentType(a.getMimeType());
        response.setContentLength(body.length);
        response.setHeader("Content-Disposition", (download ? "attachment" : "inline") + "; filename=\""
                + a.getOriginalName().replaceAll("[\"\\r\\n]", "_") + "\"");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Cache-Control", "private, no-store");
        response.setHeader("X-Checksum-SHA256", a.getSha256());
        response.getOutputStream().write(body);
        response.getOutputStream().flush();
    }
}
