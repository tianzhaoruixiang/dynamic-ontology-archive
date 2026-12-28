package com.archive.extract;

import com.archive.ontology.OntologyService;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PersonSqlMapperTest {
    private static final String S = "https://schema.org/";
    private static final String A = OntologyService.ARCHIVE_NS;
    private static final PersonSqlMapper MAPPER = new PersonSqlMapper(OntologyService.loadDefault().uiSchema("Person"));

    @Test
    void displayNameFallsBackInOrder() {
        assertEquals("中文", map("chinese_name", "中文", "full_name", "FULL", "english_name", "EN").name());
        assertEquals("FULL", map("full_name", "FULL", "english_name", "EN").name());
        assertEquals("EN", map("english_name", "EN").name());
        assertEquals("FULL", map("chinese_name", "-", "full_name", "FULL").name());
        assertThrows(IllegalArgumentException.class, () -> map("birthday", "2000-01-01"));
    }

    @Test
    void namesAndArraysAreSplit() {
        var person = map("chinese_name", "测试甲", "full_name", "CE SHI", "english_name", "CE SHI",
            "alias", "[\"小甲\"]", "former_name", "旧甲",
            "mobile_number", "[\"13800000001\", \"13800000002\"]", "phone_number", "[]",
            "email", "[\"a@example.com\"]", "passport", "[\"P1\"]");
        assertEquals(List.of("CE SHI"), person.values().get(S + "additionalName"));
        assertEquals(List.of("CE SHI", "小甲", "旧甲"), person.values().get(S + "alternateName"));
        assertEquals(List.of("旧甲"), person.values().get(A + "formerName"));
        assertEquals(List.of("13800000001", "13800000002"), person.values().get(S + "telephone"));
        assertEquals(List.of("P1"), person.values().get(A + "passport"));
    }

    @Test
    void organizationsComeFromColumnsAndResume() {
        var person = map("chinese_name", "测试甲", "college", " 示例大学 ",
            "organization", "[\"示例公司\"]", "department", "研发部", "position", "工程师",
            "service_organization", "[\"示例协会\"]",
            "education_experience", "[{\"school\":\"示例大学\",\"major\":\"计算机\",\"china_arrival_date\":\"2019-09-25\",\"foreign_student_type\":\"公派\",\"prechina_unit\":\"原单位\"}]",
            "work_experience", "[{\"organization\":\"前公司\",\"department\":\"一部\",\"position\":\"专员\",\"start_time\":\"2015-01-01 00:00:00\"}]",
            "political_experience", "[{\"organization\":\"示例党派\",\"position\":\"委员\"}]");
        assertEquals(List.of("示例大学"), person.organizations().get(S + "alumniOf"));
        assertEquals(List.of("示例公司", "前公司", "示例党派"), person.organizations().get(S + "worksFor"));
        assertEquals(List.of("示例协会", "原单位"), person.organizations().get(S + "affiliation"));
        Map<?, ?> education = (Map<?, ?>) person.values().get(A + "educationExperience").get(0);
        assertEquals("2019-09-25", education.get("chinaArrivalDate"));
        assertEquals("公派", education.get("foreignStudentType"));
        assertEquals("原单位", education.get("preChinaUnit"));
        List<Object> work = person.values().get(A + "workExperience");
        assertEquals("一部", ((Map<?, ?>) work.get(0)).get("department"));
        assertEquals("2015-01-01", ((Map<?, ?>) work.get(0)).get("startDate"));
        assertEquals("研发部", ((Map<?, ?>) work.get(1)).get("department"));
        assertEquals("示例党派", ((Map<?, ?>) person.values().get(A + "politicalExperience").get(0)).get("organization"));
    }

    @Test
    void systemColumnsAreNotMapped() {
        var person = map("chinese_name", "测试甲", "id", "99", "domain", "D", "sound_name", "X",
            "label_ids", "[1,2]", "create_user_id", "u", "create_time", "2020-01-01 00:00:00",
            "update_time", "2020-01-01 00:00:00", "_search", "s", "secondary_sort", "0",
            "behavior_score", "0", "source_id", "src");
        assertEquals(Map.of(S + "name", List.of("测试甲")), person.values());
        assertEquals("99", person.sourceId());
        assertFalse(person.originalValues().containsKey("domain"));
        assertTrue(person.tags().isEmpty());
    }

    @Test
    void invalidJsonIsSkippedWithWarning() {
        var person = map("chinese_name", "测试甲", "education_experience", "[{broken", "passport", "[\"P1\"");
        assertFalse(person.values().containsKey(A + "educationExperience"));
        assertFalse(person.values().containsKey(A + "passport"));
        assertEquals(2, person.warnings().size());
    }

    @Test
    void recordsTagsAndAccountsAreMapped() {
        var person = map("chinese_name", "测试甲",
            "misdeed", "[{\"misdeedTags\":[\"负面记录\"],\"misdeedDescription\":\"劣迹\"}]",
            "car", "[{\"brand\":\"品牌\",\"license_number\":\"京A1\",\"price\":\"10\",\"price_unit\":\"万\",\"purchase_date\":\"2020-01-01\"}]",
            "health_condition", "良好", "fingerprint", "指纹数据",
            "custom_fields", "[{\"section\":\"板块\",\"filed_name\":\"字段\",\"filed_value\":[\"值1\"]}]",
            "business_tags", "[\"标签一\"]", "crowd", "[\"群体一\"]",
            "account_info", "[{\"account_type\":\"wechat\",\"account_id\":\"wx1\"}]",
            "is_hasve_children", "1", "death_date", "2020-02-03 00:00:00");
        Map<?, ?> stain = (Map<?, ?>) person.values().get(A + "stainRecord").get(0);
        assertEquals("劣迹", stain.get("summary"));
        assertEquals(true, stain.get("negative"));
        Map<?, ?> car = (Map<?, ?>) person.values().get(A + "economicRecord").get(0);
        assertEquals("10万", car.get("amount"));
        assertEquals("良好", ((Map<?, ?>) person.values().get(A + "healthRecord").get(0)).get("description"));
        assertEquals("指纹", ((Map<?, ?>) person.values().get(A + "biometricRecord").get(0)).get("title"));
        assertEquals("值1", ((Map<?, ?>) person.values().get(A + "otherRecord").get(0)).get("content"));
        assertEquals(List.of("标签一", "群体一"), person.tags());
        assertEquals(List.of("群体一"), person.values().get(A + "crowd"));
        assertEquals(List.of("wx1"), person.values().get(A + "wechatAccount"));
        assertEquals(List.of(true), person.values().get(A + "hasChildren"));
        assertEquals(List.of("2020-02-03"), person.values().get(A + "deathDate"));
    }

    @Test
    void relationCandidatesMarkUnusableNames() {
        var person = map("chinese_name", "测试甲", "relation_person",
            "[{\"person_name\":\"未披露姓名\",\"relation_type\":\"家庭\"},{\"person_name\":\"金权母亲\",\"relation_type\":\"家庭\"},"
                + "{\"person_name\":\"测试乙\",\"relation_type\":\"家庭\",\"relation_name\":\"家庭\"},"
                + "{\"person_name\":\"测试丙\",\"relation_type\":\"情报关系\"}]");
        assertFalse(person.relations().get(0).usable());
        assertFalse(person.relations().get(1).usable());
        assertTrue(person.relations().get(2).usable());
        assertEquals("family", person.relations().get(2).type());
        assertEquals("associate", person.relations().get(3).type());
    }

    private static PersonSqlMapper.MappedPerson map(String... pairs) {
        Map<String, String> row = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            row.put(pairs[i], pairs[i + 1]);
        }
        return MAPPER.map(row);
    }
}
