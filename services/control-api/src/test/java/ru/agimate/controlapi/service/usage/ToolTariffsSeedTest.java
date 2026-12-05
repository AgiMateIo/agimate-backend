package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Файл сида уезжает в jar и правится только у нас, поэтому его целостность — вопрос сборки, а не
 * рантайма: неверный ключ иначе всплыл бы только на старте боевого инстанса.
 */
@DisplayName("ToolTariffSeed — снапшот тарифов тулов")
class ToolTariffsSeedTest {

    private static final List<ToolTariffSeedEntry> ENTRIES = ToolTariffBootstrap.loadSeed();

    @Test
    @DisplayName("веб-поиск засеян с ценой в одно очко за вызов")
    void shipsWebSearchTariff() {
        ToolTariffSeedEntry web = ENTRIES.stream()
                .filter(entry -> "web".equals(entry.connectorCode()) && "web_search".equals(entry.toolName()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("web/web_search отсутствует в seed/tool-tariffs.yaml"));

        assertEquals(new BigDecimal("1"), web.pointsPerCall());
    }

    @Test
    @DisplayName("ключи (коннектор, тул) уникальны — upsert идёт по ним")
    void keysAreUnique() {
        Set<String> seen = new HashSet<>();
        for (ToolTariffSeedEntry entry : ENTRIES) {
            String key = entry.connectorCode() + "/" + entry.toolName();
            assertTrue(seen.add(key), "тариф '" + key + "' встречается дважды");
        }
    }

    @Test
    @DisplayName("битый путь роняет загрузку, а не отдаёт пустой сид")
    void missingFileFails() {
        assertThrows(IllegalStateException.class, () -> ToolTariffBootstrap.loadSeed("seed/no-such-file.yaml"));
    }

    @Test
    @DisplayName("сид не пуст")
    void isNotEmpty() {
        assertFalse(ENTRIES.isEmpty(), "сид пуст — BILLABLE-тулы остались бы без цены");
    }
}
