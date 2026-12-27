package com.archive.web;

import com.archive.export.ExportForbiddenException;
import com.archive.export.ExportNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice(assignableTypes = ExportController.class)
public class ExportExceptionHandler {
    @ExceptionHandler(ExportNotFoundException.class)
    public ResponseEntity<Map<String, Object>> notFound(ExportNotFoundException ex) {
        return envelope(HttpStatus.NOT_FOUND, 404, ex.getMessage() == null ? "not found" : ex.getMessage());
    }

    @ExceptionHandler(ExportForbiddenException.class)
    public ResponseEntity<Map<String, Object>> forbidden(ExportForbiddenException ex) {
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
