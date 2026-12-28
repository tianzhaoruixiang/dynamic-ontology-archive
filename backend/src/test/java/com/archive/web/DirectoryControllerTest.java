package com.archive.web;

import com.archive.HybridSpringSupport;
import com.archive.platform.PlatformClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class DirectoryControllerTest extends HybridSpringSupport {
    @Autowired MockMvc mvc;
    @SpyBean PlatformClient platformClient;

    @Test
    void loggedInUserCanReadSanitizedDirectory() throws Exception {
        MvcResult result = mvc.perform(get("/api/directory")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.departments[?(@.departmentId==10000)].departmentName").value(hasItem("总部")))
            .andExpect(jsonPath("$.data.departments[?(@.departmentId==10001)].parentDepartmentId").value(hasItem(10000)))
            .andExpect(jsonPath("$.data.users[?(@.loginName=='admin')].trueName").value(hasItem("管理员")))
            .andExpect(jsonPath("$.data.users[?(@.loginName=='zhangsan')].departmentName").value(hasItem("研发中心")))
            .andExpect(jsonPath("$.data.roles[?(@.roleCode=='ADMIN')].roleName").value(hasItem("超级管理员")))
            .andExpect(jsonPath("$.data.userGroups[?(@.groupId=='1')].groupName").value(hasItem("管理员组")))
            .andReturn();

        String body = result.getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertFalse(body.contains("passWord"));
        org.junit.jupiter.api.Assertions.assertFalse(body.contains("telphone"));
        org.junit.jupiter.api.Assertions.assertFalse(body.contains("admin@example.com"));
        org.junit.jupiter.api.Assertions.assertFalse(body.contains("certNumber"));
    }

    @Test
    void directoryRequiresLogin() throws Exception {
        mvc.perform(get("/api/directory"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void platformDirectoryFailureDoesNotReturnEmptySuccess() throws Exception {
        doThrow(new IllegalStateException("platform directory unavailable"))
            .when(platformClient)
            .getAllDepartmentsAndUsers(anyString(), anyString());

        mvc.perform(get("/api/directory")
                .header("tgt", "mock-tgt-admin")
                .header("userId", "1")
                .header("loginName", "admin"))
            .andExpect(status().is5xxServerError())
            .andExpect(jsonPath("$.code").value(not(0)))
            .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.message").isNotEmpty());
    }
}
