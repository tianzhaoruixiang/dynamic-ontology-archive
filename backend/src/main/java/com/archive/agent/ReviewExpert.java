package com.archive.agent;

@FunctionalInterface
public interface ReviewExpert {
    String assist(long userId, String prompt);
}
