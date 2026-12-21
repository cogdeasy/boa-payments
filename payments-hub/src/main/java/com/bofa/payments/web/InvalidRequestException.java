package com.bofa.payments.web;

/** A request parameter has an unsupported value; mapped to 400 BAD_REQUEST. */
public class InvalidRequestException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public InvalidRequestException(String message) {
        super(message);
    }
}
