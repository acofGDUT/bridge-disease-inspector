package edu.whut.cs.bi.rag.export;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.whut.cs.bi.rag.mcp.McpOAuthProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExportDownloadControllerTest {

    @TempDir
    Path dir;

    private ExportService exportService;
    private ExportDownloadController controller;

    @BeforeEach
    void setUp() throws Exception {
        ExportProperties properties = new ExportProperties();
        properties.setExportDir(dir.toString());
        properties.setExportTtlHours(24);
        properties.setExportSigningSecret("test-export-secret");
        McpOAuthProperties mcpProperties = new McpOAuthProperties();
        mcpProperties.setPublicBaseUrl("http://127.0.0.1:8081");
        exportService = new ExportService(properties, mcpProperties, new ObjectMapper());
        exportService.init();
        controller = new ExportDownloadController(exportService);
    }

    @Test
    void downloadsXlsxWhenTokenMatches() throws Exception {
        String fileId = exportService.newFileId();
        byte[] payload = new byte[] {'P', 'K', 3, 4, 1, 2, 3};
        Files.write(exportService.xlsxPath(fileId), payload);
        ExportService.ExportTicket ticket = exportService.register(fileId, "alice", "大湾1桥-病害数据.xlsx");
        String token = tokenOf(ticket.downloadUrl());

        MockHttpServletResponse response = new MockHttpServletResponse();
        controller.download(fileId, token, response);

        assertEquals(200, response.getStatus());
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", response.getContentType());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        assertTrue(response.getHeader("Content-Disposition").contains("filename*=UTF-8''"));
        assertTrue(response.getHeader("Content-Disposition").contains("%E5%A4%A7%E6%B9%BE1%E6%A1%A5"));
        assertArrayEquals(payload, response.getContentAsByteArray());
    }

    @Test
    void rejectsTamperedToken() throws Exception {
        String fileId = exportService.newFileId();
        Files.write(exportService.xlsxPath(fileId), new byte[] {'P', 'K', 3, 4});
        ExportService.ExportTicket ticket = exportService.register(fileId, "alice", "a.xlsx");
        String token = tokenOf(ticket.downloadUrl());
        char[] chars = token.toCharArray();
        chars[0] = chars[0] == 'A' ? 'B' : 'A';
        ExportService.ExportMeta meta = exportService.readMeta(fileId);
        assertFalse(exportService.verify(fileId, new String(chars), meta));

        MockHttpServletResponse response = new MockHttpServletResponse();
        controller.download(fileId, new String(chars), response);

        assertEquals(403, response.getStatus());
        assertEquals("{\"error\":\"invalid_token\"}", response.getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void returnsGoneWhenLinkExpired() throws Exception {
        String fileId = exportService.newFileId();
        Files.write(exportService.xlsxPath(fileId), new byte[] {'P', 'K', 3, 4});
        long expiredAt = System.currentTimeMillis() - 60_000;
        String token = exportService.sign(fileId, "alice", expiredAt);
        Files.writeString(exportService.metaPath(fileId),
                new ObjectMapper().writeValueAsString(
                        new ExportService.ExportMeta("alice", "2020-01-01T00:00:00+08:00", expiredAt, "a.xlsx")));

        MockHttpServletResponse response = new MockHttpServletResponse();
        controller.download(fileId, token, response);

        assertEquals(410, response.getStatus());
        assertEquals("{\"error\":\"expired\"}", response.getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void rejectsValidTokenWhenFileIsMissing() throws Exception {
        String fileId = exportService.newFileId();
        ExportService.ExportTicket ticket = exportService.register(fileId, "alice", "a.xlsx");

        MockHttpServletResponse response = new MockHttpServletResponse();
        controller.download(fileId, tokenOf(ticket.downloadUrl()), response);

        assertEquals(403, response.getStatus());
        assertEquals("{\"error\":\"invalid_token\"}", response.getContentAsString(StandardCharsets.UTF_8));
    }

    private static String tokenOf(String downloadUrl) {
        int index = downloadUrl.indexOf("token=");
        return downloadUrl.substring(index + "token=".length());
    }
}
