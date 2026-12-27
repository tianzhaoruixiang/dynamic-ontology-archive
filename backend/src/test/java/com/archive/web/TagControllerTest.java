package com.archive.web;

import com.archive.HybridSpringSupport;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class TagControllerTest extends HybridSpringSupport {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;

    @Test
    void ownerOnlyTagIsHiddenFromUnauthorizedDetailAndList() throws Exception {
        MvcResult createdArchive = mvc.perform(post("/api/persons")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"赵六"}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String iri = objectMapper.readTree(createdArchive.getResponse().getContentAsString())
            .path("data").path("iri").asText();

        MvcResult createdTag = mvc.perform(post("/api/tags")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"重点关注"}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.id").isNotEmpty())
            .andReturn();
        String tagId = objectMapper.readTree(createdTag.getResponse().getContentAsString())
            .path("data").path("id").asText();

        mvc.perform(post("/api/archives/" + iri + "/tags")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"tagId":"%s","layer":"public"}
                    """.formatted(tagId)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0));

        mvc.perform(get("/api/archives/" + iri + "/tags")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].id").value(tagId))
            .andExpect(jsonPath("$.data[0].name").value("重点关注"));

        mvc.perform(get("/api/archives/" + iri + "/tags")
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").isArray())
            .andExpect(jsonPath("$.data").isEmpty());

        mvc.perform(get("/api/tags")
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[?(@.id=='%s')]".formatted(tagId)).isEmpty());

        mvc.perform(get("/api/tags")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[?(@.id=='%s')]".formatted(tagId)).isNotEmpty());

        mvc.perform(get("/api/archives/" + iri + "/tags")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].id").value(tagId));

        mvc.perform(post("/api/tags/" + tagId + "/grants")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"subjectType":"user","subjectId":"3"}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0));

        mvc.perform(get("/api/archives/" + iri + "/tags")
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].id").value(tagId));
    }

    @Test
    void privateLayerTagStaysHiddenWithoutPrivateLayerVisibility() throws Exception {
        MvcResult createdArchive = mvc.perform(post("/api/persons")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"赵六"}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String iri = objectMapper.readTree(createdArchive.getResponse().getContentAsString())
            .path("data").path("iri").asText();

        mvc.perform(put("/api/archives/" + iri + "/private")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/telephone":"13800000009"}
                    """))
            .andExpect(status().isOk());

        MvcResult createdTag = mvc.perform(post("/api/tags")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"私有关注"}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String tagId = objectMapper.readTree(createdTag.getResponse().getContentAsString())
            .path("data").path("id").asText();

        mvc.perform(post("/api/archives/" + iri + "/tags")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"tagId":"%s","layer":"private"}
                    """.formatted(tagId)))
            .andExpect(status().isOk());

        mvc.perform(post("/api/tags/" + tagId + "/grants")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"subjectType":"user","subjectId":"3"}
                    """))
            .andExpect(status().isOk());

        mvc.perform(get("/api/archives/" + iri + "/tags")
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").isEmpty());

        mvc.perform(get("/api/archives/" + iri + "/tags")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].id").value(tagId));
    }

    @Test
    void privateTaggingWithoutOwnedPrivateLayerIsRejected() throws Exception {
        MvcResult createdArchive = mvc.perform(post("/api/persons")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"赵六"}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String iri = objectMapper.readTree(createdArchive.getResponse().getContentAsString())
            .path("data").path("iri").asText();

        MvcResult createdTag = mvc.perform(post("/api/tags")
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"李四私有层"}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String tagId = objectMapper.readTree(createdTag.getResponse().getContentAsString())
            .path("data").path("id").asText();

        mvc.perform(post("/api/archives/" + iri + "/tags")
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"tagId":"%s","layer":"private"}
                    """.formatted(tagId)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void userGroupGrantVisibleAfterLogin() throws Exception {
        MvcResult createdTag = mvc.perform(post("/api/tags")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"产品组标签"}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String tagId = objectMapper.readTree(createdTag.getResponse().getContentAsString())
            .path("data").path("id").asText();

        mvc.perform(get("/api/tags")
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[?(@.id=='%s')]".formatted(tagId)).isEmpty());

        mvc.perform(post("/api/tags/" + tagId + "/grants")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"subjectType":"userGroup","subjectId":"3"}
                    """))
            .andExpect(status().isOk());

        mvc.perform(get("/api/tags")
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[?(@.id=='%s')]".formatted(tagId)).isNotEmpty());
    }

    @Test
    void tagEndpointsRequireLogin() throws Exception {
        mvc.perform(get("/api/tags"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value(401));
    }
}
