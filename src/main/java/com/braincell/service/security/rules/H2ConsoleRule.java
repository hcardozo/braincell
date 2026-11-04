package com.braincell.service.security.rules;

import com.braincell.model.security.SecurityCategory;
import com.braincell.model.security.SecurityFinding;
import com.braincell.model.security.Severity;
import com.braincell.service.security.Findings;
import com.braincell.service.security.SecurityContext;
import com.braincell.service.security.SecurityRule;
import com.braincell.service.source.ConfigIndex;
import com.braincell.service.source.ConfigIndex.ConfigProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * SEC-07: H2 web console enabled; it gives SQL access to the database.
 */
@Component
public class H2ConsoleRule implements SecurityRule {

    static final String ID = "SEC-07";

    private static final Set<String> LOCAL_PROFILES = Set.of("dev", "local", "test", "h2");

    @Override
    public List<SecurityFinding> evaluate(SecurityContext context) {
        List<SecurityFinding> findings = new ArrayList<>();
        for (ConfigProperty property : context.config().all()) {
            String key = ConfigIndex.canonical(property.key());
            if (!Findings.isTrue(property.value())) {
                continue;
            }
            boolean local = property.testResource() || (property.profile() != null && LOCAL_PROFILES.contains(property.profile()));
            if (key.equals("spring.h2.console.enabled")) {
                findings.add(Findings.config(ID, "Consola web de H2 habilitada", local ? Severity.LOW : Severity.MEDIUM,
                        SecurityCategory.CONFIGURATION, property, property.key() + "=" + property.value(),
                        "Habilitar la consola H2 solo en un perfil de desarrollo, nunca en el perfil por defecto"
                                + " ni en producción."));
            } else if (key.equals("spring.h2.console.settings.weballowothers")) {
                findings.add(Findings.config(ID, "Consola H2 accesible desde otras máquinas", Severity.HIGH,
                        SecurityCategory.CONFIGURATION, property, property.key() + "=" + property.value(),
                        "Quitar web-allow-others: expone acceso SQL a la base de datos a la red."));
            }
        }
        return findings;
    }
}
