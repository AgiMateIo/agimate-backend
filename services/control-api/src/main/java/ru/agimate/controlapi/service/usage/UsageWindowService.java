package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.entities.UsageWindow;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.repositories.UsageBalanceRepository;
import ru.agimate.controlapi.database.repositories.UsageWindowRepository;

import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

/**
 * The single place that decides whether a window is open and when it resets: the check, the view and
 * a purchase all read {@link WindowState} from here, so the answer cannot differ between them.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UsageWindowService {

    private final UsageWindowRepository windowRepository;
    private final UsageBalanceRepository balanceRepository;

    /**
     * A window is open over {@code [openedAt, openedAt + duration)}: at the reset moment it is
     * already closed. An absent or expired anchor has no start and no reset moment.
     */
    public record WindowState(LocalDateTime openedAt, LocalDateTime resetsAt, boolean active) {

        static WindowState of(LocalDateTime openedAt, LocalDateTime now, UsageWindowKind kind) {
            if (openedAt == null) {
                return new WindowState(null, null, false);
            }
            LocalDateTime resetsAt = openedAt.plus(kind.duration());
            if (!resetsAt.isAfter(now)) {
                return new WindowState(null, null, false);
            }
            return new WindowState(openedAt, resetsAt, true);
        }
    }

    /** The anchor of each window after a charge. */
    public record Anchors(LocalDateTime fiveHours, LocalDateTime week) {
    }

    /**
     * Opens both windows for a charge and lazily resets an expired one. Joins the charge's
     * transaction: a reset and the spend that observed it must commit or roll back together.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Anchors open(UUID userId, LocalDateTime occurredAt, LocalDateTime now) {
        LocalDateTime openedAt = occurredAt.isBefore(now) ? occurredAt : now;
        for (UsageWindowKind kind : UsageWindowKind.values()) {
            windowRepository.insertIfMissing(userId, kind, openedAt);
            if (windowRepository.shiftIfExpired(userId, kind, openedAt, now,
                    now.minus(kind.duration())) == 1) {
                balanceRepository.zero(userId, kind, now);
            }
        }
        return new Anchors(
                windowRepository.findOpenedAt(userId, UsageWindowKind.FIVE_HOURS).orElse(null),
                windowRepository.findOpenedAt(userId, UsageWindowKind.WEEK).orElse(null));
    }

    public Map<UsageWindowKind, WindowState> states(UUID userId, LocalDateTime now) {
        Map<UsageWindowKind, WindowState> states = new EnumMap<>(UsageWindowKind.class);
        for (UsageWindowKind kind : UsageWindowKind.values()) {
            states.put(kind, WindowState.of(null, now, kind));
        }
        for (UsageWindow window : windowRepository.findByUserId(userId)) {
            states.put(window.getWindow(), WindowState.of(window.getOpenedAt(), now, window.getWindow()));
        }
        return states;
    }

    /**
     * Forces the reset of a window. Returns false when the user has no anchor yet: nothing was
     * shifted and a caller must not report a future reset moment.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean reset(UUID userId, UsageWindowKind kind, LocalDateTime now) {
        boolean shifted = windowRepository.shift(userId, kind, now) > 0;
        balanceRepository.zero(userId, kind, now);
        return shifted;
    }
}
