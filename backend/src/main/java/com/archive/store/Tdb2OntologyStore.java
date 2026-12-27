package com.archive.store;

import org.apache.jena.query.Dataset;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;

public class Tdb2OntologyStore {
    public static final String DRAFT_GRAPH = "https://archive.local/graph/ontology/draft";
    public static final String CURRENT_GRAPH = "https://archive.local/graph/ontology/current";
    private static final String CURRENT_IRI = "https://archive.local/ontology/current";
    private static final String VERSION_IRI = "https://archive.local/ontology/archive#version";

    private final Dataset dataset;

    public Tdb2OntologyStore(Dataset dataset) {
        this.dataset = dataset;
    }

    public static String versionGraph(String version) {
        return "https://archive.local/graph/ontology/" + version;
    }

    public OntologySnapshot loadPublished() {
        OntologySnapshot[] holder = new OntologySnapshot[1];
        dataset.executeRead(() -> {
            if (!dataset.containsNamedModel(CURRENT_GRAPH)) {
                return;
            }
            Model current = dataset.getNamedModel(CURRENT_GRAPH);
            Resource subject = current.getResource(CURRENT_IRI);
            Property versionProp = current.createProperty(VERSION_IRI);
            Statement statement = subject.getProperty(versionProp);
            if (statement == null) {
                return;
            }
            String version = statement.getString();
            String graph = versionGraph(version);
            if (!dataset.containsNamedModel(graph)) {
                return;
            }
            Model copy = ModelFactory.createDefaultModel();
            copy.add(dataset.getNamedModel(graph));
            holder[0] = new OntologySnapshot(copy, version);
        });
        return holder[0];
    }

    public void saveDraft(Model draft) {
        dataset.executeWrite(() -> {
            Model graph = dataset.getNamedModel(DRAFT_GRAPH);
            graph.removeAll();
            graph.add(draft);
        });
    }

    public void publish(Model published, String version) {
        dataset.executeWrite(() -> {
            Model graph = dataset.getNamedModel(versionGraph(version));
            graph.removeAll();
            graph.add(published);
            Model current = dataset.getNamedModel(CURRENT_GRAPH);
            current.removeAll();
            Resource subject = current.createResource(CURRENT_IRI);
            current.add(subject, current.createProperty(VERSION_IRI), version);
        });
    }

    public record OntologySnapshot(Model model, String version) {
    }
}
