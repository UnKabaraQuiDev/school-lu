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
		controls.add(field);
		controls.add(rerun);
		controls.setVisible(false);
		field.setToolTipText("Choose a field and draw a box, drag inside to move or drag the lower right corner to resize.");
		field.addActionListener(event -> refresh());
		rerun.addActionListener(event -> scan.accept(selected(), boxes.get(selected())));
		sheet.addMouseListener(this);
		sheet.addMouseMotionListener(this);
	}

	void show(final ExamOcr.Result result, final Field changed) {
		if (result == null) {
			boxes.clear();
			anchor = null;
		} else if (changed == null) {
			// A user may already be drawing a box while the header scan finishes.
			boxes.putIfAbsent(Field.DATE, result.dateBox());
			boxes.putIfAbsent(Field.SECTIONS, result.sectionBox());
		} else {
			boxes.put(changed, changed == Field.DATE ? result.dateBox() : result.sectionBox());
		}
		controls.setVisible(result != null);
		refresh();
	}

	void page(final int index) {
		page = index;
		area = null;
		anchor = null;
		refresh();
	}

	private Field selected() {
		return (Field) field.getSelectedItem();
	}

	private void refresh() {
		final Box box = boxes.get(selected());
		rerun.setEnabled(box != null && box.page() == page);
		sheet.repaint();
	}

	void paint(final Graphics2D g, final Rectangle image) {
		area = image;
		for (final Field kind : Field.values()) {
			final Box box = boxes.get(kind);
			if (box == null || box.page() != page)
				continue;
			final Rectangle r = box.pixels(area);
			g.setColor(kind == Field.DATE ? new Color(0, 115, 215) : new Color(189, 71, 0));
			g.setStroke(new BasicStroke(kind == selected() ? 2 : 1));
			g.draw(r);
			g.fillRect(r.x + r.width - 5, r.y + r.height - 5, 10, 10);
		}
	}

	@Override
	public void mousePressed(final MouseEvent event) {
		if (!controls.isVisible() || area == null || !area.contains(event.getPoint()))
			return;
		anchor = event.getPoint();
		original = null;
		for (final Field kind : Field.values()) {
			final Box box = boxes.get(kind);
			if (box == null || box.page() != page)
				continue;
			final Rectangle r = box.pixels(area);
			resize = anchor.distance(r.getMaxX(), r.getMaxY()) <= 10;
			if (resize || r.contains(anchor)) {
				field.setSelectedItem(kind);
				original = r;
				break;
			}
		}
	}

	@Override
	public void mouseDragged(final MouseEvent event) {
		if (anchor == null)
			return;
		final Point point = event.getPoint();
		final Rectangle r;
		if (original == null) {
			r = new Rectangle(anchor);
			r.add(point);
		} else if (resize) {
			r = new Rectangle(original.x, original.y, point.x - original.x, point.y - original.y);
		} else {
			r = new Rectangle(original);
			r.x = Math.max(area.x, Math.min(original.x + point.x - anchor.x, area.x + area.width - r.width));
			r.y = Math.max(area.y, Math.min(original.y + point.y - anchor.y, area.y + area.height - r.height));
		}
		final Rectangle clipped = r.intersection(area);
		if (clipped.width >= 5 && clipped.height >= 5) {
			boxes.put(selected(), Box.from(page, clipped, area));
			refresh();
		}
	}

	@Override
	public void mouseReleased(final MouseEvent event) {
		anchor = null;
	}
}
