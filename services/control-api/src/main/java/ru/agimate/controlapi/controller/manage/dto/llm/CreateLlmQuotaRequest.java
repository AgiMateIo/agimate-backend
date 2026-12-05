package ru.agimate.controlapi.controller.manage.dto.llm;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageSubjectKind;

@Schema(description = "Create a token quota on an LLM provider")
public record CreateLlmQuotaRequest(
        @NotNull
        @Schema(description = "Quota subject: TOTAL — whole provider, AGENT — each agent, USER — each user")
        UsageSubjectKind subjectKind,

        @NotNull
        @Schema(description = "Sliding window (UTC)")
        SlidingWindow window,

        @NotNull
        @Min(1)
        @Schema(description = "Token limit per window")
        Long limitTokens
) {
}
