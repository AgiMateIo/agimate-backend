package ru.agimate.controlapi.controller.manage.dto.usage;

import ru.agimate.controlapi.database.enums.UsagePayer;

/**
 * The request names {@link #ALL} to drop the payer filter; the service and the query only ever see a
 * {@link UsagePayer} or {@code null}.
 */
public enum UsagePayerFilter {
    PLATFORM,
    USER,
    ALL;

    public UsagePayer toPayer() {
        return switch (this) {
            case PLATFORM -> UsagePayer.PLATFORM;
            case USER -> UsagePayer.USER;
            case ALL -> null;
        };
    }
}
