package domain;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Base class of every JavaBean persisted by a DAO. Each subclass validates its own state
 * (polymorphism): {@link #validate()} returns field -> message, empty when the bean is valid.
 */
public abstract class Entity {

    private Long id;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        if (id != null && id <= 0) {
            throw new IllegalArgumentException("id must be positive");
        }
        this.id = id;
    }

    public boolean isNew() {
        return id == null;
    }

    public abstract Map<String, String> validate();

    public abstract Map<String, Object> toMap();

    protected static Map<String, String> errors() {
        return new LinkedHashMap<>();
    }

    protected static String clean(String value) {
        return value == null ? null : value.trim();
    }

    protected static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
