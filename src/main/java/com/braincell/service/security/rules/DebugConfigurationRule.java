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

/**
 * SEC-08: debug mode and stack traces returned to clients.
 */
@Component
public class DebugConfigurationRule implements SecurityRule {

    static final String ID = "SEC-08";

    @Override
    public List<SecurityFinding> evaluate(SecurityContext context) {
        List<SecurityFinding> findings = new ArrayList<>();
        for (ConfigProperty property : context.config().all()) {
            if (property.testResource()) {
                continue;
            }
            String key = ConfigIndex.canonical(property.key());
            String value = property.value().strip().toLowerCase();
            String evidence = property.key() + "=" + property.value();
            if (key.equals("debug") && Findings.isTrue(value)) {
                findings.add(Findings.config(ID, "Modo debug de Spring Boot activado", Severity.LOW,
                        SecurityCategory.CONFIGURATION, property, evidence,
                        "Desactivar debug fuera de desarrollo: registra la configuración interna de la aplicación."));
            } else if (key.equals("server.error.includestacktrace") && !value.equals("never")) {
                findings.add(Findings.config(ID, "Las respuestas de error incluyen el stack trace",
                        value.equals("always") ? Severity.MEDIUM : Severity.LOW, SecurityCategory.CONFIGURATION,
                        property, evidence,
                        "Usar server.error.include-stacktrace=never: el stack trace revela clases, versiones y rutas internas."));
            }
        }
        return findings;
    }
}
