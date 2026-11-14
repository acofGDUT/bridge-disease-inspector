package edu.whut.cs.bi.rag.export;

import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * 限时下载端点：/export/download/{fileId}?token=xxx。
 * McpAuthFilter 只拦截 /mcp，因此这里不依赖 OAuth，安全性由 URL 中的 HMAC token 保证。
 */
@Slf4j
@RestController
public class ExportDownloadController {

    private static final Pattern FILE_ID_PATTERN = Pattern.compile("[0-9a-f]{32}");
    private static final String XLSX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final ExportService exportService;

    public ExportDownloadController(ExportService exportService) {
        this.exportService = exportService;
    }

    @GetMapping("/export/download/{fileId}")
    public void download(@PathVariable("fileId") String fileId,
                         @RequestParam(value = "token", required = false) String token,
                         HttpServletResponse response) throws IOException {
        if (!FILE_ID_PATTERN.matcher(fileId).matches()) {
            log.info("导出下载被拒绝：fileId 格式非法");
            writeError(response, HttpServletResponse.SC_FORBIDDEN, "invalid_token");
            return;
        }

        ExportService.ExportMeta meta = exportService.readMeta(fileId);
        if (meta == null || !exportService.verify(fileId, token, meta)) {
            log.info("导出下载被拒绝：fileId={}，缺少或无效的下载凭证", fileId);
            writeError(response, HttpServletResponse.SC_FORBIDDEN, "invalid_token");
            return;
        }
        if (meta.expireEpochMillis() < System.currentTimeMillis()) {
            log.info("导出下载被拒绝：fileId={}，链接已过期", fileId);
            writeError(response, HttpServletResponse.SC_GONE, "expired");
            return;
        }

        Path file = exportService.xlsxPath(fileId);
        if (!Files.isRegularFile(file)) {
            log.info("导出下载被拒绝：fileId={}，文件不存在", fileId);
            writeError(response, HttpServletResponse.SC_FORBIDDEN, "invalid_token");
            return;
        }

        String encodedName = URLEncoder.encode(meta.fileName() == null ? fileId + ".xlsx" : meta.fileName(),
                StandardCharsets.UTF_8.name()).replace("+", "%20");
        response.setContentType(XLSX_CONTENT_TYPE);
        response.setHeader("Content-Disposition", "attachment; filename*=UTF-8''" + encodedName);
        response.setHeader("Cache-Control", "no-store");
        response.setContentLengthLong(Files.size(file));
        try (InputStream in = Files.newInputStream(file)) {
            in.transferTo(response.getOutputStream());
            response.getOutputStream().flush();
        }
        log.info("导出下载完成：fileId={}，{} 字节", fileId, Files.size(file));
    }

    private void writeError(HttpServletResponse response, int status, String error) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"error\":\"" + error + "\"}");
    }
}