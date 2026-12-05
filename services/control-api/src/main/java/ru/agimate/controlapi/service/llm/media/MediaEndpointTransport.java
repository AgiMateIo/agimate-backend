package ru.agimate.controlapi.service.llm.media;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import ru.agimate.common.util.JsonUtils;
import ru.agimate.controlapi.connectors.core.AttributionHeaders;
import ru.agimate.controlapi.database.enums.MediaTransportType;
import ru.agimate.controlapi.service.http.PublicOnlyHttp;
import ru.agimate.controlapi.service.llm.ExtraBodyMerge;
import ru.agimate.controlapi.service.llm.LlmCredentialsResolver.ResolvedLlm;
import ru.agimate.controlapi.service.usage.LlmUsageReport;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The media-endpoint dialect: {@code POST /media} with a model-native {@code input}
 * ({@code prompt}, {@code images[]}) and the result as a link on the provider's storage. Implemented
 * against Polza, whose image models are unreachable over chat/completions at all — an image-only
 * model answers a bare 500 there, an image+text one answers 200 with no picture and a full charge.
 *
 * <p>{@code async: true} takes a job back at once and collects the picture by polling. A request held
 * open for the whole generation keeps the connection silent for tens of seconds, and a provider that
 * closes or blackholes such silence loses exactly the heaviest generations; a poll every few seconds
 * keeps the connection alive by itself. The loop starts from the submit response, so a provider that
 * answers synchronously anyway is read as it is.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class MediaEndpointTransport implements MediaTransport {

    // Below the worker's budget for generation tools (30 min), as in MediaInferenceHttp.
    private static final Duration READ_TIMEOUT = Duration.ofMinutes(25);
    private static final Duration POLL_INTERVAL = Duration.ofSeconds(5);
    private static final Duration POLL_BUDGET = Duration.ofMinutes(20);
    private static final int ERROR_BODY_PREVIEW = 300;
    /** Bounds a price literal before it reaches {@code BigDecimal}: a longer one is not a price. */
    private static final int MAX_COST_TEXT_LENGTH = 64;
    /** The rejected literal is only ever logged as a short sanitized preview, never in full. */
    private static final int COST_PREVIEW_LENGTH = 32;
    private static final String STATUS_COMPLETED = "completed";
    /** Filled from the call, never from the model's declaration. */
    private static final Set<String> CALLER_OWNED_PARAMS = Set.of("prompt", "images");

    private final AttributionHeaders attribution;
    private final PublicOnlyHttp http;
    private final RemoteImageFetcher imageFetcher;

    @Override
    public MediaTransportType type() {
        return MediaTransportType.MEDIA_ENDPOINT;
    }

    @Override
    public GeneratedImage generate(GenerationRequest request) {
        ResolvedLlm resolved = request.resolved();
        Map<String, Object> submitted = post(resolved, body(request));
        if (!STATUS_COMPLETED.equals(submitted.get("status"))) {
            log.info("media generation accepted id={} status={} model={} provider={}",
                    id(submitted), submitted.get("status"), resolved.model(), resolved.provider().getId());
        }
        Map<String, Object> completed = awaitCompletion(resolved, submitted);
        InputImage image = imageFetcher.fetch(resultUrl(completed));
        // No token counts here: media endpoints bill in money, and inventing tokens would corrupt the log.
        return new GeneratedImage(image.bytes(), image.mime(), "", null, costRub(completed));
    }

    /**
     * {@code input} carries the model-native parameters, and sources go in as bare base64 (verified
     * against Polza: {@code {"type":"base64","data":"<payload>"}}, no data-URI prefix).
     *
     * <p>Three layers, each beating the one before it: the parameters declared by the model, then the
     * provider's and model's extra_body, then the call itself (model, prompt, sources). So a value
     * configured by hand always wins over the listing's default, and the prompt can never be
     * overwritten by either.
     */
    static Map<String, Object> body(GenerationRequest request) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("prompt", request.prompt());
        if (!request.sources().isEmpty()) {
            List<Map<String, Object>> images = new ArrayList<>();
            for (InputImage source : request.sources()) {
                images.add(Map.of("type", "base64",
                        "data", Base64.getEncoder().encodeToString(source.bytes())));
            }
            input.put("images", images);
        }
        Map<String, Object> core = new LinkedHashMap<>();
        core.put("model", request.resolved().model());
        core.put("async", true);
        core.put("input", input);

        Map<String, Object> defaults = Map.of("input", declaredDefaults(request.resolved()));
        return ExtraBodyMerge.merge(
                ExtraBodyMerge.merge(defaults, request.resolved().extraBody()), core);
    }

    /**
     * Values for the parameters the model declares in the listing ({@code top_provider.parameters}),
     * taken from the declaration itself: {@code default} when there is one, otherwise the first
     * allowed value.
     *
     * <p>Everything declared is filled, not only what is flagged {@code required} — the flags are not
     * to be trusted. Measured: {@code google/gemini-3.1-flash-lite-image} marks nothing as required
     * and still answers {@code 400 "This field is required"} without {@code aspect_ratio}, and the
     * message does not even name the field. Filling a parameter the model would have defaulted anyway
     * costs nothing; missing one costs a failed tool call.
     *
     * <p>{@code prompt} and {@code images} are never touched — they come from the call. Parameters
     * declared without {@code default}/{@code values} (a free number such as {@code seed} or
     * {@code upscale_factor}) are skipped: there is nothing there to pick, and inventing a value would
     * be a guess about someone's picture.
     */
    static Map<String, Object> declaredDefaults(ResolvedLlm resolved) {
        Map<?, ?> parameters = declaredParameters(resolved.modelMetadata());
        Map<String, Object> defaults = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : parameters.entrySet()) {
            if (!(entry.getKey() instanceof String name) || CALLER_OWNED_PARAMS.contains(name)
                    || !(entry.getValue() instanceof Map<?, ?> spec)) {
                continue;
            }
            declaredValue(spec).ifPresent(value -> defaults.put(name, value));
        }
        return defaults;
    }

    private static Map<?, ?> declaredParameters(Map<String, Object> metadata) {
        return metadata.get("top_provider") instanceof Map<?, ?> topProvider
                && topProvider.get("parameters") instanceof Map<?, ?> parameters
                ? parameters : Map.of();
    }

    private static Optional<Object> declaredValue(Map<?, ?> spec) {
        if (spec.get("default") != null) {
            return Optional.of(spec.get("default"));
        }
        if (spec.get("values") instanceof List<?> values && !values.isEmpty()) {
            return Optional.ofNullable(values.get(0));
        }
        return Optional.empty();
    }

    private Map<String, Object> post(ResolvedLlm resolved, Map<String, Object> body) {
        String baseUrl = MediaInferenceHttp.resolveBaseUrl(resolved.provider());
        String json = JsonUtils.writeValueAsString(body);
        try {
            return client(baseUrl).post()
                    .uri("/media")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + resolved.apiKey())
                    .headers(h -> attribution.llmHeaders(baseUrl).forEach(h::set))
                    .body(json)
                    .exchange((request, response) -> readResponse(response));
        } catch (ResourceAccessException e) {
            throw new MediaInferenceException("media generation request failed: " + e.getMessage());
        }
    }

    /**
     * The generation's terminal state. A job that is still running is polled by id; the budget is below
     * the HTTP read timeout, so a provider that never finishes fails as a clean error rather than as a
     * worker giving up.
     */
    private Map<String, Object> awaitCompletion(ResolvedLlm resolved, Map<String, Object> response) {
        Map<String, Object> current = response;
        long deadline = System.nanoTime() + POLL_BUDGET.toNanos();
        while (!STATUS_COMPLETED.equals(current.get("status"))) {
            requireNotFailed(current);
            if (System.nanoTime() > deadline) {
                throw new MediaInferenceException("media generation did not finish within "
                        + POLL_BUDGET.toMinutes() + " minutes");
            }
            sleep();
            current = poll(resolved, id(current));
        }
        return current;
    }

    static void requireNotFailed(Map<String, Object> response) {
        Object status = response.get("status");
        if (status == null) {
            throw new MediaInferenceException("media generation response carried no status");
        }
        if ("failed".equals(status) || "cancelled".equals(status) || "canceled".equals(status)) {
            throw new MediaInferenceException("media generation " + status
                    + (response.get("error") == null ? "" : ": " + response.get("error")));
        }
    }

    private Map<String, Object> poll(ResolvedLlm resolved, String id) {
        String baseUrl = MediaInferenceHttp.resolveBaseUrl(resolved.provider());
        try {
            return client(baseUrl).get()
                    .uri("/media/{id}", id)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + resolved.apiKey())
                    .exchange((request, response) -> readResponse(response));
        } catch (ResourceAccessException e) {
            throw new MediaInferenceException("media generation status request failed: " + e.getMessage());
        }
    }

    /**
     * The id to poll by. The submit answer names it {@code requestId} and the status answer {@code id};
     * both are accepted so the first poll after a submit works.
     */
    static String id(Map<String, Object> response) {
        Object id = response.get("requestId") != null ? response.get("requestId") : response.get("id");
        if (!(id instanceof String value) || value.isBlank()) {
            throw new MediaInferenceException("media generation is pending but carries no id to poll");
        }
        return value;
    }

    /**
     * The link to the generated picture: {@code data[0].url} in the submit answer, but the status
     * schema declares {@code data} as a single object — both shapes are read rather than betting on
     * one, because losing a finished picture over a wrapper is exactly the kind of loss this
     * transport exists to avoid.
     */
    static String resultUrl(Map<String, Object> response) {
        Object data = response.get("data");
        if (data instanceof List<?> list && !list.isEmpty()
                && list.get(0) instanceof Map<?, ?> first && first.get("url") instanceof String url
                && !url.isBlank()) {
            return url;
        }
        if (data instanceof Map<?, ?> single && single.get("url") instanceof String url && !url.isBlank()) {
            return url;
        }
        throw new MediaInferenceException("media generation completed without an image link");
    }

    /**
     * The provider's own price of the call, in roubles. Providers disagree on the type — a number in
     * most answers, a decimal string in some — and an unreadable amount is no report at all: the meter
     * falls back to the price tables instead of writing a guess. A parsed but nonsensical amount is
     * also dropped, with a warning — an anomalous provider price must be visible, not silent.
     */
    static BigDecimal costRub(Map<String, Object> response) {
        if (!(response.get("usage") instanceof Map<?, ?> usage)) {
            return null;
        }
        Object value = usage.get("cost_rub");
        BigDecimal cost = value instanceof Number number ? parse(number.toString())
                : value instanceof String text ? parse(text.strip()) : null;
        if (cost != null && (cost.signum() <= 0
                || cost.scale() < -LlmUsageReport.MAX_COST_SCALE
                || cost.scale() > LlmUsageReport.MAX_COST_SCALE
                || cost.compareTo(LlmUsageReport.MAX_REPORTED_COST_RUB) > 0)) {
            // toString, never toPlainString: a negative scale such as 1E+999999999 would otherwise
            // materialize a gigabyte-long log line.
            log.warn("media provider reported an unusable cost_rub={}; falling back to price tables",
                    cost.toString());
            return null;
        }
        return cost;
    }

    private static BigDecimal parse(String value) {
        // Reject an absurd literal before BigDecimal exists: a huge exponent is cheap to parse but
        // becomes a giant number the moment it is expanded.
        if (value.length() > MAX_COST_TEXT_LENGTH) {
            // The whole literal is neither parsed nor logged: a length and a short sanitized preview
            // keep an anomalous provider price visible without amplifying the log.
            log.warn("media provider reported a cost_rub literal longer than {} chars (length={}), "
                    + "preview='{}'", MAX_COST_TEXT_LENGTH, value.length(), preview(value));
            return null;
        }
        if (value.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String preview(String value) {
        String head = value.substring(0, Math.min(value.length(), COST_PREVIEW_LENGTH * 2))
                .replaceAll("\\p{Cntrl}", "");
        return head.length() <= COST_PREVIEW_LENGTH
                ? head : head.substring(0, COST_PREVIEW_LENGTH) + "…";
    }

    private static Map<String, Object> readResponse(ClientHttpResponse response) throws IOException {
        String body = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
        if (!response.getStatusCode().is2xxSuccessful()) {
            log.warn("media endpoint returned {}: {}", response.getStatusCode(), truncate(body));
            throw new MediaInferenceException("media provider rejected the generation ("
                    + response.getStatusCode().value() + "): " + truncate(body));
        }
        try {
            return JsonUtils.fromJsonToMap(body);
        } catch (Exception e) {
            throw new MediaInferenceException("media provider returned an unparsable response");
        }
    }

    private static void sleep() {
        try {
            Thread.sleep(POLL_INTERVAL.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MediaInferenceException("media generation wait was interrupted");
        }
    }

    /** The base url is the provider owner's; {@link PublicOnlyHttp} keeps the call out of our network. */
    private RestClient client(String baseUrl) {
        return http.restClient(READ_TIMEOUT).baseUrl(baseUrl).build();
    }

    private static String truncate(String body) {
        return body.length() <= ERROR_BODY_PREVIEW ? body : body.substring(0, ERROR_BODY_PREVIEW) + "…";
    }
}
