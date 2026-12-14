package controllers;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import models.ClinicalAccess;
import models.ClinicalRecord;
import models.PatientPortal;
import utils.JsonResponse;
import utils.RequestHelper;
import utils.Sanitize;

/**
 * Connected medical record. Reached through the servlets of /api/patients/*, /api/audit-log/*
 * and /api/portal/* (routes.json names this controller).
 */
public class ClinicalRecordController extends Controller {

    private static final long serialVersionUID = 1L;

    public void addEntry(HttpServletRequest request, HttpServletResponse response) throws IOException {
        int patientId = PatientController.routeId(request);
        String[] who = professional(request);
        int professionalId = Integer.parseInt(who[1]);
        if (!ClinicalRecord.canRecord(who[0], professionalId, patientId)) {
            audit(request, "prontuario.registro.negado", "pacientes", patientId, patientId, null);
            JsonResponse.error(response, 403, "ERR_NO_CARE_LINK",
                    "Você não tem vínculo de atendimento com este paciente.", Map.of("emergency_access", "medico".equals(who[0])));
            return;
        }
        ClinicalRecord.Result r = new ClinicalRecord().addEntry(patientId, professionalId, getPayload(request),
                RequestHelper.getSessionUserId(request));
        respond(response, r, "Registro acrescentado ao prontuário.");
    }

    public void openEmergency(HttpServletRequest request, HttpServletResponse response) throws IOException {
        int patientId = PatientController.routeId(request);
        int doctorId = TriageController.professionalId(request, "medico");
        if (doctorId <= 0) {
            forbidden(response, "Somente médicos podem abrir acesso de emergência.");
            return;
        }
        ClinicalRecord.Result r = new ClinicalRecord().openEmergency(doctorId, patientId,
                RequestHelper.getParam(request, "justificativa", ""), RequestHelper.getSessionUserId(request),
                request.getRemoteAddr());
        if (!r.ok()) {
            respond(response, r, null);
            return;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("access", new ClinicalRecord().activeEmergency(doctorId, patientId));
        jsonSuccess(response, data, "Acesso de emergência liberado por " + domain.EmergencyAccess.HOURS
                + " horas. O administrador foi avisado.");
    }

    public void accessLog(HttpServletRequest request, HttpServletResponse response) throws IOException {
        int patientId = PatientController.routeId(request);
        List<String> groups = RequestHelper.getSessionUserGroups(request);
        boolean allowed = groups.contains("admin");
        if (!allowed) {
            String[] who = professional(request);
            allowed = ClinicalRecord.canRecord(who[0], Integer.parseInt(who[1]), patientId);
        }
        if (!allowed) {
            forbidden(response, "Seu perfil não tem acesso ao histórico deste paciente.");
            return;
        }
        String entity = Sanitize.string(RequestHelper.getParam(request, "entity", ""));
        long entityId = Sanitize.intVal(RequestHelper.getParam(request, "entity_id", "0"), 0);
        audit(request, "prontuario.acessos", "pacientes", patientId, patientId, entity.isEmpty() ? null : entity + "#" + entityId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("accesses", new ClinicalRecord().accessLog(patientId, entity, entityId, true));
        jsonSuccess(response, data, null);
    }

    public void emergencies(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("accesses", new ClinicalRecord().emergencies(RequestHelper.getParam(request, "review", "")));
        jsonSuccess(response, data, null);
    }

    public void reviewEmergency(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String error = new ClinicalRecord().review(PatientController.routeId(request),
                RequestHelper.getParam(request, "review", ""), RequestHelper.getSessionUserId(request));
        if (error != null) {
            jsonError(response, 400, "ERR_VALIDATION", error);
            return;
        }
        jsonSuccess(response, null, "Acesso revisado.");
    }

    public void portalAccessLog(HttpServletRequest request, HttpServletResponse response) throws IOException {
        Integer patientId = PatientPortal.userPatient(RequestHelper.getSessionUserId(request));
        if (patientId == null) {
            jsonError(response, 409, "ERR_NO_PATIENT_RECORD", "Sua conta ainda não está ligada a uma ficha.");
            return;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("accesses", new ClinicalRecord().accessLog(patientId, null, 0, false));
        audit(request, "portal.acessos", "pacientes", patientId, patientId, null);
        jsonSuccess(response, data, null);
    }

    /** [type, professionalId] of the signed-in professional ("medico" or "enfermeiro"). */
    static String[] professional(HttpServletRequest request) {
        int doctor = TriageController.professionalId(request, "medico");
        if (doctor > 0) {
            return new String[] {"medico", String.valueOf(doctor)};
        }
        int nurse = TriageController.professionalId(request, "enfermeiro");
        return new String[] {nurse > 0 ? "enfermeiro" : "", String.valueOf(Math.max(nurse, 0))};
    }

    static boolean doctorCanSee(int doctorId, int patientId) {
        return doctorId > 0 && ClinicalAccess.doctorCanAccessPatient(doctorId, patientId);
    }

    private void respond(HttpServletResponse response, ClinicalRecord.Result r, String ok) throws IOException {
        if (r.ok()) {
            jsonSuccess(response, Map.of("id", r.id()), ok);
        } else if (!r.errors().isEmpty()) {
            JsonResponse.error(response, 422, "ERR_VALIDATION", r.error(), r.errors());
        } else {
            jsonError(response, 409, "ERR_RULE", r.error());
        }
    }
}
