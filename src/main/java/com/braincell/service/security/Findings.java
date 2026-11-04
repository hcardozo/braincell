package com.braincell.service.security;

import com.braincell.model.security.SecurityCategory;
import com.braincell.model.security.SecurityFinding;
import com.braincell.model.security.Severity;
import com.braincell.service.source.ConfigIndex.ConfigProperty;
import com.github.javaparser.ast.Node;

/**
 * Helpers shared by the rules to build findings consistently.
 */
public final class Findings {

    private static final int MAX_EVIDENCE = 160;

    private Findings() {
    }

    /**
     * Keeps only the first two characters, so a finding never discloses the secret.
     */
    public static String mask(String value) {
        if (value == null || value.length() <= 4) {
            return "****";
        }
        return value.substring(0, 2) + "****";
    }

    public static String snippet(Node node) {
        String text = node.toString().replaceAll("\\s+", " ").strip();
        return text.length() > MAX_EVIDENCE ? text.substring(0, MAX_EVIDENCE) + "…" : text;
    }

    public static SecurityFinding config(String ruleId, String title, Severity severity, SecurityCategory category,
                                         ConfigProperty property, String evidence, String recommendation) {
        return new SecurityFinding(ruleId, title, severity, category, property.file(), property.line(),
                evidence, recommendation, null);
    }

    public static boolean isTrue(String value) {
        return "true".equalsIgnoreCase(value == null ? null : value.strip());
    }
}
