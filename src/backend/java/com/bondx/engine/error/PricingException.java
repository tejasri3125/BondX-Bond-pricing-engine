package com.bondx.engine.error;

/**
 * Valid input for which no meaningful result exists, e.g. a clean price that no yield in the supported domain can
 * produce, or a solver that fails to converge. Distinct from {@link InvalidInputException} so the API can map it
 * to HTTP 422 rather than 400.
 */
public class PricingException extends RuntimeException {
    public PricingException(String message) {
        super(message);
    }
}
