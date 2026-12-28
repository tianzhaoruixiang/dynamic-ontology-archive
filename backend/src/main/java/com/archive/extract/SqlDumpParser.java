package com.archive.extract;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 只读取 SQL 转储文本，逐条产出人物 INSERT 行。任何语句都不会被执行。
 */
public final class SqlDumpParser {
    static final List<String> NAME_COLUMNS = List.of("chinese_name", "full_name", "english_name");
    private static final Set<String> TABLE_CONSTRAINTS = Set.of(
        "PRIMARY", "UNIQUE", "KEY", "INDEX", "CONSTRAINT", "FOREIGN", "CHECK", "FULLTEXT", "SPATIAL");

    public record Row(int index, int line, Map<String, String> values, String error) {
    }

    private final Scanner in;
    private final Consumer<Row> sink;
    private final Map<String, List<String>> tableColumns = new HashMap<>();
    private int rows;
    private String rejected;

    private SqlDumpParser(Reader reader, Consumer<Row> sink) {
        this.in = new Scanner(reader);
        this.sink = sink;
    }

    /** @return 产出的行数，含失败行 */
    public static int parse(Reader reader, Consumer<Row> sink) {
        SqlDumpParser parser = new SqlDumpParser(reader, sink);
        parser.run();
        if (parser.rows == 0) {
            throw new IllegalArgumentException(parser.rejected != null
                ? parser.rejected
                : "未找到可识别的人物 INSERT 语句，请上传人物档案 SQL 转储文件");
        }
        return parser.rows;
    }

    private void run() {
        if (in.peek() == '\uFEFF') {
            in.next();
        }
        while (true) {
            in.skipBlank();
            if (in.eof()) {
                return;
            }
            if (in.peek() == ';') {
                in.next();
                continue;
            }
            int line = in.line();
            String keyword = in.word().toUpperCase(Locale.ROOT);
            switch (keyword) {
                case "INSERT", "REPLACE" -> insert(line);
                case "CREATE" -> createTable();
                default -> skipStatement();
            }
        }
    }

    private void createTable() {
        in.skipBlank();
        String next = in.word().toUpperCase(Locale.ROOT);
        if (!"TABLE".equals(next)) {
            skipStatement();
            return;
        }
        in.skipBlank();
        String table = identifier();
        if ("if".equals(table)) {
            in.skipBlank();
            in.word();
            in.skipBlank();
            in.word();
            in.skipBlank();
            table = identifier();
        }
        in.skipBlank();
        if (in.peek() != '(') {
            skipStatement();
            return;
        }
        in.next();
        List<String> columns = new ArrayList<>();
        while (!in.eof()) {
            in.skipBlank();
            if (in.peek() == ')') {
                in.next();
                break;
            }
            boolean quoted = in.peek() == '`' || in.peek() == '"';
            String column = identifier();
            if (quoted || (!column.isEmpty() && !TABLE_CONSTRAINTS.contains(column.toUpperCase(Locale.ROOT)))) {
                columns.add(column);
            }
            skipDefinition();
            if (in.peek() == ',') {
                in.next();
            }
        }
        tableColumns.put(table, columns);
        skipStatement();
    }

    private void skipDefinition() {
        int depth = 0;
        while (!in.eof()) {
            int c = in.peek();
            if (c == '\'' || c == '"' || c == '`') {
                quoted(false);
                continue;
            }
            if (c == '-' && in.peek(1) == '-') {
                in.skipBlank();
                continue;
            }
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                if (depth == 0) {
                    return;
                }
                depth--;
            } else if (c == ',' && depth == 0) {
                return;
            }
            in.next();
        }
    }

    private void insert(int line) {
        in.skipBlank();
        String word = in.word().toUpperCase(Locale.ROOT);
        while (!word.isEmpty() && !"INTO".equals(word)) {
            in.skipBlank();
            word = in.word().toUpperCase(Locale.ROOT);
        }
        if (!"INTO".equals(word)) {
            skipStatement();
            return;
        }
        in.skipBlank();
        String table = identifier();
        in.skipBlank();
        List<String> columns = tableColumns.get(table);
        if (in.peek() == '(') {
            in.next();
            columns = new ArrayList<>();
            while (!in.eof()) {
                in.skipBlank();
                if (in.peek() == ')') {
                    in.next();
                    break;
                }
                String column = identifier();
                if (column.isEmpty()) {
                    fail(line, "INSERT 列名无法解析");
                    recover();
                    return;
                }
                columns.add(column);
                in.skipBlank();
                if (in.peek() == ',') {
                    in.next();
                }
            }
        }
        if (columns == null || columns.isEmpty()) {
            rejected = "INSERT 未列出列名，且缺少 CREATE TABLE 列顺序";
            skipStatement();
            return;
        }
        if (NAME_COLUMNS.stream().noneMatch(columns::contains)) {
            rejected = "SQL 中缺少人物显示名列 chinese_name、full_name 或 english_name";
            skipStatement();
            return;
        }
        in.skipBlank();
        String values = in.word().toUpperCase(Locale.ROOT);
        if (!"VALUES".equals(values) && !"VALUE".equals(values)) {
            fail(line, "INSERT 缺少 VALUES");
            recover();
            return;
        }
        int tupleLine = line;
        while (true) {
            in.skipBlank();
            try {
                expect('(');
                List<String> tuple = tuple();
                if (tuple.size() != columns.size()) {
                    fail(tupleLine, "列数不匹配：应为 " + columns.size() + "，实际 " + tuple.size());
                } else {
                    Map<String, String> row = new LinkedHashMap<>();
                    for (int i = 0; i < columns.size(); i++) {
                        if (tuple.get(i) != null) {
                            row.put(columns.get(i), tuple.get(i));
                        }
                    }
                    sink.accept(new Row(++rows, tupleLine, row, null));
                }
            } catch (SyntaxError ex) {
                fail(tupleLine, ex.getMessage());
                recover();
                return;
            }
            in.skipBlank();
            if (in.peek() == ',') {
                in.next();
                in.skipBlank();
                tupleLine = in.line();
                continue;
            }
            if (in.peek() == ';') {
                in.next();
            } else if (!in.eof()) {
                skipStatement();
            }
            return;
        }
    }

    private List<String> tuple() {
        List<String> values = new ArrayList<>();
        while (true) {
            in.skipBlank();
            values.add(value());
            in.skipBlank();
            int c = in.next();
            if (c == ')') {
                return values;
            }
            if (c != ',') {
                throw new SyntaxError("INSERT 值格式错误");
            }
        }
    }

    private String value() {
        int c = in.peek();
        if (c == '\'' || c == '"') {
            return quoted(true);
        }
        if (c == '[' || c == '{') {
            return literalStructure();
        }
        StringBuilder text = new StringBuilder();
        while (!in.eof()) {
            c = in.peek();
            if (c == ',' || c == ')' || c == ';') {
                break;
            }
            if (c == '(' || c == '\'' || c == '"') {
                throw new SyntaxError("INSERT 值格式错误");
            }
            text.append((char) in.next());
        }
        String raw = text.toString().trim();
        if (raw.isEmpty()) {
            throw new SyntaxError("INSERT 值为空");
        }
        return "NULL".equalsIgnoreCase(raw) ? null : raw;
    }

    private String literalStructure() {
        StringBuilder text = new StringBuilder();
        int depth = 0;
        while (!in.eof()) {
            int c = in.peek();
            if (c == '"' || c == '\'') {
                text.append((char) in.next());
                while (!in.eof() && in.peek() != c) {
                    if (in.peek() == '\\') {
                        text.append((char) in.next());
                    }
                    text.append((char) in.next());
                }
                if (!in.eof()) {
                    text.append((char) in.next());
                }
                continue;
            }
            if (c == '[' || c == '{') {
                depth++;
            } else if (c == ']' || c == '}') {
                depth--;
            }
            text.append((char) in.next());
            if (depth == 0) {
                return text.toString();
            }
        }
        throw new SyntaxError("INSERT 数组或 JSON 未闭合");
    }

    private String quoted(boolean strict) {
        int quote = in.next();
        StringBuilder text = new StringBuilder();
        while (!in.eof()) {
            int c = in.next();
            if (c == quote) {
                if (in.peek() == quote) {
                    in.next();
                    text.append((char) quote);
                    continue;
                }
                return text.toString();
            }
            if (strict && c == '\n' && in.startsWithIgnoreCase("INSERT INTO ")) {
                throw new SyntaxError("字符串未闭合");
            }
            if (c == '\\' && quote != '`') {
                int escaped = in.next();
                switch (escaped) {
                    case 'n' -> text.append('\n');
                    case 'r' -> text.append('\r');
                    case 't' -> text.append('\t');
                    case '0' -> {
                    }
                    case 'b' -> text.append('\b');
                    case 'Z' -> text.append((char) 26);
                    case -1 -> {
                    }
                    default -> text.append((char) escaped);
                }
                continue;
            }
            if (c != 0) {
                text.append((char) c);
            }
        }
        if (strict) {
            throw new SyntaxError("字符串未闭合");
        }
        return text.toString();
    }

    private void expect(char expected) {
        if (in.peek() != expected) {
            throw new SyntaxError("INSERT 格式错误，缺少 " + expected);
        }
        in.next();
    }

    private void fail(int line, String message) {
        sink.accept(new Row(++rows, line, Map.of(), "第 " + line + " 行：" + message));
    }

    /** 损坏的语句跳到下一条以 INSERT 开头的行。 */
    private void recover() {
        if (in.startsWithIgnoreCase("INSERT INTO ")) {
            return;
        }
        while (!in.eof()) {
            int c = in.next();
            if (c == ';') {
                return;
            }
            if (c == '\n' && in.startsWithIgnoreCase("INSERT INTO ")) {
                return;
            }
        }
    }

    private void skipStatement() {
        while (!in.eof()) {
            int c = in.peek();
            if (c == ';') {
                in.next();
                return;
            }
            if (c == '\'' || c == '"' || c == '`') {
                quoted(false);
                continue;
            }
            if ((c == '-' && in.peek(1) == '-') || (c == '/' && in.peek(1) == '*') || c == '#') {
                in.skipBlank();
                continue;
            }
            in.next();
        }
    }

    private String identifier() {
        String name = identifierPart();
        while (in.peek() == '.') {
            in.next();
            name = identifierPart();
        }
        return name.toLowerCase(Locale.ROOT);
    }

    private String identifierPart() {
        if (in.peek() == '`' || in.peek() == '"') {
            return quoted(false);
        }
        return in.word();
    }

    private static final class SyntaxError extends RuntimeException {
        private SyntaxError(String message) {
            super(message, null, false, false);
        }
    }

    private static final class Scanner {
        private final Reader reader;
        private final char[] buffer = new char[64 * 1024];
        private int position;
        private int limit;
        private int line = 1;
        private boolean ended;

        private Scanner(Reader reader) {
            this.reader = reader;
        }

        private boolean fill(int needed) {
            if (limit - position >= needed) {
                return true;
            }
            if (position > 0) {
                System.arraycopy(buffer, position, buffer, 0, limit - position);
                limit -= position;
                position = 0;
            }
            try {
                while (limit < needed && !ended) {
                    int read = reader.read(buffer, limit, buffer.length - limit);
                    if (read < 0) {
                        ended = true;
                    } else {
                        limit += read;
                    }
                }
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
            return limit - position >= needed;
        }

        private int peek() {
            return peek(0);
        }

        private int peek(int offset) {
            return fill(offset + 1) ? buffer[position + offset] : -1;
        }

        private boolean eof() {
            return peek() < 0;
        }

        private int next() {
            int c = peek();
            if (c >= 0) {
                position++;
                if (c == '\n') {
                    line++;
                }
            }
            return c;
        }

        private int line() {
            return line;
        }

        private boolean startsWithIgnoreCase(String prefix) {
            if (!fill(prefix.length())) {
                return false;
            }
            for (int i = 0; i < prefix.length(); i++) {
                if (Character.toUpperCase(buffer[position + i]) != prefix.charAt(i)) {
                    return false;
                }
            }
            return true;
        }

        private String word() {
            StringBuilder text = new StringBuilder();
            while (true) {
                int c = peek();
                if (c < 0 || !(Character.isLetterOrDigit(c) || c == '_' || c == '$')) {
                    return text.toString();
                }
                text.append((char) next());
            }
        }

        private void skipBlank() {
            while (true) {
                int c = peek();
                if (c < 0) {
                    return;
                }
                if (Character.isWhitespace(c)) {
                    next();
                } else if (c == '#' || (c == '-' && peek(1) == '-')) {
                    while (!eof() && next() != '\n') {
                        // 行注释
                    }
                } else if (c == '/' && peek(1) == '*') {
                    next();
                    next();
                    while (!eof()) {
                        if (next() == '*' && peek() == '/') {
                            next();
                            break;
                        }
                    }
                } else {
                    return;
                }
            }
        }
    }
}
