package com.archive.qianxun;

import com.archive.extract.ExtractCall;
import com.archive.extract.ExtractExpert;
import com.archive.extract.ExtractExpertException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class QianxunExtractExpert implements ExtractExpert {
    private final QianxunClient client;
    private final ObjectMapper mapper = new ObjectMapper();

    public QianxunExtractExpert(QianxunClient client) {
        this.client = client;
    }

    @Override
    public String extract(ExtractCall call) {
        String profile = client.properties().getExtractProfile();
        if (profile == null || profile.isBlank()) {
            throw new ExtractExpertException("extract expert is not configured");
        }
        List<String> models = client.listModels(call.userId());
        if (models.stream().noneMatch(profile::equals)) {
            throw new ExtractExpertException("extract expert is not enabled: " + profile);
        }
        try {
            Map<String, Object> prompt = new LinkedHashMap<>();
            prompt.put("task", "extract-person-organization");
            prompt.put("sourceKind", call.sourceKind());
            prompt.put("properties", call.properties());
            prompt.put("relationTypes", call.relationTypes() == null ? List.of() : call.relationTypes());
            prompt.put("communicationChannels",
                call.communicationChannels() == null ? List.of() : call.communicationChannels());
            if ("unstructured".equals(call.sourceKind())) {
                prompt.put("fileId", call.fileId());
                prompt.put("fileName", call.fileName());
                prompt.put("instruction", "Read the uploaded file by fileId and extract persons and organizations.");
            } else {
                prompt.put("records", mapper.readValue(call.payload() == null ? "[]" : call.payload(), Object.class));
            }
            prompt.put("output", """
                Return JSON with persons, organizations, relations, personRelations, communications, unaligned. proposedProperties is optional. You may propose properties outside the published list.
                personRelations 每项包含 fromPersonIndex、toPersonIndex、fromIdentity、toIdentity、type、confidence、evidence。type 必须来自 relationTypes。身份对象可含 identifier、email、telephone。
                communications 每项包含 subjectPersonIndex、peerPersonIndex、subjectIdentity、peerIdentity、channel、occurredAt、direction、durationSeconds、size、confidence、evidence。channel 必须来自 communicationChannels。
                """);
            return client.chat(call.userId(), profile, mapper.writeValueAsString(prompt));
        } catch (ExtractExpertException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ExtractExpertException("failed to build extract prompt: " + ex.getMessage(), ex);
        }
    }

    public String upload(long userId, String filename, byte[] content) {
        return client.upload(userId, filename, content);
    }
}
