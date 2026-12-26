package com.archive.web;

import com.archive.archive.ArchiveNotFoundException;
import com.archive.tag.TagForbiddenException;
import com.archive.tag.TagNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice(assignableTypes = TagController.class)
public class TagExceptionHandler {
    @ExceptionHandler({TagNotFoundException.class, ArchiveNotFoundException.class})
    public ResponseEntity<Map<String, Object>> notFound(RuntimeException ex) {
        return envelope(HttpStatus.NOT_FOUND, 404, ex.getMessage() == null ? "not found" : ex.getMessage());
    }

    @ExceptionHandler(TagForbiddenException.class)
    public ResponseEntity<Map<String, Object>> forbidden(TagForbiddenException ex) {
        return envelope(HttpStatus.FORBIDDEN, 403, ex.getMessage() == null ? "permission denied" : ex.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> badRequest(IllegalArgumentException ex) {
        return envelope(HttpStatus.BAD_REQUEST, 400, ex.getMessage() == null ? "bad request" : ex.getMessage());
    }

    private static ResponseEntity<Map<String, Object>> envelope(HttpStatus status, int code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("data", null);
        body.put("message", message);
        return ResponseEntity.status(status).body(body);
    }
}
