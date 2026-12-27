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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "archive.platform.dev-grant-all=false")
@AutoConfigureMockMvc
class ArchivePermissionTest extends HybridSpringSupport {
    @Autowired MockMvc mvc;

    @Test
    void nonAdminWithoutArchiveWriteCannotCreatePerson() throws Exception {
        mvc.perform(post("/api/persons")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"赵六"}
                    """))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void nonAdminWithoutArchiveWriteCannotCreateOrg() throws Exception {
        mvc.perform(post("/api/orgs")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"某研究所"}
                    """))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void nonAdminWithoutArchiveReadCannotGetArchive() throws Exception {
        mvc.perform(get("/api/archives/https://archive.local/id/person/missing")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void nonAdminWithoutArchiveWriteCannotPutPublic() throws Exception {
        mvc.perform(put("/api/archives/https://archive.local/id/person/missing")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/name":"赵六"}
                    """))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void nonAdminWithoutImportOrWriteCannotPutPrivate() throws Exception {
        mvc.perform(put("/api/archives/https://archive.local/id/person/missing/private")
                .header("tgt", "mock-tgt-zhangsan")
                .header("userId", "2")
                .header("loginName", "zhangsan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"https://schema.org/telephone":"13800000009"}
                    """))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value(403));
    }
}
