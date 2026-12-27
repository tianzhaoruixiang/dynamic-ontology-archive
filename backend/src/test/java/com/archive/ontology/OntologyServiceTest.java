package com.archive.ontology;

import org.apache.jena.vocabulary.OWL;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class OntologyServiceTest {
    @Test
    void personSchemaUsesSchemaOrgName() {
        OntologyService service = OntologyService.loadDefault();
        UiSchema schema = service.uiSchema("Person");
        assertTrue(schema.properties().stream()
            .anyMatch(p -> p.iri().equals("https://schema.org/name") && p.required()));
        assertTrue(schema.properties().stream()
            .noneMatch(p -> p.iri().contains("personName")));
    }

    @Test
    void publishedLocalPropertyAppearsInSchema() {
        OntologyService service = OntologyService.loadDefault();
        service.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel",
            "风险等级", "string", false);
        service.publish();
        UiSchema schema = service.uiSchema("Person");
        assertTrue(schema.properties().stream()
            .anyMatch(p -> p.iri().endsWith("riskLevel") && p.label().equals("风险等级")));
    }

    @Test
    void unpublishedLocalPropertyDoesNotAppearInSchema() {
        OntologyService service = OntologyService.loadDefault();
        String versionBefore = service.uiSchema("Person").version();
        service.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel",
            "风险等级", "string", false);
        UiSchema schema = service.uiSchema("Person");
        assertEquals(versionBefore, schema.version());
        assertTrue(schema.properties().stream().noneMatch(p -> p.iri().endsWith("riskLevel")));
    }

    @Test
    void addLocalPropertyRejectsNonLocalPrefix() {
        OntologyService service = OntologyService.loadDefault();
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
            service.addLocalProperty("Person", "https://schema.org/riskLevel",
                "风险等级", "string", false));
        assertTrue(ex.getMessage().contains("https://archive.local/ontology/archive#"));
    }

    @Test
    void addLocalPropertyRejectsSchemaOrgSynonyms() {
        OntologyService service = OntologyService.loadDefault();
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
        OntologyService service = OntologyService.loadDefault();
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
        OntologyService service = OntologyService.loadDefault();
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
        OntologyService service = OntologyService.loadDefault();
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
        OntologyService service = OntologyService.loadDefault();
        UiSchema person = service.uiSchema("Person");
        assertTrue(property(person, "https://schema.org/gender").showInList());
        assertTrue(property(person, "https://schema.org/birthDate").showInList());
        assertTrue(property(person, "https://schema.org/nationality").showInList());
        assertTrue(property(person, "https://schema.org/identifier").showInList());
    }

    @Test
    void allPublishedPropertiesAreMultiValuedByDefault() {
        OntologyService service = OntologyService.loadDefault();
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
        OntologyService service = OntologyService.loadDefault();
        UiProperty name = property(service.uiSchema("Person"), "https://schema.org/name");
        assertNotNull(name.description());
        assertFalse(name.description().isBlank());
        UiProperty orgName = property(service.uiSchema("Organization"), "https://schema.org/name");
        assertNotNull(orgName.description());
        assertFalse(orgName.description().isBlank());
    }

    @Test
    void failedPublishCanBeRecoveredAndLaterValidPublishSucceeds() {
        OntologyService service = OntologyService.loadDefault();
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
        OntologyService service = OntologyService.loadDefault();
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
        OntologyService service = OntologyService.loadDefault();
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
        OntologyService service = OntologyService.loadDefault();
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
        Path dir = Files.createTempDirectory("archive-onto");
        OntologyService first = OntologyService.persistent(dir);
        first.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel", "风险等级", "string", false);
        first.publish();
        OntologyService second = OntologyService.persistent(dir);
        assertTrue(second.uiSchema("Person").properties().stream().anyMatch(p -> p.iri().endsWith("riskLevel")));
    }

    @Test
    void deprecateHidesPropertyFromEditSchemaButKeepsHistoryFlag() {
        OntologyService service = OntologyService.loadDefault();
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
        OntologyService service = OntologyService.loadDefault();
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
        OntologyService service = OntologyService.loadDefault();
        assertThrows(IllegalArgumentException.class, () ->
            service.updateProperty("https://schema.org/name", Map.of("iri", "https://example.com/name")));
        UiProperty name = property(service.uiSchema("Person"), "https://schema.org/name");
        assertEquals("https://schema.org/name", name.iri());
        assertEquals("显示名", name.label());
    }

    @Test
    void deprecateRejectsSchemaOrgIris() {
        OntologyService service = OntologyService.loadDefault();
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
            service.deprecateProperty("https://schema.org/jobTitle"));
        assertTrue(ex.getMessage().contains("schema.org") || ex.getMessage().contains("local"));
        service.publish();
        assertFalse(property(service.uiSchema("Person"), "https://schema.org/jobTitle").deprecated());
    }

    @Test
    void persistedSchemaOrgDeprecatedFlagIsRestoredOnLoad() throws Exception {
        Path dir = Files.createTempDirectory("archive-onto-schema-restore");
        OntologyService first = OntologyService.persistent(dir);
        first.publish();
        Path current = dir.resolve("ontology").resolve("current.txt");
        String version = Files.readString(current).trim();
        Path ttl = dir.resolve("ontology").resolve("snapshots").resolve(version).resolve("published.ttl");
        Files.writeString(ttl, Files.readString(ttl) + """

            schema:additionalName
                    a owl:DeprecatedProperty ;
                    archive:deprecated true .
            """);

        OntologyService reloaded = OntologyService.persistent(dir);
        UiProperty additionalName = property(reloaded.uiSchema("Person"), "https://schema.org/additionalName");
        assertFalse(additionalName.deprecated());
        reloaded.publish();
        OntologyService afterPublish = OntologyService.persistent(dir);
        assertFalse(property(afterPublish.uiSchema("Person"), "https://schema.org/additionalName").deprecated());
    }

    @Test
    void updatePropertyAllowsDescriptionAndLocalMultiValuedRequired() {
        OntologyService service = OntologyService.loadDefault();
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
        OntologyService service = OntologyService.loadDefault();
        assertThrows(IllegalArgumentException.class, () ->
            service.updateProperty("https://schema.org/jobTitle", Map.of("multiValued", true)));
        assertThrows(IllegalArgumentException.class, () ->
            service.updateProperty("https://schema.org/name", Map.of("required", false)));
    }

    @Test
    void localPropertyTypeCanChangeWhenNoArchiveFactsExist() {
        OntologyService service = OntologyService.loadDefault();
        String iri = "https://archive.local/ontology/archive#riskLevel";
        service.addLocalProperty("Person", iri, "风险等级", "string", false);
        service.publish();
        service.updateProperty(iri, Map.of("valueType", "date"));
        service.publish();
        assertEquals("date", property(service.uiSchema("Person"), iri).valueType());
    }

    @Test
    void persistentReloadUsesSinglePublishedSnapshot() throws Exception {
        Path dir = Files.createTempDirectory("archive-onto-snapshot");
        OntologyService first = OntologyService.persistent(dir);
        first.addLocalProperty("Person", "https://archive.local/ontology/archive#riskLevel", "风险等级", "string", false);
        first.publish();
        OntologyService second = OntologyService.persistent(dir);
        assertTrue(second.uiSchema("Person").properties().stream().anyMatch(p -> p.iri().endsWith("riskLevel")));
        assertEquals(first.uiSchema("Person").version(), second.uiSchema("Person").version());
    }

    @Test
    void unpublishedDisplayUpdateDoesNotChangePublishedSchema() {
        OntologyService service = OntologyService.loadDefault();
        service.updateProperty("https://schema.org/jobTitle", Map.of("label", "职位"));
        assertEquals("职务", property(service.uiSchema("Person"), "https://schema.org/jobTitle").label());
        service.publish();
        assertEquals("职位", property(service.uiSchema("Person"), "https://schema.org/jobTitle").label());
    }

    private static UiProperty property(UiSchema schema, String iri) {
        return schema.properties().stream()
            .filter(p -> p.iri().equals(iri))
            .findFirst()
            .orElseThrow(() -> new AssertionError("missing " + iri));
    }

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
        "https://schema.org/knowsAbout"
    };
}
