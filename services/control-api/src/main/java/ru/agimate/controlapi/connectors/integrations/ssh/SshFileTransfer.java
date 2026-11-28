package ru.agimate.controlapi.connectors.integrations.ssh;

import ru.agimate.controlapi.connectors.core.ConnectorException;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

/**
 * Pure rules of the SSH file transfer — timeout, remote path, resulting name and MIME. No network and no
 * storage: the executor moves bytes, {@link SshToolService} saves them, and this class decides what the
 * arguments mean.
 */
final class SshFileTransfer {

    static final int DEFAULT_TIMEOUT_SECONDS = 300;
    /** A model never sees the bytes; the prefix is read only to tell text from binary. */
    static final int MAX_PREFIX_BYTES = 8_192;

    private static final String DEFAULT_BINARY_MIME = "application/octet-stream";
    private static final String DEFAULT_TEXT_MIME = "text/plain";

    private static final Map<String, String> MIME_BY_EXTENSION = Map.ofEntries(
            Map.entry("txt", "text/plain"), Map.entry("log", "text/plain"), Map.entry("md", "text/markdown"),
            Map.entry("markdown", "text/markdown"), Map.entry("csv", "text/csv"), Map.entry("tsv", "text/tab-separated-values"),
            Map.entry("json", "application/json"), Map.entry("xml", "application/xml"),
            Map.entry("yaml", "application/yaml"), Map.entry("yml", "application/yaml"),
            Map.entry("conf", "text/plain"), Map.entry("cfg", "text/plain"), Map.entry("ini", "text/plain"),
            Map.entry("properties", "text/plain"), Map.entry("sh", "text/x-shellscript"),
            Map.entry("bash", "text/x-shellscript"), Map.entry("py", "text/x-python"),
            Map.entry("js", "text/javascript"), Map.entry("ts", "text/javascript"),
            Map.entry("css", "text/css"), Map.entry("html", "text/html"), Map.entry("htm", "text/html"),
            Map.entry("sql", "text/plain"), Map.entry("java", "text/plain"), Map.entry("kt", "text/plain"),
            Map.entry("go", "text/plain"), Map.entry("rs", "text/plain"), Map.entry("rb", "text/plain"),
            Map.entry("php", "text/plain"), Map.entry("toml", "text/plain"),
            Map.entry("svg", "image/svg+xml"), Map.entry("png", "image/png"), Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"), Map.entry("gif", "image/gif"), Map.entry("webp", "image/webp"),
            Map.entry("pdf", "application/pdf"), Map.entry("zip", "application/zip"),
            Map.entry("gz", "application/gzip"), Map.entry("tgz", "application/gzip"),
            Map.entry("tar", "application/x-tar"), Map.entry("bz2", "application/x-bzip2"),
            Map.entry("xz", "application/x-xz"), Map.entry("7z", "application/x-7z-compressed"),
            Map.entry("mp3", "audio/mpeg"), Map.entry("wav", "audio/wav"), Map.entry("ogg", "audio/ogg"),
            Map.entry("mp4", "video/mp4"), Map.entry("mov", "video/quicktime"), Map.entry("webm", "video/webm"),
            Map.entry("doc", "application/msword"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("xls", "application/vnd.ms-excel"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("ppt", "application/vnd.ms-powerpoint"),
            Map.entry("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
            Map.entry("wasm", "application/wasm"), Map.entry("jar", "application/java-archive"),
            Map.entry("class", "application/java-vm"));

    private SshFileTransfer() {
    }

    static int timeoutSeconds(Object raw) {
        return SshTimeouts.coerce(raw, DEFAULT_TIMEOUT_SECONDS,
                "SSH file transfer timeout must be a whole number between 1 and 1800 seconds");
    }

    /**
     * A path is taken verbatim — trimming it could change which file is meant. SFTP resolves a relative
     * path against the account's home; {@code ~} is not expanded by the protocol at all, so it is refused
     * with the two forms that work instead.
     */
    static String requireRemotePath(String path) {
        if (path == null || path.isBlank()) {
            throw new ConnectorException("Remote path is required");
        }
        if (path.startsWith("~")) {
            throw new ConnectorException("Remote path does not expand '~': pass an absolute path or a "
                    + "path relative to the home directory");
        }
        return path;
    }

    /** The name the file gets in the file store: the explicit one, else the path's last segment. */
    static String nameFor(String remotePath, String name) {
        if (name != null && !name.isBlank()) {
            return name;
        }
        String basename = remotePath.substring(remotePath.lastIndexOf('/') + 1);
        return basename.isBlank() ? null : basename;
    }

    /**
     * The type follows the contents. A known extension names it; otherwise the prefix is checked — a file
     * without an extension ({@code nginx.conf} is not the only such config) must still be readable as text,
     * while a binary stays opaque.
     */
    static String mimeFor(String remotePath, String name, byte[] prefix) {
        String byPath = mimeByExtension(remotePath);
        if (byPath != null) {
            return byPath;
        }
        String byName = mimeByExtension(name);
        if (byName != null) {
            return byName;
        }
        return looksLikeText(prefix) ? DEFAULT_TEXT_MIME : DEFAULT_BINARY_MIME;
    }

    private static String mimeByExtension(String path) {
        if (path == null) {
            return null;
        }
        int dot = path.lastIndexOf('.');
        int slash = path.lastIndexOf('/');
        if (dot < 0 || dot < slash || dot == path.length() - 1) {
            return null;
        }
        return MIME_BY_EXTENSION.get(path.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    private static boolean looksLikeText(byte[] prefix) {
        if (prefix == null) {
            return false;
        }
        for (byte b : prefix) {
            if (b == 0) {
                return false;
            }
        }
        try {
            StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(prefix));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }
}
