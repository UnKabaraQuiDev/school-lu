package lu.kbra.school_lu.swing;

import java.nio.file.Path;
import java.util.List;

import lu.kbra.school_lu.Box;

final class Draft {
    record Save(Path pdf, List<Box> boxes, boolean images) {
        Save {
            boxes = List.copyOf(boxes);
        }
    }

    List<Box> saved;
    List<Box> boxes;
    Save active;
    Save queued;
    Save failed;
    boolean refreshImages;

    Draft(List<Box> boxes) {
        this.saved = this.boxes = List.copyOf(boxes);
    }

    boolean dirty() {
        return !boxes.equals(reference()) || failed != null;
    }

    void discard() {
        boxes = reference();
        failed = null;
    }

    private List<Box> reference() {
        if (queued != null) {
            return queued.boxes();
        }
        return active == null ? saved : active.boxes();
    }

    void complete(boolean success) {
        if (success) {
            saved = active.boxes();
            refreshImages |= active.images();
        }
        failed = success || queued != null ? null : active;
        active = queued;
        queued = null;
    }
}
