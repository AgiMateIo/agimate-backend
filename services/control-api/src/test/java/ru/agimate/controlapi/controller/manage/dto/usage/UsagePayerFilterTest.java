package ru.agimate.controlapi.controller.manage.dto.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.database.enums.UsagePayer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

@DisplayName("Фильтр плательщика журнала трат")
class UsagePayerFilterTest {

    @Test
    @DisplayName("PLATFORM и USER дают своего плательщика, ALL снимает фильтр")
    void toPayer() {
        assertEquals(UsagePayer.PLATFORM, UsagePayerFilter.PLATFORM.toPayer());
        assertEquals(UsagePayer.USER, UsagePayerFilter.USER.toPayer());
        assertNull(UsagePayerFilter.ALL.toPayer());
    }
}
