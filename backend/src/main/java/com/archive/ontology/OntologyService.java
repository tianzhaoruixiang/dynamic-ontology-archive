package com.archive.ontology;

import openllet.owlapi.OpenlletReasonerFactory;
import com.archive.store.HybridStore;
import com.archive.store.Tdb2OntologyStore;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;
import org.apache.jena.rdf.model.StmtIterator;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.vocabulary.OWL;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.RDFS;
import org.apache.jena.vocabulary.XSD;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.io.StreamDocumentSource;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

public class OntologyService {
    private static final Logger log = LoggerFactory.getLogger(OntologyService.class);
    public static final String SCHEMA_NS = "https://schema.org/";
    public static final String ARCHIVE_NS = "https://archive.local/ontology/archive#";
    private static final String DEFAULT_RESOURCE = "ontology/schemaorg-core.ttl";
    private static final String DOSSIER_RESOURCE = "ontology/person-dossier.ttl";
    private static final String ORG_STRUCTURE_RESOURCE = "ontology/org-structure.ttl";
    private static final String PERSON_SQL_RESOURCE = "ontology/person-sql.ttl";
    private static final String RECORD = "record";

    private static final Set<String> ALLOWED_TYPES = Set.of("Person", "Organization");
    private static final Set<String> ALLOWED_VALUE_TYPES = Set.of(
        "string", "number", "date", "boolean", "object", "url");
    private static final Set<String> SYNONYM_LOCAL_NAMES = Set.of(
        "personname", "orgname", "email", "name", "alternatename", "additionalname",
        "givenname", "familyname", "gender", "birthdate", "nationality", "telephone",
        "identifier", "jobtitle", "worksfor", "affiliation", "alumniof", "knowsabout",
        "knowslanguage", "address", "description", "image", "url", "sameas", "award",
        "legalname", "taxid", "leicode", "duns", "legaladdress", "foundingdate",
        "dissolutiondate", "founder", "employee", "member", "alumni",
        "parentorganization", "suborganization", "department", "location",
        "areaserved", "logo", "sourcedocument");
    private static final Set<String> PATCHABLE_FIELDS = Set.of(
        "label", "description", "group", "order", "showInDetail", "showInList", "searchable",
        "multiValued", "required", "valueType");
    private static final Set<String> LOCAL_ONLY_FIELDS = Set.of("multiValued", "required", "valueType");
    private static final String NAME_IRI = SCHEMA_NS + "name";

    private final Property appliesTo;
    private final Property valueTypeProp;
    private final Property multiValuedProp;
    private final Property requiredProp;
    private final Property deprecatedProp;
    private final Property groupProp;
    private final Property orderProp;
    private final Property showInDetailProp;
    private final Property showInListProp;
    private final Property searchableProp;
    private final Property recordFieldProp;
    private final Property fieldNameProp;

    private Model published;
    private Model draft;
    private String version;
    private Path ontologyStoreDir;
    private Tdb2OntologyStore tdb2Store;
    private Predicate<String> factChecker = iri -> false;
    private boolean schemaOrgRepaired;
    private boolean personDossierMerged;

    public OntologyService(Model initial) {
        Model seed = ModelFactory.createDefaultModel().add(initial);
        this.appliesTo = seed.createProperty(ARCHIVE_NS, "appliesTo");
        this.valueTypeProp = seed.createProperty(ARCHIVE_NS, "valueType");
        this.multiValuedProp = seed.createProperty(ARCHIVE_NS, "multiValued");
        this.requiredProp = seed.createProperty(ARCHIVE_NS, "required");
        this.deprecatedProp = seed.createProperty(ARCHIVE_NS, "deprecated");
        this.groupProp = seed.createProperty(ARCHIVE_NS, "group");
        this.orderProp = seed.createProperty(ARCHIVE_NS, "order");
        this.showInDetailProp = seed.createProperty(ARCHIVE_NS, "showInDetail");
        this.showInListProp = seed.createProperty(ARCHIVE_NS, "showInList");
        this.searchableProp = seed.createProperty(ARCHIVE_NS, "searchable");
        this.recordFieldProp = seed.createProperty(ARCHIVE_NS, "recordField");
        this.fieldNameProp = seed.createProperty(ARCHIVE_NS, "fieldName");
        this.published = seed;
        this.personDossierMerged = ensurePersonDossier(this.published);
        this.schemaOrgRepaired = personDossierMerged
            | restoreSchemaOrgProperties(this.published)
            | ensureAllPropertiesMultiValued(this.published)
            | ensurePersonListBasics(this.published)
            | ensureAnalysisCatalog(this.published);
        this.draft = copy(this.published);
        this.version = "1";
    }

    public static OntologyService loadDefault() {
        return new OntologyService(readResource(DEFAULT_RESOURCE));
    }

    private static Model readResource(String resource) {
        Model model = ModelFactory.createDefaultModel();
        try (InputStream in = OntologyService.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new OntologyException("missing " + resource);
            }
            RDFDataMgr.read(model, in, Lang.TURTLE);
            return model;
        } catch (OntologyException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new OntologyException("failed to load " + resource + ": " + ex.getMessage());
        }
    }

    public static OntologyService open(HybridStore store) {
        if (store == null) {
            throw new IllegalArgumentException("store is required");
        }
        Tdb2OntologyStore ontologyStore = new Tdb2OntologyStore(store.dataset());
        Tdb2OntologyStore.OntologySnapshot snapshot = ontologyStore.loadPublished();
        OntologyService service;
        if (snapshot == null) {
            service = loadDefault();
            ontologyStore.publish(service.published, service.version);
        } else {
            service = new OntologyService(snapshot.model());
            service.version = snapshot.version();
            service.bumpVersionAfterDossierMerge();
        }
        service.tdb2Store = ontologyStore;
        service.persistSchemaOrgRepairIfNeeded();
        return service;
    }

    public static OntologyService persistent(Path dataDir) {
        if (dataDir == null) {
            throw new IllegalArgumentException("data directory is required");
        }
        Path ontologyDir = dataDir.resolve("ontology");
        Path currentFile = ontologyDir.resolve("current.txt");
        Path publishedFile = ontologyDir.resolve("published.ttl");
        OntologyService service;
        if (Files.isRegularFile(currentFile)) {
            try {
                String current = Files.readString(currentFile, StandardCharsets.UTF_8).trim();
                Path snapshotTtl = ontologyDir.resolve("snapshots").resolve(current).resolve("published.ttl");
                Model model = ModelFactory.createDefaultModel();
                RDFDataMgr.read(model, snapshotTtl.toUri().toString(), Lang.TURTLE);
                service = new OntologyService(model);
                service.version = current;
                service.bumpVersionAfterDossierMerge();
            } catch (IOException ex) {
                throw new OntologyException("failed to read ontology snapshot: " + ex.getMessage());
            }
        } else if (Files.isRegularFile(publishedFile)) {
            Model model = ModelFactory.createDefaultModel();
            RDFDataMgr.read(model, publishedFile.toUri().toString(), Lang.TURTLE);
            service = new OntologyService(model);
            Path versionFile = ontologyDir.resolve("version.txt");
            if (Files.isRegularFile(versionFile)) {
                try {
                    String stored = Files.readString(versionFile, StandardCharsets.UTF_8).trim();
                    if (!stored.isBlank()) {
                        service.version = stored;
                    }
                } catch (IOException ex) {
                    throw new OntologyException("failed to read ontology version: " + ex.getMessage());
                }
            }
            service.bumpVersionAfterDossierMerge();
        } else {
            service = loadDefault();
        }
        service.ontologyStoreDir = ontologyDir;
        service.persistSchemaOrgRepairIfNeeded();
        return service;
    }

    public synchronized void bindFactChecker(Predicate<String> checker) {
        this.factChecker = checker == null ? iri -> false : checker;
    }

    public synchronized void resetToDefaultPublished() {
        OntologyService fresh = loadDefault();
        published.removeAll();
        published.add(fresh.published);
        draft.removeAll();
        draft.add(published);
        version = "1";
        persistPublished(published, version);
    }

    public synchronized String publishedVersion() {
        return version;
    }

    public synchronized AnalysisCatalog analysisCatalog() {
        return AnalysisCatalog.defaults();
    }

    public synchronized UiSchema uiSchema(String type) {
        requireType(type);
        Resource typeClass = published.createResource(SCHEMA_NS + type);
        List<UiProperty> properties = new ArrayList<>();
        for (Resource property : propertiesOf(published)) {
            if (appliesToType(published, property, typeClass)) {
                properties.add(toUiProperty(published, property));
            }
        }
        properties.sort(Comparator.comparingInt(UiProperty::order).thenComparing(UiProperty::iri));
        return new UiSchema(type, version, List.copyOf(properties));
    }

    public synchronized String objectRange(String propertyIri) {
        Resource property = published.getResource(propertyIri);
        Statement range = property.getProperty(RDFS.range);
        if (range == null) {
            return ARCHIVE_NS + "Thing";
        }
        if (range.getObject().isURIResource()) {
            return range.getResource().getURI();
        }
        return "Union";
    }

    public synchronized boolean isPublishedProperty(String type, String iri) {
        if (type == null || iri == null) {
            return false;
        }
        return uiSchema(type).properties().stream().anyMatch(property -> iri.equals(property.iri()));
    }

    public synchronized String resolvePublishedSynonym(String name, String label) {
        String local = localName(name == null ? "" : name.trim());
        String canonical = schemaCanonicalName(local);
        if (canonical != null) {
            return SCHEMA_NS + canonical;
        }
        if (label != null && !label.isBlank()) {
            for (String type : List.of("Person", "Organization")) {
                for (UiProperty property : uiSchema(type).properties()) {
                    if (label.trim().equals(property.label()) && property.iri().startsWith(SCHEMA_NS)) {
                        return property.iri();
                    }
                }
            }
        }
        return null;
    }

    public synchronized String ensureDraftProperty(
            String type, String iri, String label, String valueType, boolean multiValued) {
        requireType(type);
        if (iri == null || iri.isBlank()) {
            throw new IllegalArgumentException("property IRI is required");
        }
        Resource property = draft.getResource(iri);
        Resource typeClass = draft.createResource(SCHEMA_NS + type);
        if (isDeclaredProperty(draft, property) && appliesToType(draft, property, typeClass)) {
            return iri;
        }
        addLocalProperty(type, iri, label, valueType, multiValued);
        return iri;
    }

    public synchronized void addLocalProperty(
            String type, String iri, String label, String valueType, boolean multiValued) {
        requireType(type);
        if (iri == null || !iri.startsWith(ARCHIVE_NS) || iri.length() == ARCHIVE_NS.length()) {
            throw new IllegalArgumentException(
                "local property IRI must start with " + ARCHIVE_NS);
        }
        String localName = iri.substring(ARCHIVE_NS.length());
        if (SYNONYM_LOCAL_NAMES.contains(localName.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("rejected synonym property: " + iri);
        }
        if (valueType == null || !ALLOWED_VALUE_TYPES.contains(valueType)) {
            throw new IllegalArgumentException("unsupported valueType: " + valueType);
        }
        Resource property = draft.createResource(iri);
        Resource typeClass = draft.createResource(SCHEMA_NS + type);
        if (isDeclaredProperty(draft, property)) {
            if (appliesToType(draft, property, typeClass)) {
                throw new IllegalArgumentException("property already exists: " + iri);
            }
            String existingValueType = stringValue(property, valueTypeProp, inferValueType(property));
            if (!valueType.equals(existingValueType) || rangeConflicts(property, valueType)) {
                throw new IllegalArgumentException(
                    "conflicting valueType for " + iri + ": existing " + existingValueType
                        + ", requested " + valueType);
            }
            draft.add(property, appliesTo, typeClass);
            return;
        }
        boolean objectProperty = "object".equals(valueType);
        draft.add(property, RDF.type, objectProperty ? OWL.ObjectProperty : OWL.DatatypeProperty);
        if (label != null) {
            draft.removeAll(property, RDFS.label, null);
            draft.removeAll(property, RDFS.comment, null);
            if (!label.isBlank()) {
                draft.add(property, RDFS.label, label);
                draft.add(property, RDFS.comment, label);
            }
        }
        draft.removeAll(property, RDFS.range, null);
        Resource range = rangeFor(valueType);
        if (range != null) {
            draft.add(property, RDFS.range, range);
        }
        draft.add(property, appliesTo, typeClass);
        replaceLiteral(property, valueTypeProp, valueType);
        replaceLiteral(property, multiValuedProp, true);
        replaceLiteral(property, requiredProp, false);
        replaceLiteral(property, deprecatedProp, false);
        replaceLiteral(property, groupProp, "扩展");
        replaceLiteral(property, orderProp, nextOrder(draft, type));
        replaceLiteral(property, showInDetailProp, true);
        replaceLiteral(property, showInListProp, false);
        replaceLiteral(property, searchableProp, true);
    }

    public synchronized void updateDraftProperty(String iri, Map<String, Object> patch) {
        if (iri == null || iri.isBlank()) {
            throw new IllegalArgumentException("property IRI is required");
        }
        Resource draftProperty = draft.getResource(iri);
        if (!isDeclaredProperty(draft, draftProperty)) {
            throw new IllegalArgumentException("draft property not found: " + iri);
        }
        updateDeclaredProperty(iri, patch);
    }

    public synchronized void updateProperty(String iri, Map<String, Object> patch) {
        if (iri == null || iri.isBlank()) {
            throw new IllegalArgumentException("property IRI is required");
        }
        Map<String, Object> values = patch == null ? Map.of() : patch;
        if (values.containsKey("iri") && !iri.equals(String.valueOf(values.get("iri")))) {
            throw new IllegalArgumentException("property IRI cannot be changed");
        }
        Resource publishedProperty = published.getResource(iri);
        if (!isDeclaredProperty(published, publishedProperty)) {
            throw new IllegalArgumentException("published property not found: " + iri);
        }
        updateDeclaredProperty(iri, patch);
    }

    private void updateDeclaredProperty(String iri, Map<String, Object> patch) {
        Map<String, Object> values = patch == null ? Map.of() : patch;
        if (values.containsKey("iri") && !iri.equals(String.valueOf(values.get("iri")))) {
            throw new IllegalArgumentException("property IRI cannot be changed");
        }
        Resource property = draft.createResource(iri);
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            String key = entry.getKey();
            if ("iri".equals(key)) {
                continue;
            }
            if (!PATCHABLE_FIELDS.contains(key)) {
                throw new IllegalArgumentException("unsupported property field: " + key);
            }
            if (LOCAL_ONLY_FIELDS.contains(key) && !iri.startsWith(ARCHIVE_NS)) {
                throw new IllegalArgumentException("Schema.org property cannot change " + key);
            }
            Object value = entry.getValue();
            switch (key) {
                case "label" -> {
                    String label = value == null ? "" : String.valueOf(value);
                    if (label.isBlank()) {
                        throw new IllegalArgumentException("label cannot be blank");
                    }
                    draft.removeAll(property, RDFS.label, null);
                    draft.add(property, RDFS.label, label);
                }
                case "description" -> {
                    draft.removeAll(property, RDFS.comment, null);
                    if (value != null && !String.valueOf(value).isBlank()) {
                        draft.add(property, RDFS.comment, String.valueOf(value));
                    }
                }
                case "group" -> replaceLiteral(property, groupProp, value == null ? "" : String.valueOf(value));
                case "order" -> replaceLiteral(property, orderProp, toInt(value, "order"));
                case "showInDetail" -> replaceLiteral(property, showInDetailProp, toBoolean(value, "showInDetail"));
                case "showInList" -> replaceLiteral(property, showInListProp, toBoolean(value, "showInList"));
                case "searchable" -> replaceLiteral(property, searchableProp, toBoolean(value, "searchable"));
                case "multiValued" -> replaceLiteral(property, multiValuedProp, true);
                case "required" -> replaceLiteral(property, requiredProp, toBoolean(value, "required"));
                case "valueType" -> changeValueType(property, iri, value == null ? null : String.valueOf(value));
                default -> throw new IllegalArgumentException("unsupported property field: " + key);
            }
        }
    }

    private void changeValueType(Resource property, String iri, String valueType) {
        // 管理页保存展示信息时会原样带上 valueType，record 不在可选类型中，须先放行未变化的值。
        String current = stringValue(property, valueTypeProp, inferValueType(property));
        if (current.equals(valueType)) {
            return;
        }
        if (RECORD.equals(current)) {
            throw new IllegalArgumentException("record property cannot change type: " + iri);
        }
        if (valueType == null || !ALLOWED_VALUE_TYPES.contains(valueType)) {
            throw new IllegalArgumentException("unsupported valueType: " + valueType);
        }
        // Lock order: this OntologyService monitor, then ArchiveService via factChecker.
        if (factChecker.test(iri)) {
            throw new IllegalArgumentException("cannot change type after archive facts exist: " + iri);
        }
        boolean objectProperty = "object".equals(valueType);
        draft.removeAll(property, RDF.type, OWL.DatatypeProperty);
        draft.removeAll(property, RDF.type, OWL.ObjectProperty);
        draft.add(property, RDF.type, objectProperty ? OWL.ObjectProperty : OWL.DatatypeProperty);
        draft.removeAll(property, RDFS.range, null);
        Resource range = rangeFor(valueType);
        if (range != null) {
            draft.add(property, RDFS.range, range);
        }
        replaceLiteral(property, valueTypeProp, valueType);
    }

    public synchronized void deprecateProperty(String iri) {
        if (iri == null || iri.isBlank()) {
            throw new IllegalArgumentException("property IRI is required");
        }
        if (!iri.startsWith(ARCHIVE_NS)) {
            throw new IllegalArgumentException("only local archive properties can be deprecated");
        }
        Resource publishedProperty = published.getResource(iri);
        Resource draftProperty = draft.getResource(iri);
        boolean declared = isDeclaredProperty(published, publishedProperty) || isDeclaredProperty(draft, draftProperty);
        if (!declared) {
            throw new IllegalArgumentException("property not found: " + iri);
        }
        Resource property = draft.createResource(iri);
        replaceLiteral(property, deprecatedProp, true);
        if (!property.hasProperty(RDF.type, OWL.DeprecatedProperty)) {
            draft.add(property, RDF.type, OWL.DeprecatedProperty);
        }
    }

    public synchronized void publish() {
        try {
            validateDraft(draft);
            checkConsistency(draft);
        } catch (RuntimeException ex) {
            this.draft = copy(published);
            throw ex;
        }
        Model nextPublished = copy(draft);
        String nextVersion = Integer.toString(Integer.parseInt(version) + 1);
        persistPublished(nextPublished, nextVersion);
        this.published = nextPublished;
        this.draft = copy(published);
        this.version = nextVersion;
    }

    synchronized void mutateDraft(Consumer<Model> mutator) {
        mutator.accept(draft);
    }

    synchronized Model publishedModel() {
        return copy(published);
    }

    private void validateDraft(Model model) {
        Set<String> publishedIris = irisOf(propertiesOf(published));
        for (Resource property : propertiesOf(model)) {
            boolean isNew = !publishedIris.contains(property.getURI());
            if (!isNew) {
                continue;
            }
            Statement label = property.getProperty(RDFS.label);
            if (label == null || label.getString() == null || label.getString().isBlank()) {
                throw new OntologyException("new property missing label: " + property.getURI());
            }
            if (!property.hasProperty(RDFS.range)) {
                throw new OntologyException("new property missing range: " + property.getURI());
            }
        }
    }

    private void checkConsistency(Model model) {
        for (Resource property : propertiesOf(model)) {
            boolean datatype = property.hasProperty(RDF.type, OWL.DatatypeProperty);
            boolean object = property.hasProperty(RDF.type, OWL.ObjectProperty);
            if (datatype && object) {
                throw new OntologyException("property cannot be both datatype and object: " + property.getURI());
            }
            Statement rangeStmt = property.getProperty(RDFS.range);
            if (rangeStmt != null && rangeStmt.getObject().isURIResource()) {
                String range = rangeStmt.getResource().getURI();
                if (datatype && range != null && range.startsWith(SCHEMA_NS)) {
                    throw new OntologyException("datatype property has class range: " + property.getURI());
                }
                if (object && range != null && range.startsWith(XSD.getURI())) {
                    throw new OntologyException("object property has datatype range: " + property.getURI());
                }
            }
        }
        checkWithOpenllet(model);
    }

    private void checkWithOpenllet(Model model) {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLReasoner reasoner = null;
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            model.write(out, "RDF/XML");
            OWLOntology ontology = manager.loadOntologyFromOntologyDocument(
                new StreamDocumentSource(new ByteArrayInputStream(out.toByteArray())));
            reasoner = OpenlletReasonerFactory.getInstance().createReasoner(ontology);
            if (!reasoner.isConsistent()) {
                throw new OntologyException("ontology consistency check failed");
            }
            for (OWLClass owlClass : ontology.getClassesInSignature()) {
                if (!owlClass.isOWLThing() && !owlClass.isOWLNothing() && !reasoner.isSatisfiable(owlClass)) {
                    throw new OntologyException("unsatisfiable class: " + owlClass.getIRI());
                }
            }
        } catch (OntologyException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new OntologyException("ontology consistency check failed: " + ex.getMessage());
        } finally {
            if (reasoner != null) {
                reasoner.dispose();
            }
        }
    }

    private UiProperty toUiProperty(Model model, Resource property) {
        String iri = property.getURI();
        String name = localName(iri);
        String label = stringValue(property, RDFS.label, name);
        String description = stringValue(property, RDFS.comment, label);
        String valueType = stringValue(property, valueTypeProp, inferValueType(property));
        boolean multiValued = true;
        boolean required = booleanValue(property, requiredProp, SCHEMA_NS.equals(namespace(iri)) && "name".equals(name));
        boolean deprecated = !iri.startsWith(SCHEMA_NS) && (booleanValue(property, deprecatedProp, false)
            || property.hasProperty(RDF.type, OWL.DeprecatedProperty));
        String group = stringValue(property, groupProp, iri.startsWith(ARCHIVE_NS) ? "扩展" : "基本信息");
        int order = intValue(property, orderProp, 100);
        boolean showInDetail = booleanValue(property, showInDetailProp, true);
        boolean showInList = booleanValue(property, showInListProp, false);
        boolean searchable = booleanValue(property, searchableProp, false);
        return new UiProperty(iri, name, label, description, valueType, multiValued, required, deprecated,
            group, order, showInDetail, showInList, searchable, recordFields(property));
    }

    private List<RecordField> recordFields(Resource property) {
        List<RecordField> fields = new ArrayList<>();
        for (Statement statement : property.listProperties(recordFieldProp).toList()) {
            if (!statement.getObject().isResource()) {
                continue;
            }
            Resource field = statement.getResource();
            String name = stringValue(field, fieldNameProp, "");
            if (name.isBlank()) {
                continue;
            }
            fields.add(new RecordField(
                name,
                stringValue(field, RDFS.label, name),
                stringValue(field, valueTypeProp, "string"),
                booleanValue(field, requiredProp, false),
                intValue(field, orderProp, 100)));
        }
        fields.sort(Comparator.comparingInt(RecordField::order).thenComparing(RecordField::name));
        return List.copyOf(fields);
    }

    private boolean appliesToType(Model model, Resource property, Resource typeClass) {
        if (property.hasProperty(appliesTo, typeClass)) {
            return true;
        }
        StmtIterator domains = property.listProperties(RDFS.domain);
        while (domains.hasNext()) {
            RDFNode node = domains.next().getObject();
            if (node.isResource() && typeClass.equals(node.asResource())) {
                return true;
            }
        }
        return false;
    }

    private List<Resource> propertiesOf(Model model) {
        Set<Resource> properties = new LinkedHashSet<>();
        model.listSubjectsWithProperty(RDF.type, OWL.DatatypeProperty).forEachRemaining(properties::add);
        model.listSubjectsWithProperty(RDF.type, OWL.ObjectProperty).forEachRemaining(properties::add);
        properties.removeIf(resource -> !resource.isURIResource());
        return new ArrayList<>(properties);
    }

    private boolean isDeclaredProperty(Model model, Resource property) {
        return property.hasProperty(RDF.type, OWL.DatatypeProperty)
            || property.hasProperty(RDF.type, OWL.ObjectProperty);
    }

    private boolean rangeConflicts(Resource property, String valueType) {
        Statement existingRange = property.getProperty(RDFS.range);
        Resource requestedRange = rangeFor(valueType);
        if (existingRange == null || requestedRange == null || !existingRange.getObject().isURIResource()) {
            return false;
        }
        return !requestedRange.getURI().equals(existingRange.getResource().getURI());
    }

    private Resource rangeFor(String valueType) {
        return switch (valueType) {
            case "string" -> draft.getResource(XSD.xstring.getURI());
            case "number" -> draft.getResource(XSD.decimal.getURI());
            case "date" -> draft.getResource(XSD.date.getURI());
            case "boolean" -> draft.getResource(XSD.xboolean.getURI());
            case "url" -> draft.getResource(XSD.anyURI.getURI());
            case "object" -> draft.createResource(ARCHIVE_NS + "Thing");
            default -> null;
        };
    }

    private String inferValueType(Resource property) {
        if (property.hasProperty(RDF.type, OWL.ObjectProperty)) {
            return "object";
        }
        Statement range = property.getProperty(RDFS.range);
        if (range != null && range.getObject().isURIResource()) {
            String uri = range.getResource().getURI();
            if (XSD.date.getURI().equals(uri) || XSD.dateTime.getURI().equals(uri)) {
                return "date";
            }
            if (XSD.xboolean.getURI().equals(uri)) {
                return "boolean";
            }
            if (XSD.anyURI.getURI().equals(uri)) {
                return "url";
            }
            if (XSD.decimal.getURI().equals(uri) || XSD.integer.getURI().equals(uri)
                    || XSD.xint.getURI().equals(uri) || XSD.xdouble.getURI().equals(uri)) {
                return "number";
            }
        }
        return "string";
    }

    private int nextOrder(Model model, String type) {
        Resource typeClass = model.createResource(SCHEMA_NS + type);
        int max = 0;
        for (Resource property : propertiesOf(model)) {
            if (appliesToType(model, property, typeClass)) {
                max = Math.max(max, intValue(property, orderProp, 0));
            }
        }
        return max + 1;
    }

    private void replaceLiteral(Resource property, Property predicate, Object value) {
        draft.removeAll(property, predicate, null);
        if (value instanceof Boolean bool) {
            draft.add(property, predicate, draft.createTypedLiteral(bool));
        } else if (value instanceof Integer number) {
            draft.add(property, predicate, draft.createTypedLiteral(number));
        } else {
            draft.add(property, predicate, String.valueOf(value));
        }
    }

    private static String stringValue(Resource property, Property predicate, String fallback) {
        Statement statement = property.getProperty(predicate);
        if (statement == null) {
            return fallback;
        }
        RDFNode node = statement.getObject();
        return node.isLiteral() ? node.asLiteral().getString() : fallback;
    }

    private static boolean booleanValue(Resource property, Property predicate, boolean fallback) {
        Statement statement = property.getProperty(predicate);
        if (statement == null || !statement.getObject().isLiteral()) {
            return fallback;
        }
        try {
            return statement.getBoolean();
        } catch (Exception ex) {
            return Boolean.parseBoolean(statement.getString());
        }
    }

    private static int intValue(Resource property, Property predicate, int fallback) {
        Statement statement = property.getProperty(predicate);
        if (statement == null || !statement.getObject().isLiteral()) {
            return fallback;
        }
        try {
            return statement.getInt();
        } catch (Exception ex) {
            try {
                return Integer.parseInt(statement.getString());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
    }

    private static String schemaCanonicalName(String local) {
        if (local == null || local.isBlank()) {
            return null;
        }
        return switch (local.toLowerCase(Locale.ROOT)) {
            case "personname", "orgname", "name" -> "name";
            case "alternatename" -> "alternateName";
            case "additionalname" -> "additionalName";
            case "givenname" -> "givenName";
            case "familyname" -> "familyName";
            case "birthdate" -> "birthDate";
            case "jobtitle" -> "jobTitle";
            case "worksfor" -> "worksFor";
            case "alumniof" -> "alumniOf";
            case "knowsabout" -> "knowsAbout";
            case "knowslanguage" -> "knowsLanguage";
            case "sameas" -> "sameAs";
            case "legalname" -> "legalName";
            case "taxid" -> "taxID";
            case "leicode" -> "leiCode";
            case "legaladdress" -> "legalAddress";
            case "foundingdate" -> "foundingDate";
            case "dissolutiondate" -> "dissolutionDate";
            case "parentorganization" -> "parentOrganization";
            case "suborganization" -> "subOrganization";
            case "areaserved" -> "areaServed";
            case "email", "gender", "nationality", "telephone", "identifier", "affiliation",
                    "address", "description", "image", "url", "award", "duns", "founder",
                    "employee", "member", "alumni", "department", "location", "logo" -> local.toLowerCase(Locale.ROOT);
            default -> SYNONYM_LOCAL_NAMES.contains(local.toLowerCase(Locale.ROOT))
                ? local
                : null;
        };
    }

    private static String localName(String iri) {
        int hash = iri.lastIndexOf('#');
        int slash = iri.lastIndexOf('/');
        int idx = Math.max(hash, slash);
        return idx >= 0 ? iri.substring(idx + 1) : iri;
    }

    private static String namespace(String iri) {
        int hash = iri.lastIndexOf('#');
        int slash = iri.lastIndexOf('/');
        int idx = Math.max(hash, slash);
        return idx >= 0 ? iri.substring(0, idx + 1) : iri;
    }

    private static Set<String> irisOf(List<Resource> properties) {
        Set<String> iris = new HashSet<>();
        for (Resource property : properties) {
            iris.add(property.getURI());
        }
        return iris;
    }

    private static Model copy(Model source) {
        Model copy = ModelFactory.createDefaultModel();
        copy.add(source);
        return copy;
    }

    private static void requireType(String type) {
        if (type == null || !ALLOWED_TYPES.contains(type)) {
            throw new IllegalArgumentException("type must be Person or Organization");
        }
    }

    private synchronized void persistSchemaOrgRepairIfNeeded() {
        if (!schemaOrgRepaired) {
            return;
        }
        if (tdb2Store != null) {
            persistPublished(published, version);
            schemaOrgRepaired = false;
            return;
        }
        if (ontologyStoreDir == null) {
            return;
        }
        Path currentFile = ontologyStoreDir.resolve("current.txt");
        Path publishedFile = ontologyStoreDir.resolve("published.ttl");
        if (!Files.isRegularFile(currentFile) && !Files.isRegularFile(publishedFile)) {
            return;
        }
        persistPublished(published, version);
        schemaOrgRepaired = false;
    }

    // 已声明的属性一律不动，保留管理员改过的标签、顺序和显示开关。
    private boolean ensurePersonDossier(Model model) {
        return mergePublishedResource(model, DOSSIER_RESOURCE)
            | mergePublishedResource(model, ORG_STRUCTURE_RESOURCE)
            | mergePublishedResource(model, PERSON_SQL_RESOURCE);
    }

    /** 已发布的记录属性只补缺少的字段，已有字段保持不变。 */
    private boolean mergeMissingRecordFields(Model model, Resource existing, Resource expected) {
        if (!RECORD.equals(stringValue(existing, valueTypeProp, inferValueType(existing)))
                || !RECORD.equals(stringValue(expected, valueTypeProp, inferValueType(expected)))) {
            return false;
        }
        Set<String> present = new HashSet<>();
        for (RecordField field : recordFields(existing)) {
            present.add(field.name());
        }
        boolean changed = false;
        for (Statement statement : expected.listProperties(recordFieldProp).toList()) {
            if (!statement.getObject().isResource()) {
                continue;
            }
            Resource field = statement.getResource();
            String name = stringValue(field, fieldNameProp, "");
            if (name.isBlank() || !present.add(name)) {
                continue;
            }
            Resource copy = model.createResource();
            model.add(existing, recordFieldProp, copy);
            for (Statement detail : field.listProperties().toList()) {
                model.add(copy, detail.getPredicate(), detail.getObject());
            }
            changed = true;
        }
        return changed;
    }

    private boolean mergePublishedResource(Model model, String resource) {
        Model extra = readResource(resource);
        boolean changed = false;
        for (Resource annotation : extra.listSubjectsWithProperty(RDF.type, OWL.AnnotationProperty).toList()) {
            if (!model.contains(annotation, RDF.type, OWL.AnnotationProperty)) {
                model.add(annotation, RDF.type, OWL.AnnotationProperty);
                changed = true;
            }
        }
        for (Resource property : propertiesOf(extra)) {
            Resource existing = model.getResource(property.getURI());
            if (isDeclaredProperty(model, existing)) {
                warnIfIncompatible(model, existing, property);
                changed |= mergeMissingRecordFields(model, existing, property);
                continue;
            }
            copyWithBlankNodes(property, model);
            changed = true;
        }
        return changed;
    }

    private void warnIfIncompatible(Model model, Resource existing, Resource expected) {
        String existingType = stringValue(existing, valueTypeProp, inferValueType(existing));
        String expectedType = stringValue(expected, valueTypeProp, inferValueType(expected));
        boolean appliesToPerson = appliesToType(model, existing, model.getResource(SCHEMA_NS + "Person"));
        boolean appliesToOrganization = appliesToType(model, existing, model.getResource(SCHEMA_NS + "Organization"));
        boolean expectedPerson = appliesToType(model, expected, model.getResource(SCHEMA_NS + "Person"));
        boolean expectedOrganization = appliesToType(model, expected, model.getResource(SCHEMA_NS + "Organization"));
        boolean appliesMatch = (!expectedPerson || appliesToPerson) && (!expectedOrganization || appliesToOrganization);
        if (!expectedType.equals(existingType) || !appliesMatch) {
            log.warn("本体属性 {} 已有不同定义，未合并：值类型为 {}（应为 {}），适用于人物：{}，适用于机构：{}",
                existing.getURI(), existingType, expectedType,
                appliesToPerson ? "是" : "否", appliesToOrganization ? "是" : "否");
        }
    }

    private static void copyWithBlankNodes(Resource source, Model target) {
        for (Statement statement : source.listProperties().toList()) {
            target.add(statement);
            if (statement.getObject().isAnon()) {
                copyWithBlankNodes(statement.getResource(), target);
            }
        }
    }

    private void bumpVersionAfterDossierMerge() {
        if (personDossierMerged) {
            version = Integer.toString(Integer.parseInt(version) + 1);
        }
    }

    private boolean restoreSchemaOrgProperties(Model model) {
        boolean changed = false;
        for (Resource property : propertiesOf(model)) {
            String iri = property.getURI();
            if (iri == null || !iri.startsWith(SCHEMA_NS)) {
                continue;
            }
            if (property.hasProperty(deprecatedProp) || property.hasProperty(RDF.type, OWL.DeprecatedProperty)) {
                model.removeAll(property, deprecatedProp, null);
                model.removeAll(property, RDF.type, OWL.DeprecatedProperty);
                changed = true;
            }
        }
        return changed;
    }

    private boolean ensurePersonListBasics(Model model) {
        boolean changed = false;
        for (String iri : List.of(
            SCHEMA_NS + "gender",
            SCHEMA_NS + "birthDate",
            SCHEMA_NS + "nationality",
            SCHEMA_NS + "identifier")) {
            Resource property = model.getResource(iri);
            if (!property.hasProperty(RDF.type) || booleanValue(property, showInListProp, false)) {
                continue;
            }
            model.removeAll(property, showInListProp, null);
            model.add(property, showInListProp, model.createTypedLiteral(true));
            changed = true;
        }
        return changed;
    }

    private boolean ensureAllPropertiesMultiValued(Model model) {
        boolean changed = false;
        for (Resource property : propertiesOf(model)) {
            if (!booleanValue(property, multiValuedProp, false)) {
                model.removeAll(property, multiValuedProp, null);
                model.add(property, multiValuedProp, model.createTypedLiteral(true));
                changed = true;
            }
        }
        return changed;
    }

    private boolean ensureAnalysisCatalog(Model model) {
        boolean changed = false;
        Resource relationClass = model.createResource(ARCHIVE_NS + "PersonRelation");
        Resource eventClass = model.createResource(ARCHIVE_NS + "CommunicationEvent");
        if (!model.contains(relationClass, RDF.type, OWL.Class)) {
            model.add(relationClass, RDF.type, OWL.Class);
            changed = true;
        }
        if (!model.contains(eventClass, RDF.type, OWL.Class)) {
            model.add(eventClass, RDF.type, OWL.Class);
            changed = true;
        }
        for (AnalysisCatalog.Term term : AnalysisCatalog.defaults().relationTypes()) {
            Resource node = model.createResource(ARCHIVE_NS + term.code());
            if (!model.contains(node, RDF.type, relationClass)) {
                model.add(node, RDF.type, relationClass);
                model.add(node, RDFS.label, term.label());
                changed = true;
            }
        }
        for (AnalysisCatalog.Term term : AnalysisCatalog.defaults().communicationChannels()) {
            Resource node = model.createResource(ARCHIVE_NS + term.code());
            if (!model.contains(node, RDF.type, eventClass)) {
                model.add(node, RDF.type, eventClass);
                model.add(node, RDFS.label, term.label());
                changed = true;
            }
        }
        return changed;
    }

    private void persistPublished(Model model, String nextVersion) {
        if (tdb2Store != null) {
            tdb2Store.publish(model, nextVersion);
        }
        if (ontologyStoreDir == null) {
            return;
        }
        Path snapshotDir = ontologyStoreDir.resolve("snapshots").resolve(nextVersion);
        Path publishedFile = snapshotDir.resolve("published.ttl");
        Path versionFile = snapshotDir.resolve("version.txt");
        Path currentFile = ontologyStoreDir.resolve("current.txt");
        Path currentTmp = ontologyStoreDir.resolve("current.txt.tmp");
        try {
            Files.createDirectories(snapshotDir);
            try (OutputStream out = Files.newOutputStream(publishedFile)) {
                RDFDataMgr.write(out, model, Lang.TURTLE);
            }
            Files.writeString(versionFile, nextVersion, StandardCharsets.UTF_8);
            Files.writeString(currentTmp, nextVersion, StandardCharsets.UTF_8);
            atomicReplace(currentTmp, currentFile);
        } catch (IOException ex) {
            throw new OntologyException("failed to persist ontology: " + ex.getMessage());
        }
    }

    static void atomicReplace(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static int toInt(Object value, String field) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (Exception ex) {
            throw new IllegalArgumentException(field + " must be an integer");
        }
    }

    private static boolean toBoolean(Object value, String field) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof String text && ("true".equalsIgnoreCase(text) || "false".equalsIgnoreCase(text))) {
            return Boolean.parseBoolean(text);
        }
        throw new IllegalArgumentException(field + " must be a boolean");
    }
}
