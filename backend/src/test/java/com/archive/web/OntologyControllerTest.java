package com.archive.web;

import com.archive.HybridSpringSupport;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class OntologyControllerTest extends HybridSpringSupport {
    @Autowired MockMvc mvc;

    @Test
    void schemaRequiresLogin() throws Exception {
        mvc.perform(get("/api/ontology/schema").param("type", "Person"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void loggedInUserCanReadPersonSchema() throws Exception {
        mvc.perform(get("/api/ontology/schema")
                .param("type", "Person")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.message").value("success"))
            .andExpect(jsonPath("$.data.type").value("Person"))
            .andExpect(jsonPath("$.data.properties[*].iri", hasItem("https://schema.org/name")))
            .andExpect(jsonPath("$.data.properties[*].iri",
                not(hasItem("https://archive.local/ontology/archive#riskLevel"))))
            .andExpect(jsonPath("$.data.properties[?(@.iri=='https://schema.org/name')].description")
                .isNotEmpty());
    }

    @Test
    void loggedInUserCanReadOrganizationSchema() throws Exception {
        mvc.perform(get("/api/ontology/schema")
                .param("type", "Organization")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.type").value("Organization"))
            .andExpect(jsonPath("$.data.properties[*].iri", hasItem("https://schema.org/legalName")));
    }

    @Test
    @DirtiesContext
    void adminCanAddLocalPropertyAndPublish() throws Exception {
        mvc.perform(post("/api/ontology/properties")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"type":"Person","iri":"https://archive.local/ontology/archive#riskLevel",
                     "label":"风险等级","valueType":"string","multiValued":false}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0));

        mvc.perform(post("/api/ontology/publish")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0));

        mvc.perform(get("/api/ontology/schema")
                .param("type", "Person")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.properties[*].iri",
                hasItem("https://archive.local/ontology/archive#riskLevel")));
    }

    @Test
    @DirtiesContext
    void adminCanPatchDisplayFieldsAndDeprecateProperty() throws Exception {
        mvc.perform(post("/api/ontology/properties")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"type":"Person","iri":"https://archive.local/ontology/archive#riskLevel",
                     "label":"风险等级","valueType":"string","multiValued":false}
                    """))
            .andExpect(status().isOk());
        mvc.perform(post("/api/ontology/publish")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk());

        mvc.perform(patch("/api/ontology/properties")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"iri":"https://schema.org/name","label":"姓名","group":"身份","order":4,
                     "showInDetail":true,"showInList":false,"searchable":true}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.message").value("success"));

        mvc.perform(post("/api/ontology/properties/deprecate")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"iri":"https://archive.local/ontology/archive#riskLevel"}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0));

        mvc.perform(post("/api/ontology/publish")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk());

        mvc.perform(get("/api/ontology/schema")
                .param("type", "Person")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.properties[?(@.iri=='https://schema.org/name')].label", hasItem("姓名")))
            .andExpect(jsonPath("$.data.properties[?(@.iri=='https://schema.org/name')].iri",
                hasItem("https://schema.org/name")))
            .andExpect(jsonPath("$.data.properties[?(@.iri=='https://archive.local/ontology/archive#riskLevel')].deprecated",
                hasItem(true)));
    }

    @Test
    void adminCanListExtractProposalsAndPendingFacts() throws Exception {
        mvc.perform(get("/api/ontology/proposals")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data").isArray());

        mvc.perform(get("/api/ontology/pending-facts")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data").isArray());
    }

    @Test
    void objectOptionsComeFromExistingSubjects() throws Exception {
        mvc.perform(post("/api/orgs")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"选项机构"}
                    """))
            .andExpect(status().isOk());

        mvc.perform(get("/api/ontology/options")
                .param("type", "Person")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data['https://schema.org/worksFor'][*].label", hasItem("选项机构")));
    }
}
