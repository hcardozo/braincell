package com.braincell.service.security;

import com.braincell.model.security.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class SecurityAnalyzerService {

    private static final Logger log = LoggerFactory.getLogger(SecurityAnalyzerService.class);

    private final List<SecurityRule> rules;

    public SecurityAnalyzerService(List<SecurityRule> rules) {
        this.rules = rules;
    }

    public SecurityReport analyze(SecurityContext context) {
        List<SecurityFinding> findings = new ArrayList<>();
        for (SecurityRule rule : rules) {
            try {
                findings.addAll(rule.evaluate(context));
            } catch (Exception e) {
                // a broken rule must not hide the results of the others
                log.warn("Security rule {} failed", rule.getClass().getSimpleName(), e);
            }
        }
        findings.sort(Comparator.comparing(SecurityFinding::severity)
                .thenComparing(SecurityFinding::ruleId)
                .thenComparing(f -> Objects.toString(f.file(), ""))
                .thenComparingInt(SecurityFinding::line));

        Map<Severity, Integer> bySeverity = new EnumMap<>(Severity.class);
        Arrays.stream(Severity.values()).forEach(s -> bySeverity.put(s, 0));
        Map<SecurityCategory, Integer> byCategory = new EnumMap<>(SecurityCategory.class);
        Arrays.stream(SecurityCategory.values()).forEach(c -> byCategory.put(c, 0));
        findings.forEach(f -> {
            bySeverity.merge(f.severity(), 1, Integer::sum);
            byCategory.merge(f.category(), 1, Integer::sum);
        });

        return new SecurityReport(new SecuritySummary(findings.size(), bySeverity, byCategory), findings);
    }
}
