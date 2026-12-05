package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.database.entities.ToolTariff;
import ru.agimate.controlapi.database.enums.PricingMode;
import ru.agimate.controlapi.database.repositories.ToolTariffRepository;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("ToolPricer: тариф из tool_tariffs, отсутствие строки — бесплатно")
class ToolPricerTest {

    private static final String CONNECTOR_CODE = "telegram";
    private static final String TOOL_NAME = "send_message";

    private final ToolTariffRepository tariffRepository = mock(ToolTariffRepository.class);

    private ToolPricer pricer;

    @BeforeEach
    void setUp() {
        pricer = new ToolPricer(tariffRepository);
    }

    @Test
    @DisplayName("строка тарифа даёт её pointsPerCall и ESTIMATE")
    void pricesFromTariffRow() {
        when(tariffRepository.findByConnectorCodeAndToolName(CONNECTOR_CODE, TOOL_NAME)).thenReturn(Optional.of(
                ToolTariff.builder()
                        .connectorCode(CONNECTOR_CODE)
                        .toolName(TOOL_NAME)
                        .pointsPerCall(new BigDecimal("2.500000"))
                        .build()));

        ToolPrice price = pricer.toolPrice(CONNECTOR_CODE, TOOL_NAME);

        assertEquals(new BigDecimal("2.500000"), price.points().toBigDecimal());
        assertEquals(PricingMode.ESTIMATE, price.mode());
    }

    @Test
    @DisplayName("нет строки тарифа — ZERO и FREE")
    void freeWithoutTariffRow() {
        when(tariffRepository.findByConnectorCodeAndToolName(CONNECTOR_CODE, TOOL_NAME))
                .thenReturn(Optional.empty());

        ToolPrice price = pricer.toolPrice(CONNECTOR_CODE, TOOL_NAME);

        assertEquals(new BigDecimal("0.000000"), price.points().toBigDecimal());
        assertEquals(PricingMode.FREE, price.mode());
    }
}
