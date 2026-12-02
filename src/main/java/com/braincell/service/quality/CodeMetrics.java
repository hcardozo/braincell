package com.braincell.service.quality;

import com.github.javaparser.JavaToken;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.ConditionalExpr;
import com.github.javaparser.ast.stmt.*;
import com.github.javaparser.printer.DefaultPrettyPrinter;
import com.github.javaparser.printer.configuration.DefaultConfigurationOption;
import com.github.javaparser.printer.configuration.DefaultPrinterConfiguration;
import com.github.javaparser.printer.configuration.DefaultPrinterConfiguration.ConfigOption;

import java.util.HashSet;
import java.util.Set;

/**
 * Metrics computed straight from the AST, without resolving types.
 */
final class CodeMetrics {

    private static final DefaultPrettyPrinter NO_COMMENTS_PRINTER = new DefaultPrettyPrinter(
            new DefaultPrinterConfiguration().removeOption(new DefaultConfigurationOption(ConfigOption.PRINT_COMMENTS)));

    private CodeMetrics() {
    }

    /**
     * Lines that hold at least one code token: blank lines and comment-only lines do not count.
     */
    static int linesOfCode(Node node) {
        return node.getTokenRange().map(range -> {
            Set<Integer> lines = new HashSet<>();
            for (JavaToken token : range) {
                if (!token.getCategory().isWhitespaceOrComment()) {
                    token.getRange().ifPresent(r -> lines.add(r.begin.line));
                }
            }
            return lines.size();
        }).orElse(0);
    }

    /**
     * McCabe complexity: 1 plus one per decision point (if, loops, case labels, catch, ?: and the
     * short-circuit operators &amp;&amp; and ||). Lambdas count as part of the enclosing method; nested and
     * anonymous classes are measured on their own.
     */
    static int cyclomaticComplexity(Node body) {
        return 1 + decisions(body);
    }

    private static int decisions(Node node) {
        int count = switch (node) {
            case IfStmt ignored -> 1;
            case ForStmt ignored -> 1;
            case ForEachStmt ignored -> 1;
            case WhileStmt ignored -> 1;
            case DoStmt ignored -> 1;
            case CatchClause ignored -> 1;
            case ConditionalExpr ignored -> 1;
            case SwitchEntry entry -> entry.getLabels().size();
            case BinaryExpr binary when binary.getOperator() == BinaryExpr.Operator.AND
                    || binary.getOperator() == BinaryExpr.Operator.OR -> 1;
            default -> 0;
        };
        for (Node child : node.getChildNodes()) {
            if (!(child instanceof BodyDeclaration<?>)) {
                count += decisions(child);
            }
        }
        return count;
    }

    /**
     * Code of a node with whitespace normalized and comments removed, so that copies that only differ in
     * formatting or comments compare equal.
     */
    static String normalized(Node node) {
        return NO_COMMENTS_PRINTER.print(node).replaceAll("\s+", " ").strip();
    }
}
