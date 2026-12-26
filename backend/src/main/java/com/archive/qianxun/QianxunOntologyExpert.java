package com.archive.qianxun;

import com.archive.agent.AgentExpertException;
import com.archive.agent.OntologyExpert;

import java.util.List;

public class QianxunOntologyExpert implements OntologyExpert {
    private final QianxunClient client;

    public QianxunOntologyExpert(QianxunClient client) {
        this.client = client;
    }

    @Override
    public String suggest(long userId, String prompt) {
        String profile = client.properties().getOntologyProfile();
        if (profile == null || profile.isBlank()) {
            throw new AgentExpertException("ontology expert is not configured");
        }
        try {
            List<String> models = client.listModels(userId);
            if (models.stream().noneMatch(profile::equals)) {
                throw new AgentExpertException("ontology expert is not enabled: " + profile);
            }
            return client.chat(userId, profile, prompt == null ? "" : prompt);
        } catch (AgentExpertException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new AgentExpertException("ontology expert call failed: " + ex.getMessage(), ex);
        }
    }
}
