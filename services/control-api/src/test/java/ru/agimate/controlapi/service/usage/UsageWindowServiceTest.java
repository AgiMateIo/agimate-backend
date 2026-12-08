package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.database.entities.UsageWindow;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.repositories.UsageBalanceRepository;
import ru.agimate.controlapi.database.repositories.UsageWindowRepository;
import ru.agimate.controlapi.service.usage.UsageWindowService.Anchors;
import ru.agimate.controlapi.service.usage.UsageWindowService.WindowState;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsageWindowService: якорь окна и единственный момент сброса")
class UsageWindowServiceTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 8, 12, 0);
    private static final LocalDateTime OCCURRED_AT = NOW.minusMinutes(10);
    private static final LocalDateTime WEEK_OPENED = LocalDateTime.of(2026, 12, 3, 9, 0);

    @Mock
    private UsageWindowRepository windowRepository;
    @Mock
    private UsageBalanceRepository balanceRepository;

    @InjectMocks
    private UsageWindowService service;

    private static UsageWindow window(UsageWindowKind kind, LocalDateTime openedAt) {
        return UsageWindow.builder().userId(USER_ID).window(kind).openedAt(openedAt).build();
    }

    @Nested
    @DisplayName("открытие окна при списании")
    class Open {

        @Test
        @DisplayName("истёкшее окно сдвигается и обнуляет баланс")
        void expiredWindowShiftsAndZeroes() {
            when(windowRepository.shiftIfExpired(USER_ID, UsageWindowKind.FIVE_HOURS, OCCURRED_AT, NOW,
                    NOW.minusHours(5))).thenReturn(1);
            when(windowRepository.findOpenedAt(USER_ID, UsageWindowKind.FIVE_HOURS))
                    .thenReturn(Optional.of(NOW));
            when(windowRepository.findOpenedAt(USER_ID, UsageWindowKind.WEEK))
                    .thenReturn(Optional.of(WEEK_OPENED));

            Anchors anchors = service.open(USER_ID, OCCURRED_AT, NOW);

            verify(balanceRepository).zero(USER_ID, UsageWindowKind.FIVE_HOURS, NOW);
            verify(balanceRepository, never()).zero(USER_ID, UsageWindowKind.WEEK, NOW);
            assertEquals(new Anchors(NOW, WEEK_OPENED), anchors);
        }

        @Test
        @DisplayName("действующее окно не трогается")
        void runningWindowIsLeftAlone() {
            service.open(USER_ID, OCCURRED_AT, NOW);

            verify(windowRepository).shiftIfExpired(USER_ID, UsageWindowKind.FIVE_HOURS, OCCURRED_AT, NOW,
                    NOW.minusHours(5));
            verify(windowRepository).shiftIfExpired(USER_ID, UsageWindowKind.WEEK, OCCURRED_AT, NOW,
                    NOW.minusDays(7));
            verifyNoInteractions(balanceRepository);
        }

        @Test
        @DisplayName("сдвиг ставит якорь моментом списания, а не моментом записи")
        void shiftAnchorsAtTheChargeInstant() {
            service.open(USER_ID, OCCURRED_AT, NOW);

            verify(windowRepository).shiftIfExpired(USER_ID, UsageWindowKind.FIVE_HOURS, OCCURRED_AT, NOW,
                    NOW.minusHours(5));
            verify(windowRepository).shiftIfExpired(USER_ID, UsageWindowKind.WEEK, OCCURRED_AT, NOW,
                    NOW.minusDays(7));
        }

        @Test
        @DisplayName("отсутствующий якорь заводится моментом списания, а не сейчас")
        void missingAnchorOpensAtCharge() {
            service.open(USER_ID, OCCURRED_AT, NOW);

            verify(windowRepository).insertIfMissing(USER_ID, UsageWindowKind.FIVE_HOURS, OCCURRED_AT);
            verify(windowRepository).insertIfMissing(USER_ID, UsageWindowKind.WEEK, OCCURRED_AT);
            verify(windowRepository, never()).insertIfMissing(USER_ID, UsageWindowKind.FIVE_HOURS, NOW);
            verify(windowRepository, never()).insertIfMissing(USER_ID, UsageWindowKind.WEEK, NOW);
        }

        @Test
        @DisplayName("будущий occurredAt прижимается к now")
        void futureChargeIsClampedToNow() {
            service.open(USER_ID, NOW.plusMinutes(5), NOW);

            verify(windowRepository).insertIfMissing(USER_ID, UsageWindowKind.FIVE_HOURS, NOW);
            verify(windowRepository).insertIfMissing(USER_ID, UsageWindowKind.WEEK, NOW);
            verify(windowRepository).shiftIfExpired(USER_ID, UsageWindowKind.FIVE_HOURS, NOW, NOW,
                    NOW.minusHours(5));
        }
    }

    @Nested
    @DisplayName("состояние окон")
    class States {

        @Test
        @DisplayName("состояние отсутствующего окна неактивно и без момента сброса")
        void absentWindowIsInactive() {
            when(windowRepository.findByUserId(USER_ID)).thenReturn(List.of());

            Map<UsageWindowKind, WindowState> states = service.states(USER_ID, NOW);

            assertEquals(UsageWindowKind.values().length, states.size());
            for (UsageWindowKind kind : UsageWindowKind.values()) {
                assertEquals(new WindowState(null, null, false), states.get(kind));
            }
            verify(windowRepository).findByUserId(USER_ID);
        }

        @Test
        @DisplayName("истёкшее, но существующее окно неактивно и без момента сброса")
        void expiredWindowIsInactive() {
            when(windowRepository.findByUserId(USER_ID)).thenReturn(List.of(
                    window(UsageWindowKind.FIVE_HOURS, NOW.minusHours(6))));

            Map<UsageWindowKind, WindowState> states = service.states(USER_ID, NOW);

            assertEquals(new WindowState(null, null, false), states.get(UsageWindowKind.FIVE_HOURS));
            assertEquals(new WindowState(null, null, false), states.get(UsageWindowKind.WEEK));
        }

        @Test
        @DisplayName("действующее состояние считает момент сброса как якорь плюс длительность")
        void runningWindowResetsAtAnchorPlusDuration() {
            LocalDateTime fiveOpened = NOW.minusHours(2);
            LocalDateTime weekOpened = NOW.minusDays(3);
            when(windowRepository.findByUserId(USER_ID)).thenReturn(List.of(
                    window(UsageWindowKind.FIVE_HOURS, fiveOpened),
                    window(UsageWindowKind.WEEK, weekOpened)));

            Map<UsageWindowKind, WindowState> states = service.states(USER_ID, NOW);

            assertEquals(new WindowState(fiveOpened, fiveOpened.plusHours(5), true),
                    states.get(UsageWindowKind.FIVE_HOURS));
            assertEquals(new WindowState(weekOpened, weekOpened.plusDays(7), true),
                    states.get(UsageWindowKind.WEEK));
        }
    }

    @Nested
    @DisplayName("принудительный сброс")
    class Reset {

        @Test
        @DisplayName("принудительный сброс не смотрит на истечение")
        void forcedResetIgnoresExpiry() {
            service.reset(USER_ID, UsageWindowKind.FIVE_HOURS, NOW);

            verify(windowRepository).shift(USER_ID, UsageWindowKind.FIVE_HOURS, NOW);
            verify(balanceRepository).zero(USER_ID, UsageWindowKind.FIVE_HOURS, NOW);
            verify(windowRepository, never()).shiftIfExpired(any(), any(), any(), any(), any());
            verifyNoMoreInteractions(windowRepository);
        }

        @Test
        @DisplayName("сдвиг якоря сообщает true, отсутствие якоря — false")
        void reportsWhetherTheAnchorMoved() {
            when(windowRepository.shift(USER_ID, UsageWindowKind.FIVE_HOURS, NOW)).thenReturn(1);

            assertTrue(service.reset(USER_ID, UsageWindowKind.FIVE_HOURS, NOW));
            assertFalse(service.reset(USER_ID, UsageWindowKind.WEEK, NOW));
        }
    }
}
