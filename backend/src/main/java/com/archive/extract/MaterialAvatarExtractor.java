package com.archive.extract;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class MaterialAvatarExtractor {
    static final String IMAGE_IRI = "https://schema.org/image";
    private static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final int MAX_IMAGES = 20;

    private MaterialAvatarExtractor() {
    }

    record MaterialImage(String filename, String contentType, byte[] bytes) {
    }

    static List<MaterialImage> extract(byte[] content, String filename) {
        if (content == null || content.length == 0) {
            return List.of();
        }
        String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        List<MaterialImage> images = new ArrayList<>();
        if (name.endsWith(".docx") || looksLikeZip(content)) {
            images.addAll(extractZip(content, name.endsWith(".docx") || containsDocxMarker(content)));
        } else if (name.endsWith(".mhtml") || name.endsWith(".mht") || looksLikeMhtml(content)) {
            images.addAll(extractMhtml(content));
        } else if (name.endsWith(".html") || name.endsWith(".htm") || looksLikeHtml(content)) {
            images.addAll(extractDataUris(new String(content, StandardCharsets.UTF_8), "html-image"));
        }
        MaterialImage standalone = imageFromBytes(filename, contentTypeForName(name), content);
        if (standalone != null && images.isEmpty() && isImageFilename(name)) {
            images.add(standalone);
        }
        return List.copyOf(images);
    }

    static List<MaterialImage> fromRecord(Map<String, Object> record) {
        if (record == null || record.isEmpty()) {
            return List.of();
        }
        List<MaterialImage> images = new ArrayList<>();
        for (Map.Entry<String, Object> entry : record.entrySet()) {
            MaterialImage image = fromValue(entry.getKey(), entry.getValue());
            if (image != null) {
                images.add(image);
            }
        }
        return List.copyOf(images);
    }

    static MaterialImage fromValue(String hint, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof List<?> list) {
            for (Object item : list) {
                MaterialImage image = fromValue(hint, item);
                if (image != null) {
                    return image;
                }
            }
            return null;
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return null;
        }
        MaterialImage dataUri = fromDataUri(hint, text);
        if (dataUri != null) {
            return dataUri;
        }
        if (looksLikeBase64Image(text)) {
            try {
                byte[] decoded = Base64.getDecoder().decode(text.replaceAll("\\s+", ""));
                return imageFromBytes(hint, null, decoded);
            } catch (IllegalArgumentException ex) {
                return null;
            }
        }
        return null;
    }

    static boolean looksLikeEmbeddedImage(Object value) {
        return fromValue("image", value) != null;
    }

    static boolean isAvatarProperty(String iri) {
        if (iri == null || iri.isBlank()) {
            return false;
        }
        String normalized = iri.trim().toLowerCase(Locale.ROOT);
        return IMAGE_IRI.equals(normalized)
            || normalized.endsWith("/image")
            || normalized.endsWith("#image")
            || normalized.endsWith("/photo")
            || normalized.endsWith("#photo")
            || normalized.endsWith("/avatar")
            || normalized.endsWith("#avatar")
            || "image".equals(normalized)
            || "photo".equals(normalized)
            || "avatar".equals(normalized)
            || "头像".equals(iri.trim())
            || "照片".equals(iri.trim());
    }

    static MaterialImage largest(List<MaterialImage> images) {
        if (images == null || images.isEmpty()) {
            return null;
        }
        MaterialImage best = images.get(0);
        for (MaterialImage image : images) {
            if (image.bytes().length > best.bytes().length) {
                best = image;
            }
        }
        return best;
    }

    static MaterialImage findByHint(List<MaterialImage> images, Object value) {
        if (images == null || images.isEmpty() || value == null) {
            return null;
        }
        String hint = String.valueOf(value).trim();
        if (hint.isEmpty()) {
            return null;
        }
        String lower = hint.toLowerCase(Locale.ROOT);
        int slash = Math.max(lower.lastIndexOf('/'), lower.lastIndexOf('\\'));
        String leaf = slash >= 0 ? lower.substring(slash + 1) : lower;
        for (MaterialImage image : images) {
            String name = image.filename() == null ? "" : image.filename().toLowerCase(Locale.ROOT);
            if (name.equals(lower) || name.endsWith("/" + leaf) || name.equals(leaf)) {
                return image;
            }
        }
        return null;
    }

    private static List<MaterialImage> extractZip(byte[] content, boolean docx) {
        List<MaterialImage> images = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null && images.size() < MAX_IMAGES) {
                if (entry.isDirectory()) {
                    continue;
                }
                String entryName = entry.getName() == null ? "" : entry.getName().replace('\\', '/');
                String lower = entryName.toLowerCase(Locale.ROOT);
                if (lower.contains("thumbnail")) {
                    continue;
                }
                boolean media = lower.startsWith("word/media/") || lower.contains("/word/media/");
                if (docx && !media) {
                    continue;
                }
                if (!docx && !isImageFilename(lower)) {
                    continue;
                }
                byte[] bytes = readLimited(zip, MAX_BYTES + 1);
                MaterialImage image = imageFromBytes(entryName, contentTypeForName(lower), bytes);
                if (image != null) {
                    images.add(image);
                }
            }
        } catch (Exception ignored) {
            return List.of();
        }
        return images;
    }

    private static List<MaterialImage> extractMhtml(byte[] content) {
        String raw = new String(content, StandardCharsets.ISO_8859_1);
        String boundary = boundaryOf(raw);
        List<MaterialImage> images = new ArrayList<>();
        if (boundary == null) {
            images.addAll(extractDataUris(new String(content, StandardCharsets.UTF_8), "mhtml-image"));
            return images;
        }
        String[] parts = raw.split("--" + java.util.regex.Pattern.quote(boundary));
        int index = 0;
        for (String part : parts) {
            if (images.size() >= MAX_IMAGES) {
                break;
            }
            int split = indexOfHeaderBody(part);
            if (split < 0) {
                continue;
            }
            String headers = part.substring(0, split);
            String body = part.substring(split).replaceFirst("^\\r?\\n\\r?\\n", "");
            String contentType = headerValue(headers, "content-type");
            String encoding = headerValue(headers, "content-transfer-encoding");
            String location = headerValue(headers, "content-location");
            if (contentType != null && contentType.toLowerCase(Locale.ROOT).startsWith("text/html")) {
                String html = decodeText(body, encoding);
                images.addAll(extractDataUris(html, "mhtml-html"));
                continue;
            }
            if (contentType == null || !contentType.toLowerCase(Locale.ROOT).startsWith("image/")) {
                continue;
            }
            byte[] decoded = decodeBody(body, encoding);
            String filename = location == null || location.isBlank() ? "mhtml-image-" + (++index) : location;
            MaterialImage image = imageFromBytes(filename, contentType.split(";")[0].trim(), decoded);
            if (image != null) {
                images.add(image);
            }
        }
        return images;
    }

    private static List<MaterialImage> extractDataUris(String text, String prefix) {
        List<MaterialImage> images = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return images;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern
            .compile("data:(image/(?:png|jpeg|jpg|gif|webp));base64,([A-Za-z0-9+/=\\s]+)", java.util.regex.Pattern.CASE_INSENSITIVE)
            .matcher(text);
        int index = 0;
        while (matcher.find() && images.size() < MAX_IMAGES) {
            MaterialImage image = fromDataUri(prefix + "-" + (++index), matcher.group());
            if (image != null) {
                images.add(image);
            }
        }
        return images;
    }

    private static MaterialImage fromDataUri(String hint, String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("data:image/")) {
            return null;
        }
        int comma = text.indexOf(',');
        if (comma < 0) {
            return null;
        }
        String meta = text.substring(5, comma);
        String payload = text.substring(comma + 1).replaceAll("\\s+", "");
        String contentType = meta.split(";")[0].trim().toLowerCase(Locale.ROOT);
        if ("image/jpg".equals(contentType)) {
            contentType = "image/jpeg";
        }
        if (!meta.toLowerCase(Locale.ROOT).contains("base64")) {
            return null;
        }
        try {
            return imageFromBytes(hint, contentType, Base64.getDecoder().decode(payload));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static MaterialImage imageFromBytes(String filename, String contentType, byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) {
            return null;
        }
        String detected = detectContentType(bytes);
        if (detected == null) {
            return null;
        }
        String type = contentType == null || contentType.isBlank() ? detected : contentType.trim().toLowerCase(Locale.ROOT);
        if ("image/jpg".equals(type)) {
            type = "image/jpeg";
        }
        if (!detected.equals(type) && !isAllowedType(type)) {
            type = detected;
        }
        if (!isAllowedType(type)) {
            return null;
        }
        String name = filename == null || filename.isBlank() ? "avatar" + extensionFor(type) : filename;
        return new MaterialImage(name, type, bytes);
    }

    private static String detectContentType(byte[] bytes) {
        if (bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89
                && bytes[1] == 0x50
                && bytes[2] == 0x4E
                && bytes[3] == 0x47) {
            return "image/png";
        }
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xFF
                && (bytes[1] & 0xFF) == 0xD8
                && (bytes[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (bytes.length >= 6
                && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F'
                && bytes[3] == '8') {
            return "image/gif";
        }
        if (bytes.length >= 12
                && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') {
            return "image/webp";
        }
        return null;
    }

    private static boolean looksLikeZip(byte[] content) {
        return content.length >= 4
            && content[0] == 'P'
            && content[1] == 'K'
            && (content[2] == 3 || content[2] == 5 || content[2] == 7)
            && (content[3] == 4 || content[3] == 6 || content[3] == 8);
    }

    private static boolean containsDocxMarker(byte[] content) {
        String probe = new String(content, 0, Math.min(content.length, 4096), StandardCharsets.ISO_8859_1);
        return probe.contains("word/") || probe.contains("[Content_Types].xml");
    }

    private static boolean looksLikeMhtml(byte[] content) {
        String probe = new String(content, 0, Math.min(content.length, 512), StandardCharsets.ISO_8859_1)
            .toLowerCase(Locale.ROOT);
        return probe.contains("multipart/related") || probe.contains("mime-version:");
    }

    private static boolean looksLikeHtml(byte[] content) {
        String probe = new String(content, 0, Math.min(content.length, 256), StandardCharsets.ISO_8859_1)
            .toLowerCase(Locale.ROOT);
        return probe.contains("<html") || probe.contains("<!doctype html");
    }

    private static boolean isImageFilename(String name) {
        return name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg")
            || name.endsWith(".gif") || name.endsWith(".webp");
    }

    private static boolean isAllowedType(String type) {
        return "image/jpeg".equals(type) || "image/png".equals(type)
            || "image/webp".equals(type) || "image/gif".equals(type);
    }

    private static String contentTypeForName(String name) {
        if (name.endsWith(".jpg") || name.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (name.endsWith(".png")) {
            return "image/png";
        }
        if (name.endsWith(".gif")) {
            return "image/gif";
        }
        if (name.endsWith(".webp")) {
            return "image/webp";
        }
        return null;
    }

    private static String extensionFor(String type) {
        return switch (type) {
            case "image/jpeg" -> ".jpg";
            case "image/gif" -> ".gif";
            case "image/webp" -> ".webp";
            default -> ".png";
        };
    }

    private static boolean looksLikeBase64Image(String text) {
        if (text.length() < 32 || text.contains("://") || text.startsWith("/api/")) {
            return false;
        }
        return text.matches("[A-Za-z0-9+/=\\s]+");
    }

    private static byte[] readLimited(ZipInputStream zip, int limit) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        int total = 0;
        while ((read = zip.read(buffer)) >= 0) {
            total += read;
            if (total > limit) {
                return new byte[0];
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static String boundaryOf(String raw) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern
            .compile("boundary\\s*=\\s*\"?([^\";\\r\\n]+)\"?", java.util.regex.Pattern.CASE_INSENSITIVE)
            .matcher(raw);
        return matcher.find() ? matcher.group(1).trim() : null;
    }

    private static int indexOfHeaderBody(String part) {
        int crlf = part.indexOf("\r\n\r\n");
        int lf = part.indexOf("\n\n");
        if (crlf < 0) {
            return lf;
        }
        if (lf < 0) {
            return crlf;
        }
        return Math.min(crlf, lf);
    }

    private static String headerValue(String headers, String name) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern
            .compile("(?im)^" + java.util.regex.Pattern.quote(name) + "\\s*:\\s*(.+)$")
            .matcher(headers);
        if (!matcher.find()) {
            return null;
        }
        return matcher.group(1).trim();
    }

    private static byte[] decodeBody(String body, String encoding) {
        String normalized = encoding == null ? "" : encoding.trim().toLowerCase(Locale.ROOT);
        if ("base64".equals(normalized)) {
            try {
                return Base64.getMimeDecoder().decode(body);
            } catch (IllegalArgumentException ex) {
                return new byte[0];
            }
        }
        if ("quoted-printable".equals(normalized)) {
            return decodeQuotedPrintable(body.getBytes(StandardCharsets.ISO_8859_1));
        }
        return body.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static String decodeText(String body, String encoding) {
        return new String(decodeBody(body, encoding), StandardCharsets.UTF_8);
    }

    private static byte[] decodeQuotedPrintable(byte[] input) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < input.length; i++) {
            int value = input[i] & 0xFF;
            if (value == '=' && i + 1 < input.length) {
                int next = input[i + 1] & 0xFF;
                if (next == '\n') {
                    i++;
                    continue;
                }
                if (next == '\r' && i + 2 < input.length && (input[i + 2] & 0xFF) == '\n') {
                    i += 2;
                    continue;
                }
                if (i + 2 < input.length) {
                    int high = Character.digit(input[i + 1], 16);
                    int low = Character.digit(input[i + 2], 16);
                    if (high >= 0 && low >= 0) {
                        out.write((high << 4) + low);
                        i += 2;
                        continue;
                    }
                }
            }
            out.write(value);
        }
        return out.toByteArray();
    }
}
