package com.archive.export;

public class ExportNotFoundException extends RuntimeException {
    public ExportNotFoundException(String message) {
        super(message);
    }
}
