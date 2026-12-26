package com.archive.archive;

import com.archive.platform.CurrentUser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class VisibilityFilter {
    private VisibilityFilter() {
    }

    public static ArchiveView apply(
            String iri,
            String type,
            List<ArchiveFact> facts,
            CurrentUser user) {
        Map<String, Object> publicValues = new LinkedHashMap<>();
        Map<String, Object> privateValues = new LinkedHashMap<>();
        Map<String, Map<String, Object>> adminPrivateByUser = new LinkedHashMap<>();

        Map<String, List<Object>> publicBuckets = new LinkedHashMap<>();
        Map<String, List<Object>> privateBuckets = new LinkedHashMap<>();
        Map<String, Map<String, List<Object>>> adminBuckets = new LinkedHashMap<>();

        for (ArchiveFact fact : facts) {
            if (fact.isPublic()) {
                publicBuckets.computeIfAbsent(fact.propertyIri(), key -> new ArrayList<>()).add(fact.value());
                continue;
            }
            if (!fact.isPrivate() || fact.ownerUserId() == null) {
                continue;
            }
            if (fact.ownerUserId() == user.userId()) {
                privateBuckets.computeIfAbsent(fact.propertyIri(), key -> new ArrayList<>()).add(fact.value());
            }
            if (user.isAdmin()) {
                String ownerKey = Long.toString(fact.ownerUserId());
                adminBuckets
                    .computeIfAbsent(ownerKey, key -> new LinkedHashMap<>())
                    .computeIfAbsent(fact.propertyIri(), key -> new ArrayList<>())
                    .add(fact.value());
            }
        }

        collapse(publicBuckets, publicValues);
        collapse(privateBuckets, privateValues);
        for (Map.Entry<String, Map<String, List<Object>>> entry : adminBuckets.entrySet()) {
            Map<String, Object> values = new LinkedHashMap<>();
            collapse(entry.getValue(), values);
            adminPrivateByUser.put(entry.getKey(), values);
        }
        return new ArchiveView(iri, type, publicValues, privateValues, adminPrivateByUser);
    }

    static boolean hasVisibleContent(ArchiveView view, CurrentUser user) {
        if (!view.publicValues().isEmpty() || !view.privateValues().isEmpty()) {
            return true;
        }
        return user.isAdmin() && !view.adminPrivateByUser().isEmpty();
    }

    private static void collapse(Map<String, List<Object>> buckets, Map<String, Object> target) {
        for (Map.Entry<String, List<Object>> entry : buckets.entrySet()) {
            List<Object> values = entry.getValue();
            if (values.size() == 1) {
                target.put(entry.getKey(), values.get(0));
            } else {
                target.put(entry.getKey(), List.copyOf(values));
            }
        }
    }
}
