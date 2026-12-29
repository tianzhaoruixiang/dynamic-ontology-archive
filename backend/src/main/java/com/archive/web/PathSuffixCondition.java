package com.archive.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.servlet.mvc.condition.RequestCondition;

final class PathSuffixCondition implements RequestCondition<PathSuffixCondition> {
    private final String suffix;
    private final boolean negate;
    private final String[] exclude;

    PathSuffixCondition(String suffix, boolean negate, String... exclude) {
        this.suffix = suffix;
        this.negate = negate;
        this.exclude = exclude == null ? new String[0] : exclude;
    }

    @Override
    public PathSuffixCondition combine(PathSuffixCondition other) {
        return other;
    }

    @Override
    public PathSuffixCondition getMatchingCondition(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        if (context != null && !context.isEmpty() && uri.startsWith(context)) {
            uri = uri.substring(context.length());
        }
        boolean matches = uri.endsWith(suffix);
        for (String excluded : exclude) {
            if (uri.endsWith(excluded)) {
                matches = false;
                break;
            }
        }
        if (negate) {
            matches = !matches;
        }
        return matches ? this : null;
    }

    @Override
    public int compareTo(PathSuffixCondition other, HttpServletRequest request) {
        if (this.negate == other.negate) {
            return 0;
        }
        return this.negate ? 1 : -1;
    }
}
