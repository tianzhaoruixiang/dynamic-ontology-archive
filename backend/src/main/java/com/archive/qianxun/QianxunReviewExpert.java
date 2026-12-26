package com.archive.qianxun;

import com.archive.agent.AgentExpertException;
import com.archive.agent.ReviewExpert;

import java.util.List;

public class QianxunReviewExpert implements ReviewExpert {
    private final QianxunClient client;

    public QianxunReviewExpert(QianxunClient client) {
        this.client = client;
    }

    @Override
    public String assist(long userId, String prompt) {
        String profile = client.properties().getReviewProfile();
        if (profile == null || profile.isBlank()) {
            throw new AgentExpertException("review expert is not configured");
        }
        try {
            List<String> models = client.listModels(userId);
            if (models.stream().noneMatch(profile::equals)) {
                throw new AgentExpertException("review expert is not enabled: " + profile);
            }
            return client.chat(userId, profile, prompt == null ? "" : prompt);
        } catch (AgentExpertException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new AgentExpertException("review expert call failed: " + ex.getMessage(), ex);
        }
    }
}
