package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.projections.ProviderUsageSumProjection;
import ru.agimate.controlapi.database.projections.UsageSumProjection;
import ru.agimate.controlapi.database.repositories.UsageBalanceRepository;
import ru.agimate.controlapi.service.usage.UsageWindowService.WindowState;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsageTotalsService: расход кошелька из строк баланса активного окна")
class UsageTotalsServiceTest {

    private static final ZoneOffset UTC = ZoneOffset.UTC;
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID PROVIDER_ID = UUID.randomUUID();
    private static final UUID OTHER_PROVIDER_ID = UUID.randomUUID();
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 10, 30);
    private static final WindowState INACTIVE = new WindowState(null, null, false);
    private static final WindowState ACTIVE =
            new WindowState(NOW.minusHours(2), NOW.plusHours(3), true);

    @Mock
    private UsageBalanceRepository balanceRepository;
    @Mock
    private UsageWindowService windowService;

    private UsageTotalsService service() {
        return new UsageTotalsService(balanceRepository, windowService,
                Clock.fixed(NOW.toInstant(UTC), UTC));
    }

    private static UsageSumProjection sum(String points, long tokens, long requests) {
        BigDecimal value = new BigDecimal(points);
        return new UsageSumProjection() {
            @Override
            public BigDecimal getPoints() {
                return value;
            }

            @Override
            public long getTokens() {
                return tokens;
            }

            @Override
            public long getRequests() {
                return requests;
            }
        };
    }

    private static ProviderUsageSumProjection providerSum(UUID providerId, String points,
                                                          long tokens, long requests) {
        BigDecimal value = new BigDecimal(points);
        return new ProviderUsageSumProjection() {
            @Override
            public UUID getProviderId() {
                return providerId;
            }

            @Override
            public BigDecimal getPoints() {
                return value;
            }

            @Override
            public long getTokens() {
                return tokens;
            }

            @Override
            public long getRequests() {
                return requests;
            }
        };
    }

    /** Both keys are always present, the state applies to {@code open} and the rest are inactive. */
    private static Map<UsageWindowKind, WindowState> states(UsageWindowKind open, WindowState state) {
        Map<UsageWindowKind, WindowState> states = new EnumMap<>(UsageWindowKind.class);
        for (UsageWindowKind kind : UsageWindowKind.values()) {
            states.put(kind, kind == open ? state : INACTIVE);
        }
        return states;
    }

    @Nested
    @DisplayName("провайдер: сумма строк его кошелька")
    class Provider {

        @Test
        @DisplayName("кошелёк суммирует строки провайдера за активное окно")
        void providerRowsAreSummed() {
            when(windowService.states(USER_ID, NOW)).thenReturn(states(UsageWindowKind.FIVE_HOURS, ACTIVE));
            when(balanceRepository.sumByProvider(USER_ID, PROVIDER_ID, UsageWindowKind.FIVE_HOURS))
                    .thenReturn(sum("4.0", 140, 14));

            UsageTotalsService.UsageSum totals =
                    service().totals(PROVIDER_ID, USER_ID, UsageWindowKind.FIVE_HOURS);

            assertEquals(0, totals.points().compareTo(new BigDecimal("4.0")), totals.points().toString());
            assertEquals(140, totals.tokens());
            assertEquals(14, totals.requests());
            verify(balanceRepository).sumByProvider(USER_ID, PROVIDER_ID,
                    UsageWindowKind.FIVE_HOURS);
        }

        @Test
        @DisplayName("каждое окно читает строки своего разреза")
        void eachWindowReadsItsOwnRows() {
            when(windowService.states(USER_ID, NOW)).thenReturn(states(UsageWindowKind.WEEK, ACTIVE));
            when(balanceRepository.sumByProvider(USER_ID, PROVIDER_ID, UsageWindowKind.WEEK))
                    .thenReturn(sum("11", 1050, 0));

            UsageTotalsService.UsageSum totals =
                    service().totals(PROVIDER_ID, USER_ID, UsageWindowKind.WEEK);

            assertEquals(0, totals.points().compareTo(new BigDecimal("11")), totals.points().toString());
            assertEquals(1050, totals.tokens());
            verify(balanceRepository).sumByProvider(USER_ID, PROVIDER_ID, UsageWindowKind.WEEK);
        }

        @Test
        @DisplayName("неактивное окно — ноль без чтения балансов: истёкшее окно не блокирует")
        void inactiveWindowIsZero() {
            when(windowService.states(USER_ID, NOW)).thenReturn(states(UsageWindowKind.FIVE_HOURS, INACTIVE));

            UsageTotalsService.UsageSum totals =
                    service().totals(PROVIDER_ID, USER_ID, UsageWindowKind.FIVE_HOURS);

            assertEquals(0, totals.points().signum());
            assertEquals(0, totals.tokens());
            assertEquals(0, totals.requests());
            verifyNoInteractions(balanceRepository);
        }
    }

    @Nested
    @DisplayName("батч по провайдерам для вью")
    class Batch {

        @Test
        @DisplayName("экран группирует строки по провайдерам одним запросом")
        void groupsByProvider() {
            List<UUID> ids = List.of(PROVIDER_ID, OTHER_PROVIDER_ID);
            when(windowService.states(USER_ID, NOW)).thenReturn(states(UsageWindowKind.FIVE_HOURS, ACTIVE));
            when(balanceRepository.sumByProviders(USER_ID, ids, UsageWindowKind.FIVE_HOURS))
                    .thenReturn(List.of(
                            providerSum(PROVIDER_ID, "4.0", 140, 14),
                            providerSum(OTHER_PROVIDER_ID, "1", 10, 1)));

            Map<UUID, UsageTotalsService.UsageSum> totals =
                    service().totalsByProvider(USER_ID, ids, UsageWindowKind.FIVE_HOURS);

            assertEquals(0, totals.get(PROVIDER_ID).points().compareTo(new BigDecimal("4.0")),
                    totals.get(PROVIDER_ID).points().toString());
            assertEquals(140, totals.get(PROVIDER_ID).tokens());
            assertEquals(14, totals.get(PROVIDER_ID).requests());
            assertEquals(0, totals.get(OTHER_PROVIDER_ID).points().compareTo(BigDecimal.ONE));
            assertEquals(10, totals.get(OTHER_PROVIDER_ID).tokens());
            assertEquals(1, totals.get(OTHER_PROVIDER_ID).requests());
            verify(balanceRepository).sumByProviders(USER_ID, ids, UsageWindowKind.FIVE_HOURS);
        }

        @Test
        @DisplayName("неактивное окно — каждый запрошенный провайдер нулём без чтения")
        void inactiveWindowIsZeroForEveryProvider() {
            List<UUID> ids = List.of(PROVIDER_ID, OTHER_PROVIDER_ID);
            when(windowService.states(USER_ID, NOW)).thenReturn(states(UsageWindowKind.WEEK, INACTIVE));

            Map<UUID, UsageTotalsService.UsageSum> totals =
                    service().totalsByProvider(USER_ID, ids, UsageWindowKind.WEEK);

            assertEquals(ids.size(), totals.size());
            for (UUID id : ids) {
                assertEquals(0, totals.get(id).points().signum());
                assertEquals(0, totals.get(id).tokens());
                assertEquals(0, totals.get(id).requests());
            }
            verifyNoInteractions(balanceRepository);
        }

        @Test
        @DisplayName("провайдер без строк присутствует нулём, а не null")
        void providerWithoutRowsIsZero() {
            List<UUID> ids = List.of(PROVIDER_ID, OTHER_PROVIDER_ID);
            when(windowService.states(USER_ID, NOW)).thenReturn(states(UsageWindowKind.WEEK, ACTIVE));
            when(balanceRepository.sumByProviders(USER_ID, ids, UsageWindowKind.WEEK))
                    .thenReturn(List.of());

            Map<UUID, UsageTotalsService.UsageSum> totals =
                    service().totalsByProvider(USER_ID, ids, UsageWindowKind.WEEK);

            assertEquals(0, totals.get(OTHER_PROVIDER_ID).points().signum());
            assertEquals(0, totals.get(OTHER_PROVIDER_ID).tokens());
            assertEquals(0, totals.get(OTHER_PROVIDER_ID).requests());
        }

        @Test
        @DisplayName("пустой список провайдеров — пустая карта без единого запроса")
        void emptyIdsNeedNoQuery() {
            Map<UUID, UsageTotalsService.UsageSum> totals =
                    service().totalsByProvider(USER_ID, List.of(), UsageWindowKind.WEEK);

            assertEquals(Map.of(), totals);
            verifyNoInteractions(balanceRepository, windowService);
        }
    }
}
