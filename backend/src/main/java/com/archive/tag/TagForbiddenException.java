package com.archive.tag;

public class TagForbiddenException extends RuntimeException {
    public TagForbiddenException(String message) {
        super(message);
    }
}
