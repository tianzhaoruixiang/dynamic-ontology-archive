package com.archive.ontology;

import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PersonSqlOntologyTest {
    private static final String A = OntologyService.ARCHIVE_NS;

    @Test
    void sqlPersonPropertiesArePublishedInDossierGroups() {
        UiSchema person = OntologyService.loadDefault().uiSchema("Person");
        assertEquals("护照号码", property(person, "passport").label());
        assertEquals("码址信息", property(person, "passport").group());
        assertEquals("出生地点", property(person, "birthplace").label());
        assertEquals("基本信息", property(person, "birthplace").group());
        assertEquals("所属群体", property(person, "crowd").label());
        assertEquals("当前工作部门", property(person, "workDepartment").label());
        assertEquals("date", property(person, "deathDate").valueType());
        assertEquals("boolean", property(person, "hasChildren").valueType());
        assertEquals("健康状况", property(person, "bloodType").group());
        assertEquals("生物特征", property(person, "height").group());
    }

    @Test
    void resumeRecordsGainSqlFields() {
        UiSchema person = OntologyService.loadDefault().uiSchema("Person");
        assertTrue(fields(person, "educationExperience")
            .containsAll(List.of("chinaArrivalDate", "foreignStudentType", "preChinaUnit")));
        assertTrue(fields(person, "workExperience").contains("department"));
        assertEquals(List.of("organization", "department", "title", "startDate", "endDate", "description"),
            fields(person, "politicalExperience"));
    }

    @Test
    void existingOntologyReceivesMissingRecordFields() {
        Model model = ModelFactory.createDefaultModel();
        RDFDataMgr.read(model, "ontology/schemaorg-core.ttl", Lang.TURTLE);
        RDFDataMgr.read(model, "ontology/person-dossier.ttl", Lang.TURTLE);
        Resource work = model.getResource(A + "workExperience");
        var recordField = model.getProperty(A + "recordField");
        var fieldName = model.getProperty(A + "fieldName");
        for (var statement : work.listProperties(recordField).toList()) {
            if (statement.getResource().hasProperty(fieldName, "department")) {
                model.remove(statement);
            }
        }
        UiSchema person = new OntologyService(model).uiSchema("Person");
        assertTrue(fields(person, "workExperience").contains("department"));
        assertEquals(1, fields(person, "workExperience").stream().filter("department"::equals).count());
    }

    @Test
    void provenanceRecordAppliesToPersonsAndOrganizations() {
        OntologyService ontology = OntologyService.loadDefault();
        assertTrue(ontology.isPublishedProperty("Person", A + "importProvenance"));
        assertTrue(ontology.isPublishedProperty("Organization", A + "importProvenance"));
        assertFalse(ontology.isPublishedProperty("Organization", A + "passport"));
    }

    private static List<String> fields(UiSchema schema, String name) {
        return property(schema, name).recordFields().stream().map(RecordField::name).toList();
    }

    private static UiProperty property(UiSchema schema, String name) {
        return schema.properties().stream().filter(item -> item.iri().equals(A + name)).findFirst()
            .orElseThrow(() -> new AssertionError("missing " + name));
    }
}
