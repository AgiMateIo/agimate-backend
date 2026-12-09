package ru.agimate.controlapi.controller.manage.dto.usage;

import org.springframework.data.domain.Sort;

/**
 * The whitelist of sortable journal columns: a request names a value, never a property, so an
 * arbitrary string cannot reach the query as an {@code ORDER BY} expression.
 */
public enum UsageLogSortField {
    CREATED_AT("createdAt"),
    POINTS("points"),
    INPUT_TOKENS("inputTokens"),
    OUTPUT_TOKENS("outputTokens"),
    CACHE_READ_TOKENS("cacheReadTokens"),
    CACHE_WRITE_TOKENS("cacheWriteTokens");

    private final String property;

    UsageLogSortField(String property) {
        this.property = property;
    }

    public String property() {
        return property;
    }

    /**
     * {@code NULLS LAST} keeps rows with a null value at the end in either direction, and {@code id}
     * is a stable tie-break: without it rows with equal values drift between pages.
     */
    public Sort sort(Sort.Direction direction) {
        return Sort.by(new Sort.Order(direction, property, Sort.NullHandling.NULLS_LAST))
                .and(Sort.by("id").descending());
    }
}
