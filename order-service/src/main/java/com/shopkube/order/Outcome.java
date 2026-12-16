package com.shopkube.order;

/** The {@code outcome} values of the {@code checkout} log event (operations.md). */
public enum Outcome {
    CONFIRMED("confirmed"),
    EMPTY_CART("empty_cart"),
    INSUFFICIENT_STOCK("insufficient_stock"),
    TOKEN_REJECTED("token_rejected"),
    CART_UNAVAILABLE("cart_unavailable"),
    RESERVATION_FAILED("reservation_failed"),
    SERVICE_CREDENTIAL_REJECTED("service_credential_rejected");

    private final String logValue;

    Outcome(String logValue) {
        this.logValue = logValue;
    }

    /** The fixed word written to the log. */
    public String logValue() {
        return logValue;
    }
}
