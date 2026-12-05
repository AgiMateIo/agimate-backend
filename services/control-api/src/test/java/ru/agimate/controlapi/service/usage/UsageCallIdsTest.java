package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("UsageCallIds: префиксы ключей журнала")
class UsageCallIdsTest {

    private static final UUID ID = UUID.randomUUID();

    @Test
    @DisplayName("tool: — ключ тул-вызова")
    void toolKey() {
        assertEquals("tool:" + ID, UsageCallIds.tool(ID));
    }

    @Test
    @DisplayName("media: — запасной ключ медиа-вызова без тул-ид")
    void mediaKey() {
        assertEquals("media:" + ID, UsageCallIds.media(ID));
    }

    @Test
    @DisplayName("префиксы — литералы: на них опирается SQL сверки")
    void prefixesAreLiterals() {
        assertEquals("tool:", UsageCallIds.TOOL_PREFIX);
        assertEquals("media:", UsageCallIds.MEDIA_PREFIX);
    }
}
