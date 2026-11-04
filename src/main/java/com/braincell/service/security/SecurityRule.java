package com.braincell.service.security;

import com.braincell.model.security.SecurityFinding;

import java.util.List;

/**
 * A static security check. Implementations are Spring beans, so adding a rule only takes a new class.
 */
public interface SecurityRule {

    List<SecurityFinding> evaluate(SecurityContext context);
}
