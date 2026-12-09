package ru.agimate.controlapi.controller.manage.dto.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("Поле сортировки журнала трат")
class UsageLogSortFieldTest {

    @Test
    @DisplayName("поле отдаёт имя свойства сущности")
    void properties() {
        assertEquals("createdAt", UsageLogSortField.CREATED_AT.property());
        assertEquals("points", UsageLogSortField.POINTS.property());
        assertEquals("inputTokens", UsageLogSortField.INPUT_TOKENS.property());
        assertEquals("outputTokens", UsageLogSortField.OUTPUT_TOKENS.property());
        assertEquals("cacheReadTokens", UsageLogSortField.CACHE_READ_TOKENS.property());
        assertEquals("cacheWriteTokens", UsageLogSortField.CACHE_WRITE_TOKENS.property());
    }

    @Test
    @DisplayName("сортировка кладёт NULL последними и добавляет id вторичным ключом")
    void sortAddsNullsLastAndTieBreak() {
        var sort = UsageLogSortField.POINTS.sort(Sort.Direction.DESC);
        assertEquals(List.of("points", "id"), sort.stream().map(Sort.Order::getProperty).toList());
        assertEquals(Sort.NullHandling.NULLS_LAST, sort.getOrderFor("points").getNullHandling());
        assertEquals(Sort.Direction.DESC, sort.getOrderFor("points").getDirection());
        assertEquals(Sort.Direction.DESC, sort.getOrderFor("id").getDirection());
    }
}
