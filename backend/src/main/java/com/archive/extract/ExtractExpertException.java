package com.archive.extract;

public class ExtractExpertException extends RuntimeException {
    public ExtractExpertException(String message) {
        super(message);
    }

    public ExtractExpertException(String message, Throwable cause) {
        super(message, cause);
    }
}
