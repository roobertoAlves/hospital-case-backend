package utils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Page requested by a list screen: {@code pagina} (from 1) and {@code por_pagina} (10 to 100).
 * Invalid values fall back to the first page of 20, so a bad link never breaks the screen.
 * The reply always carries {@code itens, pagina, por_pagina, total, paginas}.
 */
public record Page(int number, int size) {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;

    public Page {
        number = Math.max(1, number);
        size = size < 10 ? (size <= 0 ? DEFAULT_SIZE : 10) : Math.min(MAX_SIZE, size);
    }

    public static Page of(Object page, Object size) {
        return new Page(parse(page, 1), parse(size, DEFAULT_SIZE));
    }

    private static int parse(Object v, int fallback) {
        if (v == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(v.toString().trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public int offset() {
        return (number - 1) * size;
    }

    public int pages(long total) {
        return (int) Math.max(1, (total + size - 1) / size);
    }

    /** Page actually served: a number past the end goes to the last page. */
    public Page clamp(long total) {
        return number > pages(total) ? new Page(pages(total), size) : this;
    }

    public <T> List<T> slice(List<T> all) {
        Page p = clamp(all.size());
        int from = Math.min(all.size(), p.offset());
        return all.subList(from, Math.min(all.size(), from + p.size));
    }

    public Map<String, Object> reply(List<?> items, long total) {
        Page p = clamp(total);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("itens", items);
        m.put("pagina", p.number);
        m.put("por_pagina", p.size);
        m.put("total", total);
        m.put("paginas", p.pages(total));
        return m;
    }
}
