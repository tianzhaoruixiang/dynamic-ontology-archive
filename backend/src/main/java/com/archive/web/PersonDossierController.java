package com.archive.web;

import com.archive.archive.ArchiveForbiddenException;
import com.archive.archive.ArchiveNotFoundException;
import com.archive.archive.ArchiveService;
import com.archive.communication.CommunicationEvent;
import com.archive.communication.CommunicationService;
import com.archive.platform.AuthInterceptor;
import com.archive.platform.CurrentUser;
import com.archive.platform.PlatformClient;
import com.archive.platform.RequirePermission;
import com.archive.relation.PersonRelation;
import com.archive.relation.RelationService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@RestController
public class PersonDossierController {
    private static final String MANUAL = "manual";

    private final ArchiveService archives;
    private final RelationService relations;
    private final CommunicationService communications;
    private final PlatformClient platform;

    public PersonDossierController(
            ArchiveService archives,
            RelationService relations,
            CommunicationService communications,
            PlatformClient platform) {
        this.archives = archives;
        this.relations = relations;
        this.communications = communications;
        this.platform = platform;
    }

    public record RelationRequest(String peerIri, String type, String direction, String layer) {
    }

    public record CommunicationRequest(
        String peerIri, String channel, String occurredAt, String direction,
        Integer durationSeconds, Integer size, String layer) {
    }

    @PostMapping("/api/archives/**")
    @PathSuffix("/relations")
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> addRelation(@RequestBody RelationRequest body, HttpServletRequest request) {
        CurrentUser user = currentUser(request);
        String iri = ArchiveController.extractIri(request, "/relations");
        Long owner = authorize(body.layer(), user);
        requirePeople(iri, body.peerIri(), user);
        boolean currentIsFrom = true;
        if ("superior".equals(body.type())) {
            if (!"superior".equals(body.direction()) && !"subordinate".equals(body.direction())) {
                throw new IllegalArgumentException("上下级关系必须指明当前人物是上级还是下级");
            }
            currentIsFrom = "superior".equals(body.direction());
        }
        PersonRelation relation = new PersonRelation(
            null, currentIsFrom ? iri : body.peerIri(), currentIsFrom ? body.peerIri() : iri,
            body.type(), body.layer(), owner, 1.0, MANUAL, false);
        // 存储层没有唯一约束，查重和写入必须在同一把锁内
        synchronized (relations) {
            // 每条关系在两端各存一份，所以从任一端新增都能查到；上下级不区分方向
            boolean duplicate = relations.listByPerson(iri).stream().anyMatch(item ->
                (body.peerIri().equals(item.fromIri()) || body.peerIri().equals(item.toIri()))
                    && Objects.equals(item.type(), body.type())
                    && Objects.equals(item.layer(), body.layer())
                    && Objects.equals(item.ownerUserId(), owner));
            if (duplicate) {
                throw new IllegalArgumentException("该关系已存在");
            }
            return envelope(Map.of("iri", relations.write(relation)));
        }
    }

    @PostMapping("/api/archives/**")
    @PathSuffix("/communications")
    @RequirePermission(anyOf = {"archive:import", "archive:write"})
    public Map<String, Object> addCommunication(
            @RequestBody CommunicationRequest body, HttpServletRequest request) {
        CurrentUser user = currentUser(request);
        String iri = ArchiveController.extractIri(request, "/communications");
        Long owner = authorize(body.layer(), user);
        requirePeople(iri, body.peerIri(), user);
        if ((body.durationSeconds() != null && body.durationSeconds() < 0)
                || (body.size() != null && body.size() < 0)) {
            throw new IllegalArgumentException("时长和篇幅不能为负数");
        }
        boolean call = "call".equals(body.channel());
        String id = UUID.randomUUID().toString();
        communications.write(new CommunicationEvent(
            id, iri, body.peerIri(), body.channel(), parseTime(body.occurredAt()), body.direction(),
            call ? body.durationSeconds() : null, call ? null : body.size(),
            body.layer(), owner, 1.0, MANUAL));
        return envelope(Map.of("id", id));
    }

    private Long authorize(String layer, CurrentUser user) {
        if ("private".equals(layer)) {
            return user.userId();
        }
        if (!"public".equals(layer)) {
            throw new IllegalArgumentException("保存范围必须是公开或私有");
        }
        if (!platform.hasPermission(user, "archive:write")) {
            throw new ArchiveForbiddenException("permission denied");
        }
        return null;
    }

    private void requirePeople(String iri, String peerIri, CurrentUser user) {
        if (!"Person".equals(archives.getVisible(iri, user).type())) {
            throw new IllegalArgumentException("只有人物档案支持新增关系和通联");
        }
        if (iri.equals(peerIri)) {
            throw new IllegalArgumentException("对端不能是当前人物");
        }
        try {
            if (peerIri != null && "Person".equals(archives.getVisible(peerIri, user).type())) {
                return;
            }
        } catch (ArchiveNotFoundException ignored) {
            // 对端不可见与不存在统一提示，不暴露是否建档
        }
        throw new IllegalArgumentException("对端必须是已建档人物");
    }

    private static Instant parseTime(String raw) {
        try {
            return OffsetDateTime.parse(raw).toInstant();
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("发生时间必须是带时区的 ISO-8601 时间");
        }
    }

    private static CurrentUser currentUser(HttpServletRequest request) {
        return (CurrentUser) request.getAttribute(AuthInterceptor.CURRENT_USER_ATTR);
    }

    private static Map<String, Object> envelope(Object data) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("data", data);
        body.put("message", "success");
        return body;
    }
}
