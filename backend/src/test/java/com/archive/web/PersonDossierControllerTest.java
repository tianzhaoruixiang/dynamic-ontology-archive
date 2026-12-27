package com.archive.web;

import com.archive.HybridSpringSupport;
import com.archive.archive.ArchiveService;
import com.archive.platform.CurrentUser;
import com.archive.platform.PlatformClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class PersonDossierControllerTest extends HybridSpringSupport {
    private static final CurrentUser ADMIN = new CurrentUser(
        1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));

    @Autowired MockMvc mvc;
    @Autowired ArchiveService archives;
    private String person;
    private String peer;

    @BeforeEach
    void createPeople() {
        person = archives.create("Person", Map.of("https://schema.org/name", "甲"), ADMIN);
        peer = archives.create("Person", Map.of("https://schema.org/name", "乙"), ADMIN);
    }

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String name, int id) {
        return request.header("tgt", "mock-tgt-" + name).header("userId", id).header("loginName", name);
    }

    private static ResultActions send(
            MockMvc target, String iri, String suffix, String body, String name, int id) throws Exception {
        return target.perform(as(post("/api/archives/" + iri + suffix), name, id)
            .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions send(String suffix, String body, String name, int id) throws Exception {
        return send(mvc, person, suffix, body, name, id);
    }

    private static ResultActions analysis(MockMvc target, String iri, String name, int id) throws Exception {
        return target.perform(as(get("/api/person-analysis").param("iri", iri), name, id));
    }

    private ResultActions analysis(String iri, String name, int id) throws Exception {
        return analysis(mvc, iri, name, id);
    }

    private static String relation(String peerIri, String type, String layer) {
        return """
            {"peerIri":"%s","type":"%s","layer":"%s"}
            """.formatted(peerIri, type, layer);
    }

    private static String superior(String peerIri, String direction) {
        return """
            {"peerIri":"%s","type":"superior","direction":"%s","layer":"public"}
            """.formatted(peerIri, direction);
    }

    private static String call(String peerIri, String occurredAt, int seconds, String layer) {
        return """
            {"peerIri":"%s","channel":"call","occurredAt":"%s",
             "direction":"outbound","durationSeconds":%d,"layer":"%s"}
            """.formatted(peerIri, occurredAt, seconds, layer);
    }

    private static void expectBadRequest(ResultActions result, String message) throws Exception {
        result.andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value(400))
            .andExpect(jsonPath("$.message").value(message));
    }

    @Test
    void superiorRelationIsVisibleFromBothSides() throws Exception {
        String body = superior(peer, "superior");
        send("/relations", body, "admin", 1)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.iri").isNotEmpty());
        analysis(person, "admin", 1).andExpect(jsonPath("$.data.relatedPersons[0].directionLabel").value("下级"));
        analysis(peer, "admin", 1).andExpect(jsonPath("$.data.relatedPersons[0].directionLabel").value("上级"));
        expectBadRequest(send("/relations", body, "admin", 1), "该关系已存在");
        // 方向相反也算重复：同一层内两人之间只保留一条上下级关系
        expectBadRequest(send("/relations", superior(peer, "subordinate"), "admin", 1), "该关系已存在");
    }

    @Test
    void subordinateDirectionMakesCurrentPersonTheSubordinate() throws Exception {
        send("/relations", superior(peer, "subordinate"), "admin", 1).andExpect(status().isOk());
        analysis(person, "admin", 1).andExpect(jsonPath("$.data.relatedPersons[0].directionLabel").value("上级"));
        analysis(peer, "admin", 1).andExpect(jsonPath("$.data.relatedPersons[0].directionLabel").value("下级"));
    }

    @Test
    void symmetricRelationAddedFromPeerSideIsDuplicate() throws Exception {
        send("/relations", relation(peer, "colleague", "public"), "admin", 1).andExpect(status().isOk());
        expectBadRequest(
            send(mvc, peer, "/relations", relation(person, "colleague", "public"), "admin", 1), "该关系已存在");
        analysis(peer, "admin", 1).andExpect(jsonPath("$.data.relatedPersons.length()").value(1));
    }

    @Test
    void privateRelationIsHiddenFromOtherUsers() throws Exception {
        String body = relation(peer, "colleague", "private");
        send("/relations", body, "zhangsan", 2).andExpect(status().isOk());
        analysis(person, "zhangsan", 2).andExpect(jsonPath("$.data.relatedPersons.length()").value(1));
        analysis(person, "lisi", 3).andExpect(jsonPath("$.data.relatedPersons.length()").value(0));
        // 他人的私有关系不参与查重，否则会暴露其存在
        send("/relations", body, "lisi", 3).andExpect(status().isOk());
        expectBadRequest(send("/relations", body, "zhangsan", 2), "该关系已存在");
    }

    @Test
    void communicationIsStoredAndCounted() throws Exception {
        send("/communications", call(peer, "2026-12-01T08:00:00Z", 60, "public"), "admin", 1)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.id").isNotEmpty());
        analysis(person, "admin", 1)
            .andExpect(jsonPath("$.data.communications.total").value(1))
            .andExpect(jsonPath("$.data.communications.items[0].direction").value("outbound"))
            .andExpect(jsonPath("$.data.stats.callDurationSeconds").value(60));
        analysis(peer, "admin", 1)
            .andExpect(jsonPath("$.data.communications.items[0].direction").value("inbound"));
    }

    @Test
    void privateCommunicationIsHiddenFromOtherUsers() throws Exception {
        send("/communications", call(peer, "2026-12-01T08:00:00Z", 60, "private"), "zhangsan", 2)
            .andExpect(status().isOk());
        analysis(person, "zhangsan", 2).andExpect(jsonPath("$.data.communications.total").value(1));
        analysis(person, "lisi", 3).andExpect(jsonPath("$.data.communications.total").value(0));
    }

    @Test
    void encodedArchiveIriIsAccepted() throws Exception {
        // 与前端一致：IRI 整体做 URL 编码
        String base = "/api/archives/" + URLEncoder.encode(person, StandardCharsets.UTF_8);
        mvc.perform(as(post(URI.create(base + "/relations")), "admin", 1)
                .contentType(MediaType.APPLICATION_JSON).content(relation(peer, "colleague", "public")))
            .andExpect(status().isOk());
        analysis(person, "admin", 1).andExpect(jsonPath("$.data.relatedPersons.length()").value(1));
    }

    @Test
    void invalidRequestsAreRejected() throws Exception {
        String org = archives.create("Organization", Map.of("https://schema.org/name", "机构"), ADMIN);
        for (String target : List.of("https://archive.local/id/person/missing", org)) {
            expectBadRequest(
                send("/relations", relation(target, "colleague", "public"), "admin", 1), "对端必须是已建档人物");
        }
        expectBadRequest(
            send("/relations", relation(person, "colleague", "public"), "admin", 1), "对端不能是当前人物");
        expectBadRequest(
            send(mvc, org, "/relations", relation(peer, "colleague", "public"), "admin", 1),
            "只有人物档案支持新增关系和通联");
        send("/relations", relation(peer, "stranger", "public"), "admin", 1).andExpect(status().isBadRequest());
        expectBadRequest(
            send("/relations", relation(peer, "superior", "public"), "admin", 1),
            "上下级关系必须指明当前人物是上级还是下级");
        expectBadRequest(
            send("/communications", call(peer, "2026-12-01T08:00:00Z", -1, "public"), "admin", 1),
            "时长和篇幅不能为负数");
        analysis(person, "admin", 1)
            .andExpect(jsonPath("$.data.relatedPersons.length()").value(0))
            .andExpect(jsonPath("$.data.communications.total").value(0));
    }

    @Test
    void invisiblePeerIsRejectedLikeMissingPeer() throws Exception {
        CurrentUser owner = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of());
        String hidden = archives.ingestNew(
            "Person", Map.of("https://schema.org/name", "仅张三可见"), "private", owner);
        String missing = "https://archive.local/id/person/missing";
        for (String target : List.of(hidden, missing)) {
            expectBadRequest(
                send("/relations", relation(target, "colleague", "private"), "lisi", 3), "对端必须是已建档人物");
            expectBadRequest(
                send("/communications", call(target, "2026-12-01T08:00:00Z", 60, "private"), "lisi", 3),
                "对端必须是已建档人物");
        }
        send("/relations", relation(hidden, "colleague", "private"), "zhangsan", 2).andExpect(status().isOk());
    }

    @Test
    void concurrentIdenticalRelationsAreStoredOnce() throws Exception {
        String body = relation(peer, "colleague", "public");
        int count = 8;
        ExecutorService pool = Executors.newFixedThreadPool(count);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return send("/relations", body, "admin", 1).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : results) {
                statuses.add(result.get(60, TimeUnit.SECONDS));
            }
            assertEquals(1, Collections.frequency(statuses, 200), statuses.toString());
            assertEquals(count - 1, Collections.frequency(statuses, 400), statuses.toString());
        } finally {
            pool.shutdownNow();
        }
        analysis(person, "admin", 1).andExpect(jsonPath("$.data.relatedPersons.length()").value(1));
    }

    @Test
    void missingBodyLayerOrTimeZoneIsRejectedWithChineseMessage() throws Exception {
        for (String suffix : List.of("/relations", "/communications")) {
            for (String body : List.of("", "null", "{")) {
                expectBadRequest(send(suffix, body, "admin", 1), "请求内容缺失或格式不正确");
            }
            for (String body : List.of("{}", "{\"layer\":null}", "{\"layer\":\"\"}")) {
                expectBadRequest(send(suffix, body, "admin", 1), "保存范围必须是公开或私有");
            }
        }
        String timeMessage = "发生时间必须是带时区的 ISO-8601 时间";
        expectBadRequest(
            send("/communications", call(peer, "2026-12-01T08:00:00", 60, "public"), "admin", 1), timeMessage);
        expectBadRequest(send("/communications", """
            {"peerIri":"%s","channel":"call","direction":"outbound","layer":"public"}
            """.formatted(peer), "admin", 1), timeMessage);
    }

    // 默认测试配置给所有账号开放档案权限，现有 mock 用户也没有「只有 archive:import」的组合；
    // 这里替换登录结果，权限拦截和判断仍走真实代码
    @Nested
    @AutoConfigureMockMvc // 嵌套类自带 @Import 时不再继承外层的这个注解
    @Import(StubPlatform.class)
    class WithLimitedPermissions {
        // 外层注入的对象来自开放权限的上下文，这里必须使用本类自己的
        @Autowired MockMvc limitedMvc;
        @Autowired ArchiveService limitedArchives;

        @BeforeEach
        void loadPeople() {
            limitedArchives.reloadFromStore();
        }

        @Test
        void importOnlyUserCanWritePrivateButNotPublic() throws Exception {
            for (String layer : List.of("public", "private")) {
                int expected = "public".equals(layer) ? 403 : 200;
                send(limitedMvc, person, "/relations", relation(peer, "colleague", layer), "importer", 11)
                    .andExpect(status().is(expected));
                send(limitedMvc, person, "/communications",
                    call(peer, "2026-12-01T08:00:00Z", 60, layer), "importer", 11)
                    .andExpect(status().is(expected));
            }
            analysis(limitedMvc, person, "importer", 11)
                .andExpect(jsonPath("$.data.relatedPersons.length()").value(1))
                .andExpect(jsonPath("$.data.relatedPersons[0].layer").value("private"))
                .andExpect(jsonPath("$.data.communications.total").value(1));
        }

        @Test
        void readOnlyUserCannotWriteAnyLayer() throws Exception {
            analysis(limitedMvc, person, "reader", 12).andExpect(status().isOk());
            for (String layer : List.of("public", "private")) {
                send(limitedMvc, person, "/relations", relation(peer, "colleague", layer), "reader", 12)
                    .andExpect(status().isForbidden());
                send(limitedMvc, person, "/communications",
                    call(peer, "2026-12-01T08:00:00Z", 60, layer), "reader", 12)
                    .andExpect(status().isForbidden());
            }
        }
    }

    // 不标 @TestConfiguration，否则会被外层测试自动加载
    static class StubPlatform {
        private static final Map<String, Set<String>> PERMISSIONS = Map.of(
            "importer", Set.of("archive:read", "archive:import"),
            "reader", Set.of("archive:read"));

        @Bean
        @Primary
        PlatformClient limitedPlatformClient() {
            return new PlatformClient(null, false) {
                @Override
                public CurrentUser loginVerify(String tgt, String userId, String loginName) {
                    return new CurrentUser(Long.parseLong(userId), loginName, loginName, 10001,
                        List.of("DEV"), PERMISSIONS.get(loginName));
                }
            };
        }
    }
}
