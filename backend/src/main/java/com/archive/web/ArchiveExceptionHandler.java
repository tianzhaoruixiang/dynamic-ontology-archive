package com.archive.web;

import com.archive.archive.ArchiveForbiddenException;
import com.archive.archive.ArchiveNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice(assignableTypes = {ArchiveController.class, PersonDossierController.class})
public class ArchiveExceptionHandler {
    @ExceptionHandler(ArchiveNotFoundException.class)
    public ResponseEntity<Map<String, Object>> notFound(ArchiveNotFoundException ex) {
        return envelope(HttpStatus.NOT_FOUND, 404, ex.getMessage() == null ? "not found" : ex.getMessage());
    }

    @ExceptionHandler(ArchiveForbiddenException.class)
    public ResponseEntity<Map<String, Object>> forbidden(ArchiveForbiddenException ex) {
        return envelope(HttpStatus.FORBIDDEN, 403, ex.getMessage() == null ? "permission denied" : ex.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> badRequest(IllegalArgumentException ex) {
        return envelope(HttpStatus.BAD_REQUEST, 400, ex.getMessage() == null ? "bad request" : ex.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> unreadableBody(HttpMessageNotReadableException ex) {
        return envelope(HttpStatus.BAD_REQUEST, 400, "请求内容缺失或格式不正确");
    }

    private static ResponseEntity<Map<String, Object>> envelope(HttpStatus status, int code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("data", null);
        body.put("message", message);
        return ResponseEntity.status(status).body(body);
    }
}
