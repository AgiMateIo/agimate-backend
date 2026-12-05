package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import ru.agimate.controlapi.database.entities.LlmProvider;
import ru.agimate.controlapi.database.entities.PlatformLlm;
import ru.agimate.controlapi.database.repositories.LlmProviderRepository;
import ru.agimate.controlapi.database.repositories.PlatformLlmRepository;

import java.util.List;
import java.util.UUID;

/**
 * The providers the platform pays for: every {@code platform_llms} binding whose provider is still
 * enabled. A resource quota of a model purpose is summed over this set, so disabling a platform
 * provider stops counting its spend against the purpose — the mirrored behaviour of the resolver,
 * which would no longer choose it.
 */
@Component
@RequiredArgsConstructor
public class PlatformLlmProviders {

    private final PlatformLlmRepository platformLlmRepository;
    private final LlmProviderRepository llmProviderRepository;

    public List<UUID> enabledProviderIds() {
        List<UUID> ids = platformLlmRepository.findAllByOrderByPurposeAscPriorityAsc().stream()
                .map(PlatformLlm::getLlmProviderId)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        return llmProviderRepository.findAllByIdIn(ids).stream()
                .filter(LlmProvider::isEnabled)
                .map(LlmProvider::getId)
                .toList();
    }
}
