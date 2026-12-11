package ru.ruscrafting.onboarding.api;

import org.junit.jupiter.api.Test;
import ru.ruscrafting.onboarding.api.OnboardingBuildStatusService.Snapshot;
import ru.ruscrafting.onboarding.api.OnboardingBuildStatusService.State;

import static org.junit.jupiter.api.Assertions.*;

class OnboardingBuildStatusServiceTest {
    @Test
    void snapshotKeepsTheExactAnchorAndRejectsAnUnusableWorld() {
        var project = new Snapshot(State.PAUSED, "survival", -17, 16);
        assertEquals(-17, project.blockX());
        assertEquals(16, project.blockZ());
        assertEquals(State.PAUSED, project.state());
        for (String invalid : new String[] {" ", "world\n", "a".repeat(129)}) {
            assertThrows(IllegalArgumentException.class, () -> new Snapshot(State.COMPLETED, invalid, 0, 0));
        }
        assertThrows(NullPointerException.class, () -> new Snapshot(null, "survival", 0, 0));
    }
}
