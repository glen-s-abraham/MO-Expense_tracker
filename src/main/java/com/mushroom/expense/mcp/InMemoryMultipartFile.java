package com.mushroom.expense.mcp;

import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;

/**
 * Validated in-memory MultipartFile created from Base64-encoded MCP tool attachments
 * so existing domain services and FileStorageService can persist receipts identically to web uploads.
 */
public class InMemoryMultipartFile implements MultipartFile {

    public static final int MAX_FILE_SIZE_BYTES = 10 * 1024 * 1024; // 10 MB

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            ".jpg", ".jpeg", ".png", ".webp", ".gif", ".pdf"
    );

    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of(
            "image/jpeg", "image/jpg", "image/png", "image/webp", "image/gif", "application/pdf"
    );

    private final String originalFilename;
    private final String contentType;
    private final byte[] content;

    private InMemoryMultipartFile(String originalFilename, String contentType, byte[] content) {
        this.originalFilename = originalFilename;
        this.contentType = contentType;
        this.content = content;
    }

    public static InMemoryMultipartFile fromBase64(String fileName, String contentType, String base64Data) {
        if (fileName == null || fileName.isBlank()) {
            throw new McpToolException("Attachment fileName is required.");
        }
        String sanitizedName = fileName.trim();
        if (sanitizedName.contains("..") || sanitizedName.contains("/") || sanitizedName.contains("\\") || sanitizedName.contains("\0")) {
            throw new McpToolException("Invalid attachment fileName: path characters are not allowed.");
        }

        String lowerName = sanitizedName.toLowerCase(Locale.ROOT);
        boolean validExt = ALLOWED_EXTENSIONS.stream().anyMatch(lowerName::endsWith);
        if (!validExt) {
            throw new McpToolException("Unsupported attachment file extension. Allowed: jpg, jpeg, png, webp, gif, pdf.");
        }

        String normalizedContentType = contentType != null ? contentType.trim().toLowerCase(Locale.ROOT) : "";
        if (!normalizedContentType.isEmpty() && !ALLOWED_CONTENT_TYPES.contains(normalizedContentType)) {
            throw new McpToolException("Unsupported attachment contentType '" + contentType
                    + "'. Allowed: image/jpeg, image/png, image/webp, image/gif, application/pdf.");
        }

        if (base64Data == null || base64Data.isBlank()) {
            throw new McpToolException("Attachment base64Data is required.");
        }

        String payload = base64Data.trim();
        int commaIdx = payload.indexOf(',');
        if (payload.startsWith("data:") && commaIdx > 0) {
            payload = payload.substring(commaIdx + 1);
        }

        byte[] decoded;
        try {
            decoded = Base64.getMimeDecoder().decode(payload);
        } catch (IllegalArgumentException ex) {
            throw new McpToolException("Attachment base64Data is not valid Base64.");
        }

        if (decoded.length == 0) {
            throw new McpToolException("Attachment content is empty.");
        }
        if (decoded.length > MAX_FILE_SIZE_BYTES) {
            throw new McpToolException("Attachment exceeds maximum allowed size of 10 MB.");
        }

        return new InMemoryMultipartFile(
                sanitizedName,
                normalizedContentType.isEmpty() ? inferContentType(lowerName) : normalizedContentType,
                decoded);
    }

    private static String inferContentType(String lowerName) {
        if (lowerName.endsWith(".png")) return "image/png";
        if (lowerName.endsWith(".webp")) return "image/webp";
        if (lowerName.endsWith(".gif")) return "image/gif";
        if (lowerName.endsWith(".pdf")) return "application/pdf";
        return "image/jpeg";
    }

    @Override
    public String getName() {
        return "receiptFiles";
    }

    @Override
    public String getOriginalFilename() {
        return originalFilename;
    }

    @Override
    public String getContentType() {
        return contentType;
    }

    @Override
    public boolean isEmpty() {
        return content.length == 0;
    }

    @Override
    public long getSize() {
        return content.length;
    }

    @Override
    public byte[] getBytes() {
        return content.clone();
    }

    @Override
    public InputStream getInputStream() {
        return new ByteArrayInputStream(content);
    }

    @Override
    public void transferTo(File dest) throws IOException {
        Files.write(dest.toPath(), content);
    }

    @Override
    public void transferTo(Path dest) throws IOException {
        Files.write(dest, content);
    }
}
