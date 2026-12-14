package domain;

import java.util.LinkedHashMap;
import java.util.Map;

public class Specialty extends Entity {

    private String name;
    private String description;
    private boolean active = true;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = clean(name);
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        String d = clean(description);
        this.description = blank(d) ? null : d;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    @Override
    public Map<String, String> validate() {
        Map<String, String> e = errors();
        if (name == null || name.length() < 3 || name.length() > 100) {
            e.put("nome", "Nome entre 3 e 100 caracteres.");
        }
        if (description != null && description.length() > 255) {
            e.put("descricao", "Descrição com no máximo 255 caracteres.");
        }
        return e;
    }

    @Override
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id_especialidade", getId());
        m.put("nome", name);
        m.put("descricao", description);
        m.put("ativo", active ? 1 : 0);
        return m;
    }
}
