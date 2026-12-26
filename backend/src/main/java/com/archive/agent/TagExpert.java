package com.archive.agent;

@FunctionalInterface
public interface TagExpert {
    String tag(TagCall call);
}
