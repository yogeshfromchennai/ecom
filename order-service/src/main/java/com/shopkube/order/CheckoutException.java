package com.shopkube.order;

import org.springframework.http.HttpStatus;

/**
 * A checkout step failed. Carries the response to give the shopper ({@code status}, {@code getMessage()} as the
 * {@code error} text), the log {@link Outcome} and the downstream status if there was one.
 */
public class CheckoutException extends RuntimeException {

    private final Outcome outcome;
    private final HttpStatus status;
    private final Integer downstreamStatus;

    public CheckoutException(Outcome outcome, HttpStatus status, String message, Integer downstreamStatus) {
        super(message);
        this.outcome = outcome;
        this.status = status;
        this.downstreamStatus = downstreamStatus;
    }

    public Outcome outcome() {
        return outcome;
    }

    public HttpStatus status() {
        return status;
    }

    /** The status the downstream service answered with, or null (timeout, refused connection, no call). */
    public Integer downstreamStatus() {
        return downstreamStatus;
    }
}
