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
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SEC-01: secrets written in application.properties / application.yml.
 */
@Component
public class HardcodedSecretRule implements SecurityRule {

    static final String ID = "SEC-01";

    private static final Pattern SECRET_KEY = Pattern.compile(
            "(?i).*(password|passwd|pwd|secret|token|api[-_.]?key|apikey|private[-_.]?key|access[-_.]?key|credential).*");

    // Keys that mention a secret but configure something else, e.g. jwt.token-expiration
    private static final Pattern NOT_A_SECRET = Pattern.compile(
            "(?i).*(expir|validity|ttl|timeout|length|url|uri|header|prefix|enabled|name|type|path|policy|strength"
                    + "|format|pattern|encoder|algorithm|lifetime|duration|location|file|field|param|cookie|issuer"
                    + "|audience|mode|size|count|max|min|seconds|millis|required|scheme).*");

    private static final Map<String, Pattern> SECRET_VALUES = Map.of(
            "clave de acceso AWS", Pattern.compile("AKIA[0-9A-Z]{16}"),
            "JWT", Pattern.compile("eyJ[\\w-]{10,}\\.[\\w-]{10,}\\.[\\w-]{5,}"),
            "llave privada", Pattern.compile("-----BEGIN ([A-Z]+ )?PRIVATE KEY"),
            "token de GitHub", Pattern.compile("gh[pousr]_[A-Za-z0-9]{36}"),
            "token de Slack", Pattern.compile("xox[baprs]-[A-Za-z0-9-]{10,}"),
            "llave de Stripe", Pattern.compile("sk_live_[A-Za-z0-9]{16,}"),
            "llave de Google API", Pattern.compile("AIza[0-9A-Za-z_-]{35}"));

    private static final Pattern URL_CREDENTIALS = Pattern.compile("://[^/:@\\s]+:([^@/\\s]+)@");
    private static final Pattern PLACEHOLDER = Pattern.compile("^\\$\\{[^}:]+}$");
    private static final Pattern PLACEHOLDER_WITH_DEFAULT = Pattern.compile("^\\$\\{[^}:]+:(.+)}$");

    private static final String RECOMMENDATION = "Mover el valor a una variable de entorno o a un gestor de secretos"
            + " (por ejemplo ${DB_PASSWORD}) y rotarlo, porque ya quedó en el historial de Git.";

    @Override
    public List<SecurityFinding> evaluate(SecurityContext context) {
        List<SecurityFinding> findings = new ArrayList<>();
        for (ConfigProperty property : context.config().all()) {
            String value = property.value() == null ? "" : property.value().strip();
            if (value.isEmpty()) {
                continue;
            }
            String evidence = property.key() + "=" + Findings.mask(value);

            Matcher url = URL_CREDENTIALS.matcher(value);
            if (url.find() && !url.group(1).startsWith("${")) {
                findings.add(finding(property, "Credenciales dentro de una URL", Severity.HIGH,
                        property.key() + "=" + ConfigIndex.maskUrlCredentials(value)));
                continue;
            }

            String valueKind = SECRET_VALUES.entrySet().stream()
                    .filter(e -> e.getValue().matcher(value).find())
                    .map(Map.Entry::getKey)
                    .findFirst()
                    .orElse(null);
            if (valueKind != null) {
                findings.add(finding(property, "Secreto escrito en la configuración (" + valueKind + ")", Severity.HIGH, evidence));
                continue;
            }

            String lastSegment = property.key().substring(property.key().lastIndexOf('.') + 1);
            if (!SECRET_KEY.matcher(lastSegment).matches() || NOT_A_SECRET.matcher(lastSegment).matches()
                    || PLACEHOLDER.matcher(value).matches()) {
                continue;
            }
            Matcher withDefault = PLACEHOLDER_WITH_DEFAULT.matcher(value);
            if (withDefault.matches()) {
                findings.add(finding(property, "Secreto con valor por defecto escrito en la configuración",
                        Severity.MEDIUM, property.key() + "=${…:" + Findings.mask(withDefault.group(1)) + "}"));
            } else {
                findings.add(finding(property, "Secreto escrito en la configuración", Severity.HIGH, evidence));
            }
        }
        return findings;
    }

    private SecurityFinding finding(ConfigProperty property, String title, Severity severity, String evidence) {
        // test configuration usually holds throwaway credentials
        Severity effective = property.testResource() ? Severity.LOW : severity;
        return Findings.config(ID, title, effective, SecurityCategory.SECRETS, property, evidence, RECOMMENDATION);
    }
}
