package com.archive.web;

import com.archive.HybridSpringSupport;
import com.archive.archive.ArchiveService;
import com.archive.platform.CurrentUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.hamcrest.Matchers.matchesPattern;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AttachmentControllerTest extends HybridSpringSupport {
    private static final byte[] PDF = "%PDF-1.4 test".getBytes();
    private static final int MAX_BYTES = 10 * 1024 * 1024;
    private static final String NAME = "https://schema.org/name";
    private static final String IMAGE = "https://schema.org/image";
    private static final String REPORT = "https://archive.local/ontology/archive#researchReport";
    private static final CurrentUser ZHANGSAN = new CurrentUser(
        2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write", "archive:import"));

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired ArchiveService archives;

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String name, int id) {
        return request.header("tgt", "mock-tgt-" + name).header("userId", id).header("loginName", name);
    }

    private String createPerson() {
        return archives.create("Person", Map.of(NAME, "附件人物"), ZHANGSAN);
    }

    private static MockMultipartFile pdf(byte[] bytes) {
        return new MockMultipartFile("file", "a.pdf", "application/pdf", bytes);
    }

    private ResultActions uploadFile(String iri, MockMultipartFile file) throws Exception {
        return mvc.perform(as(multipart("/api/archives/" + iri + "/attachments").file(file), "zhangsan", 2));
    }

    private String upload(String iri) throws Exception {
        String body = uploadFile(iri, pdf(PDF))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).path("data").path("url").asText();
    }

    @Test
    void attachmentIsReadableOnlyAfterVisibleRecordReferencesIt() throws Exception {
        String iri = createPerson();
        String url = upload(iri);
        mvc.perform(as(get(url), "zhangsan", 2)).andExpect(status().isNotFound());

        archives.putPrivate(iri, Map.of(REPORT, Map.of("title", "报告", "fileUrl", url)), ZHANGSAN);
        mvc.perform(as(get(url), "zhangsan", 2))
            .andExpect(status().isOk())
            .andExpect(content().contentType("application/pdf"))
            .andExpect(header().string("X-Content-Type-Options", "nosniff"))
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(content().bytes(PDF));
        mvc.perform(as(get(url), "lisi", 3))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void rejectsUnsupportedTypeAndUnknownArchive() throws Exception {
        String iri = createPerson();
        uploadFile(iri, new MockMultipartFile("file", "a.html", "text/html", "<b>x</b>".getBytes()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("附件只支持 jpeg、png、webp、gif、pdf"));
        uploadFile("https://archive.local/id/person/missing", pdf(PDF)).andExpect(status().isNotFound());
    }

    @Test
    void rejectsEmptyFile() throws Exception {
        uploadFile(createPerson(), pdf(new byte[0]))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("附件不能为空"));
    }

    @Test
    void acceptsTenMegabytesAndRejectsOneByteMore() throws Exception {
        String iri = createPerson();
        uploadFile(iri, pdf(new byte[MAX_BYTES])).andExpect(status().isOk());
        uploadFile(iri, pdf(new byte[MAX_BYTES + 1]))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("附件不能超过 10MB"));
    }

    @Test
    void rejectsOrganizationArchive() throws Exception {
        String org = archives.create("Organization", Map.of(NAME, "附件机构"), ZHANGSAN);
        uploadFile(org, pdf(PDF))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("只有人物档案支持上传附件"));
    }

    @Test
    void contentTypeWithParametersFallsBackToFileExtension() throws Exception {
        String iri = createPerson();
        String type = "application/pdf; charset=utf-8";
        uploadFile(iri, new MockMultipartFile("file", "A.PDF", type, PDF))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.contentType").value("application/pdf"));
        uploadFile(iri, new MockMultipartFile("file", "report", type, PDF)).andExpect(status().isBadRequest());
    }

    @Test
    void avatarAndAttachmentUploadsUseSeparateRoutes() throws Exception {
        String iri = createPerson();
        // 与前端一致：IRI 整体做 URL 编码
        String base = "/api/archives/" + URLEncoder.encode(iri, StandardCharsets.UTF_8);
        MockMultipartFile png = new MockMultipartFile("file", "a.png", "image/png", new byte[] {1, 2, 3});

        mvc.perform(as(multipart(URI.create(base + "/attachments")).file(png), "zhangsan", 2))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.objectId").isNotEmpty())
            .andExpect(jsonPath("$.data.contentType").value("image/png"))
            .andExpect(jsonPath("$.data.url", matchesPattern("/api/attachments/[0-9a-f-]{36}")));
        assertFalse(archives.getVisible(iri, ZHANGSAN).privateValues().containsKey(IMAGE));

        mvc.perform(as(multipart(URI.create(base + "/avatar")).file(png), "zhangsan", 2))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.layer").value("private"))
            .andExpect(jsonPath("$.data.url", matchesPattern("/api/avatars/[0-9a-f-]{36}")));
    }

    // 默认测试配置给所有账号开放档案权限；关闭后 mock 用户 zhangsan 没有任何 archive 权限
    @Nested
    @TestPropertySource(properties = "archive.platform.dev-grant-all=false")
    class WithoutArchivePermission {
        // 外层的 mvc 来自开放权限的上下文，这里必须注入本类自己的
        @Autowired MockMvc restrictedMvc;

        @Test
        void rejectsUpload() throws Exception {
            restrictedMvc.perform(as(multipart("/api/archives/https://archive.local/id/person/missing/attachments")
                    .file(pdf(PDF)), "zhangsan", 2))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
        }
    }
}
