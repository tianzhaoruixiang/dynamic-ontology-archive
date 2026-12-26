package com.archive.web;

import com.archive.agent.AgentController;
import com.archive.agent.AgentExpertException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice(assignableTypes = AgentController.class)
public class AgentExceptionHandler {
    @ExceptionHandler(AgentExpertException.class)
    public ResponseEntity<Map<String, Object>> expertFailed(AgentExpertException ex) {
        return envelope(HttpStatus.BAD_GATEWAY, 502, ex.getMessage() == null ? "expert failed" : ex.getMessage());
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
