package com.archive.ontology;

import java.util.List;

public record AnalysisCatalog(List<Term> relationTypes, List<Term> communicationChannels) {
    public record Term(String code, String label, boolean directed) {}

    public static AnalysisCatalog defaults() {
        return new AnalysisCatalog(
            List.of(
                new Term("family", "亲属", false),
                new Term("colleague", "同事", false),
                new Term("classmate", "同学", false),
                new Term("superior", "上下级", true),
                new Term("associate", "其他关联", false)
            ),
            List.of(
                new Term("call", "通话", false),
                new Term("sms", "短信", false),
                new Term("email", "邮件", false),
                new Term("im", "即时通讯", false)
            )
        );
    }

    public boolean hasRelationType(String code) {
        return relationTypes.stream().anyMatch(term -> term.code().equals(code));
    }

    public boolean hasChannel(String code) {
        return communicationChannels.stream().anyMatch(term -> term.code().equals(code));
    }
}
