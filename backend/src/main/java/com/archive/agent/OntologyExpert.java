package com.archive.agent;

@FunctionalInterface
public interface OntologyExpert {
    String suggest(long userId, String prompt);
}
