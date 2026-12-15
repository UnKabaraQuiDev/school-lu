package lu.kbra.school_lu.crop;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Transparency;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.swing.AbstractAction;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;

import lu.kbra.school_lu.common.Box;
import lu.kbra.school_lu.common.Rect;

final class PdfCanvas extends JPanel {
	private static final long serialVersionUID = -2358134437287513141L;

	record Selection(int box, int subtraction) {
	}

	interface Editor {
		void select(Selection selection);

		void draw(Rect bounds, boolean subtractive);

		void resize(Selection selection, Rect bounds);

		void delete();
	}

	private static final Color BOX_COLOR = new Color(0, 180, 95);
	private static final Color SUB_COLOR = new Color(235, 60, 65);
	private static final Color SUB_FILL = new Color(235, 60, 65, 60);
	private static final int MIN_BOX = 2;

	private final Editor editor;
	private PreviewLoader loader;
	private Path pdf;
	private PreviewLoader.Preview preview;
	private List<Box> boxes = List.of();
	private final Map<Integer, Rect> cropLayout = new LinkedHashMap<>();
	private Selection selected;
	private double zoom = 1, offsetX, offsetY;
	private Point anchor;
	private Point2D start;
	private int button;
	private Handle handle;
	private Rect drag;
	private BufferedImage resizeBackground;
	private boolean resizeBackgroundDirty = true;
	private Set<Integer> visible = Set.of();
	private float scale = PreviewLoader.PREVIEW_SCALE;

	PdfCanvas(final Editor editor) {
		this.editor = editor;
		this.setBackground(new Color(49, 52, 58));
		this.setFocusable(true);
		final var mouse = new MouseAdapter() {
			@Override
			public void mousePressed(final MouseEvent event) {
				PdfCanvas.this.startDrag(event);
			}

			@Override
			public void mouseDragged(final MouseEvent event) {
				PdfCanvas.this.moveDrag(event);
			}

			@Override
			public void mouseReleased(final MouseEvent event) {
				PdfCanvas.this.endDrag(event);
			}

			@Override
			public void mouseWheelMoved(final MouseWheelEvent event) {
				PdfCanvas.this.wheel(event);
			}

			@Override
			public void mouseMoved(final MouseEvent event) {
				final Handle hit = PdfCanvas.this.handleAt(event.getPoint());
				PdfCanvas.this.setCursor(hit == null ? Cursor.getDefaultCursor() : Cursor.getPredefinedCursor(hit.cursor));
			}
		};
		this.addMouseListener(mouse);
		this.addMouseMotionListener(mouse);
		this.addMouseWheelListener(mouse);
		this.addComponentListener(new ComponentAdapter() {
			@Override
			public void componentResized(final ComponentEvent event) {
				PdfCanvas.this.refresh();
			}
		});
		this.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "delete");
		this.getActionMap().put("delete", new AbstractAction() {
			@Override
			public void actionPerformed(final java.awt.event.ActionEvent event) {
				editor.delete();
			}
		});
	}

	void loader(final PreviewLoader loader) {
		this.loader = loader;
	}

	void show(final Path path, final PreviewLoader.Preview data, final List<Box> boxes, final boolean cached, final boolean reset) {
		this.pdf = path;
		this.preview = data;
		if (reset) {
			this.offsetX = this.offsetY = 0;
			this.clearGesture();
			this.selected = null;
		}
		this.updateBoxes(boxes, cached);
	}

	void updateBoxes(final List<Box> boxes, final boolean cached) {
		this.boxes = boxes;
		final boolean wasCached = this.cached();
		this.cropLayout.clear();
		if (this.preview != null && cached && PdfCanvas.sameGeometry(boxes, this.preview.boxes())) {
			double top = 20;
			for (final Box box : boxes) {
				final var image = this.preview.crops().get(box.index());
				if (image != null) {
					this.cropLayout.put(box.index(), new Rect(20, top, image.getWidth(), image.getHeight()));
					top += image.getHeight() + 20;
				}
			}
		}
		if (wasCached != this.cached()) {
			this.offsetX = this.offsetY = 0;
			this.clearGesture();
			this.resizeBackground = null;
		}
		this.refresh();
	}

	private static boolean sameGeometry(final List<Box> first, final List<Box> second) {
		if (first.size() != second.size()) {
			return false;
		}
		for (int i = 0; i < first.size(); i++) {
			final Box a = first.get(i), b = second.get(i);
			if (a.index() != b.index() || !PdfCanvas.sameBounds(a.bounds(), b.bounds())
					|| a.subtractions().size() != b.subtractions().size()) {
				return false;
			}
			for (int j = 0; j < a.subtractions().size(); j++) {
				if (!PdfCanvas.sameBounds(a.subtractions().get(j), b.subtractions().get(j))) {
					return false;
				}
			}
		}
		return true;
	}

	// The disk index rounds coordinates to four decimal places.
	private static boolean sameBounds(final Rect a, final Rect b) {
		final double epsilon = 0.0000501;
		return Math.abs(a.x() - b.x()) < epsilon && Math.abs(a.y() - b.y()) < epsilon && Math.abs(a.width() - b.width()) < epsilon
				&& Math.abs(a.height() - b.height()) < epsilon;
	}

	boolean cached() {
		return !this.cropLayout.isEmpty();
	}

	private void clearGesture() {
		this.anchor = null;
		this.drag = null;
		this.button = 0;
		this.handle = null;
		this.setCursor(Cursor.getDefaultCursor());
	}

	void select(final Selection selection, final boolean center) {
		this.selected = selection;
		if (center && selection != null) {
			final Box box = this.boxes.get(selection.box);
			final Rect target = this.cached() ? this.cropLayout.get(box.index()) : box.bounds();
			if (target != null) {
				this.offsetX = (target.x() + target.width() / 2) * this.zoom - this.getWidth() / 2.0;
				this.offsetY = (target.y() + target.height() / 2) * this.zoom - this.getHeight() / 2.0;
				this.refresh();
				return;
			}
		}
		this.repaint();
	}

	void pagesChanged() {
		this.resizeBackgroundDirty = true;
		this.repaint();
	}

	private void refresh() {
		this.resizeBackgroundDirty = true;
		double width = 0, height = 0;
		final Iterable<Rect> layout = this.cached() ? this.cropLayout.values()
				: this.preview == null ? List.of()
				: this.preview.pages();
		for (final Rect rect : layout) {
			width = Math.max(width, rect.right());
			height = rect.bottom();
		}
		final int margin = this.cached() ? 20 : 0;
		this.offsetX = Math.max(0, Math.min(this.offsetX, (width + margin) * this.zoom - this.getWidth()));
		this.offsetY = Math.max(0, Math.min(this.offsetY, (height + margin) * this.zoom - this.getHeight()));

		this.visible = new LinkedHashSet<>();
		if (this.preview != null && !this.cached()) {
			for (int i = 0; i < this.preview.pages().size(); i++) {
				if (this.onScreen(this.preview.pages().get(i))) {
					this.visible.add(i);
				}
			}
		}
		this.scale = this.zoom <= 1.5 ? PreviewLoader.PREVIEW_SCALE
				: this.zoom <= 2.5 ? 2.5f
				: 4;
		if (this.loader != null) {
			this.loader.visible(this.pdf, this.visible, this.scale);
		}
		this.repaint();
	}

	private boolean onScreen(final Rect rect) {
		return rect.bottom() * this.zoom > this.offsetY && rect.y() * this.zoom < this.offsetY + this.getHeight()
				&& rect.right() * this.zoom > this.offsetX && rect.x() * this.zoom < this.offsetX + this.getWidth();
	}

	@Override
	protected void paintComponent(final Graphics graphics) {
		super.paintComponent(graphics);
		if (this.preview == null) {
			return;
		}
		final Graphics2D g = (Graphics2D) graphics.create();
		try {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			if (this.cached()) {
				for (final Box box : this.boxes) {
					final Rect rect = this.cropLayout.get(box.index());
					if (rect != null && this.onScreen(rect)) {
						this.drawImage(g, rect, this.preview.crops().get(box.index()));
						if (this.selected != null && this.boxes.get(this.selected.box).index() == box.index()) {
							this.outline(g, rect, PdfCanvas.BOX_COLOR, 3);
						}
						this.label(g, rect, box);
					}
				}
				return;
			}
			this.paintPageBackground(g);
			for (int i = 0; i < this.boxes.size(); i++) {
				this.paintBox(g, i);
			}
			final Rect handled = this.selectedBounds();
			if (handled != null && this.handle == null) {
				for (final Handle candidate : Handle.values()) {
					final Point2D point = candidate.point(this.view(handled));
					final var square = new Rect(point.getX() - 3, point.getY() - 3, 6, 6).shape();
					g.setColor(Color.WHITE);
					g.fill(square);
					g.setColor(Color.DARK_GRAY);
					g.draw(square);
				}
			}
			if (this.drag != null && this.handle == null) {
				this.outline(g, this.drag, this.button == MouseEvent.BUTTON3 ? PdfCanvas.SUB_COLOR : PdfCanvas.BOX_COLOR, 2);
			}
		} finally {
			g.dispose();
		}
	}

	private void paintPageBackground(final Graphics2D g) {
		final var transform = g.getTransform();
		final double sx = transform.getScaleX();
		final double sy = transform.getScaleY();
		if (this.handle == null || sx <= 0 || sy <= 0 || this.getWidth() == 0 || this.getHeight() == 0) {
			this.paintPages(g);
			return;
		}

		// The viewport stays fixed during a resize. Reuse its scaled pages beneath the moving box.
		final int width = (int) Math.ceil(this.getWidth() * sx);
		final int height = (int) Math.ceil(this.getHeight() * sy);
		if (this.resizeBackground == null || this.resizeBackground.getWidth() != width || this.resizeBackground.getHeight() != height) {
			this.resizeBackground = g.getDeviceConfiguration().createCompatibleImage(width, height, Transparency.OPAQUE);
			this.resizeBackgroundDirty = true;
		}
		if (this.resizeBackgroundDirty) {
			final var background = this.resizeBackground.createGraphics();
			try {
				background.setColor(this.getBackground());
				background.fillRect(0, 0, width, height);
				background.setRenderingHints(g.getRenderingHints());
				background.scale(sx, sy);
				this.paintPages(background);
				this.resizeBackgroundDirty = false;
			} finally {
				background.dispose();
			}
		}
		g.drawImage(this.resizeBackground, AffineTransform.getScaleInstance(1 / sx, 1 / sy), null);
	}

	private void paintPages(final Graphics2D g) {
		for (final int page : this.visible) {
			final var rect = this.preview.pages().get(page);
			final var screen = this.view(rect).shape().getBounds();
			if (!g.hitClip(screen.x, screen.y, screen.width, screen.height)) {
				continue;
			}
			final var image = this.loader.image(this.pdf, this.preview, page, this.scale);
			this.drawImage(g, rect, image);
			if (image == null && this.loader.pageError(this.pdf, page, this.scale) != null) {
				g.setColor(Color.DARK_GRAY);
				g.drawString("Could not render page " + (page + 1), (float) screen.x + 14, (float) screen.y + 22);
			}
		}
	}

	private void paintBox(final Graphics2D g, final int position) {
		final Box box = this.boxes.get(position);
		final boolean active = this.selected != null && this.selected.box == position;
		final Rect bounds = active && this.selected.subtraction < 0 && this.handle != null && this.drag != null ? this.drag : box.bounds();
		if (this.onScreen(bounds)) {
			this.outline(g, bounds, PdfCanvas.BOX_COLOR, active ? 3 : 2);
			this.label(g, bounds, box);
		}
		for (int i = 0; i < box.subtractions().size(); i++) {
			final boolean chosen = active && this.selected.subtraction == i;
			final Rect subtraction = chosen && this.handle != null && this.drag != null ? this.drag : box.subtractions().get(i);
			if (!this.onScreen(subtraction)) {
				continue;
			}
			g.setColor(PdfCanvas.SUB_FILL);
			g.fill(this.view(subtraction).shape());
			this.outline(g, subtraction, PdfCanvas.SUB_COLOR, chosen ? 3 : 2);
		}
	}

	private void drawImage(final Graphics2D g, final Rect bounds, final BufferedImage image) {
		final Rect rect = this.view(bounds);
		g.setColor(Color.WHITE);
		g.fill(rect.shape());
		if (image != null) {
			final var transform = AffineTransform.getTranslateInstance(rect.x(), rect.y());
			transform.scale(rect.width() / image.getWidth(), rect.height() / image.getHeight());
			g.drawImage(image, transform, null);
		}
	}

	private void outline(final Graphics2D g, final Rect rect, final Color color, final int width) {
		g.setColor(color);
		g.setStroke(new BasicStroke(width));
		g.draw(this.view(rect).shape());
	}

	private void label(final Graphics2D g, final Rect rect, final Box box) {
		final Rect screen = this.view(rect);
		final String label = PdfCanvas.boxLabel(box);
		final float x = (float) screen.x(), y = (float) screen.y();
		g.setColor(PdfCanvas.BOX_COLOR);
		g.fill(new Rect(x, y - 18, g.getFontMetrics().stringWidth(label) + 10, 18).shape());
		g.setColor(Color.BLACK);
		g.drawString(label, x + 5, y - 4);
	}

	private static String boxLabel(final Box box) {
		return box.index() + ": " + box.name();
	}

	private Rect view(final Rect rect) {
		return new Rect(rect.x() * this.zoom - this.offsetX,
				rect.y() * this.zoom - this.offsetY,
				rect.width() * this.zoom,
				rect.height() * this.zoom);
	}

	private Point2D document(final Point point) {
		return new Point2D.Double((point.x + this.offsetX) / this.zoom, (point.y + this.offsetY) / this.zoom);
	}

	private Rect selectedBounds() {
		if (this.selected == null || this.cached() || this.selected.box >= this.boxes.size()) {
			return null;
		}
		final Box box = this.boxes.get(this.selected.box);
		return this.selected.subtraction < 0 ? box.bounds() : box.subtractions().get(this.selected.subtraction);
	}

	private enum Handle {
		NW(0, 0, Cursor.NW_RESIZE_CURSOR),
		N(.5, 0, Cursor.N_RESIZE_CURSOR),
		NE(1, 0, Cursor.NE_RESIZE_CURSOR),
		W(0, .5, Cursor.W_RESIZE_CURSOR),
		E(1, .5, Cursor.E_RESIZE_CURSOR),
		SW(0, 1, Cursor.SW_RESIZE_CURSOR),
		S(.5, 1, Cursor.S_RESIZE_CURSOR),
		SE(1, 1, Cursor.SE_RESIZE_CURSOR);

		final double x, y;
		final int cursor;

		Handle(final double x, final double y, final int cursor) {
			this.x = x;
			this.y = y;
			this.cursor = cursor;
		}

		Point2D point(final Rect rect) {
			return new Point2D.Double(rect.x() + rect.width() * this.x, rect.y() + rect.height() * this.y);
		}

		Rect resize(final Rect rect, final Point2D point) {
			final double left = this.x == 0 ? point.getX() : rect.x();
			final double right = this.x == 1 ? point.getX() : rect.right();
			final double top = this.y == 0 ? point.getY() : rect.y();
			final double bottom = this.y == 1 ? point.getY() : rect.bottom();
			return new Rect(Math.min(left, right),
					Math.min(top, bottom),
					Math.max(PdfCanvas.MIN_BOX, Math.abs(right - left)),
					Math.max(PdfCanvas.MIN_BOX, Math.abs(bottom - top)));
		}
	}

	private Handle handleAt(final Point point) {
		final Rect bounds = this.selectedBounds();
		if (bounds != null) {
			final Rect screen = this.view(bounds);
			Handle closest = null;
			double distance = 10;
			for (final Handle candidate : Handle.values()) {
				final double d = candidate.point(screen).distance(point);
				if (d < distance) {
					closest = candidate;
					distance = d;
				}
			}
			return closest;
		}
		return null;
	}

	private Selection hit(final Point2D point) {
		if (!this.cached()) {
			for (int i = this.boxes.size() - 1; i >= 0; i--) {
				final List<Rect> subs = this.boxes.get(i).subtractions();
				for (int j = subs.size() - 1; j >= 0; j--) {
					if (subs.get(j).shape().contains(point)) {
						return new Selection(i, j);
					}
				}
			}
		}
		for (int i = this.boxes.size() - 1; i >= 0; i--) {
			final Box box = this.boxes.get(i);
			final Rect rect = this.cached() ? this.cropLayout.get(box.index()) : box.bounds();
			if (rect != null && rect.shape().contains(point)) {
				return new Selection(i, -1);
			}
		}
		return null;
	}

	private void startDrag(final MouseEvent event) {
		this.requestFocusInWindow();
		if (this.button != 0 || this.preview == null || event.getButton() > MouseEvent.BUTTON3) {
			return;
		}
		if (SwingUtilities.isMiddleMouseButton(event)) {
			this.button = event.getButton();
			this.anchor = event.getPoint();
			this.setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
			return;
		}
		if (SwingUtilities.isLeftMouseButton(event)) {
			this.handle = this.handleAt(event.getPoint());
			if (this.handle == null) {
				final Selection hit = this.hit(this.document(event.getPoint()));
				this.editor.select(hit);
				if (hit != null) {
					return;
				}
			}
		}
		if (!this.cached() && this.preview.pdfError() == null && !this.preview.pages().isEmpty()) {
			this.button = event.getButton();
			this.start = this.document(event.getPoint());
			if (this.handle == null) {
				this.setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
			}
		}
	}

	private void moveDrag(final MouseEvent event) {
		if (this.button == MouseEvent.BUTTON2) {
			this.offsetX += this.anchor.x - event.getX();
			this.offsetY += this.anchor.y - event.getY();
			this.anchor = event.getPoint();
			this.refresh();
		} else if (this.button != 0) {
			final Point2D point = this.document(event.getPoint());
			final Rect previous = this.drag;
			final Rect original = this.handle == null ? null : this.selectedBounds();
			if (this.handle != null && original == null) {
				this.clearGesture();
				this.repaint();
				return;
			}
			this.drag = original != null ? this.handle.resize(original, point)
					: new Rect(Math.min(this.start.getX(), point.getX()),
							Math.min(this.start.getY(), point.getY()),
							Math.abs(this.start.getX() - point.getX()),
							Math.abs(this.start.getY() - point.getY()));
			if (!this.drag.equals(previous)) {
				final String label = original != null && this.selected.subtraction < 0
						? PdfCanvas.boxLabel(this.boxes.get(this.selected.box))
						: "";
				final Rectangle dirty = this.dragArea(this.drag, label);
				final Rect old = previous == null ? original : previous;
				if (old != null) {
					dirty.add(this.dragArea(old, label));
				}
				this.repaint(dirty);
			}
		}
	}

	private Rectangle dragArea(final Rect bounds, final String label) {
		final Rect screen = this.view(bounds);
		final Rectangle area = screen.shape().getBounds();
		if (!label.isEmpty()) {
			area.add(new Rectangle((int) Math.floor(screen.x()),
					(int) Math.floor(screen.y()) - 18,
					this.getFontMetrics(this.getFont()).stringWidth(label) + 11,
					19));
		}
		area.grow(6, 6);
		return area;
	}

	private void endDrag(final MouseEvent event) {
		if (this.button == 0 || this.button != event.getButton()) {
			return;
		}
		if (this.button != MouseEvent.BUTTON2 && (this.drag != null || this.handle == null)) {
			this.moveDrag(event);
		}
		final Rect bounds = this.drag;
		final Handle resized = this.handle;
		final boolean subtractive = this.button == MouseEvent.BUTTON3;
		this.clearGesture();
		if (bounds != null && bounds.width() >= PdfCanvas.MIN_BOX && bounds.height() >= PdfCanvas.MIN_BOX) {
			if (resized != null) {
				this.editor.resize(this.selected, bounds);
			} else {
				this.editor.draw(bounds, subtractive);
			}
		}
		this.repaint();
	}

	private void wheel(final MouseWheelEvent event) {
		final double steps = event.getPreciseWheelRotation();
		if (event.isControlDown()) {
			final Point2D pivot = this.document(event.getPoint());
			this.zoom = Math.max(.15, Math.min(5, this.zoom * Math.pow(1.15, -steps)));
			this.offsetX = pivot.getX() * this.zoom - event.getX();
			this.offsetY = pivot.getY() * this.zoom - event.getY();
		} else if (event.isShiftDown()) {
			this.offsetX += 120 * steps;
		} else {
			this.offsetY += 120 * steps;
		}
		this.refresh();
	}
}
