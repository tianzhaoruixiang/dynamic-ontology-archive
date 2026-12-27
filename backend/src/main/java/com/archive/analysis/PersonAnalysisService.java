package com.archive.analysis;

import com.archive.archive.ArchiveNotFoundException;
import com.archive.archive.ArchiveService;
import com.archive.archive.ArchiveView;
import com.archive.communication.CommunicationEvent;
import com.archive.communication.CommunicationService;
import com.archive.ontology.AnalysisCatalog;
import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import com.archive.relation.PersonRelation;
import com.archive.relation.RelationService;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class PersonAnalysisService {
    private static final String NAME_IRI = "https://schema.org/name";
    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 100;
    private static final int MAX_TOP_PEERS = 20;

    private final ArchiveService archives;
    private final RelationService relations;
    private final CommunicationService communications;
    private final OntologyService ontology;

    public PersonAnalysisService(
            ArchiveService archives,
            RelationService relations,
            CommunicationService communications,
            OntologyService ontology) {
        this.archives = archives;
        this.relations = relations;
        this.communications = communications;
        this.ontology = ontology;
    }

    public PersonAnalysis analyze(String personIri, CurrentUser user, int page, int size) {
        int normalizedPage = page < 1 ? 1 : page;
        int normalizedSize = size < 1 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
        ArchiveView subject = archives.getVisible(personIri, user);
        if (!"Person".equals(subject.type())) {
            return PersonAnalysis.empty(normalizedPage, normalizedSize);
        }

        AnalysisCatalog catalog = ontology.analysisCatalog();
        Map<String, ArchiveView> visiblePeers = new LinkedHashMap<>();
        List<PersonRelation> visibleRelations = new ArrayList<>();
        for (PersonRelation relation : relations.listByPerson(personIri)) {
            if (!layerVisible(relation.layer(), relation.ownerUserId(), user)) {
                continue;
            }
            String peerIri = peerOf(personIri, relation.fromIri(), relation.toIri());
            ArchiveView peer = visiblePeer(peerIri, user, visiblePeers);
            if (peer == null) {
                continue;
            }
            visibleRelations.add(relation);
        }

        List<VisibleEvent> visibleEvents = new ArrayList<>();
        for (CommunicationEvent event : communications.listByPerson(personIri)) {
            if (!layerVisible(event.layer(), event.ownerUserId(), user)) {
                continue;
            }
            String peerIri = peerOf(personIri, event.subjectIri(), event.peerIri());
            ArchiveView peer = visiblePeer(peerIri, user, visiblePeers);
            if (peer == null) {
                continue;
            }
            visibleEvents.add(new VisibleEvent(event, peerIri, displayName(peer, user)));
        }

        auditUncoveredPrivateOwners(personIri, user, subject, visibleRelations, visibleEvents);

        List<PersonAnalysis.RelatedPerson> relatedPersons = new ArrayList<>();
        Set<String> relatedPeerIris = new LinkedHashSet<>();
        for (PersonRelation relation : visibleRelations) {
            String peerIri = peerOf(personIri, relation.fromIri(), relation.toIri());
            ArchiveView peer = visiblePeers.get(peerIri);
            relatedPersons.add(new PersonAnalysis.RelatedPerson(
                peerIri,
                displayName(peer, user),
                relation.type(),
                typeLabel(catalog, relation.type()),
                directionLabel(personIri, relation),
                relation.layer()));
            relatedPeerIris.add(peerIri);
        }

        List<PersonAnalysis.GraphNode> nodes = new ArrayList<>();
        nodes.add(new PersonAnalysis.GraphNode(personIri, displayName(subject, user), true));
        for (Map.Entry<String, ArchiveView> entry : visiblePeers.entrySet()) {
            nodes.add(new PersonAnalysis.GraphNode(entry.getKey(), displayName(entry.getValue(), user), false));
        }

        List<PersonAnalysis.GraphEdge> edges = new ArrayList<>();
        for (PersonRelation relation : visibleRelations) {
            String peerIri = peerOf(personIri, relation.fromIri(), relation.toIri());
            edges.add(new PersonAnalysis.GraphEdge(
                personIri, peerIri, typeLabel(catalog, relation.type()), "relation", null));
        }
        Map<String, Map<String, Integer>> channelsByPeer = new LinkedHashMap<>();
        for (VisibleEvent visible : visibleEvents) {
            if (relatedPeerIris.contains(visible.peerIri())) {
                continue;
            }
            channelsByPeer
                .computeIfAbsent(visible.peerIri(), key -> new LinkedHashMap<>())
                .merge(visible.event().channel(), 1, Integer::sum);
        }
        for (Map.Entry<String, Map<String, Integer>> entry : channelsByPeer.entrySet()) {
            String channel = topChannel(entry.getValue());
            edges.add(new PersonAnalysis.GraphEdge(
                personIri, entry.getKey(), channelLabel(catalog, channel), "communication", channel));
        }

        visibleEvents.sort(Comparator.comparing((VisibleEvent item) -> item.event().occurredAt()).reversed());
        int total = visibleEvents.size();
        int fromIndex = Math.min((normalizedPage - 1) * normalizedSize, total);
        int toIndex = Math.min(fromIndex + normalizedSize, total);
        List<PersonAnalysis.CommunicationItem> items = new ArrayList<>();
        for (VisibleEvent visible : visibleEvents.subList(fromIndex, toIndex)) {
            CommunicationEvent event = visible.event();
            items.add(new PersonAnalysis.CommunicationItem(
                event.id(),
                visible.peerIri(),
                visible.peerName(),
                event.channel(),
                event.occurredAt(),
                directionForCurrentPerson(personIri, event),
                event.durationSeconds(),
                event.size(),
                event.layer()));
        }

        return new PersonAnalysis(
            List.copyOf(relatedPersons),
            new PersonAnalysis.Graph(List.copyOf(nodes), List.copyOf(edges)),
            new PersonAnalysis.Communications(List.copyOf(items), total, normalizedPage, normalizedSize),
            statsOf(visibleEvents),
            null);
    }

    private void auditUncoveredPrivateOwners(
            String personIri,
            CurrentUser user,
            ArchiveView subject,
            List<PersonRelation> visibleRelations,
            List<VisibleEvent> visibleEvents) {
        if (user == null || !user.isAdmin()) {
            return;
        }
        Set<Long> covered = new LinkedHashSet<>();
        if (subject.adminPrivateByUser() != null) {
            for (String ownerKey : subject.adminPrivateByUser().keySet()) {
                covered.add(Long.parseLong(ownerKey));
            }
        }
        Set<Long> owners = new LinkedHashSet<>();
        for (PersonRelation relation : visibleRelations) {
            if ("private".equals(relation.layer()) && relation.ownerUserId() != null) {
                owners.add(relation.ownerUserId());
            }
        }
        for (VisibleEvent visible : visibleEvents) {
            CommunicationEvent event = visible.event();
            if ("private".equals(event.layer()) && event.ownerUserId() != null) {
                owners.add(event.ownerUserId());
            }
        }
        for (Long ownerUserId : owners) {
            if (ownerUserId == user.userId() || covered.contains(ownerUserId)) {
                continue;
            }
            archives.recordAdminPrivateOwner(personIri, user, ownerUserId);
        }
    }

    private PersonAnalysis.Stats statsOf(List<VisibleEvent> visibleEvents) {
        Map<String, Integer> byChannel = new LinkedHashMap<>(PersonAnalysis.emptyChannels());
        int callDurationSeconds = 0;
        int[] byHour = new int[24];
        int[] byWeekday = new int[7];
        Map<String, Integer> peerCounts = new LinkedHashMap<>();
        Map<String, String> peerNames = new LinkedHashMap<>();
        ZoneId zone = ZoneId.systemDefault();
        for (VisibleEvent visible : visibleEvents) {
            CommunicationEvent event = visible.event();
            byChannel.merge(event.channel(), 1, Integer::sum);
            if ("call".equals(event.channel()) && event.durationSeconds() != null) {
                callDurationSeconds += event.durationSeconds();
            }
            ZonedDateTime local = event.occurredAt().atZone(zone);
            byHour[local.getHour()]++;
            byWeekday[local.getDayOfWeek().getValue() - 1]++;
            peerCounts.merge(visible.peerIri(), 1, Integer::sum);
            peerNames.putIfAbsent(visible.peerIri(), visible.peerName());
        }
        List<PersonAnalysis.TopPeer> topPeers = peerCounts.entrySet().stream()
            .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                .thenComparing(Map.Entry.comparingByKey()))
            .limit(MAX_TOP_PEERS)
            .map(entry -> new PersonAnalysis.TopPeer(
                entry.getKey(), peerNames.get(entry.getKey()), entry.getValue()))
            .toList();
        return new PersonAnalysis.Stats(
            Map.copyOf(byChannel),
            callDurationSeconds,
            toList(byHour),
            toList(byWeekday),
            topPeers);
    }

    private ArchiveView visiblePeer(String peerIri, CurrentUser user, Map<String, ArchiveView> cache) {
        if (peerIri == null || peerIri.isBlank()) {
            return null;
        }
        if (cache.containsKey(peerIri)) {
            return cache.get(peerIri);
        }
        try {
            ArchiveView view = archives.getVisible(peerIri, user);
            cache.put(peerIri, view);
            return view;
        } catch (ArchiveNotFoundException ex) {
            return null;
        }
    }

    private static boolean layerVisible(String layer, Long ownerUserId, CurrentUser user) {
        if ("public".equals(layer)) {
            return true;
        }
        if (!"private".equals(layer) || ownerUserId == null || user == null) {
            return false;
        }
        return user.isAdmin() || ownerUserId == user.userId();
    }

    private static String peerOf(String personIri, String left, String right) {
        if (personIri.equals(left)) {
            return right;
        }
        if (personIri.equals(right)) {
            return left;
        }
        return right;
    }

    private static String directionForCurrentPerson(String personIri, CommunicationEvent event) {
        String direction = event.direction();
        if (personIri.equals(event.peerIri()) && !personIri.equals(event.subjectIri())) {
            if ("inbound".equals(direction)) {
                return "outbound";
            }
            if ("outbound".equals(direction)) {
                return "inbound";
            }
        }
        return direction;
    }

    private static String directionLabel(String personIri, PersonRelation relation) {
        if (!"superior".equals(relation.type())) {
            return "";
        }
        if (personIri.equals(relation.fromIri()) && !relation.reverse()) {
            return "下级";
        }
        return "上级";
    }

    private static String typeLabel(AnalysisCatalog catalog, String type) {
        return catalog.relationTypes().stream()
            .filter(term -> term.code().equals(type))
            .map(AnalysisCatalog.Term::label)
            .findFirst()
            .orElse(type);
    }

    private static String channelLabel(AnalysisCatalog catalog, String channel) {
        return catalog.communicationChannels().stream()
            .filter(term -> term.code().equals(channel))
            .map(AnalysisCatalog.Term::label)
            .findFirst()
            .orElse(channel);
    }

    private static String topChannel(Map<String, Integer> counts) {
        return counts.entrySet().stream()
            .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                .thenComparing(Map.Entry.comparingByKey()))
            .map(Map.Entry::getKey)
            .findFirst()
            .orElse(null);
    }

    private static String displayName(ArchiveView view, CurrentUser user) {
        String publicName = nameOf(view.publicValues());
        if (!publicName.isBlank()) {
            return publicName;
        }
        String ownPrivateName = nameOf(view.privateValues());
        if (!ownPrivateName.isBlank()) {
            return ownPrivateName;
        }
        if (user != null && user.isAdmin() && view.adminPrivateByUser() != null) {
            for (Map<String, Object> values : view.adminPrivateByUser().values()) {
                String name = nameOf(values);
                if (!name.isBlank()) {
                    return name;
                }
            }
        }
        return view.iri();
    }

    private static String nameOf(Map<String, Object> values) {
        if (values == null) {
            return "";
        }
        Object name = values.get(NAME_IRI);
        if (name == null) {
            return "";
        }
        if (name instanceof Collection<?> collection && !collection.isEmpty()) {
            return String.valueOf(collection.iterator().next());
        }
        return String.valueOf(name);
    }

    private static List<Integer> toList(int[] values) {
        List<Integer> list = new ArrayList<>(values.length);
        for (int value : values) {
            list.add(value);
        }
        return List.copyOf(list);
    }

    private record VisibleEvent(CommunicationEvent event, String peerIri, String peerName) {
    }
}
