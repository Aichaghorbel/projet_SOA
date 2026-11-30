package com.educampus.academic.exception;

import org.springframework.http.HttpStatus;

/** Refus métier renvoyé par Smart Space via gRPC (ex. : session déjà soumise). */
public class SmartSpaceRejectedException extends RuntimeException {

    private final HttpStatus status;

    public SmartSpaceRejectedException(String message, HttpStatus status) {
        super(message);
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
