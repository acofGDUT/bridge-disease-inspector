package edu.whut.cs.bi.rag.export;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.whut.cs.bi.rag.mcp.McpOAuthProperties;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * 病害 Excel 导出文件的落盘、下载凭证签名与过期清理。
 */
@Slf4j
@Service
public class ExportService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    static final String DEFAULT_SIGNING_SECRET = "dev-export-signing-secret-change-me";

    private final ExportProperties properties;
    private final McpOAuthProperties mcpProperties;
    private final ObjectMapper objectMapper;
    private final Path exportDir;
    private final byte[] secret;

    public ExportService(ExportProperties properties, McpOAuthProperties mcpProperties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.mcpProperties = mcpProperties;
        this.objectMapper = objectMapper;
        this.exportDir = Path.of(properties.getExportDir());
        this.secret = properties.getExportSigningSecret().getBytes(StandardCharsets.UTF_8);
    }

    @PostConstruct
    public void init() throws IOException {
        Files.createDirectories(exportDir);
        log.info("MCP 病害导出目录：{}，有效期 {} 小时", exportDir, ttlHours());
        if (DEFAULT_SIGNING_SECRET.equals(properties.getExportSigningSecret())) {
            log.warn("导出下载签名仍是开发默认密钥，正式部署请设置环境变量 BI_EXPORT_SIGNING_SECRET");
        }
        Path temporaryDir = Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize();
        if (exportDir.toAbsolutePath().normalize().startsWith(temporaryDir)) {
            log.warn("导出目录位于系统临时目录，重启后未过期文件可能丢失。正式部署请设置 BI_MCP_EXPORT_DIR=/var/lib/bi-mcp-exports");
        }
    }

    public String newFileId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    public Path xlsxPath(String fileId) {
        return exportDir.resolve(fileId + ".xlsx");
    }

    public Path metaPath(String fileId) {
        return exportDir.resolve(fileId + ".meta");
    }

    public long ttlHours() {
        return properties.getExportTtlHours() <= 0 ? 24 : properties.getExportTtlHours();
    }

    public String fallbackFileName(Long projectId) {
        String date = java.time.LocalDate.now(ZONE).format(DateTimeFormatter.BASIC_ISO_DATE);
        return "项目" + projectId + "-病害数据-" + date + ".xlsx";
    }

    /**
     * 生成下载凭证并写入元数据。返回可直接交给用户的限时下载地址。
     */
    public ExportTicket register(String fileId, String loginName, String fileName) throws IOException {
        ZonedDateTime expireAt = ZonedDateTime.now(ZONE).plusHours(ttlHours()).withNano(0);
        long expireEpochMillis = expireAt.toInstant().toEpochMilli();
        String token = sign(fileId, loginName, expireEpochMillis);
        ExportMeta meta = new ExportMeta(loginName, TIME_FORMAT.format(expireAt), expireEpochMillis, fileName);
        Files.writeString(metaPath(fileId), objectMapper.writeValueAsString(meta), StandardCharsets.UTF_8);
        String baseUrl = mcpProperties.getPublicBaseUrl();
        if (baseUrl != null && baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        String downloadUrl = baseUrl + "/export/download/" + fileId + "?token=" + token;
        return new ExportTicket(fileId, downloadUrl, TIME_FORMAT.format(expireAt), expireEpochMillis, ttlHours());
    }

    public ExportMeta readMeta(String fileId) {
        Path path = metaPath(fileId);
        if (!Files.isRegularFile(path)) {
            return null;
        }
        try {
            return objectMapper.readValue(Files.readString(path, StandardCharsets.UTF_8), ExportMeta.class);
        } catch (Exception e) {
            log.warn("读取导出元数据失败：fileId={}", fileId);
            return null;
        }
    }

    public String sign(String fileId, String loginName, long expireEpochMillis) {
        return java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(signBytes(fileId, loginName, expireEpochMillis));
    }

    public boolean verify(String fileId, String token, ExportMeta meta) {
        if (token == null || token.isBlank() || meta == null || meta.loginName() == null) {
            return false;
        }
        byte[] actual;
        try {
            actual = java.util.Base64.getUrlDecoder().decode(token);
        } catch (IllegalArgumentException e) {
            return false;
        }
        byte[] expected = signBytes(fileId, meta.loginName(), meta.expireEpochMillis());
        return MessageDigest.isEqual(expected, actual);
    }

    private byte[] signBytes(String fileId, String loginName, long expireEpochMillis) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret, HMAC_ALGORITHM));
            return mac.doFinal((fileId + "|" + loginName + "|" + expireEpochMillis).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("生成导出下载凭证失败", e);
        }
    }

    public void delete(String fileId) {
        deleteQuietly(metaPath(fileId));
        deleteQuietly(xlsxPath(fileId));
    }

    /**
     * 每小时清理已过期的 .xlsx 和 .meta；没有元数据的孤立文件按修改时间兜底清理。
     */
    @Scheduled(fixedDelay = 3600000)
    public void cleanupExpiredExports() {
        long now = System.currentTimeMillis();
        long ttlMillis = ttlHours() * 3600_000L;
        List<Path> entries;
        try (Stream<Path> stream = Files.list(exportDir)) {
            entries = new ArrayList<>(stream.toList());
        } catch (IOException e) {
            log.warn("列出导出目录失败：{}", exportDir, e);
            return;
        }

        Set<String> metaIds = new HashSet<>();
        for (Path path : entries) {
            String name = path.getFileName().toString();
            if (!name.endsWith(".meta")) {
                continue;
            }
            String fileId = name.substring(0, name.length() - ".meta".length());
            metaIds.add(fileId);
            ExportMeta meta = readMeta(fileId);
            if (meta == null || meta.expireEpochMillis() < now) {
                deleteQuietly(path);
                deleteQuietly(xlsxPath(fileId));
            }
        }

        for (Path path : entries) {
            String name = path.getFileName().toString();
            if (!name.endsWith(".xlsx")) {
                continue;
            }
            String fileId = name.substring(0, name.length() - ".xlsx".length());
            if (metaIds.contains(fileId)) {
                continue;
            }
            try {
                if (Files.getLastModifiedTime(path).toMillis() + ttlMillis < now) {
                    deleteQuietly(path);
                }
            } catch (IOException e) {
                log.warn("读取导出文件时间失败：fileId={}", fileId);
            }
        }
    }

    private void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn("删除导出文件失败：{}", path.getFileName(), e);
        }
    }

    /**
     * @param fileId             导出文件 id（UUID 去横线）
     * @param downloadUrl        交给用户的限时下载地址
     * @param expiresAt          Asia/Shanghai 的 ISO 时间，带 +08:00
     * @param expireEpochMillis  过期时间（毫秒）
     * @param expireHours        有效期小时数
     */
    public record ExportTicket(String fileId, String downloadUrl, String expiresAt, long expireEpochMillis,
                               long expireHours) {
    }

    /**
     * 单行 JSON 元数据：loginName、expireAt、expireEpochMillis、fileName。
     */
    public record ExportMeta(String loginName, String expireAt, long expireEpochMillis, String fileName) {
    }
}