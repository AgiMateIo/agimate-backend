package ru.agimate.controlapi.controller.manage.dto.llm;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

/**
 * The row's model id is its lookup key and cannot be edited — a different id means a different row.
 * Every other field is replaced: null, like an empty list, means «not set».
 */
@Schema(description = "The editable fields of a curated model fallback row")
public record UpdateModelDefaultRequest(
        @Size(max = 200)
        @Schema(description = "Human-readable name")
        String displayName,

        @Min(1)
        @Schema(description = "Context window in tokens")
        Integer contextWindow,

        @Min(1)
        @Schema(description = "Ceiling on response tokens")
        Integer maxOutputTokens,

        @Size(max = 8)
        @Schema(description = "Input modalities: text, image, audio, video, file")
        List<@NotBlank @Pattern(regexp = "text|image|audio|video|file") String> inputModalities,

        @Size(max = 8)
        @Schema(description = "Output modalities")
        List<@NotBlank @Pattern(regexp = "text|image|audio|video|file") String> outputModalities,

        @Size(max = 32)
        @Schema(description = "Request parameters the model accepts; max_tokens or "
                + "max_completion_tokens decides the output-limit field the registry sends")
        List<@NotBlank @Size(max = 64) String> supportedParameters,

        @DecimalMin("0")
        @Digits(integer = 14, fraction = 6)
        @Schema(description = "Points per million input tokens (1 point = 1 cent)")
        BigDecimal inputPointsPerMtok,

        @DecimalMin("0")
        @Digits(integer = 14, fraction = 6)
        @Schema(description = "Points per million output tokens")
        BigDecimal outputPointsPerMtok,

        @DecimalMin("0")
        @Digits(integer = 14, fraction = 6)
        @Schema(description = "Points per million cache-read tokens")
        BigDecimal cacheReadPointsPerMtok,

        @DecimalMin("0")
        @Digits(integer = 14, fraction = 6)
        @Schema(description = "Points per million cache-write tokens")
        BigDecimal cacheWritePointsPerMtok,

        @DecimalMin("0")
        @Digits(integer = 14, fraction = 6)
        @Schema(description = "Flat points per call")
        BigDecimal callPoints
) {
}
