package com.archive.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice(assignableTypes = DirectoryController.class)
public class DirectoryExceptionHandler {
    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, Object>> unavailable(IllegalStateException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 502);
        body.put("data", null);
        body.put("message", ex.getMessage() == null || ex.getMessage().isBlank()
            ? "组织目录不可用"
            : ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(body);
    }
}
