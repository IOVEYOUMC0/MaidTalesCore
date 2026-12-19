package io.github.tlm.folia.api.paper;

import java.util.Optional;
import java.util.UUID;

/** Immutable snapshot. A missing owner indicates an untamed maid. Never use a cached snapshot for authorization. */
public record MaidView(UUID id, Optional<UUID> ownerId, String taskId, String modelId,
                       int favorability, int experience, boolean sitting, boolean sleeping) {}
