package ru.agimate.controlapi.connectors.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;
import ru.agimate.controlapi.connectors.core.dto.JsonSchema;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("ToolAvailability — требование тула к привязке коннектора")
class ToolAvailabilityTest {

    @Test
    @DisplayName("без требования тул доступен всегда")
    void noRequirementIsAlwaysVisible() {
        assertTrue(ToolAvailability.allows(null, Set.of()));
        assertTrue(ToolAvailability.visible(spec(null), Set.of()));
    }

    @Test
    @DisplayName("требование проходит только при привязанном коде")
    void requirementNeedsBoundCode() {
        assertFalse(ToolAvailability.allows("files", Set.of()));
        assertFalse(ToolAvailability.visible(spec("files"), Set.of("ssh")));
        assertTrue(ToolAvailability.allows("files", Set.of("files")));
        assertTrue(ToolAvailability.visible(spec("files"), Set.of("ssh", "files")));
    }

    private static ConnectorToolSpec spec(String requiresConnector) {
        return new ConnectorToolSpec("download_file", null, null, JsonSchema.any(null), null, null, null,
                null, null, null, requiresConnector);
    }
}
