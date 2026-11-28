package ru.agimate.controlapi.connectors.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;
import ru.agimate.controlapi.connectors.core.dto.JsonSchema;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;
import static org.mockito.Mockito.when;

@DisplayName("ToolRequirements — требование по паре «коннектор + тул»")
class ToolRequirementsTest {

    private static final ConnectorHandler SSH = mock(ConnectorHandler.class,
            withSettings().extraInterfaces(ToolProvider.class));

    static {
        when(SSH.connectorCode()).thenReturn("ssh");
        when(((ToolProvider) SSH).getTools()).thenReturn(Map.of(
                "download_file", spec("download_file", "files"),
                "run_command", spec("run_command", null)));
    }

    private final ToolRequirements requirements = new ToolRequirements(new ConnectorRegistry(java.util.List.of(SSH)));

    @Test
    @DisplayName("требование находится по коду коннектора и имени тула")
    void findsRequirement() {
        assertEquals("files", requirements.requiredConnector("ssh", "download_file"));
    }

    @Test
    @DisplayName("тул без требования и неизвестная пара дают null")
    void absentRequirementIsNull() {
        assertNull(requirements.requiredConnector("ssh", "run_command"));
        assertNull(requirements.requiredConnector("ssh", "missing"));
        assertNull(requirements.requiredConnector("nope", "download_file"));
        assertNull(requirements.requiredConnector(null, "download_file"));
        assertNull(requirements.requiredConnector("ssh", null));
    }

    private static ConnectorToolSpec spec(String name, String requiresConnector) {
        return new ConnectorToolSpec(name, null, null, JsonSchema.any(null), null, null, null, null,
                null, null, requiresConnector);
    }
}
