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

import java.util.*;

/**
 * SEC-05: Actuator endpoints exposed over HTTP that leak data or allow actions.
 */
@Component
public class ActuatorExposureRule implements SecurityRule {

    static final String ID = "SEC-05";

    private static final Set<String> SENSITIVE_ENDPOINTS = Set.of(
            "env", "heapdump", "threaddump", "shutdown", "configprops", "loggers", "beans", "mappings",
            "jolokia", "logfile", "httpexchanges", "sessions", "conditions", "scheduledtasks", "caches");

    @Override
    public List<SecurityFinding> evaluate(SecurityContext context) {
        boolean actuator = context.hasDependency(d -> d.artifactId().equals("spring-boot-starter-actuator")
                || d.artifactId().equals("spring-boot-actuator"));
        List<SecurityFinding> findings = new ArrayList<>();

        for (ConfigProperty property : context.config().all()) {
            String key = ConfigIndex.canonical(property.key());
            String value = property.value().strip();
            String evidence = property.key() + "=" + value;

            if (key.equals("management.endpoints.web.exposure.include")) {
                List<String> exposed = Arrays.stream(value.split(",")).map(s -> s.strip().toLowerCase(Locale.ROOT)).toList();
                if (exposed.contains("*")) {
                    findings.add(finding(property, "Todos los endpoints de Actuator expuestos por HTTP", Severity.HIGH,
                            evidence, actuator));
                } else {
                    List<String> sensitive = exposed.stream().filter(SENSITIVE_ENDPOINTS::contains).toList();
                    if (!sensitive.isEmpty()) {
                        findings.add(finding(property, "Endpoints sensibles de Actuator expuestos: " + String.join(", ", sensitive),
                                Severity.HIGH, evidence, actuator));
                    }
                }
            } else if ((key.equals("management.endpoint.shutdown.enabled") && Findings.isTrue(value))
                    || (key.equals("management.endpoint.shutdown.access") && value.equalsIgnoreCase("unrestricted"))) {
                findings.add(finding(property, "Endpoint shutdown de Actuator habilitado", Severity.HIGH, evidence, actuator));
            } else if (key.equals("management.endpoint.health.showdetails") && value.equalsIgnoreCase("always")) {
                findings.add(finding(property, "Health de Actuator muestra detalles a cualquier usuario", Severity.LOW,
                        evidence, actuator));
            }
        }
        return findings;
    }

    private SecurityFinding finding(ConfigProperty property, String title, Severity severity, String evidence,
                                    boolean actuator) {
        Severity effective = !actuator || property.testResource() ? Severity.INFO : severity;
        String recommendation = "Exponer solo health e info por HTTP, proteger el resto con Spring Security y"
                + " publicarlos en un puerto de administración (management.server.port)."
                + (actuator ? "" : " Actuator no está en las dependencias, por eso la severidad es informativa.");
        return Findings.config(ID, title, effective, SecurityCategory.CONFIGURATION, property, evidence, recommendation);
    }
}
