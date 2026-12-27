package com.archive.extract;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MaterialAvatarExtractorTest {
    private static final byte[] PNG = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");

    @Test
    void extractsDocxMediaImageAndIgnoresThumbnail() throws Exception {
        byte[] docx = docx(true);
        List<MaterialAvatarExtractor.MaterialImage> images = MaterialAvatarExtractor.extract(docx, "resume.docx");
        assertEquals(1, images.size());
        assertEquals("image/png", images.get(0).contentType());
        assertArrayEquals(PNG, images.get(0).bytes());
    }

    @Test
    void docxWithoutMediaHasNoAvatar() throws Exception {
        byte[] docx = docx(false);
        assertTrue(MaterialAvatarExtractor.extract(docx, "resume.docx").isEmpty());
    }

    @Test
    void extractsMhtmlImagePart() {
        String body = Base64.getEncoder().encodeToString(PNG);
        String mhtml = """
            MIME-Version: 1.0
            Content-Type: multipart/related; boundary="b1"

            --b1
            Content-Type: text/html
            Content-Transfer-Encoding: 7bit

            <html><body>赵六</body></html>
            --b1
            Content-Type: image/png
            Content-Transfer-Encoding: base64
            Content-Location: portrait.png

            %s
            --b1--
            """.formatted(body);
        List<MaterialAvatarExtractor.MaterialImage> images =
            MaterialAvatarExtractor.extract(mhtml.getBytes(StandardCharsets.UTF_8), "page.mhtml");
        assertEquals(1, images.size());
        assertArrayEquals(PNG, images.get(0).bytes());
    }

    @Test
    void structuredRecordReadsDataUri() {
        String dataUri = "data:image/png;base64," + Base64.getEncoder().encodeToString(PNG);
        List<MaterialAvatarExtractor.MaterialImage> images = MaterialAvatarExtractor.fromRecord(
            Map.of("https://schema.org/image", dataUri, "text", "赵六"));
        assertEquals(1, images.size());
        assertArrayEquals(PNG, images.get(0).bytes());
    }

    @Test
    void plainTextHasNoAvatar() {
        assertTrue(MaterialAvatarExtractor.extract("赵六 zhao@example.com".getBytes(StandardCharsets.UTF_8), "resume.txt")
            .isEmpty());
    }

    static byte[] docx(boolean withMedia) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zip.write("<Types></Types>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write("<w:document><w:t>赵六</w:t></w:document>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("docProps/thumbnail.jpeg"));
            zip.write(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00});
            zip.closeEntry();
            if (withMedia) {
                zip.putNextEntry(new ZipEntry("word/media/image1.png"));
                zip.write(PNG);
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
