package edu.whut.cs.bi.rag.export;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.io.File;

/**
 * 病害 Excel 导出配置（bi-mcp.*）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "bi-mcp")
public class ExportProperties {

    /**
     * 导出文件落盘目录。本地默认临时目录；正式环境请设置 BI_MCP_EXPORT_DIR=/var/lib/bi-mcp-exports，
     * 不要用临时目录，避免重启或 systemd PrivateTmp 删掉未过期文件。
     */
    private String exportDir = System.getProperty("java.io.tmpdir") + File.separator + "bi-mcp-exports";

    /** 下载链接有效期（小时），默认 24 小时。 */
    private long exportTtlHours = 24;

    /** 下载链接 HMAC 签名密钥；正式部署必须用 BI_EXPORT_SIGNING_SECRET 覆盖。 */
    private String exportSigningSecret = "dev-export-signing-secret-change-me";
}