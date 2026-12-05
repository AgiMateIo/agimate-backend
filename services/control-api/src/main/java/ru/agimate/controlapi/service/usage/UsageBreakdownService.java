package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.projections.BreakdownRow;
import ru.agimate.controlapi.database.repositories.UsageQueryRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** The journal cut for the usage breakdown: one query per grouping, own usage only. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UsageBreakdownService {

    private final UsageQueryRepository queryRepository;

    public List<BreakdownRow> breakdown(BreakdownGroup group, UUID userId, LocalDateTime from) {
        return switch (group) {
            case AGENT -> queryRepository.byAgent(userId, from);
            case MODEL -> queryRepository.byModel(userId, from);
            case CONNECTION -> queryRepository.byConnection(userId, from);
        };
    }
}
