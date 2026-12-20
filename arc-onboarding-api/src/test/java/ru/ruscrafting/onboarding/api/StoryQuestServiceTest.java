package ru.ruscrafting.onboarding.api;

import org.junit.jupiter.api.Test;
import ru.ruscrafting.onboarding.api.StoryQuestService.Quest;
import ru.ruscrafting.onboarding.api.StoryQuestService.Status;

import static org.junit.jupiter.api.Assertions.*;

class StoryQuestServiceTest {
    @Test
    void onlyActiveQuestsCanBeTracked() {
        assertTrue(home(Status.ACTIVE, 1, true).tracked());
        assertFalse(home(Status.AVAILABLE, 0, false).tracked());
        assertFalse(home(Status.COMPLETED, 4, false).tracked());
        assertThrows(IllegalArgumentException.class, () -> home(Status.AVAILABLE, 0, true));
        assertThrows(IllegalArgumentException.class, () -> home(Status.COMPLETED, 4, true));
    }

    @Test
    void journalRejectsProgressOutsideTheQuest() {
        assertThrows(IllegalArgumentException.class, () -> home(Status.ACTIVE, -1, false));
        assertThrows(IllegalArgumentException.class, () -> home(Status.ACTIVE, 5, false));
    }

    private Quest home(Status status, int completed, boolean tracked) {
        return new Quest("first_home", "Первый дом", "", "", completed, 4, status, tracked);
    }
}
