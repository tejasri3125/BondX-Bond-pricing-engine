package com.bondx.engine.error;

import java.util.List;

/**
 * Input that violates a term-sheet or pricing constraint. Carries every violation found (not just the first), so
 * a user fixing a form or a CSV row sees all problems at once.
 */
public class InvalidInputException extends RuntimeException {

    public record Violation(String field, String message) {
    }

    private final transient List<Violation> violations;

    public InvalidInputException(List<Violation> violations) {
        super(summarize(violations));
        this.violations = List.copyOf(violations);
    }

    public InvalidInputException(String field, String message) {
        this(List.of(new Violation(field, message)));
    }

    public List<Violation> violations() {
        return violations;
    }

    private static String summarize(List<Violation> violations) {
        StringBuilder sb = new StringBuilder();
        for (Violation v : violations) {
            if (!sb.isEmpty()) {
                sb.append("; ");
            }
            sb.append(v.field()).append(": ").append(v.message());
        }
        return sb.toString();
    }
}
