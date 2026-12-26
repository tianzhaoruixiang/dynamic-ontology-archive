package com.archive.web;

import com.archive.ontology.OntologyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice(assignableTypes = OntologyController.class)
public class OntologyExceptionHandler {
    @ExceptionHandler({IllegalArgumentException.class, OntologyException.class})
    public ResponseEntity<Map<String, Object>> handle(RuntimeException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 400);
        body.put("data", null);
        body.put("message", ex.getMessage() == null ? "bad request" : ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }
}
