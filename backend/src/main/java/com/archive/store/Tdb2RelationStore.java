package com.archive.store;

import com.archive.relation.PersonRelation;
import org.apache.jena.query.Dataset;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;
import org.apache.jena.vocabulary.RDF;

import java.util.ArrayList;
import java.util.List;

public class Tdb2RelationStore {
    public static final String ARCHIVE_NS = Tdb2FactStore.ARCHIVE_NS;
    private static final String SUBJECT_GRAPH_PREFIX = "https://archive.local/graph/subject/";

    private final Dataset dataset;

    public Tdb2RelationStore(Dataset dataset) {
        this.dataset = dataset;
    }

    public void replacePair(PersonRelation forward, PersonRelation reverse) {
        dataset.executeWrite(() -> {
            deleteByIri(forward.iri());
            deleteByIri(reverse.iri());
            write(forward);
            write(reverse);
        });
    }

    public void addPairs(List<PersonRelation> relations) {
        if (relations.isEmpty()) {
            return;
        }
        FusekiDataset.scoped(dataset, relations.stream().map(r -> Tdb2FactStore.subjectGraph(r.fromIri())).distinct().toList(),
            true, () -> relations.forEach(this::write));
    }

    public java.util.Map<String, List<PersonRelation>> listByPersons(java.util.Collection<String> personIris) {
        java.util.Map<String, List<PersonRelation>> result = new java.util.LinkedHashMap<>();
        if (personIris.isEmpty()) {
            return result;
        }
        FusekiDataset.scoped(dataset, personIris.stream().map(Tdb2FactStore::subjectGraph).toList(), false, () -> {
            for (String personIri : personIris) {
                List<PersonRelation> relations = new ArrayList<>();
                Model model = dataset.getNamedModel(Tdb2FactStore.subjectGraph(personIri));
                model.listStatements(null, RDF.type, model.createResource(ARCHIVE_NS + "PersonRelation"))
                    .forEachRemaining(stmt -> relations.add(toRelation(stmt.getSubject())));
                result.put(personIri, relations);
            }
        });
        return result;
    }

    public void deletePair(String forwardIri, String reverseIri) {
        dataset.executeWrite(() -> {
            deleteByIri(forwardIri);
            deleteByIri(reverseIri);
        });
    }

    public List<PersonRelation> listByPerson(String personIri) {
        if (personIri == null || personIri.isBlank()) {
            return List.of();
        }
        List<PersonRelation> relations = new ArrayList<>();
        FusekiDataset.scoped(dataset, List.of(Tdb2FactStore.subjectGraph(personIri)), false, () -> {
            Model model = dataset.getNamedModel(Tdb2FactStore.subjectGraph(personIri));
            model.listStatements(null, RDF.type, model.createResource(ARCHIVE_NS + "PersonRelation"))
                .forEachRemaining(stmt -> relations.add(toRelation(stmt.getSubject())));
        });
        return relations;
    }

    private void deleteByIri(String iri) {
        if (iri == null || iri.isBlank()) {
            return;
        }
        List<String> graphs = new ArrayList<>();
        dataset.listNames().forEachRemaining(name -> {
            if (name.startsWith(SUBJECT_GRAPH_PREFIX)) {
                graphs.add(name);
            }
        });
        for (String graph : graphs) {
            Model model = dataset.getNamedModel(graph);
            Resource resource = model.getResource(iri);
            if (model.containsResource(resource)) {
                model.removeAll(resource, null, null);
            }
        }
    }

    private void write(PersonRelation relation) {
        Model model = dataset.getNamedModel(Tdb2FactStore.subjectGraph(relation.fromIri()));
        Resource resource = model.createResource(relation.iri());
        model.removeAll(resource, null, null);
        model.add(resource, RDF.type, model.createResource(ARCHIVE_NS + "PersonRelation"));
        addLiteral(model, resource, "from", relation.fromIri());
        addLiteral(model, resource, "to", relation.toIri());
        addLiteral(model, resource, "relationType", relation.type());
        addLiteral(model, resource, "layer", relation.layer());
        if (relation.ownerUserId() != null) {
            addLiteral(model, resource, "ownerUserId", String.valueOf(relation.ownerUserId()));
        }
        model.add(resource, model.createProperty(ARCHIVE_NS, "confidence"), model.createTypedLiteral(relation.confidence()));
        addLiteral(model, resource, "sourceBatchId", relation.sourceBatchId());
        model.add(resource, model.createProperty(ARCHIVE_NS, "reverse"), model.createTypedLiteral(relation.reverse()));
    }

    private PersonRelation toRelation(Resource node) {
        return new PersonRelation(
            node.getURI(),
            stringValue(node, ARCHIVE_NS + "from"),
            stringValue(node, ARCHIVE_NS + "to"),
            stringValue(node, ARCHIVE_NS + "relationType"),
            stringValue(node, ARCHIVE_NS + "layer"),
            longValue(node, ARCHIVE_NS + "ownerUserId"),
            doubleValue(node, ARCHIVE_NS + "confidence"),
            stringValue(node, ARCHIVE_NS + "sourceBatchId"),
            booleanValue(node, ARCHIVE_NS + "reverse"));
    }

    private static void addLiteral(Model model, Resource resource, String localName, String value) {
        if (value != null) {
            model.add(resource, model.createProperty(ARCHIVE_NS, localName), value);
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

    private static double doubleValue(Resource node, String propertyIri) {
        Statement statement = node.getProperty(node.getModel().createProperty(propertyIri));
        if (statement == null) {
            return 0d;
        }
        RDFNode object = statement.getObject();
        if (object.isLiteral()) {
            return object.asLiteral().getDouble();
        }
        return Double.parseDouble(object.toString());
    }

    private static boolean booleanValue(Resource node, String propertyIri) {
        Statement statement = node.getProperty(node.getModel().createProperty(propertyIri));
        if (statement == null) {
            return false;
        }
        RDFNode object = statement.getObject();
        if (object.isLiteral()) {
            return object.asLiteral().getBoolean();
        }
        return Boolean.parseBoolean(object.toString());
    }
}
