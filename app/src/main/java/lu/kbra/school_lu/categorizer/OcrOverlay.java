package lu.kbra.school_lu.categorizer;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.EnumMap;
import java.util.function.BiConsumer;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JPanel;

import lu.kbra.school_lu.categorizer.ExamOcr.Box;
import lu.kbra.school_lu.categorizer.ExamOcr.Field;

final class OcrOverlay extends MouseAdapter {
	final JPanel controls = new JPanel(new FlowLayout(FlowLayout.CENTER, 4, 0));
	private final JComboBox<Field> field = new JComboBox<>(Field.values());
	private final JButton rerun = new JButton("Rerun OCR");
	private final EnumMap<Field, Box> boxes = new EnumMap<>(Field.class);
	private final JComponent sheet;
	private Rectangle area;
	private int page;
	private Point anchor;
	private Rectangle original;
	private boolean resize;

	OcrOverlay(final JComponent sheet, final BiConsumer<Field, Box> scan) {
		this.sheet = sheet;
		this.controls.add(this.field);
		this.controls.add(this.rerun);
		this.controls.setVisible(false);
		this.field.setToolTipText("Choose a field and draw a box, drag inside to move or drag the lower right corner to resize.");
		this.field.addActionListener(event -> this.refresh());
		this.rerun.addActionListener(event -> scan.accept(this.selected(), this.boxes.get(this.selected())));
		sheet.addMouseListener(this);
		sheet.addMouseMotionListener(this);
	}

	void show(final ExamOcr.Result result, final Field changed) {
		if (result == null) {
			this.boxes.clear();
			this.anchor = null;
		} else if (changed == null) {
			// A user may already be drawing a box while the header scan finishes.
			this.boxes.putIfAbsent(Field.DATE, result.dateBox());
			this.boxes.putIfAbsent(Field.SECTIONS, result.sectionBox());
		} else {
			this.boxes.put(changed, changed == Field.DATE ? result.dateBox() : result.sectionBox());
		}
		this.controls.setVisible(result != null);
		this.refresh();
	}

	void page(final int index) {
		this.page = index;
		this.area = null;
		this.anchor = null;
		this.refresh();
	}

	private Field selected() {
		return (Field) this.field.getSelectedItem();
	}

	private void refresh() {
		final Box box = this.boxes.get(this.selected());
		this.rerun.setEnabled(box != null && box.page() == this.page);
		this.sheet.repaint();
	}

	void paint(final Graphics2D g, final Rectangle image) {
		this.area = image;
		for (final Field kind : Field.values()) {
			final Box box = this.boxes.get(kind);
			if (box == null || box.page() != this.page) {
				continue;
			}
			final Rectangle r = box.pixels(this.area);
			g.setColor(kind == Field.DATE ? new Color(0, 115, 215) : new Color(189, 71, 0));
			g.setStroke(new BasicStroke(kind == this.selected() ? 2 : 1));
			g.draw(r);
			g.fillRect(r.x + r.width - 5, r.y + r.height - 5, 10, 10);
		}
	}

	@Override
	public void mousePressed(final MouseEvent event) {
		if (!this.controls.isVisible() || this.area == null || !this.area.contains(event.getPoint())) {
			return;
		}
		this.anchor = event.getPoint();
		this.original = null;
		for (final Field kind : Field.values()) {
			final Box box = this.boxes.get(kind);
			if (box == null || box.page() != this.page) {
				continue;
			}
			final Rectangle r = box.pixels(this.area);
			this.resize = this.anchor.distance(r.getMaxX(), r.getMaxY()) <= 10;
			if (this.resize || r.contains(this.anchor)) {
				this.field.setSelectedItem(kind);
				this.original = r;
				break;
			}
		}
	}

	@Override
	public void mouseDragged(final MouseEvent event) {
		if (this.anchor == null) {
			return;
		}
		final Point point = event.getPoint();
		final Rectangle r;
		if (this.original == null) {
			r = new Rectangle(this.anchor);
			r.add(point);
		} else if (this.resize) {
			r = new Rectangle(this.original.x, this.original.y, point.x - this.original.x, point.y - this.original.y);
		} else {
			r = new Rectangle(this.original);
			r.x = Math.max(this.area.x, Math.min(this.original.x + point.x - this.anchor.x, this.area.x + this.area.width - r.width));
			r.y = Math.max(this.area.y, Math.min(this.original.y + point.y - this.anchor.y, this.area.y + this.area.height - r.height));
		}
		final Rectangle clipped = r.intersection(this.area);
		if (clipped.width >= 5 && clipped.height >= 5) {
			this.boxes.put(this.selected(), Box.from(this.page, clipped, this.area));
			this.refresh();
		}
	}

	@Override
	public void mouseReleased(final MouseEvent event) {
		this.anchor = null;
	}
}
