package utils;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.Part;

/**
 * Reads files sent as multipart/form-data (jQuery/axios FormData with processData:false). The
 * servlet that receives them must carry {@code @MultipartConfig}. Files are converted to Base64,
 * the format the application already stores (upload directory and database), so the JSON +
 * Base64 path keeps working for older clients.
 */
public final class Uploads {

    private Uploads() {
    }

    /** One uploaded file. {@code declaredType} is what the browser sent; check magic bytes before trusting it. */
    public record FilePart(String name, String declaredType, byte[] bytes) {
        public String base64() {
            return Base64.getEncoder().encodeToString(bytes);
        }

        public String dataUri() {
            String type = declaredType == null || declaredType.isBlank() ? "application/octet-stream" : declaredType;
            return "data:" + type + ";base64," + base64();
        }

        /** Same shape the JSON clients send: {nome, base64}. */
        public Map<String, Object> asJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("nome", name);
            m.put("base64", dataUri());
            return m;
        }
    }

    public static boolean isMultipart(HttpServletRequest request) {
        String type = request == null ? null : request.getContentType();
        return type != null && type.toLowerCase().startsWith("multipart/form-data");
    }

    /**
     * Files in the parts named {@code field} (several parts may share the name). Empty when the
     * request is not multipart. Parts larger than {@code maxBytes} raise {@link TooLarge}.
     */
    public static List<FilePart> files(HttpServletRequest request, String field, long maxBytes) throws IOException {
        List<FilePart> out = new ArrayList<>();
        if (!isMultipart(request)) {
            return out;
        }
        try {
            for (Part part : request.getParts()) {
                if (!field.equals(part.getName()) || part.getSubmittedFileName() == null || part.getSize() == 0) {
                    continue;
                }
                String name = cleanName(part.getSubmittedFileName());
                if (part.getSize() > maxBytes) {
                    throw new TooLarge(name);
                }
                try (InputStream in = part.getInputStream()) {
                    out.add(new FilePart(name, part.getContentType(), in.readAllBytes()));
                }
            }
        } catch (ServletException | IllegalStateException e) {
            // IllegalStateException: request bigger than @MultipartConfig allows
            throw new TooLarge("arquivo");
        }
        return out;
    }

    public static FilePart file(HttpServletRequest request, String field, long maxBytes) throws IOException {
        List<FilePart> all = files(request, field, maxBytes);
        return all.isEmpty() ? null : all.get(0);
    }

    /** Drops any path the browser may send (old IE sends C:\...\name) and control characters. */
    static String cleanName(String raw) {
        String n = raw.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"]", "_").trim();
        return n.isEmpty() ? "arquivo" : (n.length() > 180 ? n.substring(n.length() - 180) : n);
    }

    public static final class TooLarge extends IOException {
        private static final long serialVersionUID = 1L;

        public TooLarge(String name) {
            super("Arquivo grande demais: " + name);
        }
    }
}
