package com.archive.export;

public class ExportForbiddenException extends RuntimeException {
    public ExportForbiddenException(String message) {
        super(message);
    }
}
