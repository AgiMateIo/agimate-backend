package ru.agimate.controlapi.service.usage.plan;

import ru.agimate.common.rest.error.BadRequestStatusException;

import java.time.Duration;
import java.time.LocalDateTime;

public record UsagePeriod(LocalDateTime from, LocalDateTime to) {

    public static final Duration DEFAULT_SPAN = Duration.ofDays(30);

    public static UsagePeriod resolve(LocalDateTime from, LocalDateTime to, LocalDateTime now,
                                      Duration maxLength) {
        LocalDateTime end = to != null ? to : now;
        LocalDateTime start = from != null ? from : end.minus(DEFAULT_SPAN);
        if (!start.isBefore(end)) {
            throw new BadRequestStatusException("The period start must be before its end");
        }
        if (Duration.between(start, end).compareTo(maxLength) > 0) {
            throw new BadRequestStatusException("The period must not exceed "
                    + maxLength.toDays() + " days");
        }
        return new UsagePeriod(start, end);
    }
}
