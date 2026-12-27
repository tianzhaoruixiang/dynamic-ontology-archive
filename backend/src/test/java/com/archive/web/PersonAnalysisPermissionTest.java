package com.archive.web;

import com.archive.HybridSpringSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "archive.platform.dev-grant-all=false")
@AutoConfigureMockMvc
class PersonAnalysisPermissionTest extends HybridSpringSupport {
    @Autowired MockMvc mvc;

    @Test
    void missingArchiveReadIsForbidden() throws Exception {
        mvc.perform(get("/api/person-analysis")
                .param("iri", "https://archive.local/id/person/missing")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value(403));
    }
}
