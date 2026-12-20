package org.kobol_lang.examples.orders;

import java.util.List;

/** One refused request with a list of concrete repair actions. */
public final class InvalidOrderException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final List<String> details;

    public InvalidOrderException(List<String> details) {
        super("Order request is invalid: " + String.join("; ", details));
        this.details = List.copyOf(details);
    }

    /** One message per invalid field. */
    public List<String> details() {
        return details;
    }
}
