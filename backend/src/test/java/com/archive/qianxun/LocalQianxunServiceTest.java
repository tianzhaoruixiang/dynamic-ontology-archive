package com.archive.qianxun;

import com.archive.extract.ExtractExpertException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalQianxunServiceTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer llm;

    @AfterEach
    void stopServers() {
        if (llm != null) {
            llm.stop(0);
        }
    }

    @Test
    void fileTextStripsDocxXmlTags() throws Exception {
        byte[] docx = zipEntry("word/document.xml", "<w:t>姓名：林启年</w:t>");
        assertEquals("姓名：林启年", SourceText.fileText("resume.docx", docx));
    }

    @Test
    void resolveSourceReadsUploadedFileAndStructuredRecords() throws Exception {
        Map<String, StoredFile> files = Map.of(
            "file-1", new StoredFile(2, "resume.txt", new byte[0],
                "姓名：林启年\n邮箱：lin.qinian.archive@example.com"));
        JsonNode filePrompt = mapper.readTree(json(Map.of(
            "task", "extract-person-organization",
            "sourceKind", "unstructured",
            "fileId", "file-1")));
        SourceText.Resolved resolved = SourceText.resolveSource(filePrompt.toString(), files);
        assertTrue(resolved.source().contains("林启年"));
        assertEquals("file-1", resolved.request().get("fileId").asText());

        JsonNode recordPrompt = mapper.readTree(json(Map.of(
            "sourceKind", "structured",
            "records", List.of(Map.of("text", "抽取验收人 extract-core@example.com")))));
        assertEquals("抽取验收人 extract-core@example.com",
            SourceText.resolveSource(recordPrompt.toString(), Map.of()).source());

        JsonNode missing = mapper.readTree(json(Map.of("fileId", "missing")));
        ExtractExpertException notFound = assertThrows(ExtractExpertException.class,
            () -> SourceText.resolveSource(missing.toString(), Map.of()));
        assertTrue(notFound.getMessage().contains("找不到上传文件"));

        Map<String, StoredFile> empty = Map.of("file-1", new StoredFile(
            2, "empty.txt", new byte[0], "   "));
        JsonNode emptyPrompt = mapper.readTree(json(Map.of("fileId", "file-1")));
        ExtractExpertException emptyError = assertThrows(ExtractExpertException.class,
            () -> SourceText.resolveSource(emptyPrompt.toString(), empty));
        assertTrue(emptyError.getMessage().contains("抽取材料为空"));
    }

    @Test
    void normalizeExpertJsonUnwrapsFencesAndValidatesEntities() {
        LlmExtractor extractor = new LlmExtractor(new LlmProperties());
        String fenced = """
            ```json
            {"persons":[{"properties":[{"iri":"https://schema.org/name","value":"林启年","confidence":0.96,"evidence":"姓名：林启年"}]}]}
            ```
            """;
        String normalized = extractor.normalizeExpertJson(fenced);
        assertTrue(normalized.contains("\"value\":\"林启年\""));
        assertTrue(normalized.contains("\"organizations\":[]"));
        assertTrue(normalized.contains("\"personRelations\":[]"));
        assertTrue(normalized.contains("\"communications\":[]"));

        assertTrue(assertThrows(ExtractExpertException.class,
            () -> extractor.normalizeExpertJson("not-json")).getMessage().contains("JSON 无法解析"));
        assertTrue(assertThrows(ExtractExpertException.class,
            () -> extractor.normalizeExpertJson("""
                {"persons":[{"iri":"https://schema.org/name","value":"林启年"}],"organizations":[]}
                """)).getMessage().contains("人物或机构不是实体数组"));
    }

    @Test
    void extractWithLlmSendsOntologyListsAndSourceText() throws Exception {
        String content = """
            {"persons":[{"properties":[
              {"iri":"https://schema.org/name","value":"林启年","confidence":0.97,"evidence":"姓名：林启年"},
              {"iri":"https://schema.org/identifier","value":"110101198403156718","confidence":0.97,"evidence":"证件号"}
            ]}],
            "organizations":[{"properties":[{"iri":"https://schema.org/name","value":"北京华清精密仪器研究所","confidence":0.95,"evidence":"任职"}]}],
            "relations":[{"personIndex":0,"organizationIndex":0,"property":"https://schema.org/worksFor","confidence":0.95}],
            "personRelations":[{"fromPersonIndex":0,"toPersonIndex":0,"fromIdentity":{"identifier":"110101198403156718"},"toIdentity":{"email":"shen.ruolan.archive@example.com"},"type":"family","confidence":0.93,"evidence":"配偶沈若兰"}],
            "communications":[{"subjectPersonIndex":0,"peerPersonIndex":0,"subjectIdentity":{"telephone":"13800138001"},"peerIdentity":{"telephone":"13900139002"},"channel":"call","occurredAt":"2024-03-12T09:15:00+08:00","direction":"outbound","durationSeconds":186,"size":null,"confidence":0.92,"evidence":"通话记录"}],
            "unaligned":[]}
            """;
        AtomicReference<String> received = new AtomicReference<>();
        llm = startLlm(received, content);

        Map<String, StoredFile> files = Map.of("file-1", new StoredFile(
            2, "01-林启年-完整简历.docx", new byte[0],
            "个人简历\n姓名：林启年\n证件号：110101198403156718"));
        JsonNode prompt = mapper.readTree(json(Map.of(
            "sourceKind", "unstructured",
            "fileId", "file-1",
            "properties", List.of(Map.of("iri", "https://schema.org/name", "label", "显示名")),
            "relationTypes", List.of(Map.of("id", "family")),
            "communicationChannels", List.of(Map.of("id", "call")))));

        LlmProperties properties = new LlmProperties();
        properties.setBaseUrl("http://127.0.0.1:" + llm.getAddress().getPort());
        properties.setApiKey("test-key");
        properties.setModel("deepseek-flash");
        properties.setTimeoutMs(5000);
        String raw = new LlmExtractor(properties).extract(prompt.toString(), files);
        JsonNode parsed = mapper.readTree(raw);
        assertEquals("林启年", parsed.path("persons").path(0).path("properties").path(0).path("value").asText());
        assertEquals("family", parsed.path("personRelations").path(0).path("type").asText());
        assertEquals("call", parsed.path("communications").path(0).path("channel").asText());

        String sent = received.get();
        assertTrue(sent.contains("deepseek-flash"));
        assertTrue(sent.contains("\"thinking\":{\"type\":\"disabled\"}"));
        assertTrue(sent.contains("\"max_tokens\":16384"));
        assertTrue(sent.contains("林启年"));
        assertTrue(sent.contains("https://schema.org/name"));
        assertTrue(sent.contains("family"));
        assertTrue(sent.contains("worksFor"));
        assertTrue(sent.contains("对象属性"));
        assertTrue(sent.contains("taxID"));
        assertTrue(sent.contains("同名不同人"));
        assertTrue(sent.contains("recordFields"));
        assertTrue(sent.contains("workExperience"));
        assertTrue(sent.contains("educationExperience"));
        assertTrue(sent.contains("紧凑 JSON"));
    }

    @Test
    void extractWithLlmFailsWithoutKeyAndOnModelErrors() throws Exception {
        LlmExtractor unconfigured = new LlmExtractor(new LlmProperties());
        assertTrue(assertThrows(ExtractExpertException.class,
            () -> unconfigured.extract("{}", Map.of())).getMessage().contains("未配置大模型"));

        AtomicReference<String> ignored = new AtomicReference<>();
        llm = startLlm(ignored, "not-json");
        LlmProperties properties = llmProperties();
        assertTrue(assertThrows(ExtractExpertException.class,
            () -> new LlmExtractor(properties).extract("{\"records\":[{\"text\":\"林启年 lin@example.com\"}]}", Map.of()))
            .getMessage().contains("JSON 无法解析"));
        llm.stop(0);

        llm = startLlm(ignored, "");
        properties.setBaseUrl("http://127.0.0.1:" + llm.getAddress().getPort());
        assertTrue(assertThrows(ExtractExpertException.class,
            () -> new LlmExtractor(properties).extract("{\"records\":[{\"text\":\"林启年 lin@example.com\"}]}", Map.of()))
            .getMessage().contains("大模型返回空内容"));

        llm.stop(0);
        llm = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        llm.createContext("/chat/completions", exchange -> {
            byte[] body = "{\"error\":\"upstream unavailable\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(503, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        llm.start();
        properties.setBaseUrl("http://127.0.0.1:" + llm.getAddress().getPort());
        assertTrue(assertThrows(ExtractExpertException.class,
            () -> new LlmExtractor(properties).extract("{\"records\":[{\"text\":\"林启年\"}]}", Map.of()))
            .getMessage().contains("大模型抽取失败: HTTP 503"));
    }

    @Test
    void extractWithLlmFailsWhenModelTimesOut() throws Exception {
        llm = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        llm.createContext("/chat/completions", exchange -> {
            try {
                Thread.sleep(400);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            byte[] body = completion("{\"persons\":[],\"organizations\":[]}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        llm.start();
        LlmProperties properties = llmProperties();
        properties.setTimeoutMs(50);
        ExtractExpertException error = assertThrows(ExtractExpertException.class,
            () -> new LlmExtractor(properties).extract(
                "{\"records\":[{\"text\":\"林启年 lin@example.com\"}]}", Map.of()));
        assertTrue(error.getMessage().contains("大模型抽取超时"), error.getMessage());
    }

    @Test
    void localServicePortsModelsUploadAndDeterministicExperts() throws Exception {
        AtomicReference<String> received = new AtomicReference<>();
        llm = startLlm(received, """
            {"persons":[{"properties":[{"iri":"https://schema.org/email","value":"extract-core@example.com","confidence":0.96,"evidence":"extract-core@example.com"}]}],"organizations":[],"relations":[],"unaligned":[]}
            """);
        LlmProperties properties = llmProperties();
        LocalQianxunService service = new LocalQianxunService(properties);
        assertEquals(List.of("extract-expert", "tag-expert", "ontology-expert", "review-expert"),
            service.listModels());

        String tag = service.chat(2, "tag-expert",
            json(Map.of("sourceSummary", "张三", "output", "Return JSON")));
        assertTrue(tag.contains("重点关注"));
        assertTrue(service.chat(2, "tag-expert", "LOW_CONFIDENCE").contains("待审核标签"));
        assertTrue(service.chat(2, "ontology-expert", "Organization 风险")
            .contains("\"type\":\"Organization\""));
        assertTrue(service.chat(2, "review-expert", "please reject").contains("\"decision\":\"reject\""));
        assertEquals("not-json", service.chat(2, "extract-expert", "NON_JSON"));
        assertThrows(ExtractExpertException.class, () -> service.chat(2, "unknown-expert", "x"));

        String fileId = service.upload(2, "resume.txt",
            "抽取验收人 extract-core@example.com".getBytes(StandardCharsets.UTF_8));
        String extracted = service.chat(2, "extract-expert",
            json(Map.of("sourceKind", "unstructured", "fileId", fileId, "properties", List.of())));
        assertTrue(extracted.contains("extract-core@example.com"));
    }

    @Test
    void fakeDeepSeekExtractsEmailFromCoreFlowSource() throws Exception {
        String prompt = json(Map.of(
            "source", "抽取验收人 extract-core@example.com",
            "properties", List.of(Map.of("iri", "https://schema.org/email"))));
        JsonNode parsed = mapper.readTree(FakeDeepSeekServer.extractFromFakePrompt(prompt));
        JsonNode properties = parsed.path("persons").path(0).path("properties");
        boolean email = false;
        for (JsonNode property : properties) {
            if ("extract-core@example.com".equals(property.path("value").asText())) {
                email = true;
            }
        }
        assertTrue(email);
        assertTrue(parsed.path("personRelations").isArray());
        assertTrue(parsed.path("communications").isArray());

        try (FakeDeepSeekServer fake = FakeDeepSeekServer.start()) {
            String body = json(Map.of("messages", List.of(
                Map.of("role", "system", "content", "system prompt"),
                Map.of("role", "user", "content", prompt))));
            HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create(fake.baseUrl() + "/chat/completions"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build(),
                HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode());
            JsonNode content = mapper.readTree(mapper.readTree(response.body())
                .path("choices").path(0).path("message").path("content").asText());
            boolean hasName = false;
            for (JsonNode property : content.path("persons").path(0).path("properties")) {
                if ("抽取验收人".equals(property.path("value").asText())) {
                    hasName = true;
                }
            }
            assertTrue(hasName);
        }
    }

    private LlmProperties llmProperties() {
        LlmProperties properties = new LlmProperties();
        properties.setBaseUrl("http://127.0.0.1:" + llm.getAddress().getPort());
        properties.setApiKey("test-key");
        properties.setModel("deepseek-flash");
        properties.setTimeoutMs(5000);
        return properties;
    }

    private HttpServer startLlm(AtomicReference<String> received, String content) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = completion(content).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return server;
    }

    private String completion(String content) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", "assistant");
        message.put("content", content);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("choices", List.of(Map.of("message", message)));
        return json(response);
    }

    private String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static byte[] zipEntry(String name, String content) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry(name));
            zip.write(content.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return out.toByteArray();
    }
}
