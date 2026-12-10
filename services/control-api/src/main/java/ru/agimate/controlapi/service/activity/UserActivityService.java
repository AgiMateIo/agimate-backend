package ru.agimate.controlapi.service.activity;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.repositories.UserActivityRepository;

import java.time.LocalDateTime;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UserActivityService {

    private final UserActivityRepository userActivityRepository;

    public boolean isSuspended(UUID userId) {
        return userActivityRepository.existsByUserIdAndSuspendedAtIsNotNull(userId);
    }

    @Transactional
    public void touchAll(UUID[] userIds, LocalDateTime[] times, LocalDateTime now) {
        userActivityRepository.touchAll(userIds, times, now);
    }
}
