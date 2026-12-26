package com.archive.archive;

import com.archive.platform.CurrentUser;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class ArchiveServiceTest {
    private final CurrentUser zhangsan = new CurrentUser(2, "zhangsan", "张三", 10001, List.of("DEV"), Set.of("archive:read", "archive:write", "archive:import"));
    private final CurrentUser lisi = new CurrentUser(3, "lisi", "李四", 10002, List.of("PM"), Set.of("archive:read", "archive:import"));
    private final CurrentUser admin = new CurrentUser(1, "admin", "管理员", 10000, List.of("ADMIN"), Set.of("*"));

    @Test
    void privateLayerIsHiddenFromOtherUsers() {
        ArchiveService service = ArchiveService.inMemory();
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        service.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);

        ArchiveView self = service.getVisible(iri, zhangsan);
        ArchiveView other = service.getVisible(iri, lisi);
        ArchiveView adminView = service.getVisible(iri, admin);

        assertEquals("13800000009", self.privateValues().get("https://schema.org/telephone"));
        assertFalse(other.privateValues().containsKey("https://schema.org/telephone"));
        assertEquals("赵六", other.publicValues().get("https://schema.org/name"));
        assertEquals("13800000009", adminView.adminPrivateByUser().get("2").get("https://schema.org/telephone"));
    }

    @Test
    void createPersonAndOrganizationUseStableIris() {
        ArchiveService service = ArchiveService.inMemory();
        String personIri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);
        String orgIri = service.create("Organization", Map.of("https://schema.org/name", "某研究所"), zhangsan);

        assertTrue(personIri.startsWith("https://archive.local/id/person/"));
        assertTrue(orgIri.startsWith("https://archive.local/id/org/"));
        assertEquals("Organization", service.getVisible(orgIri, lisi).type());
        assertEquals("某研究所", service.getVisible(orgIri, lisi).publicValues().get("https://schema.org/name"));
    }

    @Test
    void unknownOrDeprecatedPropertyWritesAreRejected() {
        ArchiveService service = ArchiveService.inMemory();
        String iri = service.create("Person", Map.of("https://schema.org/name", "赵六"), zhangsan);

        IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class, () ->
            service.putPrivate(iri, Map.of("https://schema.org/notARealProperty", "x"), zhangsan));
        assertTrue(unknown.getMessage().contains("unknown property IRI"));

        IllegalArgumentException unknownCreate = assertThrows(IllegalArgumentException.class, () ->
            service.create("Person", Map.of(
                "https://schema.org/name", "赵六",
                "https://archive.local/ontology/archive#personName", "赵六"), zhangsan));
        assertTrue(unknownCreate.getMessage().contains("unknown property IRI"));
    }

    @Test
    void missingArchiveIsNotFound() {
        ArchiveService service = ArchiveService.inMemory();
        assertThrows(ArchiveNotFoundException.class, () ->
            service.getVisible("https://archive.local/id/person/missing", zhangsan));
        assertThrows(ArchiveNotFoundException.class, () ->
            service.putPrivate("https://archive.local/id/person/missing",
                Map.of("https://schema.org/telephone", "13800000009"), zhangsan));
    }

    @Test
    void privateOnlyArchiveIsInvisibleToOtherUsers() {
        ArchiveService service = ArchiveService.inMemory();
        String iri = service.create("Person", Map.of(), zhangsan);
        service.putPrivate(iri, Map.of("https://schema.org/telephone", "13800000009"), zhangsan);

        ArchiveView self = service.getVisible(iri, zhangsan);
        assertEquals("13800000009", self.privateValues().get("https://schema.org/telephone"));
        assertThrows(ArchiveNotFoundException.class, () -> service.getVisible(iri, lisi));
        ArchiveView adminView = service.getVisible(iri, admin);
        assertEquals("13800000009", adminView.adminPrivateByUser().get("2").get("https://schema.org/telephone"));
    }

    @Test
    void worksForWritesReverseEmployeeFact() {
        ArchiveService service = ArchiveService.inMemory();
        String orgIri = service.create("Organization", Map.of("https://schema.org/name", "某研究所"), zhangsan);
        String personIri = service.create("Person", Map.of(
            "https://schema.org/name", "赵六",
            "https://schema.org/worksFor", orgIri), zhangsan);

        ArchiveView person = service.getVisible(personIri, lisi);
        ArchiveView org = service.getVisible(orgIri, lisi);
        assertEquals(orgIri, person.publicValues().get("https://schema.org/worksFor"));
        assertEquals(personIri, org.publicValues().get("https://schema.org/employee"));
    }
}
