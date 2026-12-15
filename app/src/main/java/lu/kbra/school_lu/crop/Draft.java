package lu.kbra.school_lu.crop;

import java.nio.file.Path;
import java.util.List;

import lu.kbra.school_lu.common.Box;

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

	Draft(final List<Box> boxes) {
		this.saved = this.boxes = List.copyOf(boxes);
	}

	boolean dirty() {
		return !this.boxes.equals(this.reference()) || this.failed != null;
	}

	void discard() {
		this.boxes = this.reference();
		this.failed = null;
	}

	private List<Box> reference() {
		if (this.queued != null) {
			return this.queued.boxes();
		}
		return this.active == null ? this.saved : this.active.boxes();
	}

	void complete(final boolean success) {
		if (success) {
			this.saved = this.active.boxes();
			this.refreshImages |= this.active.images();
		}
		this.failed = success || this.queued != null ? null : this.active;
		this.active = this.queued;
		this.queued = null;
	}
}
