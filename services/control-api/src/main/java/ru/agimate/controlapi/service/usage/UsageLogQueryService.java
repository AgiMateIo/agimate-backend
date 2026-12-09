package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.common.rest.PageRequests;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.controlapi.controller.manage.dto.usage.UsageLogRowResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.UsageLogSortField;
import ru.agimate.controlapi.controller.manage.dto.usage.UsagePayerFilter;
import ru.agimate.controlapi.database.repositories.UsageLogRepository;

import java.time.LocalDateTime;
import java.util.UUID;

/** A page of the usage journal for the admin: optional filters over the whole log, not one user's. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UsageLogQueryService {

    private final UsageLogRepository repository;

    public Page<UsageLogRowResponse> rows(UsagePayerFilter payer,
                                          UUID userId,
                                          UUID agentId,
                                          LocalDateTime from,
                                          LocalDateTime to,
                                          UsageLogSortField sort,
                                          Sort.Direction direction,
                                          int page,
                                          int size) {
        if (from != null && to != null && !from.isBefore(to)) {
            throw new BadRequestStatusException("The period start must be before its end");
        }
        return repository.findForAdmin(payer.toPayer(), userId, agentId, from, to,
                        PageRequests.of(page, size, sort.sort(direction)))
                .map(UsageLogRowResponse::from);
    }
}
