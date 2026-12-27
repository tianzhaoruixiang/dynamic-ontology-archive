package com.archive.web;

import com.archive.HybridSpringSupport;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "archive.platform.dev-grant-all=false")
@AutoConfigureMockMvc
class OntologyPermissionTest extends HybridSpringSupport {
    @Autowired MockMvc mvc;

    @Test
    void nonAdminWithoutArchiveReadCannotGetSchema() throws Exception {
        mvc.perform(get("/api/ontology/schema")
                .param("type", "Person")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void nonAdminWithoutOntologyManageCannotAddProperty() throws Exception {
        mvc.perform(post("/api/ontology/properties")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"type":"Person","iri":"https://archive.local/ontology/archive#riskLevel",
                     "label":"风险等级","valueType":"string","multiValued":false}
                    """))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void nonAdminWithoutOntologyManageCannotListProposals() throws Exception {
        mvc.perform(get("/api/ontology/proposals")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void nonAdminWithoutOntologyManageCannotPublish() throws Exception {
        mvc.perform(post("/api/ontology/publish")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value(403));
    }
}
