package models;

import database.Sql;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import mail.Mail;
import utils.Sanitize;

public final class Notifications {

    private static final Logger LOG = Logger.getLogger(Notifications.class.getName());
    private static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM 'às' HH:mm", Locale.forLanguageTag("pt-BR"));

    private Notifications() {
    }

    public static void scheduledAppointment(Map<String, Object> c, long appointmentId, int userId) {
        send("consulta.agendada", c, "Consulta agendada",
                "Sua consulta de <strong>" + esc(c.get("especialidade")) + "</strong> com " + esc(c.get("medico"))
                        + " está marcada para <strong>" + when(c) + "</strong>.",
                appointmentId, userId);
    }

    public static void cancelledAppointment(Map<String, Object> c, long appointmentId, int userId) {
        send("consulta.cancelada", c, "Consulta cancelada",
                "Sua consulta de " + when(c) + " com " + esc(c.get("medico")) + " foi cancelada. "
                        + "Para remarcar, fale com a recepção.", appointmentId, userId);
    }

    public static void rescheduledAppointment(Map<String, Object> c, long appointmentId, int userId) {
        send("consulta.remarcada", c, "Consulta remarcada",
                "Sua consulta de <strong>" + esc(c.get("especialidade")) + "</strong> foi remarcada para <strong>"
                        + when(c) + "</strong>, com " + esc(c.get("medico")) + ". O horário anterior foi liberado.",
                appointmentId, userId);
    }

    public static void scheduledExam(Map<String, Object> x, int userId) {
        send("exame.agendado", x, "Exame agendado",
                "Seu exame está marcado para <strong>" + when(x) + "</strong>, no local "
                        + esc(x.get("local")) + ". As orientações de preparo são entregues pela recepção.",
                null, userId);
    }

    public static void createdAccess(String email, String name, String profile, String temporaryPassword, int userId) {
        Map<String, Object> data = new java.util.HashMap<>();
        data.put("email", email);
        data.put("paciente", name);
        send("usuario.acesso_criado", data, "Seu acesso ao sistema hospitalar",
                "Foi criado um acesso para você com o perfil <strong>" + esc(profile) + "</strong>.<br>"
                        + "Login: <strong>" + esc(email) + "</strong><br>"
                        + "Senha temporária: <strong>" + esc(temporaryPassword) + "</strong><br>"
                        + "No primeiro acesso o sistema pede uma senha nova. Não compartilhe esta mensagem.",
                null, userId);
    }

    public static void linkCode(String recordEmail, String name, String code, int userId) {
        Map<String, Object> data = new java.util.HashMap<>();
        data.put("email", recordEmail);
        data.put("paciente", name);
        send("portal.codigo_vinculo", data, "Código para liberar seu acesso ao portal",
                "Alguém criou uma conta no portal do paciente com o seu CPF. Se foi você, use o código "
                        + "<strong style='font-size:20px;letter-spacing:3px'>" + esc(code) + "</strong> para liberar o acesso. "
                        + "Ele vale por 15 minutos.<br>Se não foi você, ignore esta mensagem e avise a recepção.",
                null, userId);
    }

    public static void emergencyAccess(String adminEmail, String adminName, String professional, String patient,
                                       String reason, int userId) {
        Map<String, Object> data = new java.util.HashMap<>();
        data.put("email", adminEmail);
        data.put("paciente", adminName);
        send("prontuario.quebra_de_vidro", data, "Acesso de emergência a prontuário",
                "<strong>" + esc(professional) + "</strong> abriu o prontuário de <strong>" + esc(patient)
                        + "</strong> sem vínculo de atendimento, por " + domain.EmergencyAccess.HOURS + " horas.<br>"
                        + "Justificativa: " + esc(reason) + "<br>Revise o acesso em Auditoria › Acessos de emergência.",
                null, userId);
    }

    public static void examResultToDoctor(String doctorEmail, String doctorName, String patient, String exam,
                                          String performer, String conclusion, boolean critical, int userId) {
        Map<String, Object> data = new java.util.HashMap<>();
        data.put("email", doctorEmail);
        data.put("paciente", doctorName);
        send(critical ? "exame.resultado_critico" : "exame.resultado_medico", data,
                (critical ? "URGENTE: valor crítico em " : "Resultado disponível: ") + exam,
                (critical ? "<strong style='color:#b42318'>Valor crítico.</strong> " : "")
                        + "O exame <strong>" + esc(exam) + "</strong> que você pediu para <strong>" + esc(patient)
                        + "</strong> foi laudado por " + esc(performer) + "."
                        + (conclusion != null ? "<br>Conclusão: " + esc(conclusion) : "")
                        + "<br>Veja o laudo e as imagens no histórico do paciente.",
                null, userId);
    }

    public static void examResultToPatient(String email, String name, String exam, int userId) {
        Map<String, Object> data = new java.util.HashMap<>();
        data.put("email", email);
        data.put("paciente", name);
        send("exame.resultado_paciente", data, "Resultado de exame disponível",
                "O resultado do seu exame <strong>" + esc(exam) + "</strong> está disponível no portal do paciente, "
                        + "em Minha saúde › Resultados de exames. Leve-o à sua próxima consulta.",
                null, userId);
    }

    public static void rejectedOrder(String email, String name, String reason, int userId) {
        Map<String, Object> data = new java.util.HashMap<>();
        data.put("email", email);
        data.put("paciente", name);
        send("portal.pedido_recusado", data, "Pedido médico não aceito",
                "Não foi possível aceitar o pedido médico que você anexou no portal (" + esc(reason) + "). "
                        + "O agendamento que dependia dele foi cancelado. Envie um novo pedido pelo portal ou fale com a recepção.",
                null, userId);
    }

    private static void send(String type, Map<String, Object> data, String subject, String message,
                               Long appointmentId, int userId) {
        Object email = data.get("email");
        if (email == null || String.valueOf(email).isBlank()) {
            return;
        }
        String html = "<div style='font-family:Arial,sans-serif;max-width:560px'>"
                + "<p>Olá, " + esc(data.get("paciente")) + ".</p><p>" + message + "</p>"
                + "<p style='color:#55595c;font-size:13px'>Mensagem automática. Em caso de dúvida, fale com a recepção.</p></div>";
        boolean simulated = Mail.willSimulate();
        String status;
        String error = null;
        try {
            Mail.quickSend(String.valueOf(email), subject, html);
            status = simulated ? "simulada" : "enviada";
        } catch (RuntimeException e) {
            status = "falhou";
            error = e.getMessage();
            LOG.log(Level.WARNING, "Could not send notification " + type, e);
        }
        try {
            Sql.execute("INSERT INTO notificacoes (tipo, destinatario, assunto, id_consulta, id_usuario, status, erro, enviado_em) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, IF(? = 'falhou', NULL, NOW()))",
                    type, String.valueOf(email), subject, appointmentId, userId > 0 ? userId : null, status,
                    error != null && error.length() > 500 ? error.substring(0, 500) : error, status);
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Could not record notification " + type, e);
        }
    }

    private static String when(Map<String, Object> data) {
        LocalDateTime dt = Appointments.dateTime(data.get("data_hora"));
        return dt.format(WHEN);
    }

    private static String esc(Object v) {
        return Sanitize.escapeHtml(v == null ? "" : String.valueOf(v));
    }
}
