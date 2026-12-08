package lu.kbra.school_lu.swing;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

import lu.kbra.school_lu.Box;
import lu.kbra.school_lu.Rect;
import lu.kbra.school_lu.swing.Draft;

import static org.junit.jupiter.api.Assertions.*;

class DraftTest {
    @Test
    void failedAndSuccessfulSavesKeepNewerEdits() {
        var bounds = new Rect(0, 0, 20, 20);
        var first = Box.next(List.of(), bounds);
        var second = Box.next(List.of(first), bounds);
        var draft = new Draft(List.of());
        draft.boxes = List.of(first);
        draft.active = new Draft.Save(Path.of("exam.pdf"), draft.boxes, true);
        draft.boxes = List.of(first, second);

        draft.complete(false);
        assertEquals(List.of(first), draft.failed.boxes());
        assertEquals(List.of(first, second), draft.boxes);
        assertTrue(draft.dirty());

        draft.active = new Draft.Save(Path.of("exam.pdf"), draft.boxes, true);
        draft.boxes = List.of(first);
        draft.complete(true);
        assertEquals(List.of(first, second), draft.saved);
        assertEquals(List.of(first), draft.boxes);
        assertTrue(draft.dirty());
    }

    @Test
    void queuedSaveUsesItsOwnSnapshotAfterFailure() {
        var box = Box.next(List.of(), new Rect(0, 0, 20, 20));
        var draft = new Draft(List.of());
        draft.active = new Draft.Save(Path.of("exam.pdf"), draft.boxes, true);
        draft.boxes = List.of(box);
        var latest = new Draft.Save(Path.of("exam.pdf"), draft.boxes, false);
        draft.queued = latest;

        draft.complete(false);
        assertNull(draft.failed);
        assertSame(latest, draft.active);
        assertFalse(draft.dirty());

        draft.complete(true);
        assertNull(draft.active);
        assertFalse(draft.dirty());
        assertEquals(List.of(box), draft.saved);
    }
}
