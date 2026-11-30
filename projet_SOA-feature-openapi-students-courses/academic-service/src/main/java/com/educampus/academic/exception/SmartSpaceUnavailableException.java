package com.educampus.academic.exception;

/** Smart Space (gRPC) indisponible, en dépassement de deadline ou inaccessible. */
public class SmartSpaceUnavailableException extends RuntimeException {

    public SmartSpaceUnavailableException(String message) {
        super(message);
    }

    public SmartSpaceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
