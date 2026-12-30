package ru.agimate.controlapi.service.llm.discovery;

import lombok.experimental.UtilityClass;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.RestClient;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.util.JsonUtils;
import ru.agimate.controlapi.database.model.LlmModelInfo;
import ru.agimate.controlapi.service.http.PublicOnlyHttp;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

@Slf4j
@UtilityClass
public class LlmDiscoveryHttp {

    private static final Duration READ_TIMEOUT = Duration.ofSeconds(10);

    /**
     * The base url belongs to whoever created the provider, and this call answers back with what it
     * found there — so the request is made through {@link PublicOnlyHttp} and reaches public
     * addresses only. Without that, «refresh models» is a read of any URL our network can reach.
     */
    public static RestClient client(PublicOnlyHttp http, String baseUrl) {
        return http.restClient(READ_TIMEOUT).baseUrl(baseUrl).build();
    }

    /**
     * Extracts model entries from a provider's "list models" response.
     *
     * @param arrayKey       the JSON key under which the array of model objects lives (e.g. {@code "data"} or {@code "models"}).
     * @param idKey          field on each entry holding the model id.
     * @param displayNameKey optional field on each entry holding the human-readable name; pass {@code null} if the provider
     *                       doesn't expose one — {@link LlmModelInfo#displayName()} will be {@code null}.
     */
    public static List<LlmModelInfo> extractModels(
            ClientHttpResponse response,
            String arrayKey,
            String idKey,
            String displayNameKey
    ) throws IOException {
        if (!response.getStatusCode().is2xxSuccessful()) {
            String body = readBody(response.getBody());
            log.warn("LLM models endpoint returned {}: {}", response.getStatusCode(), body);
            throw new BadRequestStatusException(
                    "LLM provider rejected request (" + response.getStatusCode().value() + "): " + truncate(body));
        }
        String body = readBody(response.getBody());
        Map<String, Object> root = JsonUtils.fromJsonToMap(body);
        Object arr = root.get(arrayKey);
        if (!(arr instanceof List<?> list)) {
            return List.of();
        }
        return list.stream()
                .filter(Map.class::isInstance)
                .map(Map.class::cast)
                .map(entry -> toModelInfo(entry, idKey, displayNameKey))
                .filter(it -> it != null)
                .toList();
    }

    private static LlmModelInfo toModelInfo(Map<?, ?> entry, String idKey, String displayNameKey) {
        Object id = entry.get(idKey);
        if (!(id instanceof String idStr) || idStr.isBlank()) {
            return null;
        }
        String displayName = null;
        if (displayNameKey != null) {
            Object raw = entry.get(displayNameKey);
            if (raw instanceof String s && !s.isBlank()) {
                displayName = s;
            }
        }
        Map<?, ?> arch = entry.get("architecture") instanceof Map<?, ?> a ? a : Map.of();
        return new LlmModelInfo(idStr, displayName,
                contextWindow(entry),
                maxOutputTokens(entry),
                modalities(arch, entry, "input_modalities"),
                modalities(arch, entry, "output_modalities"),
                stringListOrNull(entry.get("supported_parameters")),
                rawMetadata(entry));
    }

    /** OpenRouter puts the window in {@code context_length}, DeepSeek's own API in {@code context_window}. */
    private static Integer contextWindow(Map<?, ?> entry) {
        Integer length = intOrNull(entry.get("context_length"));
        return length != null ? length : intOrNull(entry.get("context_window"));
    }

    /** {@code top_provider.max_completion_tokens} (OpenRouter), then root {@code max_completion_tokens}
     * (Polza) and {@code max_output_tokens} (DeepSeek's own API). */
    private static Integer maxOutputTokens(Map<?, ?> entry) {
        if (entry.get("top_provider") instanceof Map<?, ?> tp && tp.get("max_completion_tokens") != null) {
            return intOrNull(tp.get("max_completion_tokens"));
        }
        Integer root = intOrNull(entry.get("max_completion_tokens"));
        return root != null ? root : intOrNull(entry.get("max_output_tokens"));
    }

    /** OpenRouter nests modalities under {@code architecture}; DeepSeek's own API returns them at the root. */
    private static List<String> modalities(Map<?, ?> arch, Map<?, ?> entry, String key) {
        List<String> nested = stringListOrNull(arch.get(key));
        return nested != null ? nested : stringListOrNull(entry.get(key));
    }

    /** The raw entry as-is — keep everything the provider returned, for a future backfill. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> rawMetadata(Map<?, ?> entry) {
        return entry.isEmpty() ? null : (Map<String, Object>) entry;
    }

    /** Opportunistic OpenRouter-style metadata; stays null for providers that do not return it. */
    private static Integer intOrNull(Object raw) {
        return raw instanceof Number n ? n.intValue() : null;
    }

    private static List<String> stringListOrNull(Object raw) {
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            return null;
        }
        List<String> result = list.stream()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .toList();
        return result.isEmpty() ? null : result;
    }

    private static String readBody(InputStream is) throws IOException {
        return new String(is.readAllBytes(), StandardCharsets.UTF_8);
    }

    private static String truncate(String s) {
        if (s == null) return "";
        return s.length() > 256 ? s.substring(0, 256) + "..." : s;
    }
}
