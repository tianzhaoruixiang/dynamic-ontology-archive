package com.archive.store;

import com.archive.archive.ArchiveFact;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.jena.query.Dataset;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;
import org.apache.jena.rdf.model.StmtIterator;
import org.apache.jena.vocabulary.RDF;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class Tdb2FactStore {
    public static final String ARCHIVE_NS = "https://archive.local/ontology/archive#";
    public static final String TAGGED_WITH = ARCHIVE_NS + "taggedWith";

    private final Dataset dataset;
    private final ObjectMapper mapper = new ObjectMapper();

    public Tdb2FactStore(Dataset dataset) {
        this.dataset = dataset;
    }

    public static String subjectGraph(String iri) {
        return "https://archive.local/graph/subject/" + URLEncoder.encode(iri, StandardCharsets.UTF_8);
    }

    private static String iriFromGraph(String graph) {
        String prefix = "https://archive.local/graph/subject/";
        return URLDecoder.decode(graph.substring(prefix.length()), StandardCharsets.UTF_8);
    }

    public void replaceFacts(String iri, List<ArchiveFact> facts) {
        FusekiDataset.scoped(dataset, List.of(subjectGraph(iri)), true, () -> writeFacts(iri, facts == null ? List.of() : facts));
    }

    public void replaceFactsBatch(Map<String, List<ArchiveFact>> factsByIri) {
        if (factsByIri.isEmpty()) {
            return;
        }
        FusekiDataset.scoped(dataset, factsByIri.keySet().stream().map(Tdb2FactStore::subjectGraph).toList(), true,
            () -> factsByIri.forEach(this::writeFacts));
    }

    public void replaceTagsBatch(Map<String, List<TagAssertion>> tagsByIri) {
        if (tagsByIri.isEmpty()) {
            return;
        }
        FusekiDataset.scoped(dataset, tagsByIri.keySet().stream().map(Tdb2FactStore::subjectGraph).toList(), true,
            () -> tagsByIri.forEach(this::writeTags));
    }

    public void deleteSubject(String iri) {
        FusekiDataset.scoped(dataset, List.of(subjectGraph(iri)), true, () -> dataset.removeNamedModel(subjectGraph(iri)));
    }

    public void replaceAllFacts(Map<String, List<ArchiveFact>> factsByIri) {
        dataset.executeWrite(() -> {
            List<String> graphs = new ArrayList<>();
            dataset.listNames().forEachRemaining(name -> {
                if (name.startsWith("https://archive.local/graph/subject/")) {
                    graphs.add(name);
                }
            });
            Set<String> rewritten = new LinkedHashSet<>();
            if (factsByIri != null) {
                for (Map.Entry<String, List<ArchiveFact>> entry : factsByIri.entrySet()) {
                    writeFacts(entry.getKey(), entry.getValue());
                    rewritten.add(subjectGraph(entry.getKey()));
                }
            }
            for (String graph : graphs) {
                if (!rewritten.contains(graph)) {
                    writeFacts(iriFromGraph(graph), List.of());
                }
            }
        });
    }

    public List<ArchiveFact> readFacts(String iri) {
        List<ArchiveFact> facts = new ArrayList<>();
        FusekiDataset.scoped(dataset, List.of(subjectGraph(iri)), false, () -> facts.addAll(readFactsUnlocked(iri)));
        return facts;
    }

    public Map<String, List<ArchiveFact>> readAllFacts() {
        Map<String, List<ArchiveFact>> all = new LinkedHashMap<>();
        dataset.executeRead(() -> {
            dataset.listNames().forEachRemaining(name -> {
                if (!name.startsWith("https://archive.local/graph/subject/")) {
                    return;
                }
                Model model = dataset.getNamedModel(name);
                for (Resource fact : factNodes(model)) {
                    String iri = stringValue(fact, ARCHIVE_NS + "subject");
                    if (iri != null) {
                        all.computeIfAbsent(iri, key -> new ArrayList<>()).add(toFact(fact));
                    }
                }
            });
        });
        return all;
    }

    public void replaceTags(String iri, List<TagAssertion> tags) {
        FusekiDataset.scoped(dataset, List.of(subjectGraph(iri)), true, () -> writeTags(iri, tags == null ? List.of() : tags));
    }

    public List<TagAssertion> readTags(String iri) {
        List<TagAssertion> tags = new ArrayList<>();
        FusekiDataset.scoped(dataset, List.of(subjectGraph(iri)), false, () -> {
            Model model = dataset.getNamedModel(subjectGraph(iri));
            StmtIterator statements = model.listStatements(null, RDF.type, model.createResource(ARCHIVE_NS + "TagAssertion"));
            while (statements.hasNext()) {
                Resource node = statements.next().getSubject();
                tags.add(new TagAssertion(
                    stringValue(node, ARCHIVE_NS + "tagId"),
                    stringValue(node, ARCHIVE_NS + "layer"),
                    longValue(node, ARCHIVE_NS + "ownerUserId")));
            }
        });
        return tags;
    }

    private void writeFacts(String iri, List<ArchiveFact> facts) {
        Model model = dataset.getNamedModel(subjectGraph(iri));
        List<Resource> existing = new ArrayList<>();
        model.listStatements(null, RDF.type, model.createResource(ARCHIVE_NS + "Fact"))
            .forEachRemaining(stmt -> existing.add(stmt.getSubject()));
        for (Resource resource : existing) {
            model.removeAll(resource, null, null);
        }
        Resource subject = model.createResource(iri);
        List<Statement> stale = new ArrayList<>();
        model.listStatements(subject, null, (RDFNode) null).forEachRemaining(statement -> {
            if (!TAGGED_WITH.equals(statement.getPredicate().getURI())) {
                stale.add(statement);
            }
        });
        for (Statement statement : stale) {
            model.remove(statement);
        }
        int index = 0;
        for (ArchiveFact fact : facts) {
            Resource node = model.createResource(iri + "/fact/" + index++);
            model.add(node, RDF.type, model.createResource(ARCHIVE_NS + "Fact"));
            model.add(node, model.createProperty(ARCHIVE_NS, "subject"), iri);
            model.add(node, model.createProperty(ARCHIVE_NS, "property"), fact.propertyIri());
            model.add(node, model.createProperty(ARCHIVE_NS, "value"), encode(fact.value()));
            model.add(node, model.createProperty(ARCHIVE_NS, "layer"), fact.layer());
            if (fact.ownerUserId() != null) {
                model.add(node, model.createProperty(ARCHIVE_NS, "ownerUserId"), String.valueOf(fact.ownerUserId()));
            }
            if (fact.propertyIri() != null) {
                model.add(subject, model.createProperty(fact.propertyIri()), encode(fact.value()));
            }
        }
    }

    private void writeTags(String iri, List<TagAssertion> tags) {
        Model model = dataset.getNamedModel(subjectGraph(iri));
        List<Resource> existing = new ArrayList<>();
        model.listStatements(null, RDF.type, model.createResource(ARCHIVE_NS + "TagAssertion"))
            .forEachRemaining(stmt -> existing.add(stmt.getSubject()));
        for (Resource resource : existing) {
            model.removeAll(resource, null, null);
        }
        Resource subject = model.createResource(iri);
        model.removeAll(subject, model.createProperty(TAGGED_WITH), null);
        int index = 0;
        for (TagAssertion tag : tags) {
            Resource node = model.createResource(iri + "/tag/" + index++);
            model.add(node, RDF.type, model.createResource(ARCHIVE_NS + "TagAssertion"));
            model.add(node, model.createProperty(ARCHIVE_NS, "tagId"), tag.tagId());
            model.add(node, model.createProperty(ARCHIVE_NS, "layer"), tag.layer());
            if (tag.ownerUserId() != null) {
                model.add(node, model.createProperty(ARCHIVE_NS, "ownerUserId"), String.valueOf(tag.ownerUserId()));
            }
            model.add(subject, model.createProperty(TAGGED_WITH), tag.tagId());
        }
    }

    private List<ArchiveFact> readFactsUnlocked(String iri) {
        return factNodes(dataset.getNamedModel(subjectGraph(iri))).stream().map(this::toFact).toList();
    }

    /** 图中的节点没有顺序，按写入时的序号还原，否则重启后多值和记录的先后会变 */
    private static List<Resource> factNodes(Model model) {
        List<Resource> nodes = new ArrayList<>();
        model.listStatements(null, RDF.type, model.createResource(ARCHIVE_NS + "Fact"))
            .forEachRemaining(statement -> nodes.add(statement.getSubject()));
        nodes.sort(Comparator.comparingInt(Tdb2FactStore::factIndex));
        return nodes;
    }

    private static int factIndex(Resource node) {
        String uri = String.valueOf(node.getURI());
        try {
            return Integer.parseInt(uri.substring(uri.lastIndexOf('/') + 1));
        } catch (NumberFormatException ex) {
            return Integer.MAX_VALUE;
        }
    }

    private ArchiveFact toFact(Resource node) {
        return new ArchiveFact(
            stringValue(node, ARCHIVE_NS + "property"),
            decode(stringValue(node, ARCHIVE_NS + "value")),
            stringValue(node, ARCHIVE_NS + "layer"),
            longValue(node, ARCHIVE_NS + "ownerUserId"));
    }

    private String encode(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception ex) {
            return String.valueOf(value);
        }
    }

    private Object decode(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return mapper.readValue(raw, Object.class);
        } catch (Exception ex) {
            return raw;
        }
    }

    private static String stringValue(Resource node, String propertyIri) {
        Statement statement = node.getProperty(node.getModel().createProperty(propertyIri));
        if (statement == null) {
            return null;
        }
        RDFNode object = statement.getObject();
        return object.isLiteral() ? object.asLiteral().getString() : object.toString();
    }

    private static Long longValue(Resource node, String propertyIri) {
        String raw = stringValue(node, propertyIri);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return Long.parseLong(raw);
    }

    public record TagAssertion(String tagId, String layer, Long ownerUserId) {
    }
}
