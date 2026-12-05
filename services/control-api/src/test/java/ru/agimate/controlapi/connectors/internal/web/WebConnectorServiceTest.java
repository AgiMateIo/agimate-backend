package ru.agimate.controlapi.connectors.internal.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.connectors.core.ToolUsageMode;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("WebConnectorService")
class WebConnectorServiceTest {

    private WebConnectorService handler;

    @BeforeEach
    void setUp() {
        // Both dependencies are the tool service's own business — the mode is pure metadata.
        handler = new WebConnectorService(new WebToolService(null, null));
    }

    @Test
    @DisplayName("web_search платный: запросы к поиску оплачивает платформа")
    void searchIsBillable() {
        assertEquals(ToolUsageMode.BILLABLE, handler.usageMode(WebToolService.SEARCH_TOOL));
    }

    @Test
    @DisplayName("web_fetch бесплатный")
    void fetchIsFree() {
        assertEquals(ToolUsageMode.FREE, handler.usageMode("web_fetch"));
    }
}
