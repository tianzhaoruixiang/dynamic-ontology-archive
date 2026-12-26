package com.archive.qianxun;

import com.archive.agent.AgentExpertException;
import com.archive.agent.TagCall;
import com.archive.agent.TagExpert;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class QianxunTagExpert implements TagExpert {
    private final QianxunClient client;
    private final ObjectMapper mapper = new ObjectMapper();

    public QianxunTagExpert(QianxunClient client) {
        this.client = client;
    }

    @Override
    public String tag(TagCall call) {
        String profile = client.properties().getTagProfile();
        if (profile == null || profile.isBlank()) {
            throw new AgentExpertException("tag expert is not configured");
        }
        List<String> models = listModels(call.userId());
        if (models.stream().noneMatch(profile::equals)) {
            throw new AgentExpertException("tag expert is not enabled: " + profile);
        }
        try {
            Map<String, Object> prompt = new LinkedHashMap<>();
            prompt.put("task", "tag-archive");
            prompt.put("iri", call.iri());
            prompt.put("type", call.type());
            prompt.put("layer", call.layer());
            prompt.put("properties", call.properties());
            prompt.put("existingTags", call.existingTags());
            prompt.put("sourceSummary", call.sourceSummary());
            prompt.put("output", "Return JSON with tags: name, newTag, confidence, evidence.");
            return client.chat(call.userId(), profile, mapper.writeValueAsString(prompt));
        } catch (AgentExpertException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new AgentExpertException("tag expert call failed: " + ex.getMessage(), ex);
        }
    }

    private List<String> listModels(long userId) {
        try {
            return client.listModels(userId);
        } catch (Exception ex) {
            throw new AgentExpertException("tag expert is not enabled: " + ex.getMessage(), ex);
        }
    }
}
