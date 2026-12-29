package com.archive.web;

import com.archive.HybridSpringSupport;

import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

@SpringBootTest
@AutoConfigureMockMvc
@Import(OntologyExceptionHandlerTest.ProbeConfig.class)
class OntologyExceptionHandlerTest extends HybridSpringSupport {
    @Autowired MockMvc mvc;

    @Test
    void illegalArgumentOutsideOntologyApiIsNotMappedToBadRequest() {
        ServletException ex = assertThrows(ServletException.class, () ->
            mvc.perform(get("/api/iae-probe")
                    .header("tgt", "mock-tgt-admin")
                    .header("userId", "1")
                    .header("loginName", "admin"))
                .andReturn());
        assertInstanceOf(IllegalArgumentException.class, ex.getCause());
    }

    @TestConfiguration
    static class ProbeConfig {
        @RestController
        static class IllegalArgumentProbeController {
            @PostMapping("/api/iae-probe")
            public String probe() {
                throw new IllegalArgumentException("not an ontology error");
            }
        }
    }
}
