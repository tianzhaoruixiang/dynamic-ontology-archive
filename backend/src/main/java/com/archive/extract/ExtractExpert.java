package com.archive.extract;

@FunctionalInterface
public interface ExtractExpert {
    String extract(ExtractCall call);
}
