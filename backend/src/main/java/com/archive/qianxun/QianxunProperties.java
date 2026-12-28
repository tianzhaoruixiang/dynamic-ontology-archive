package com.archive.qianxun;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "archive.qianxun")
public class QianxunProperties {
    private String baseUrl = "http://127.0.0.1:18080";
    private String extractProfile = "extract-expert";
    private String tagProfile = "tag-expert";
    private String ontologyProfile = "ontology-expert";
    private String reviewProfile = "review-expert";
    private int timeoutMs = 90000;
    private double autoIngestThreshold = 0.90;

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getExtractProfile() {
        return extractProfile;
    }

    public void setExtractProfile(String extractProfile) {
        this.extractProfile = extractProfile;
    }

    public String getTagProfile() {
        return tagProfile;
    }

    public void setTagProfile(String tagProfile) {
        this.tagProfile = tagProfile;
    }

    public String getOntologyProfile() {
        return ontologyProfile;
    }

    public void setOntologyProfile(String ontologyProfile) {
        this.ontologyProfile = ontologyProfile;
    }

    public String getReviewProfile() {
        return reviewProfile;
    }

    public void setReviewProfile(String reviewProfile) {
        this.reviewProfile = reviewProfile;
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(int timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public double getAutoIngestThreshold() {
        return autoIngestThreshold;
    }

    public void setAutoIngestThreshold(double autoIngestThreshold) {
        this.autoIngestThreshold = autoIngestThreshold;
    }
}
