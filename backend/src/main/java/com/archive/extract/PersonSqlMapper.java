package com.archive.extract;

import com.archive.ontology.RecordField;
import com.archive.ontology.UiProperty;
import com.archive.ontology.UiSchema;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 把人物档案 SQL 的一行直接映射为本体属性，不经过抽取专家。 */
public final class PersonSqlMapper {
    private static final String SCHEMA_NS = ExtractService.SCHEMA_NS;
    private static final String ARCHIVE_NS = ExtractService.ARCHIVE_NS;
    static final String NAME = SCHEMA_NS + "name";
    static final String BIRTH_DATE = SCHEMA_NS + "birthDate";
    static final String REMARK = ARCHIVE_NS + "remark";
    static final String PROVENANCE = ARCHIVE_NS + "importProvenance";
    private static final String WORKS_FOR = SCHEMA_NS + "worksFor";
    private static final String ALUMNI_OF = SCHEMA_NS + "alumniOf";
    private static final String AFFILIATION = SCHEMA_NS + "affiliation";

    static final Set<String> SYSTEM_COLUMNS = Set.of(
        "id", "domain", "sound_name", "label_ids", "create_user_id", "create_time", "update_time",
        "_search", "secondary_sort", "behavior_score", "source_id");

    static final List<String> IDENTITY_KEYS = List.of(
        SCHEMA_NS + "identifier",
        ARCHIVE_NS + "passport",
        ARCHIVE_NS + "homeReturnPermit",
        ARCHIVE_NS + "taiwanCompatriotPermit",
        ARCHIVE_NS + "drivingLicense",
        SCHEMA_NS + "email",
        SCHEMA_NS + "telephone",
        ARCHIVE_NS + "wechatAccount",
        ARCHIVE_NS + "facebookAccount",
        ARCHIVE_NS + "xAccount",
        ARCHIVE_NS + "telegramAccount",
        ARCHIVE_NS + "instagramAccount",
        ARCHIVE_NS + "whatsappAccount",
        ARCHIVE_NS + "linkedinAccount",
        ARCHIVE_NS + "youtubeAccount");

    private static final Map<String, String> SCALAR_COLUMNS = scalarColumns();

    private static final Set<String> ARRAY_COLUMNS = Set.of(
        "alias", "political_party", "address", "crowd", "passport", "mobile_number", "user_msisdn",
        "phone_number", "email", "avatar", "photo", "proficient_languages", "financial_situation_tags",
        "business_tags");

    private static final Map<String, String> ACCOUNT_TYPES = Map.ofEntries(
        Map.entry("wechat", ARCHIVE_NS + "wechatAccount"),
        Map.entry("weixin", ARCHIVE_NS + "wechatAccount"),
        Map.entry("微信", ARCHIVE_NS + "wechatAccount"),
        Map.entry("facebook", ARCHIVE_NS + "facebookAccount"),
        Map.entry("x", ARCHIVE_NS + "xAccount"),
        Map.entry("twitter", ARCHIVE_NS + "xAccount"),
        Map.entry("telegram", ARCHIVE_NS + "telegramAccount"),
        Map.entry("ins", ARCHIVE_NS + "instagramAccount"),
        Map.entry("instagram", ARCHIVE_NS + "instagramAccount"),
        Map.entry("whatsapp", ARCHIVE_NS + "whatsappAccount"),
        Map.entry("linkedin", ARCHIVE_NS + "linkedinAccount"),
        Map.entry("领英", ARCHIVE_NS + "linkedinAccount"),
        Map.entry("youtube", ARCHIVE_NS + "youtubeAccount"));

    private static final Set<String> PLACEHOLDERS = Set.of(
        "-", "--", "—", "/", "null", "none", "n/a", "na", "nil", "unknown", "无", "暂无", "未知", "不详", "空");

    private static final Set<String> UNUSABLE_NAMES = Set.of(
        "未披露姓名", "未提供姓名", "未明确", "未知", "不详", "无名", "某人", "某某", "匿名", "暂无", "无");

    private static final Pattern KINSHIP_TITLE = Pattern.compile(
        ".*(的|之)?(父亲|母亲|爸爸|妈妈|妻子|丈夫|老婆|老公|儿子|女儿|哥哥|弟弟|姐姐|妹妹|兄弟|姐妹|"
            + "祖父|祖母|爷爷|奶奶|外公|外婆|岳父|岳母|公公|婆婆|亲属|家人|家属|配偶|子女|父母|朋友|同事|同学|"
            + "领导|上级|下属|老师|学生|之父|之母|之子|之女|之妻|之夫|之兄|之弟|之姐|之妹)$");

    private static final Pattern DATE = Pattern.compile("^(\\d{4})[-/.年](\\d{1,2})[-/.月](\\d{1,2})日?(?:[ T].*)?$");

    private static final ObjectMapper JSON = new ObjectMapper()
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final Map<String, UiProperty> schema = new LinkedHashMap<>();

    public record RelationCandidate(String name, String type, boolean usable, String text,
                                    Map<String, String> identity) {
    }

    public record MappedPerson(
        String name,
        String birthDate,
        String sourceId,
        Map<String, List<Object>> values,
        Map<String, List<String>> organizations,
        List<RelationCandidate> relations,
        List<String> tags,
        Map<String, String> originalValues,
        List<String> warnings
    ) {
        public Map<String, Object> asValues() {
            Map<String, Object> result = new LinkedHashMap<>();
            values.forEach((iri, items) -> result.put(iri, items.size() == 1 ? items.get(0) : List.copyOf(items)));
            return result;
        }
    }

    public PersonSqlMapper(UiSchema personSchema) {
        for (UiProperty property : personSchema.properties()) {
            if (!property.deprecated()) {
                schema.put(property.iri(), property);
            }
        }
    }

    private static Map<String, String> scalarColumns() {
        Map<String, String> columns = new LinkedHashMap<>();
        List<Map.Entry<String, String>> entries = List.of(
            Map.entry("gender", SCHEMA_NS + "gender"),
            Map.entry("birthday", BIRTH_DATE),
            Map.entry("nationality", SCHEMA_NS + "nationality"),
            Map.entry("address", SCHEMA_NS + "address"),
            Map.entry("position", SCHEMA_NS + "jobTitle"),
            Map.entry("email", SCHEMA_NS + "email"),
            Map.entry("mobile_number", SCHEMA_NS + "telephone"),
            Map.entry("phone_number", SCHEMA_NS + "telephone"),
            Map.entry("user_msisdn", SCHEMA_NS + "telephone"),
            Map.entry("id_card", SCHEMA_NS + "identifier"),
            Map.entry("wechat_account", ARCHIVE_NS + "wechatAccount"),
            Map.entry("web_site", SCHEMA_NS + "url"),
            Map.entry("home_website", SCHEMA_NS + "url"),
            Map.entry("wiki", SCHEMA_NS + "sameAs"),
            Map.entry("introduction", SCHEMA_NS + "description"),
            Map.entry("remark", REMARK),
            Map.entry("education", ARCHIVE_NS + "highestEducation"),
            Map.entry("marriage", ARCHIVE_NS + "maritalStatus"),
            Map.entry("belief", ARCHIVE_NS + "religion"),
            Map.entry("other_work_gripper", ARCHIVE_NS + "otherWorkLeverage"),
            Map.entry("birthplace", ARCHIVE_NS + "birthplace"),
            Map.entry("birth_country", ARCHIVE_NS + "birthCountry"),
            Map.entry("origin_place", ARCHIVE_NS + "originPlace"),
            Map.entry("household_address", ARCHIVE_NS + "householdAddress"),
            Map.entry("office_address", ARCHIVE_NS + "officeAddress"),
            Map.entry("former_name", ARCHIVE_NS + "formerName"),
            Map.entry("nation", ARCHIVE_NS + "ethnicity"),
            Map.entry("race", ARCHIVE_NS + "race"),
            Map.entry("sex_orientation", ARCHIVE_NS + "sexOrientation"),
            Map.entry("death_date", ARCHIVE_NS + "deathDate"),
            Map.entry("native_language", ARCHIVE_NS + "nativeLanguage"),
            Map.entry("proficient_languages", ARCHIVE_NS + "proficientLanguage"),
            Map.entry("constellation", ARCHIVE_NS + "constellation"),
            Map.entry("is_hasve_children", ARCHIVE_NS + "hasChildren"),
            Map.entry("number_of_children", ARCHIVE_NS + "numberOfChildren"),
            Map.entry("present_country", ARCHIVE_NS + "presentCountry"),
            Map.entry("present_region", ARCHIVE_NS + "presentRegion"),
            Map.entry("active_regions", ARCHIVE_NS + "activeRegion"),
            Map.entry("crowd", ARCHIVE_NS + "crowd"),
            Map.entry("political_party", ARCHIVE_NS + "politicalParty"),
            Map.entry("political_stand", ARCHIVE_NS + "politicalStand"),
            Map.entry("political_status", ARCHIVE_NS + "politicalStatus"),
            Map.entry("joinparty_date", ARCHIVE_NS + "joinPartyDate"),
            Map.entry("leaveparty_date", ARCHIVE_NS + "leavePartyDate"),
            Map.entry("character", ARCHIVE_NS + "personality"),
            Map.entry("weakness", ARCHIVE_NS + "weakness"),
            Map.entry("skill", ARCHIVE_NS + "skill"),
            Map.entry("special_hobbit", ARCHIVE_NS + "specialHobby"),
            Map.entry("avatar", ARCHIVE_NS + "avatarUrl"),
            Map.entry("photo", ARCHIVE_NS + "photoUrl"),
            Map.entry("passport", ARCHIVE_NS + "passport"),
            Map.entry("home_visa", ARCHIVE_NS + "homeReturnPermit"),
            Map.entry("mtp", ARCHIVE_NS + "taiwanCompatriotPermit"),
            Map.entry("drive_license", ARCHIVE_NS + "drivingLicense"),
            Map.entry("fax", ARCHIVE_NS + "fax"),
            Map.entry("wechat_username", ARCHIVE_NS + "wechatUsername"),
            Map.entry("facebook_account", ARCHIVE_NS + "facebookAccount"),
            Map.entry("facebook_username", ARCHIVE_NS + "facebookUsername"),
            Map.entry("x_account", ARCHIVE_NS + "xAccount"),
            Map.entry("x_username", ARCHIVE_NS + "xUsername"),
            Map.entry("telegram_account", ARCHIVE_NS + "telegramAccount"),
            Map.entry("telegram_username", ARCHIVE_NS + "telegramUsername"),
            Map.entry("ins_account", ARCHIVE_NS + "instagramAccount"),
            Map.entry("ins_username", ARCHIVE_NS + "instagramUsername"),
            Map.entry("whatsapp_account", ARCHIVE_NS + "whatsappAccount"),
            Map.entry("whatsapp_username", ARCHIVE_NS + "whatsappUsername"),
            Map.entry("linkedin_account", ARCHIVE_NS + "linkedinAccount"),
            Map.entry("youtube_account", ARCHIVE_NS + "youtubeAccount"),
            Map.entry("account_info", ARCHIVE_NS + "socialAccountInfo"),
            Map.entry("other_code_info", ARCHIVE_NS + "otherCodeInfo"),
            Map.entry("department", ARCHIVE_NS + "workDepartment"),
            Map.entry("industry", ARCHIVE_NS + "industry"),
            Map.entry("subject", ARCHIVE_NS + "majorSubject"),
            Map.entry("occupation", ARCHIVE_NS + "occupation"),
            Map.entry("career_rank", ARCHIVE_NS + "careerRank"),
            Map.entry("career_title", ARCHIVE_NS + "careerTitle"),
            Map.entry("duty", ARCHIVE_NS + "duty"),
            Map.entry("service_organization", ARCHIVE_NS + "serviceOrganization"),
            Map.entry("management_department", ARCHIVE_NS + "managementDepartment"),
            Map.entry("leader_level", ARCHIVE_NS + "leaderLevel"),
            Map.entry("military_service_status", ARCHIVE_NS + "militaryServiceStatus"),
            Map.entry("military_rank", ARCHIVE_NS + "militaryRank"),
            Map.entry("is_confidential_personnel", ARCHIVE_NS + "confidentialPersonnel"),
            Map.entry("security_clearance_level", ARCHIVE_NS + "securityClearanceLevel"),
            Map.entry("sensitive_experience", ARCHIVE_NS + "sensitiveExperience"),
            Map.entry("visit_year", ARCHIVE_NS + "visitYear"),
            Map.entry("visit_country", ARCHIVE_NS + "visitCountry"),
            Map.entry("exit_entry_info", ARCHIVE_NS + "exitEntryInfo"),
            Map.entry("visa_type", ARCHIVE_NS + "visaType"),
            Map.entry("blood_type", ARCHIVE_NS + "bloodType"),
            Map.entry("is_disabled", ARCHIVE_NS + "disabled"),
            Map.entry("height", ARCHIVE_NS + "height"),
            Map.entry("poeple_weight", ARCHIVE_NS + "bodyWeight"),
            Map.entry("business_source_channel", ARCHIVE_NS + "businessSourceChannel"),
            Map.entry("security_risk", ARCHIVE_NS + "securityRisk"),
            Map.entry("permission_info", ARCHIVE_NS + "permissionInfo"),
            Map.entry("anti_china_activites", ARCHIVE_NS + "antiChinaActivity"),
            Map.entry("china_related_views", ARCHIVE_NS + "chinaRelatedView"),
            Map.entry("china_related_events", ARCHIVE_NS + "chinaRelatedEvent"),
            Map.entry("source", ARCHIVE_NS + "dataSource"),
            Map.entry("entered_by", ARCHIVE_NS + "enteredBy"),
            Map.entry("source_department", ARCHIVE_NS + "sourceDepartment"),
            Map.entry("attachment", ARCHIVE_NS + "attachmentUrl")
        );
        for (Map.Entry<String, String> entry : entries) {
            columns.put(entry.getKey(), entry.getValue());
        }
        columns.remove("account_info");
        return columns;
    }

    public MappedPerson map(Map<String, String> row) {
        return new Mapping(row).build();
    }

    private final class Mapping {
        private final Map<String, String> row;
        private final Map<String, List<Object>> values = new LinkedHashMap<>();
        private final Map<String, List<String>> organizations = new LinkedHashMap<>();
        private final List<RelationCandidate> relations = new ArrayList<>();
        private final Set<String> tags = new LinkedHashSet<>();
        private final List<String> warnings = new ArrayList<>();

        private Mapping(Map<String, String> row) {
            this.row = row;
        }

        private MappedPerson build() {
            String chinese = nameOf("chinese_name");
            String full = nameOf("full_name");
            String english = nameOf("english_name");
            String name = chinese != null ? chinese : full != null ? full : english;
            if (name == null) {
                throw new IllegalArgumentException("缺少显示名（chinese_name、full_name、english_name 均为空）");
            }
            add(NAME, name);
            if (english != null && !english.equals(name)) {
                add(SCHEMA_NS + "additionalName", english);
            }
            if (full != null && !full.equals(name)) {
                add(SCHEMA_NS + "alternateName", full);
            }
            for (String alias : list("alias")) {
                add(SCHEMA_NS + "alternateName", alias);
            }
            for (String former : list("former_name")) {
                add(SCHEMA_NS + "alternateName", former);
            }
            for (Map.Entry<String, String> column : SCALAR_COLUMNS.entrySet()) {
                for (String value : list(column.getKey())) {
                    if (IDENTITY_KEYS.contains(column.getValue()) && placeholder(value)) {
                        continue;
                    }
                    add(column.getValue(), value);
                }
            }
            accounts();
            organizationsAndResume();
            records();
            relationCandidates();
            for (String tag : list("business_tags")) {
                if (!placeholder(tag)) {
                    tags.add(tag);
                }
            }
            for (Object crowd : values.getOrDefault(ARCHIVE_NS + "crowd", List.of())) {
                if (!placeholder(String.valueOf(crowd))) {
                    tags.add(String.valueOf(crowd));
                }
            }
            Map<String, String> originals = new LinkedHashMap<>();
            row.forEach((column, value) -> {
                if (!SYSTEM_COLUMNS.contains(column) && !blank(value)) {
                    originals.put(column, value.trim());
                }
            });
            List<Object> birth = values.get(BIRTH_DATE);
            return new MappedPerson(
                name,
                birth == null ? null : String.valueOf(birth.get(0)),
                text("id"),
                values,
                organizations,
                relations,
                List.copyOf(tags),
                originals,
                warnings);
        }

        private String nameOf(String column) {
            String value = text(column);
            return value == null || placeholder(value) ? null : value;
        }

        private void accounts() {
            for (JsonNode account : objects("account_info")) {
                String type = field(account, "account_type", "type");
                String id = field(account, "account_id", "account", "id");
                String nickname = field(account, "account_name", "name");
                String url = field(account, "account_url", "url");
                String summary = join(" ", type, id, nickname, url);
                if (summary != null) {
                    add(ARCHIVE_NS + "socialAccountInfo", summary);
                }
                String target = type == null ? null : ACCOUNT_TYPES.get(type.toLowerCase(Locale.ROOT));
                if (target != null && id != null && !placeholder(id)) {
                    add(target, id);
                }
            }
        }

        private void organizationsAndResume() {
            for (String college : list("college")) {
                organization(ALUMNI_OF, college);
            }
            List<String> employers = list("organization");
            for (String employer : employers) {
                organization(WORKS_FOR, employer);
            }
            for (String service : list("service_organization")) {
                organization(AFFILIATION, service);
            }
            for (JsonNode item : objects("education_experience")) {
                Map<String, Object> record = new LinkedHashMap<>();
                String school = field(item, "school", "college", "organization");
                String preChina = field(item, "prechina_unit", "pre_china_unit");
                put(record, "school", school);
                put(record, "degree", field(item, "degree", "education"));
                put(record, "major", field(item, "major", "subject"));
                put(record, "startDate", field(item, "start_time", "start_date"));
                put(record, "endDate", field(item, "end_time", "end_date"));
                String description = field(item, "description");
                String studentId = field(item, "student_id");
                put(record, "description", studentId == null ? description : join("；", description, "学号：" + studentId));
                put(record, "chinaArrivalDate", field(item, "china_arrival_date"));
                put(record, "foreignStudentType", field(item, "foreign_student_type"));
                put(record, "preChinaUnit", preChina);
                record("educationExperience", record, "education_experience");
                organization(ALUMNI_OF, school);
                organization(AFFILIATION, preChina);
            }
            Set<String> worked = new LinkedHashSet<>();
            for (JsonNode item : objects("work_experience")) {
                String employer = career("workExperience", "work_experience", item);
                if (employer != null) {
                    worked.add(employer);
                }
            }
            for (JsonNode item : objects("political_experience")) {
                career("politicalExperience", "political_experience", item);
            }
            String department = text("department");
            String position = text("position");
            if (department != null || position != null) {
                for (String employer : employers) {
                    if (placeholder(employer) || !worked.add(employer)) {
                        continue;
                    }
                    Map<String, Object> record = new LinkedHashMap<>();
                    put(record, "organization", employer);
                    put(record, "department", department);
                    put(record, "title", position);
                    record("workExperience", record, "organization");
                }
            }
        }

        private String career(String target, String column, JsonNode item) {
            String employer = field(item, "organization", "company", "unit");
            Map<String, Object> record = new LinkedHashMap<>();
            put(record, "organization", employer);
            put(record, "department", field(item, "department"));
            put(record, "title", field(item, "position", "title"));
            put(record, "startDate", field(item, "start_time", "start_date"));
            put(record, "endDate", field(item, "end_time", "end_date"));
            put(record, "description", field(item, "description"));
            record(target, record, column);
            organization(WORKS_FOR, employer);
            return employer;
        }

        private void records() {
            for (JsonNode item : objects("interest")) {
                String type = field(item, "interest_type", "type", "name");
                String description = field(item, "interest_description", "description");
                Map<String, Object> record = new LinkedHashMap<>();
                put(record, "name", type != null ? type : description);
                put(record, "description", type != null ? description : null);
                record("interestRecord", record, "interest");
            }
            for (JsonNode item : objects("highlight_moment")) {
                String type = field(item, "highlight_type", "type", "title");
                String description = field(item, "highlight_description", "description");
                Map<String, Object> record = new LinkedHashMap<>();
                put(record, "title", type != null ? type : description);
                put(record, "description", type != null ? description : null);
                record("highlightRecord", record, "highlight_moment");
            }
            for (JsonNode item : objects("misdeed")) {
                String tagsText = field(item, "misdeed_tags", "tags");
                String description = field(item, "misdeed_description", "description");
                Map<String, Object> record = new LinkedHashMap<>();
                put(record, "summary", description != null ? description : tagsText);
                if (tagsText != null) {
                    record.put("negative", tagsText.contains("负面"));
                    put(record, "source", tagsText);
                }
                record("stainRecord", record, "misdeed");
            }
            described("healthRecord", "health_condition", "健康状况", "description");
            described("healthRecord", "drug_allergy", "药物过敏史", "description");
            described("biometricRecord", "fingerprint", "指纹", "description");
            described("biometricRecord", "iris", "虹膜", "description");
            described("biometricRecord", "vocalprint", "声纹", "description");
            described("biometricRecord", "other_biological_feature", "其他生物特征信息", "description");
            described("biometricRecord", "body_characteristic", "体貌特征", "description");
            described("economicRecord", "financial_situation", "经济状况", "description");
            described("economicRecord", "financial_situation_tags", "经济状况标签", "description");
            described("economicRecord", "assets_source", "资产来源", "description");
            for (JsonNode item : objects("car")) {
                economic("车产", field(item, "brand"), field(item, "license_number"),
                    field(item, "price"), field(item, "price_unit"), field(item, "purchase_date"), "car");
            }
            for (JsonNode item : objects("house")) {
                economic("房产", field(item, "house_name"), field(item, "address"),
                    field(item, "price"), field(item, "price_unit"), field(item, "purchase_date"), "house");
            }
            for (JsonNode item : objects("stock")) {
                economic("股票", field(item, "stock_name"), field(item, "stock_code"),
                    field(item, "stock_price", "price"), field(item, "price_unit"), null, "stock");
            }
            for (JsonNode item : objects("benefit_transfer")) {
                String end = field(item, "end_time");
                economic("利益输送", null, join("；", field(item, "description"), field(item, "evidence_content"),
                        field(item, "evidence_url"), end == null ? null : "结束时间：" + end),
                    null, null, field(item, "start_time"), "benefit_transfer");
            }
            described("otherRecord", "other_basic_info", "其他基本信息", "content");
            described("otherRecord", "other_business_info", "其他业务信息", "content");
            described("otherRecord", "other_info", "其他", "content");
            customFields();
        }

        private void customFields() {
            String raw = text("custom_fields");
            if (raw == null) {
                return;
            }
            JsonNode node = json("custom_fields", raw);
            if (node == null) {
                return;
            }
            List<JsonNode> items = new ArrayList<>();
            if (node.isArray()) {
                node.forEach(items::add);
            } else {
                items.add(node);
            }
            for (JsonNode item : items) {
                if (!item.isObject()) {
                    continue;
                }
                String fieldName = field(item, "filed_name", "field_name", "name");
                if (fieldName != null) {
                    Map<String, Object> record = new LinkedHashMap<>();
                    put(record, "title", join(" / ", field(item, "section"), fieldName));
                    put(record, "content", field(item, "filed_value", "field_value", "value"));
                    record("otherRecord", record, "custom_fields");
                    continue;
                }
                Iterator<Map.Entry<String, JsonNode>> fields = item.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> entry = fields.next();
                    String content = flatten(entry.getValue());
                    if (content != null) {
                        Map<String, Object> record = new LinkedHashMap<>();
                        put(record, "title", entry.getKey());
                        put(record, "content", content);
                        record("otherRecord", record, "custom_fields");
                    }
                }
            }
        }

        private void economic(String kind, String subject, String detail, String price, String unit,
                              String date, String column) {
            Map<String, Object> record = new LinkedHashMap<>();
            put(record, "title", subject == null ? kind : kind + "：" + subject);
            if (price != null) {
                put(record, "amount", unit == null ? price : price + unit);
            }
            put(record, "occurredAt", date);
            put(record, "description", detail);
            record("economicRecord", record, column);
        }

        private void described(String target, String column, String title, String contentField) {
            for (String value : list(column)) {
                Map<String, Object> record = new LinkedHashMap<>();
                put(record, "title", title);
                put(record, contentField, value);
                record(target, record, column);
            }
        }

        private void relationCandidates() {
            for (JsonNode item : objects("relation_person")) {
                String name = field(item, "person_name", "name");
                String type = field(item, "relation_type");
                String label = field(item, "relation_name");
                String remarks = field(item, "remarks", "remark");
                String closeness = field(item, "relation_closeness");
                String kind = label != null ? label : type;
                String text = "关系人：" + (name == null ? "未提供姓名" : name)
                    + (kind == null ? "" : "（" + kind + "）")
                    + (closeness == null ? "" : "，亲密度 " + closeness)
                    + (remarks == null ? "" : "：" + remarks);
                Map<String, String> identity = new LinkedHashMap<>();
                for (String column : List.of("id_card", "passport", "email", "mobile_number", "phone_number",
                        "wechat_account", "birthday")) {
                    String value = field(item, column);
                    if (value != null && !placeholder(value)) {
                        identity.put(SCALAR_COLUMNS.get(column), value);
                    }
                }
                relations.add(new RelationCandidate(name, relationType(join(" ", type, label)),
                    usableName(name), text, identity));
            }
        }

        private void organization(String property, String name) {
            if (name == null || placeholder(name) || !schema.containsKey(property)) {
                return;
            }
            List<String> names = organizations.computeIfAbsent(property, key -> new ArrayList<>());
            String trimmed = name.trim();
            if (!names.contains(trimmed)) {
                names.add(trimmed);
            }
        }

        private void add(String iri, String raw) {
            UiProperty property = schema.get(iri);
            if (property == null || raw == null || raw.isBlank()) {
                return;
            }
            Object value = coerce(property.valueType(), raw.trim());
            if (value == null) {
                warnings.add(property.label() + "格式不正确，已跳过：" + abbreviate(raw));
                return;
            }
            append(iri, value);
        }

        private void record(String target, Map<String, Object> raw, String column) {
            String iri = ARCHIVE_NS + target;
            UiProperty property = schema.get(iri);
            if (property == null || raw.isEmpty()) {
                return;
            }
            Map<String, Object> record = new LinkedHashMap<>();
            for (RecordField field : property.recordFields()) {
                Object value = raw.get(field.name());
                if (value != null) {
                    Object coerced = value instanceof Boolean ? value : coerce(field.valueType(), String.valueOf(value));
                    if (coerced == null) {
                        warnings.add(column + "." + field.name() + " 格式不正确，已跳过：" + abbreviate(String.valueOf(value)));
                    } else {
                        record.put(field.name(), coerced);
                    }
                }
                if (field.required() && !record.containsKey(field.name())) {
                    warnings.add(column + " 缺少" + field.label() + "，已跳过该记录");
                    return;
                }
            }
            if (!record.isEmpty()) {
                append(iri, record);
            }
        }

        private void append(String iri, Object value) {
            List<Object> items = values.computeIfAbsent(iri, key -> new ArrayList<>());
            if (!items.contains(value)) {
                items.add(value);
            }
        }

        private String text(String column) {
            String value = row.get(column);
            return blank(value) ? null : value.trim();
        }

        private List<String> list(String column) {
            String raw = text(column);
            if (raw == null) {
                return List.of();
            }
            boolean declaredArray = ARRAY_COLUMNS.contains(column);
            boolean looksLikeArray = raw.startsWith("[") && (declaredArray || raw.startsWith("[\"") || raw.startsWith("[{"));
            if (!looksLikeArray && !(declaredArray && raw.startsWith("{"))) {
                return List.of(raw);
            }
            JsonNode node = json(column, raw);
            if (node == null) {
                return List.of();
            }
            List<String> items = new ArrayList<>();
            Iterable<JsonNode> nodes = node.isArray() ? node : List.of(node);
            for (JsonNode item : nodes) {
                String value = item.isObject()
                    ? firstNonNull(field(item, "name", "tag_name", "tag", "label", "value", "title"), flatten(item))
                    : flatten(item);
                if (value != null && !items.contains(value)) {
                    items.add(value);
                }
            }
            return items;
        }

        private List<JsonNode> objects(String column) {
            String raw = text(column);
            if (raw == null) {
                return List.of();
            }
            JsonNode node = json(column, raw);
            if (node == null) {
                return List.of();
            }
            List<JsonNode> items = new ArrayList<>();
            Iterable<JsonNode> nodes = node.isArray() ? node : List.of(node);
            for (JsonNode item : nodes) {
                if (item.isObject() && !item.isEmpty()) {
                    items.add(item);
                } else if (!item.isNull() && !item.isObject() && flatten(item) != null) {
                    warnings.add(column + " 含无法识别的内容，已跳过：" + abbreviate(item.asText()));
                }
            }
            return items;
        }

        private JsonNode json(String column, String raw) {
            try {
                JsonNode node = JSON.readTree(raw);
                if (node == null || !node.isContainerNode()) {
                    warnings.add(column + " 不是有效的 JSON，已跳过");
                    return null;
                }
                return node;
            } catch (Exception ex) {
                warnings.add(column + " 无法解析为 JSON，已跳过");
                return null;
            }
        }
    }

    static boolean usableName(String name) {
        if (name == null || placeholder(name) || UNUSABLE_NAMES.contains(name)) {
            return false;
        }
        if (name.contains("未披露") || name.contains("未提供") || name.contains("未明确") || name.contains("未知")) {
            return false;
        }
        return !KINSHIP_TITLE.matcher(name).matches();
    }

    static String relationType(String text) {
        if (text == null) {
            return "associate";
        }
        if (containsAny(text, "亲属", "家庭", "家人", "亲戚", "家属", "父", "母", "妻", "夫", "兄", "弟", "姐", "妹", "配偶", "子女")) {
            return "family";
        }
        if (containsAny(text, "上下级", "上级", "下级", "上司", "下属", "领导")) {
            return "superior";
        }
        if (containsAny(text, "同事", "同僚")) {
            return "colleague";
        }
        if (containsAny(text, "同学", "校友")) {
            return "classmate";
        }
        return "associate";
    }

    private static boolean containsAny(String text, String... needles) {
        for (String needle : needles) {
            if (text.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static Object coerce(String type, String value) {
        return switch (type == null ? "string" : type) {
            case "date", "datetime" -> date(value);
            case "boolean" -> switch (value.toLowerCase(Locale.ROOT)) {
                case "1", "true", "是", "yes", "y" -> Boolean.TRUE;
                case "0", "false", "否", "no", "n" -> Boolean.FALSE;
                default -> null;
            };
            case "number" -> {
                try {
                    Double.parseDouble(value);
                    yield value;
                } catch (NumberFormatException ex) {
                    yield null;
                }
            }
            default -> value;
        };
    }

    static String date(String value) {
        if (value == null) {
            return null;
        }
        Matcher matcher = DATE.matcher(value.trim());
        if (!matcher.matches()) {
            return null;
        }
        try {
            return LocalDate.of(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)),
                Integer.parseInt(matcher.group(3))).toString();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static String field(JsonNode node, String... names) {
        for (String name : names) {
            String value = flatten(node.get(name));
            if (value == null) {
                value = flatten(node.get(camel(name)));
            }
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static String camel(String name) {
        StringBuilder out = new StringBuilder();
        boolean upper = false;
        for (char c : name.toCharArray()) {
            if (c == '_') {
                upper = true;
            } else {
                out.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            }
        }
        return out.toString();
    }

    private static String flatten(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isArray()) {
            List<String> parts = new ArrayList<>();
            for (JsonNode item : node) {
                String part = flatten(item);
                if (part != null) {
                    parts.add(part);
                }
            }
            return parts.isEmpty() ? null : String.join("、", parts);
        }
        if (node.isObject()) {
            List<String> parts = new ArrayList<>();
            node.fields().forEachRemaining(entry -> {
                String part = flatten(entry.getValue());
                if (part != null) {
                    parts.add(entry.getKey() + "：" + part);
                }
            });
            return parts.isEmpty() ? null : String.join("；", parts);
        }
        String text = node.asText().replace("\0", "").trim();
        return blank(text) ? null : text;
    }

    private static void put(Map<String, Object> record, String key, String value) {
        if (value != null && !value.isBlank()) {
            record.put(key, value);
        }
    }

    private static String join(String separator, String... parts) {
        List<String> present = new ArrayList<>();
        for (String part : parts) {
            if (part != null && !part.isBlank()) {
                present.add(part);
            }
        }
        return present.isEmpty() ? null : String.join(separator, present);
    }

    private static String firstNonNull(String first, String second) {
        return first != null ? first : second;
    }

    static boolean placeholder(String value) {
        return value == null || PLACEHOLDERS.contains(value.trim().toLowerCase(Locale.ROOT));
    }

    private static boolean blank(String value) {
        if (value == null) {
            return true;
        }
        String text = value.trim();
        return text.isEmpty() || "[]".equals(text) || "{}".equals(text) || "null".equalsIgnoreCase(text);
    }

    private static String abbreviate(String value) {
        return value.length() > 60 ? value.substring(0, 60) + "…" : value;
    }
}
