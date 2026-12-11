package ru.ruscrafting.onboarding.api;

import java.util.Objects;
import java.util.UUID;

/**
 * Optional ArcBuilder projection published through Bukkit ServicesManager.
 * Read on the Paper thread from durable, already loaded build-book state only.
 * Never scan projects, perform I/O or start a build for a lookup.
 */
public interface OnboardingBuildStatusService {
    enum State { ACTIVE, WAITING_MATERIALS, WAITING_OUTPUT_SPACE, PAUSED, RECOVERY_REQUIRED, COMPLETED, CANCELLED }

    /** Same anchor as the progress event. COMPLETED requires a finalized construction. */
    record Snapshot(State state, String world, int blockX, int blockZ) {
        public Snapshot {
            Objects.requireNonNull(state, "state");
            if (world.isBlank() || world.length() > 128 || world.chars().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException("Invalid construction world");
        }
    }

    /** Null for unknown, non-local, unavailable, foreign or instant-build operations. */
    Snapshot lookup(UUID playerId, UUID operationId);
}
