package com.archive.extract;

import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SqlDumpParserTest {

    static final String DUMP = """
        /*
         Navicat Premium Data Transfer
        */
        SET NAMES utf8mb4;
        SET FOREIGN_KEY_CHECKS = 0;
        -- ----------------------------
        DROP TABLE IF EXISTS `tbl_basic_archive_person`;
        CREATE TABLE `tbl_basic_archive_person`  (
          `id` bigint(0) NOT NULL COMMENT '自增唯一编号',
          `chinese_name` text NULL COMMENT '中文名称; 含分号',
          `birthday` date NULL DEFAULT NULL COMMENT '出生日期（yyyy-MM-dd格式）',
          `passport` array<varchar NULL COMMENT '护照号码列表',
          `education_experience` variant NULL COMMENT '教育经历JSON数组',
          `is_disabled` boolean NULL DEFAULT NULL,
          UNIQUE INDEX `idx_person_cname`(`chinese_name`) USING INVERTED
        ) ENGINE = Doris CHARACTER SET = utf-8 COLLATE = utf-8 PARTITION BY UNPARTITIONED (NULL)
        PARTITIONS 1
        (PARTITION `tbl_basic_archive_person` MAX_ROWS = 0 MIN_ROWS = 0 (SUBPARTITION `NULL` MAX_ROWS = 0 MIN_ROWS = 0 ))
        ;
        INSERT INTO `tbl_basic_archive_person` VALUES (1, '测试甲', '2001-07-21', '[\\"P1001\\"]', '[{\\"school\\":\\"示例大学\\"}]', 0);
        INSERT INTO `tbl_basic_archive_person` VALUES (2, 'O\\'Neil', NULL, NULL, NULL, true);
        SET FOREIGN_KEY_CHECKS = 1;
        """;

    @Test
    void parsesPositionalInsertsUsingCreateTableOrder() {
        List<SqlDumpParser.Row> rows = parse(DUMP);
        assertEquals(2, rows.size());
        SqlDumpParser.Row first = rows.get(0);
        assertEquals("1", first.values().get("id"));
        assertEquals("测试甲", first.values().get("chinese_name"));
        assertEquals("[\"P1001\"]", first.values().get("passport"));
        assertEquals("[{\"school\":\"示例大学\"}]", first.values().get("education_experience"));
        assertEquals("0", first.values().get("is_disabled"));
        assertEquals(1, first.index());
        assertEquals(20, first.line());
        SqlDumpParser.Row second = rows.get(1);
        assertEquals("O'Neil", second.values().get("chinese_name"));
        assertNull(second.values().get("birthday"));
        assertEquals("true", second.values().get("is_disabled"));
    }

    @Test
    void parsesNamedColumnsAndMultipleTuples() {
        List<SqlDumpParser.Row> rows = parse(
            "INSERT INTO tbl_basic_archive_person (chinese_name, birthday) VALUES ('甲', '1990-01-01'), ('乙''丙', NULL);");
        assertEquals(2, rows.size());
        assertEquals("乙'丙", rows.get(1).values().get("chinese_name"));
    }

    @Test
    void brokenRowFailsAloneAndLaterRowsContinue() {
        List<SqlDumpParser.Row> rows = parse("""
            INSERT INTO t (chinese_name, birthday) VALUES ('甲', '1990-01-01');
            INSERT INTO t (chinese_name, birthday) VALUES ('坏行);
            INSERT INTO t (chinese_name, birthday) VALUES ('乙');
            INSERT INTO t (chinese_name, birthday) VALUES ('丙', NULL);
            """);
        assertEquals(4, rows.size());
        assertNull(rows.get(0).error());
        assertNotNull(rows.get(1).error());
        assertNotNull(rows.get(2).error());
        assertEquals("丙", rows.get(3).values().get("chinese_name"));
    }

    @Test
    void rejectsFilesWithoutPersonInserts() {
        assertThrows(IllegalArgumentException.class, () -> parse("hello world"));
        assertThrows(IllegalArgumentException.class, () -> parse("DROP TABLE x;"));
        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
            () -> parse("INSERT INTO t (foo) VALUES (1);"));
        assertTrue(missing.getMessage().contains("chinese_name"));
        assertThrows(IllegalArgumentException.class, () -> parse("INSERT INTO t VALUES (1, '甲');"));
    }

    static List<SqlDumpParser.Row> parse(String sql) {
        List<SqlDumpParser.Row> rows = new ArrayList<>();
        SqlDumpParser.parse(new StringReader(sql), rows::add);
        return rows;
    }
}
