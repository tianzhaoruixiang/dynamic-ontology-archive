package com.archive.ontology;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.OWL;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.RDFS;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class OntologyServiceTest {

    private com.archive.store.HybridServices hybrid;

    @org.junit.jupiter.api.BeforeEach
    void openHybridStore() {
        hybrid = com.archive.store.HybridServices.open();
    }

    @org.junit.jupiter.api.AfterEach
    void closeHybridStore() {
        if (hybrid != null) {
            hybrid.close();
        }
    }

    @Test
    void personSchemaUsesSchemaOrgName() {
        OntologyService service = hybrid.ontology;
        UiSchema schema = service.uiSchema("Person");
        assertTrue(schema.properties().stream()
            .anyMatch(p -> p.iri().equals("https://schema.org/name") && p.required()));
        assertTrue(schema.properties().stream()
            .noneMatch(p -> p.iri().contains("personName")));
    }

    @Test
    void publishedLocalPropertyAppearsInSchema() {
        OntologyService service = hybrid.ontology;
        service.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel",
            "风险等级", "string", false);
        service.publish();
        UiSchema schema = service.uiSchema("Person");
        assertTrue(schema.properties().stream()
            .anyMatch(p -> p.iri().endsWith("riskLevel") && p.label().equals("风险等级")));
    }

    @Test
    void unpublishedLocalPropertyDoesNotAppearInSchema() {
        OntologyService service = hybrid.ontology;
        String versionBefore = service.uiSchema("Person").version();
        service.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel",
            "风险等级", "string", false);
        UiSchema schema = service.uiSchema("Person");
        assertEquals(versionBefore, schema.version());
        assertTrue(schema.properties().stream().noneMatch(p -> p.iri().endsWith("riskLevel")));
    }

    @Test
    void addLocalPropertyRejectsNonLocalPrefix() {
        OntologyService service = hybrid.ontology;
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
            service.addLocalProperty("Person", "https://schema.org/riskLevel",
                "风险等级", "string", false));
        assertTrue(ex.getMessage().contains("https://archive.local/ontology/archive#"));
    }

    @Test
    void addLocalPropertyRejectsSchemaOrgSynonyms() {
        OntologyService service = hybrid.ontology;
        assertThrows(IllegalArgumentException.class, () ->
            service.addLocalProperty("Person", "https://archive.local/ontology/archive#personName",
                "姓名", "string", false));
        assertThrows(IllegalArgumentException.class, () ->
            service.addLocalProperty("Organization", "https://archive.local/ontology/archive#orgName",
                "机构名", "string", false));
        assertThrows(IllegalArgumentException.class, () ->
            service.addLocalProperty("Person", "https://archive.local/ontology/archive#email",
                "邮箱", "string", false));
    }

    @Test
    void publishWithoutLabelOrRangeDoesNotSwitchVersion() {
        OntologyService service = hybrid.ontology;
        String versionBefore = service.uiSchema("Person").version();
        service.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel",
            " ", "string", false);
        assertThrows(RuntimeException.class, service::publish);
        UiSchema schema = service.uiSchema("Person");
        assertEquals(versionBefore, schema.version());
        assertTrue(schema.properties().stream().noneMatch(p -> p.iri().endsWith("riskLevel")));
    }

    @Test
    void personAndOrganizationSchemasContainSpecProperties() {
        OntologyService service = hybrid.ontology;
        Set<String> personIris = service.uiSchema("Person").properties().stream()
            .map(UiProperty::iri).collect(Collectors.toSet());
        Set<String> orgIris = service.uiSchema("Organization").properties().stream()
            .map(UiProperty::iri).collect(Collectors.toSet());

        for (String iri : PERSON_PROPERTY_IRIS) {
            assertTrue(personIris.contains(iri), "Person schema missing " + iri);
        }
        for (String iri : ORGANIZATION_PROPERTY_IRIS) {
            assertTrue(orgIris.contains(iri), "Organization schema missing " + iri);
        }
        assertTrue(personIris.contains("https://archive.local/ontology/archive#sourceDocument"));
        assertTrue(orgIris.contains("https://schema.org/name"));
        assertTrue(service.uiSchema("Organization").properties().stream()
            .anyMatch(p -> p.iri().equals("https://schema.org/name") && p.required()));
    }

    @Test
    void uiPropertyValueTypesMatchSpec() {
        OntologyService service = hybrid.ontology;
        UiSchema person = service.uiSchema("Person");
        assertEquals("date", property(person, "https://schema.org/birthDate").valueType());
        assertEquals("object", property(person, "https://schema.org/worksFor").valueType());
        assertEquals("url", property(person, "https://schema.org/image").valueType());
        assertTrue(property(person, "https://schema.org/alternateName").multiValued());
        assertTrue(property(person, "https://schema.org/name").multiValued());
        assertEquals("date", property(service.uiSchema("Organization"),
            "https://schema.org/foundingDate").valueType());
        assertEquals("object", property(service.uiSchema("Organization"),
            "https://schema.org/parentOrganization").valueType());
    }

    @Test
    void personCoreIdentityFieldsAreShownInList() {
        OntologyService service = hybrid.ontology;
        UiSchema person = service.uiSchema("Person");
        assertTrue(property(person, "https://schema.org/gender").showInList());
        assertTrue(property(person, "https://schema.org/birthDate").showInList());
        assertTrue(property(person, "https://schema.org/nationality").showInList());
        assertTrue(property(person, "https://schema.org/identifier").showInList());
    }

    @Test
    void allPublishedPropertiesAreMultiValuedByDefault() {
        OntologyService service = hybrid.ontology;
        for (UiProperty property : service.uiSchema("Person").properties()) {
            assertTrue(property.multiValued(), property.iri());
        }
        for (UiProperty property : service.uiSchema("Organization").properties()) {
            assertTrue(property.multiValued(), property.iri());
        }
        service.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel",
            "风险等级", "string", false);
        service.publish();
        assertTrue(property(service.uiSchema("Person"),
            "https://archive.local/ontology/archive#riskLevel").multiValued());
    }

    @Test
    void uiPropertyIncludesDescription() {
        OntologyService service = hybrid.ontology;
        UiProperty name = property(service.uiSchema("Person"), "https://schema.org/name");
        assertNotNull(name.description());
        assertFalse(name.description().isBlank());
        UiProperty orgName = property(service.uiSchema("Organization"), "https://schema.org/name");
        assertNotNull(orgName.description());
        assertFalse(orgName.description().isBlank());
    }

    @Test
    void failedPublishCanBeRecoveredAndLaterValidPublishSucceeds() {
        OntologyService service = hybrid.ontology;
        String versionBefore = service.uiSchema("Person").version();
        service.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel",
            " ", "string", false);
        assertThrows(RuntimeException.class, service::publish);
        assertEquals(versionBefore, service.uiSchema("Person").version());

        service.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel",
            "风险等级", "string", false);
        service.publish();
        UiSchema schema = service.uiSchema("Person");
        assertNotEquals(versionBefore, schema.version());
        assertTrue(schema.properties().stream()
            .anyMatch(p -> p.iri().endsWith("riskLevel") && p.label().equals("风险等级")));
    }

    @Test
    void inconsistentDraftDoesNotPublish() {
        OntologyService service = hybrid.ontology;
        String versionBefore = service.uiSchema("Person").version();
        service.mutateDraft(model -> model.add(OWL.Thing, OWL.equivalentClass, OWL.Nothing));
        assertThrows(RuntimeException.class, service::publish);
        UiSchema schema = service.uiSchema("Person");
        assertEquals(versionBefore, schema.version());
        assertTrue(schema.properties().stream()
            .anyMatch(p -> p.iri().equals("https://schema.org/name")));
    }

    @Test
    void sameLocalIriCanApplyToPersonThenOrganizationWithoutChangingPersonMetadata() {
        OntologyService service = hybrid.ontology;
        String iri = "https://archive.local/ontology/archive#riskLevel";
        service.addLocalProperty("Person", iri, "风险等级", "string", false);
        service.publish();
        UiProperty personBefore = property(service.uiSchema("Person"), iri);

        service.addLocalProperty("Organization", iri, "机构风险", "string", true);
        service.publish();

        UiProperty personAfter = property(service.uiSchema("Person"), iri);
        assertEquals(personBefore.label(), personAfter.label());
        assertEquals(personBefore.description(), personAfter.description());
        assertEquals(personBefore.valueType(), personAfter.valueType());
        assertEquals(personBefore.multiValued(), personAfter.multiValued());
        assertEquals(personBefore.required(), personAfter.required());
        assertEquals(personBefore.group(), personAfter.group());
        assertEquals(personBefore.order(), personAfter.order());
        assertEquals("风险等级", personAfter.label());
        assertEquals("string", personAfter.valueType());
        assertTrue(personAfter.multiValued());

        UiProperty orgProperty = property(service.uiSchema("Organization"), iri);
        assertEquals("风险等级", orgProperty.label());
        assertEquals("string", orgProperty.valueType());
        assertTrue(orgProperty.multiValued());
    }

    @Test
    void addingSameLocalIriWithConflictingValueTypeIsRejected() {
        OntologyService service = hybrid.ontology;
        String iri = "https://archive.local/ontology/archive#riskLevel";
        service.addLocalProperty("Person", iri, "风险等级", "string", false);
        service.publish();

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
            service.addLocalProperty("Organization", iri, "机构风险", "date", false));
        assertTrue(ex.getMessage().toLowerCase().contains("conflict")
            || ex.getMessage().contains("冲突")
            || ex.getMessage().contains("valueType"));

        UiProperty person = property(service.uiSchema("Person"), iri);
        assertEquals("string", person.valueType());
        assertEquals("风险等级", person.label());
        assertTrue(service.uiSchema("Organization").properties().stream()
            .noneMatch(p -> p.iri().equals(iri)));
    }

    @Test
    void publishedLocalPropertySurvivesReload() throws Exception {
        OntologyService first = hybrid.ontology;
        first.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel", "风险等级", "string", false);
        first.publish();
        OntologyService second = OntologyService.open(hybrid.store);
        assertTrue(second.uiSchema("Person").properties().stream().anyMatch(p -> p.iri().endsWith("riskLevel")));
    }

    @Test
    void deprecateHidesPropertyFromEditSchemaButKeepsHistoryFlag() {
        OntologyService service = hybrid.ontology;
        service.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel", "风险等级", "string", false);
        service.publish();
        service.deprecateProperty("https://archive.local/ontology/archive#riskLevel");
        service.publish();
        UiProperty prop = service.uiSchema("Person").properties().stream()
            .filter(p -> p.iri().endsWith("riskLevel")).findFirst().orElseThrow();
        assertTrue(prop.deprecated());
    }

    @Test
    void updatePropertyChangesDisplayFieldsWithoutChangingSchemaOrgIri() {
        OntologyService service = hybrid.ontology;
        service.updateProperty("https://schema.org/name", Map.of(
            "label", "姓名",
            "group", "身份",
            "order", 3,
            "showInDetail", true,
            "showInList", false,
            "searchable", false
        ));
        service.publish();
        UiProperty name = property(service.uiSchema("Person"), "https://schema.org/name");
        assertEquals("https://schema.org/name", name.iri());
        assertEquals("姓名", name.label());
        assertEquals("身份", name.group());
        assertEquals(3, name.order());
        assertTrue(name.showInDetail());
        assertFalse(name.showInList());
        assertFalse(name.searchable());
        assertTrue(service.uiSchema("Organization").properties().stream()
            .anyMatch(p -> p.iri().equals("https://schema.org/name") && p.label().equals("姓名")));
    }

    @Test
    void updatePropertyRejectsIriChange() {
        OntologyService service = hybrid.ontology;
        assertThrows(IllegalArgumentException.class, () ->
            service.updateProperty("https://schema.org/name", Map.of("iri", "https://example.com/name")));
        UiProperty name = property(service.uiSchema("Person"), "https://schema.org/name");
        assertEquals("https://schema.org/name", name.iri());
        assertEquals("显示名", name.label());
    }

    @Test
    void deprecateRejectsSchemaOrgIris() {
        OntologyService service = hybrid.ontology;
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
            service.deprecateProperty("https://schema.org/jobTitle"));
        assertTrue(ex.getMessage().contains("schema.org") || ex.getMessage().contains("local"));
        service.publish();
        assertFalse(property(service.uiSchema("Person"), "https://schema.org/jobTitle").deprecated());
    }

    @Test
    void persistedSchemaOrgDeprecatedFlagIsRestoredOnLoad() throws Exception {
        OntologyService first = hybrid.ontology;
        first.publish();
        String version = first.publishedVersion();
        hybrid.store.dataset().executeWrite(() -> {
            var model = hybrid.store.dataset().getNamedModel("https://archive.local/graph/ontology/" + version);
            var additional = model.createResource("https://schema.org/additionalName");
            additional.addProperty(org.apache.jena.vocabulary.RDF.type, org.apache.jena.vocabulary.OWL.DeprecatedProperty);
            additional.addLiteral(model.createProperty("https://archive.local/ontology/archive#deprecated"), true);
        });

        OntologyService reloaded = OntologyService.open(hybrid.store);
        UiProperty additionalName = property(reloaded.uiSchema("Person"), "https://schema.org/additionalName");
        assertFalse(additionalName.deprecated());
        reloaded.publish();
        OntologyService afterPublish = OntologyService.open(hybrid.store);
        assertFalse(property(afterPublish.uiSchema("Person"), "https://schema.org/additionalName").deprecated());
    }

    @Test
    void updatePropertyAllowsDescriptionAndLocalMultiValuedRequired() {
        OntologyService service = hybrid.ontology;
        service.updateProperty("https://schema.org/jobTitle", Map.of("description", "当前职务"));
        String localIri = "https://archive.local/ontology/archive#riskLevel";
        service.addLocalProperty("Person", localIri, "风险等级", "string", false);
        service.publish();
        service.updateProperty(localIri, Map.of(
            "description", "风险说明",
            "multiValued", true,
            "required", true
        ));
        service.publish();
        assertEquals("当前职务", property(service.uiSchema("Person"), "https://schema.org/jobTitle").description());
        UiProperty local = property(service.uiSchema("Person"), localIri);
        assertEquals("风险说明", local.description());
        assertTrue(local.multiValued());
        assertTrue(local.required());
    }

    @Test
    void schemaOrgPropertyRejectsMultiValuedAndRequiredChanges() {
        OntologyService service = hybrid.ontology;
        assertThrows(IllegalArgumentException.class, () ->
            service.updateProperty("https://schema.org/jobTitle", Map.of("multiValued", true)));
        assertThrows(IllegalArgumentException.class, () ->
            service.updateProperty("https://schema.org/name", Map.of("required", false)));
    }

    @Test
    void localPropertyTypeCanChangeWhenNoArchiveFactsExist() {
        OntologyService service = hybrid.ontology;
        String iri = "https://archive.local/ontology/archive#riskLevel";
        service.addLocalProperty("Person", iri, "风险等级", "string", false);
        service.publish();
        service.updateProperty(iri, Map.of("valueType", "date"));
        service.publish();
        assertEquals("date", property(service.uiSchema("Person"), iri).valueType());
    }

    @Test
    void persistentReloadUsesSinglePublishedSnapshot() throws Exception {
        OntologyService first = hybrid.ontology;
        first.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel", "风险等级", "string", false);
        first.publish();
        OntologyService second = OntologyService.open(hybrid.store);
        assertTrue(second.uiSchema("Person").properties().stream().anyMatch(p -> p.iri().endsWith("riskLevel")));
        assertEquals(first.uiSchema("Person").version(), second.uiSchema("Person").version());
    }

    @Test
    void unpublishedDisplayUpdateDoesNotChangePublishedSchema() {
        OntologyService service = hybrid.ontology;
        service.updateProperty("https://schema.org/jobTitle", Map.of("label", "职位"));
        assertEquals("职务", property(service.uiSchema("Person"), "https://schema.org/jobTitle").label());
        service.publish();
        assertEquals("职位", property(service.uiSchema("Person"), "https://schema.org/jobTitle").label());
    }

    @Test
    void publishedOntologyExposesFixedRelationTypesAndChannels() {
        OntologyService service = hybrid.ontology;
        AnalysisCatalog catalog = service.analysisCatalog();
        assertEquals(
            List.of("family", "colleague", "classmate", "superior", "associate"),
            catalog.relationTypes().stream().map(AnalysisCatalog.Term::code).toList());
        assertEquals(
            List.of("call", "sms", "email", "im"),
            catalog.communicationChannels().stream().map(AnalysisCatalog.Term::code).toList());
        assertTrue(catalog.relationTypes().stream()
            .anyMatch(term -> "superior".equals(term.code()) && term.directed()));
        assertTrue(service.uiSchema("Person").properties().stream()
            .noneMatch(property -> property.iri().contains("PersonRelation")));
    }

    @Test
    void existingPublishedOntologyWithoutCatalogIsRepairedOnOpen() {
        hybrid.ontology.resetToDefaultPublished();
        String version = hybrid.ontology.publishedVersion();
        String graph = "https://archive.local/graph/ontology/" + version;
        hybrid.store.dataset().executeWrite(() -> stripAnalysisCatalog(
            hybrid.store.dataset().getNamedModel(graph)));
        hybrid.store.dataset().executeRead(() -> {
            Model stripped = hybrid.store.dataset().getNamedModel(graph);
            assertFalse(stripped.contains(
                stripped.createResource(OntologyService.ARCHIVE_NS + "PersonRelation"),
                RDF.type, OWL.Class));
            assertFalse(stripped.contains(
                stripped.createResource(OntologyService.ARCHIVE_NS + "family"),
                RDF.type, stripped.createResource(OntologyService.ARCHIVE_NS + "PersonRelation")));
        });

        OntologyService reopened = OntologyService.open(hybrid.store);
        Model published = reopened.publishedModel();
        assertAnalysisCatalogPresent(published);
        assertEquals(
            List.of("family", "colleague", "classmate", "superior", "associate"),
            reopened.analysisCatalog().relationTypes().stream().map(AnalysisCatalog.Term::code).toList());
        assertEquals(
            List.of("call", "sms", "email", "im"),
            reopened.analysisCatalog().communicationChannels().stream().map(AnalysisCatalog.Term::code).toList());
    }

    @Test
    void personSchemaExposesDossierRecordsAndOrganizationDoesNot() {
        UiSchema person = hybrid.ontology.uiSchema("Person");
        UiProperty education = property(person, OntologyService.ARCHIVE_NS + "educationExperience");
        assertEquals("record", education.valueType());
        assertEquals("履历信息", education.group());
        assertEquals(
            List.of("school", "degree", "major", "startDate", "endDate", "description",
                "chinaArrivalDate", "foreignStudentType", "preChinaUnit"),
            education.recordFields().stream().map(RecordField::name).toList());
        assertTrue(education.recordFields().get(0).required());
        assertEquals("date", education.recordFields().get(3).valueType());
        assertEquals("file",
            property(person, OntologyService.ARCHIVE_NS + "researchReport").recordFields().get(2).valueType());
        assertEquals("其他工作抓手",
            property(person, OntologyService.ARCHIVE_NS + "otherWorkLeverage").label());
        assertTrue(hybrid.ontology.uiSchema("Organization").properties().stream()
            .noneMatch(item -> item.iri().endsWith("educationExperience")
                || item.iri().endsWith("workExperience")
                || item.iri().endsWith("researchReport")));
        UiProperty chart = property(hybrid.ontology.uiSchema("Organization"),
            OntologyService.ARCHIVE_NS + "orgChartNode");
        assertEquals("record", chart.valueType());
        assertEquals("权力金字塔", chart.label());
        assertEquals(
            List.of("name", "role", "level", "order", "emphasis"),
            chart.recordFields().stream().map(RecordField::name).toList());
        assertEquals("显示名", property(hybrid.ontology.uiSchema("Organization"), "https://schema.org/name").label());
    }

    @Test
    void organizationSchemaExposesStructurePropertiesAndPersonDoesNot() {
        UiSchema organization = hybrid.ontology.uiSchema("Organization");
        assertEquals("机构类型", property(organization, OntologyService.ARCHIVE_NS + "organizationType").label());
        assertEquals("结构说明", property(organization, OntologyService.ARCHIVE_NS + "structureSubtitle").label());
        assertEquals("依据", property(organization, OntologyService.ARCHIVE_NS + "structureBasis").label());
        assertTrue(property(organization, OntologyService.ARCHIVE_NS + "organizationType").searchable());
        assertTrue(hybrid.ontology.uiSchema("Person").properties().stream()
            .noneMatch(item -> item.iri().endsWith("organizationType")
                || item.iri().endsWith("structureSubtitle")
                || item.iri().endsWith("structureBasis")
                || item.iri().endsWith("orgChartNode")));
    }

    @Test
    void personSchemaExposesListFacetPropertiesAndOrganizationDoesNot() {
        UiSchema person = hybrid.ontology.uiSchema("Person");
        UiProperty education = property(person, OntologyService.ARCHIVE_NS + "highestEducation");
        assertEquals("最高学历", education.label());
        assertEquals("string", education.valueType());
        assertTrue(education.searchable());
        assertTrue(education.showInDetail());
        assertFalse(education.showInList());
        assertEquals("婚姻状况", property(person, OntologyService.ARCHIVE_NS + "maritalStatus").label());
        assertEquals("宗教信仰", property(person, OntologyService.ARCHIVE_NS + "religion").label());
        assertTrue(hybrid.ontology.uiSchema("Organization").properties().stream()
            .noneMatch(item -> item.iri().endsWith("highestEducation")
                || item.iri().endsWith("maritalStatus")
                || item.iri().endsWith("religion")));
        assertEquals("显示名", property(hybrid.ontology.uiSchema("Organization"), "https://schema.org/name").label());
    }

    @Test
    void existingOntologyGetsDossierPropertiesAndNewVersionOnce() {
        String version = hybrid.ontology.publishedVersion();
        String graph = "https://archive.local/graph/ontology/" + version;
        String iri = OntologyService.ARCHIVE_NS + "stainRecord";
        assertEquals("1", version);
        hybrid.store.dataset().executeWrite(() -> {
            Model model = hybrid.store.dataset().getNamedModel(graph);
            model.removeAll(model.createResource(iri), null, null);
        });

        OntologyService reopened = OntologyService.open(hybrid.store);
        assertEquals("record", property(reopened.uiSchema("Person"), iri).valueType());
        assertEquals(Integer.parseInt(version) + 1, Integer.parseInt(reopened.publishedVersion()));

        OntologyService again = OntologyService.open(hybrid.store);
        assertEquals(reopened.publishedVersion(), again.publishedVersion());
        assertEquals(4, property(again.uiSchema("Person"), iri).recordFields().size());
    }

    @Test
    void skippedDossierPropertyWithDifferentTypeOrDomainIsLogged() {
        String version = hybrid.ontology.publishedVersion();
        Logger logger = (Logger) LoggerFactory.getLogger(OntologyService.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            OntologyService.open(hybrid.store);
            assertEquals(List.of(), logs.list);

            hybrid.store.dataset().executeWrite(() -> {
                Model model = hybrid.store.dataset().getNamedModel("https://archive.local/graph/ontology/" + version);
                Resource stain = model.createResource(OntologyService.ARCHIVE_NS + "stainRecord");
                Property valueType = model.createProperty(OntologyService.ARCHIVE_NS, "valueType");
                model.removeAll(stain, valueType, null);
                model.add(stain, valueType, "string");
                Resource remark = model.createResource(OntologyService.ARCHIVE_NS + "remark");
                Property appliesTo = model.createProperty(OntologyService.ARCHIVE_NS, "appliesTo");
                model.removeAll(remark, appliesTo, null);
                model.add(remark, appliesTo, model.createResource(OntologyService.SCHEMA_NS + "Organization"));
            });
            OntologyService reopened = OntologyService.open(hybrid.store);

            assertEquals(version, reopened.publishedVersion());
            assertEquals("string", property(
                reopened.uiSchema("Person"), OntologyService.ARCHIVE_NS + "stainRecord").valueType());
            assertEquals(2, logs.list.size());
            assertTrue(logs.list.stream().allMatch(event -> event.getLevel() == Level.WARN));
            for (String name : List.of("stainRecord", "remark")) {
                assertEquals(1, logs.list.stream()
                    .filter(event -> event.getFormattedMessage().contains(OntologyService.ARCHIVE_NS + name)).count());
            }
        } finally {
            logger.detachAppender(logs);
        }
    }

    @Test
    void recordPropertyDisplayCanChangeButTypeCannot() {
        String iri = OntologyService.ARCHIVE_NS + "stainRecord";
        hybrid.ontology.updateProperty(iri, Map.of("label", "负面信息", "valueType", "record"));
        hybrid.ontology.publish();
        assertEquals("负面信息", property(hybrid.ontology.uiSchema("Person"), iri).label());
        assertThrows(IllegalArgumentException.class,
            () -> hybrid.ontology.updateProperty(iri, Map.of("valueType", "string")));
        assertThrows(IllegalArgumentException.class,
            () -> hybrid.ontology.addLocalProperty("Person", OntologyService.ARCHIVE_NS + "x", "x", "record", true));
    }

    @Test
    void editedRecordPropertyKeepsDisplayAndFieldsAcrossPublishesAndReopen() {
        String iri = OntologyService.ARCHIVE_NS + "stainRecord";
        List<RecordField> expected = List.of(
            new RecordField("summary", "污点描述", "string", true, 1),
            new RecordField("negative", "负面记录", "boolean", false, 2),
            new RecordField("source", "来源", "string", false, 3),
            new RecordField("occurredAt", "时间", "datetime", false, 4));
        assertEquals(expected, property(hybrid.ontology.uiSchema("Person"), iri).recordFields());

        hybrid.ontology.updateProperty(iri, Map.of(
            "label", "负面信息", "order", 5, "showInDetail", false, "valueType", "record"));
        hybrid.ontology.publish();
        hybrid.ontology.publish();
        assertEquals(expected, property(hybrid.ontology.uiSchema("Person"), iri).recordFields());

        OntologyService reopened = OntologyService.open(hybrid.store);
        assertEquals(hybrid.ontology.publishedVersion(), reopened.publishedVersion());
        UiProperty stain = property(reopened.uiSchema("Person"), iri);
        assertEquals("负面信息", stain.label());
        assertEquals(5, stain.order());
        assertFalse(stain.showInDetail());
        assertEquals("record", stain.valueType());
        assertEquals(expected, stain.recordFields());

        String version = reopened.publishedVersion();
        String remark = OntologyService.ARCHIVE_NS + "remark";
        hybrid.store.dataset().executeWrite(() -> {
            Model model = hybrid.store.dataset().getNamedModel("https://archive.local/graph/ontology/" + version);
            model.removeAll(model.createResource(remark), null, null);
        });
        OntologyService merged = OntologyService.open(hybrid.store);
        assertEquals(Integer.parseInt(version) + 1, Integer.parseInt(merged.publishedVersion()));
        assertEquals("备注", property(merged.uiSchema("Person"), remark).label());
        assertEquals(stain, property(merged.uiSchema("Person"), iri));
    }

    @Test
    void deprecatedRecordPropertyStaysDeprecatedAfterReopen() {
        String iri = OntologyService.ARCHIVE_NS + "stainRecord";
        hybrid.ontology.deprecateProperty(iri);
        hybrid.ontology.publish();

        OntologyService reopened = OntologyService.open(hybrid.store);
        assertEquals(hybrid.ontology.publishedVersion(), reopened.publishedVersion());
        UiProperty stain = property(reopened.uiSchema("Person"), iri);
        assertTrue(stain.deprecated());
        assertEquals("record", stain.valueType());
        assertEquals(4, stain.recordFields().size());
    }

    private static void stripAnalysisCatalog(Model model) {
        for (String localName : ANALYSIS_CATALOG_LOCAL_NAMES) {
            Resource node = model.createResource(OntologyService.ARCHIVE_NS + localName);
            model.removeAll(node, null, null);
            model.removeAll(null, null, node);
        }
    }

    private static void assertAnalysisCatalogPresent(Model model) {
        Resource relationClass = model.createResource(OntologyService.ARCHIVE_NS + "PersonRelation");
        Resource eventClass = model.createResource(OntologyService.ARCHIVE_NS + "CommunicationEvent");
        assertTrue(model.contains(relationClass, RDF.type, OWL.Class));
        assertTrue(model.contains(eventClass, RDF.type, OWL.Class));
        assertCatalogTerm(model, relationClass, "family", "亲属");
        assertCatalogTerm(model, relationClass, "colleague", "同事");
        assertCatalogTerm(model, relationClass, "classmate", "同学");
        assertCatalogTerm(model, relationClass, "superior", "上下级");
        assertCatalogTerm(model, relationClass, "associate", "其他关联");
        assertCatalogTerm(model, eventClass, "call", "通话");
        assertCatalogTerm(model, eventClass, "sms", "短信");
        assertCatalogTerm(model, eventClass, "email", "邮件");
        assertCatalogTerm(model, eventClass, "im", "即时通讯");
    }

    private static void assertCatalogTerm(Model model, Resource type, String code, String label) {
        Resource node = model.createResource(OntologyService.ARCHIVE_NS + code);
        assertTrue(model.contains(node, RDF.type, type), code);
        assertTrue(model.contains(node, RDFS.label, label), code + " label");
    }

    private static UiProperty property(UiSchema schema, String iri) {
        return schema.properties().stream()
            .filter(p -> p.iri().equals(iri))
            .findFirst()
            .orElseThrow(() -> new AssertionError("missing " + iri));
    }

    private static final String[] ANALYSIS_CATALOG_LOCAL_NAMES = {
        "PersonRelation",
        "CommunicationEvent",
        "family",
        "colleague",
        "classmate",
        "superior",
        "associate",
        "call",
        "sms",
        "email",
        "im"
    };

    private static final String[] PERSON_PROPERTY_IRIS = {
        "https://schema.org/name",
        "https://schema.org/alternateName",
        "https://schema.org/additionalName",
        "https://schema.org/givenName",
        "https://schema.org/familyName",
        "https://schema.org/gender",
        "https://schema.org/birthDate",
        "https://schema.org/nationality",
        "https://schema.org/email",
        "https://schema.org/telephone",
        "https://schema.org/identifier",
        "https://schema.org/jobTitle",
        "https://schema.org/worksFor",
        "https://schema.org/affiliation",
        "https://schema.org/alumniOf",
        "https://schema.org/knowsAbout",
        "https://schema.org/knowsLanguage",
        "https://schema.org/address",
        "https://schema.org/description",
        "https://schema.org/image",
        "https://schema.org/url",
        "https://schema.org/sameAs",
        "https://schema.org/award",
        "https://archive.local/ontology/archive#sourceDocument"
    };

    private static final String[] ORGANIZATION_PROPERTY_IRIS = {
        "https://schema.org/name",
        "https://schema.org/alternateName",
        "https://schema.org/legalName",
        "https://schema.org/identifier",
        "https://schema.org/taxID",
        "https://schema.org/leiCode",
        "https://schema.org/duns",
        "https://schema.org/email",
        "https://schema.org/telephone",
        "https://schema.org/address",
        "https://schema.org/legalAddress",
        "https://schema.org/foundingDate",
        "https://schema.org/dissolutionDate",
        "https://schema.org/founder",
        "https://schema.org/employee",
        "https://schema.org/member",
        "https://schema.org/alumni",
        "https://schema.org/parentOrganization",
        "https://schema.org/subOrganization",
        "https://schema.org/department",
        "https://schema.org/location",
        "https://schema.org/areaServed",
        "https://schema.org/description",
        "https://schema.org/logo",
        "https://schema.org/url",
        "https://schema.org/sameAs",
        "https://schema.org/award",
        "https://schema.org/knowsAbout",
        "https://archive.local/ontology/archive#organizationType",
        "https://archive.local/ontology/archive#structureSubtitle",
        "https://archive.local/ontology/archive#structureBasis",
        "https://archive.local/ontology/archive#orgChartNode"
    };
}
