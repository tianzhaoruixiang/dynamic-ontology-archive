package com.archive.agent;

public class AgentExpertException extends RuntimeException {
    public AgentExpertException(String message) {
        super(message);
    }

    public AgentExpertException(String message, Throwable cause) {
        super(message, cause);
    }
}
