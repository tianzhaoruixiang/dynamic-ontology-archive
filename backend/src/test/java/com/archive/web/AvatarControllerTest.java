package com.archive.web;

import com.archive.HybridSpringSupport;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Base64;

import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AvatarControllerTest extends HybridSpringSupport {
    private static final byte[] PNG = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;

    @Test
    void uploadAndReadPublicPersonAvatar() throws Exception {
        MvcResult created = mvc.perform(post("/api/persons")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"头像人物"}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String iri = objectMapper.readTree(created.getResponse().getContentAsString())
            .path("data").path("iri").asText();

        MockMultipartFile file = new MockMultipartFile("file", "face.png", "image/png", PNG);
        MvcResult uploaded = mvc.perform(multipart("/api/archives/" + iri + "/avatar")
                .file(file)
                .param("layer", "public")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.url", startsWith("/api/avatars/")))
            .andReturn();
        String url = objectMapper.readTree(uploaded.getResponse().getContentAsString())
            .path("data").path("url").asText();

        mvc.perform(get("/api/archives/" + iri)
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.publicValues['https://schema.org/image']").value(url));

        mvc.perform(get(url)
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Type", startsWith("image/png")))
            .andExpect(content().bytes(PNG));
    }

    @Test
    void privateAvatarCannotBeReadByOtherUsers() throws Exception {
        MvcResult created = mvc.perform(post("/api/persons")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"私有头像"}
                    """))
            .andExpect(status().isOk())
            .andReturn();
        String iri = objectMapper.readTree(created.getResponse().getContentAsString())
            .path("data").path("iri").asText();

        MockMultipartFile file = new MockMultipartFile("file", "secret.png", "image/png", PNG);
        MvcResult uploaded = mvc.perform(multipart("/api/archives/" + iri + "/avatar")
                .file(file)
                .param("layer", "private")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isOk())
            .andReturn();
        String url = objectMapper.readTree(uploaded.getResponse().getContentAsString())
            .path("data").path("url").asText();

        mvc.perform(get(url)
                .header("tgt", "mock-tgt-lisi")
                .header("userId", "3")
                .header("loginName", "lisi"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value(403));
    }
}
