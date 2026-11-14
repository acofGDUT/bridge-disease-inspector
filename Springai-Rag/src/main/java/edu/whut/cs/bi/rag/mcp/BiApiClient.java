package edu.whut.cs.bi.rag.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 以当前 MCP 用户的身份调用 BuildingInspector 的 /toolCallingApi。
 */
@Slf4j
@Component
public class BiApiClient {

    private static final int MAX_ERROR_BODY_BYTES = 32 * 1024;
    private static final int MAX_ERROR_DETAIL_CHARS = 300;
    private static final Pattern FILENAME_STAR =
            Pattern.compile("filename\\*\\s*=\\s*(?:UTF-8|utf-8)''([^;]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern FILENAME_QUOTED =
            Pattern.compile("filename\\s*=\\s*\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final HttpClient binaryHttpClient;

    public BiApiClient(RestTemplate restTemplate, ObjectMapper objectMapper, @Value("${bi-location}") String baseUrl) {
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
        this.baseUrl = baseUrl;
        this.binaryHttpClient = HttpClient.newBuilder()
                // 不跟随 302，避免把登录页跳转当成一次成功的下载
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    /**
     * 返回 AjaxResult 中的 data 字段；后台返回失败时抛出带原因的异常，交给 MCP 作为工具错误返回。
     */
    public JsonNode getData(String path, Object... uriVariables) {
        String token = token();
        log.info("MCP 调用 BI：user={}, path={}", McpTokenContext.get().loginName(), path);
        return getDataAs(token, path, uriVariables);
    }

    public JsonNode getDataAs(String token, String path, Object... uriVariables) {
        URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + "/toolCallingApi" + path)
                .encode()
                .buildAndExpand(uriVariables)
                .toUri();
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, token);
        String body;
        try {
            body = restTemplate.exchange(uri, HttpMethod.GET, new HttpEntity<>(headers), String.class).getBody();
        } catch (HttpStatusCodeException e) {
            if (e.getStatusCode() == HttpStatus.UNAUTHORIZED) {
                throw new IllegalStateException("BuildingInspector 拒绝了当前登录凭证，请在 AI 客户端中重新授权");
            }
            throw new IllegalStateException("调用 BuildingInspector 失败：" + e.getStatusCode());
        }
        return parseData(body);
    }

    /**
     * 以当前用户身份向 BuildingInspector 发起写操作。失败时抛出带中文原因的异常。
     */
    public JsonNode postData(String path, Object body) {
        String token = token();
        log.info("MCP 调用 BI：user={}, path={} (POST)", McpTokenContext.get().loginName(), path);
        URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + "/toolCallingApi" + path)
                .encode()
                .build()
                .toUri();
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        String response;
        try {
            response = restTemplate.exchange(uri, HttpMethod.POST, new HttpEntity<>(body, headers), String.class).getBody();
        } catch (HttpStatusCodeException e) {
            if (e.getStatusCode() == HttpStatus.UNAUTHORIZED) {
                throw new IllegalStateException("BuildingInspector 拒绝了当前登录凭证，请在 AI 客户端中重新授权");
            }
            if (e.getStatusCode() == HttpStatus.FORBIDDEN) {
                throw new IllegalStateException("BuildingInspector 拒绝了这个操作，当前用户没有对应权限");
            }
            throw new IllegalStateException("调用 BuildingInspector 失败：" + e.getStatusCode());
        }
        return parseData(response);
    }

    /**
     * 以当前用户身份 POST 一个返回二进制文件的 /toolCallingApi 接口，并把 xlsx 流式写入 target。
     * 只有 HTTP 200 且响应体以 xlsx（zip）魔数开头才视为成功；否则抛出携带 BI msg 的
     * {@link BiExportException}，无法解析 msg 时异常描述里会带状态码和截断后的响应。
     * HTTP 401 与现有 JSON 调用保持一致，抛 {@link IllegalStateException}。
     */
    public BinaryDownload downloadBinary(String path, Path target, Object... uriVariables) {
        String token = token();
        log.info("MCP 调用 BI：user={}, path={} (POST binary)", McpTokenContext.get().loginName(), path);
        URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + "/toolCallingApi" + path)
                .encode()
                .buildAndExpand(uriVariables)
                .toUri();
        HttpRequest request = HttpRequest.newBuilder(uri)
                .header(HttpHeaders.AUTHORIZATION, token)
                .timeout(Duration.ofMinutes(5))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();

        HttpResponse<InputStream> response;
        try {
            response = binaryHttpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException e) {
            throw new IllegalStateException("调用 BuildingInspector 失败：" + readableMessage(e), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("调用 BuildingInspector 被中断", e);
        }

        int status = response.statusCode();
        String contentDisposition = response.headers().firstValue("Content-Disposition").orElse(null);
        try (InputStream body = response.body()) {
            if (status == HttpStatus.UNAUTHORIZED.value()) {
                throw new IllegalStateException("BuildingInspector 拒绝了当前登录凭证，请在 AI 客户端中重新授权");
            }

            byte[] head = body.readNBytes(4);
            boolean isXlsx = head.length == 4 && head[0] == 'P' && head[1] == 'K'
                    && head[2] == 0x03 && head[3] == 0x04;
            if (status != HttpStatus.OK.value() || !isXlsx) {
                String raw = readErrorBody(head, body);
                throw new BiExportException(extractMessage(raw),
                        "HTTP " + status + " " + truncate(normalize(raw)));
            }

            Files.createDirectories(target.getParent());
            try (OutputStream out = Files.newOutputStream(target)) {
                out.write(head);
                body.transferTo(out);
            }
            return new BinaryDownload(parseFileName(contentDisposition), Files.size(target));
        } catch (IOException e) {
            throw new IllegalStateException("读取 BuildingInspector 导出文件失败：" + readableMessage(e), e);
        }
    }

    private JsonNode parseData(String body) {
        try {
            JsonNode result = objectMapper.readTree(body);
            if (result.path("code").asInt(-1) != 0) {
                throw new IllegalStateException(result.path("msg").asText("BuildingInspector 返回失败"));
            }
            return result.path("data");
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("BuildingInspector 返回的不是 JSON");
        }
    }

    private static String readErrorBody(byte[] head, InputStream body) throws IOException {
        byte[] rest = body.readNBytes(MAX_ERROR_BODY_BYTES);
        byte[] all = new byte[head.length + rest.length];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(rest, 0, all, head.length, rest.length);
        return new String(all, StandardCharsets.UTF_8);
    }

    private String extractMessage(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(raw);
            String message = node.path("msg").asText(null);
            return message == null || message.isBlank() ? null : message;
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return null;
        }
    }

    private static String parseFileName(String contentDisposition) {
        if (contentDisposition == null || contentDisposition.isBlank()) {
            return null;
        }
        Matcher star = FILENAME_STAR.matcher(contentDisposition);
        if (star.find()) {
            return decodeUrl(star.group(1).trim());
        }
        Matcher quoted = FILENAME_QUOTED.matcher(contentDisposition);
        if (quoted.find()) {
            return decodeUrl(quoted.group(1).trim());
        }
        return null;
    }

    private static String decodeUrl(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return value;
        }
    }

    private static String normalize(String value) {
        return value == null ? "" : value.replaceAll("\\s+", " ").trim();
    }

    private static String truncate(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= MAX_ERROR_DETAIL_CHARS
                ? value : value.substring(0, MAX_ERROR_DETAIL_CHARS) + "...";
    }

    private static String readableMessage(Exception e) {
        return e.getMessage() == null || e.getMessage().isBlank() ? "未知错误" : e.getMessage();
    }

    private String token() {
        McpTokenContext.McpIdentity identity = McpTokenContext.get();
        if (identity == null) {
            throw new IllegalStateException("当前 MCP 请求未通过授权");
        }
        return identity.biToken();
    }

    /**
     * @param fileName 响应 Content-Disposition 中的文件名；没有时为 null
     * @param size     实际落盘字节数
     */
    public record BinaryDownload(String fileName, long size) {
    }

    /**
     * BI 返回非 xlsx 业务失败。biMessage 为响应 JSON 的 msg，可能为 null。
     */
    public static class BiExportException extends RuntimeException {

        private final String biMessage;
        private final String detail;

        public BiExportException(String biMessage, String detail) {
            super(biMessage == null ? detail : biMessage);
            this.biMessage = biMessage;
            this.detail = detail;
        }

        public String getBiMessage() {
            return biMessage;
        }

        public String getDetail() {
            return detail;
        }
    }
}