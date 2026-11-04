package com.braincell.service;

/**
 * Thrown when the server is already running as many analyses as it allows.
 */
public class AnalysisBusyException extends RuntimeException {

    public AnalysisBusyException(String message) {
        super(message);
    }
}
