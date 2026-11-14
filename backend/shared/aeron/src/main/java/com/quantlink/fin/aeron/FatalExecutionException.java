package com.quantlink.fin.aeron;

/**
 * Fatal execution-path failure (lost fill/order event, queue overflow, broken
 * single-writer invariant). The runner must stop rather than continue with an
 * incomplete position/order book.
 */
public final class FatalExecutionException extends RuntimeException {
    public FatalExecutionException(String message) {
        super(message);
    }

    public FatalExecutionException(String message, Throwable cause) {
        super(message, cause);
    }
}
