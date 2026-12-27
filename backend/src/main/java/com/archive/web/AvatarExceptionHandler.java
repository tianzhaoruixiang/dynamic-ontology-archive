package com.archive.web;

import com.archive.archive.ArchiveForbiddenException;
import com.archive.archive.ArchiveNotFoundException;
import com.archive.avatar.AvatarForbiddenException;
import com.archive.avatar.AvatarNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice(assignableTypes = {AvatarController.class, AttachmentController.class})
public class AvatarExceptionHandler {
    @ExceptionHandler({AvatarNotFoundException.class, ArchiveNotFoundException.class})
    public ResponseEntity<Map<String, Object>> notFound(RuntimeException ex) {
        return envelope(HttpStatus.NOT_FOUND, 404, ex.getMessage() == null ? "not found" : ex.getMessage());
    }

    @ExceptionHandler({AvatarForbiddenException.class, ArchiveForbiddenException.class})
    public ResponseEntity<Map<String, Object>> forbidden(RuntimeException ex) {
        return envelope(HttpStatus.FORBIDDEN, 403, ex.getMessage() == null ? "permission denied" : ex.getMessage());
    }

    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
    public ResponseEntity<Map<String, Object>> badRequest(RuntimeException ex) {
        HttpStatus status = ex instanceof IllegalStateException ? HttpStatus.BAD_GATEWAY : HttpStatus.BAD_REQUEST;
        int code = status.value();
        return envelope(status, code, ex.getMessage() == null ? "bad request" : ex.getMessage());
    }

    private static ResponseEntity<Map<String, Object>> envelope(HttpStatus status, int code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("data", null);
        body.put("message", message);
        return ResponseEntity.status(status).body(body);
    }
}
