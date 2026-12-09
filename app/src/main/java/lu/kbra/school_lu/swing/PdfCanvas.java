package lu.kbra.school_lu.swing;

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

import lu.kbra.school_lu.Box;
import lu.kbra.school_lu.Rect;

final class PdfCanvas extends JPanel {
    record Selection(int box, int subtraction) {}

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

    PdfCanvas(Editor editor) {
        this.editor = editor;
        setBackground(new Color(49, 52, 58));
        setFocusable(true);
        var mouse = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent event) { startDrag(event); }
            @Override public void mouseDragged(MouseEvent event) { moveDrag(event); }
            @Override public void mouseReleased(MouseEvent event) { endDrag(event); }
            @Override public void mouseWheelMoved(MouseWheelEvent event) { wheel(event); }
            @Override public void mouseMoved(MouseEvent event) {
                Handle hit = handleAt(event.getPoint());
                setCursor(hit == null ? Cursor.getDefaultCursor() : Cursor.getPredefinedCursor(hit.cursor));
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
        addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent event) { refresh(); }
        });
        getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "delete");
        getActionMap().put("delete", new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent event) { editor.delete(); }
        });
    }

    void loader(PreviewLoader loader) { this.loader = loader; }

    void show(Path path, PreviewLoader.Preview data, List<Box> boxes, boolean cached, boolean reset) {
        this.pdf = path;
        this.preview = data;
        if (reset) {
            offsetX = offsetY = 0;
            clearGesture();
            selected = null;
        }
        updateBoxes(boxes, cached);
    }

    void updateBoxes(List<Box> boxes, boolean cached) {
        this.boxes = boxes;
        boolean wasCached = cached();
        cropLayout.clear();
        if (preview != null && cached && sameGeometry(boxes, preview.boxes())) {
            double top = 20;
            for (Box box : boxes) {
                var image = preview.crops().get(box.index());
                if (image != null) {
                    cropLayout.put(box.index(), new Rect(20, top, image.getWidth(), image.getHeight()));
                    top += image.getHeight() + 20;
                }
            }
        }
        if (wasCached != cached()) {
            offsetX = offsetY = 0;
            clearGesture();
            resizeBackground = null;
        }
        refresh();
    }

    private static boolean sameGeometry(List<Box> first, List<Box> second) {
        if (first.size() != second.size()) {
            return false;
        }
        for (int i = 0; i < first.size(); i++) {
            Box a = first.get(i), b = second.get(i);
            if (a.index() != b.index() || !sameBounds(a.bounds(), b.bounds())
                    || a.subtractions().size() != b.subtractions().size()) {
                return false;
            }
            for (int j = 0; j < a.subtractions().size(); j++) {
                if (!sameBounds(a.subtractions().get(j), b.subtractions().get(j))) {
                    return false;
                }
            }
        }
        return true;
    }

    // The disk index rounds coordinates to four decimal places.
    private static boolean sameBounds(Rect a, Rect b) {
        double epsilon = 0.0000501;
        return Math.abs(a.x() - b.x()) < epsilon && Math.abs(a.y() - b.y()) < epsilon
                && Math.abs(a.width() - b.width()) < epsilon && Math.abs(a.height() - b.height()) < epsilon;
    }

    boolean cached() { return !cropLayout.isEmpty(); }

    private void clearGesture() {
        anchor = null;
        drag = null;
        button = 0;
        handle = null;
        setCursor(Cursor.getDefaultCursor());
    }

    void select(Selection selection, boolean center) {
        selected = selection;
        if (center && selection != null) {
            Box box = boxes.get(selection.box);
            Rect target = cached() ? cropLayout.get(box.index()) : box.bounds();
            if (target != null) {
                offsetX = (target.x() + target.width() / 2) * zoom - getWidth() / 2.0;
                offsetY = (target.y() + target.height() / 2) * zoom - getHeight() / 2.0;
                refresh();
                return;
            }
        }
        repaint();
    }

    void pagesChanged() {
        resizeBackgroundDirty = true;
        repaint();
    }

    private void refresh() {
        resizeBackgroundDirty = true;
        double width = 0, height = 0;
        Iterable<Rect> layout = cached() ? cropLayout.values() : preview == null ? List.of() : preview.pages();
        for (Rect rect : layout) {
            width = Math.max(width, rect.right());
            height = rect.bottom();
        }
        int margin = cached() ? 20 : 0;
        offsetX = Math.max(0, Math.min(offsetX, (width + margin) * zoom - getWidth()));
        offsetY = Math.max(0, Math.min(offsetY, (height + margin) * zoom - getHeight()));

        visible = new LinkedHashSet<>();
        if (preview != null && !cached()) {
            for (int i = 0; i < preview.pages().size(); i++) {
                if (onScreen(preview.pages().get(i))) {
                    visible.add(i);
                }
            }
        }
        scale = zoom <= 1.5 ? PreviewLoader.PREVIEW_SCALE : zoom <= 2.5 ? 2.5f : 4;
        if (loader != null) {
            loader.visible(pdf, visible, scale);
        }
        repaint();
    }

    private boolean onScreen(Rect rect) {
        return rect.bottom() * zoom > offsetY && rect.y() * zoom < offsetY + getHeight()
                && rect.right() * zoom > offsetX && rect.x() * zoom < offsetX + getWidth();
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        if (preview == null) {
            return;
        }
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            if (cached()) {
                for (Box box : boxes) {
                    Rect rect = cropLayout.get(box.index());
                    if (rect != null && onScreen(rect)) {
                        drawImage(g, rect, preview.crops().get(box.index()));
                        if (selected != null && boxes.get(selected.box).index() == box.index()) {
                            outline(g, rect, BOX_COLOR, 3);
                        }
                        label(g, rect, box);
                    }
                }
                return;
            }
            paintPageBackground(g);
            for (int i = 0; i < boxes.size(); i++) {
                paintBox(g, i);
            }
            Rect handled = selectedBounds();
            if (handled != null && handle == null) {
                for (Handle candidate : Handle.values()) {
                    Point2D point = candidate.point(view(handled));
                    var square = new Rect(point.getX() - 3, point.getY() - 3, 6, 6).shape();
                    g.setColor(Color.WHITE);
                    g.fill(square);
                    g.setColor(Color.DARK_GRAY);
                    g.draw(square);
                }
            }
            if (drag != null && handle == null) {
                outline(g, drag, button == MouseEvent.BUTTON3 ? SUB_COLOR : BOX_COLOR, 2);
            }
        } finally {
            g.dispose();
        }
    }

    private void paintPageBackground(Graphics2D g) {
        var transform = g.getTransform();
        double sx = transform.getScaleX();
        double sy = transform.getScaleY();
        if (handle == null || sx <= 0 || sy <= 0 || getWidth() == 0 || getHeight() == 0) {
            paintPages(g);
            return;
        }

        // The viewport stays fixed during a resize. Reuse its scaled pages beneath the moving box.
        int width = (int) Math.ceil(getWidth() * sx);
        int height = (int) Math.ceil(getHeight() * sy);
        if (resizeBackground == null || resizeBackground.getWidth() != width || resizeBackground.getHeight() != height) {
            resizeBackground = g.getDeviceConfiguration().createCompatibleImage(width, height, Transparency.OPAQUE);
            resizeBackgroundDirty = true;
        }
        if (resizeBackgroundDirty) {
            var background = resizeBackground.createGraphics();
            try {
                background.setColor(getBackground());
                background.fillRect(0, 0, width, height);
                background.setRenderingHints(g.getRenderingHints());
                background.scale(sx, sy);
                paintPages(background);
                resizeBackgroundDirty = false;
            } finally {
                background.dispose();
            }
        }
        g.drawImage(resizeBackground, AffineTransform.getScaleInstance(1 / sx, 1 / sy), null);
    }

    private void paintPages(Graphics2D g) {
        for (int page : visible) {
            var rect = preview.pages().get(page);
            var screen = view(rect).shape().getBounds();
            if (!g.hitClip(screen.x, screen.y, screen.width, screen.height)) {
                continue;
            }
            var image = loader.image(pdf, preview, page, scale);
            drawImage(g, rect, image);
            if (image == null && loader.pageError(pdf, page, scale) != null) {
                g.setColor(Color.DARK_GRAY);
                g.drawString("Could not render page " + (page + 1), (float) screen.x + 14, (float) screen.y + 22);
            }
        }
    }

    private void paintBox(Graphics2D g, int position) {
        Box box = boxes.get(position);
        boolean active = selected != null && selected.box == position;
        Rect bounds = active && selected.subtraction < 0 && handle != null && drag != null ? drag : box.bounds();
        if (onScreen(bounds)) {
            outline(g, bounds, BOX_COLOR, active ? 3 : 2);
            label(g, bounds, box);
        }
        for (int i = 0; i < box.subtractions().size(); i++) {
            boolean chosen = active && selected.subtraction == i;
            Rect subtraction = chosen && handle != null && drag != null ? drag : box.subtractions().get(i);
            if (!onScreen(subtraction)) {
                continue;
            }
            g.setColor(SUB_FILL);
            g.fill(view(subtraction).shape());
            outline(g, subtraction, SUB_COLOR, chosen ? 3 : 2);
        }
    }

    private void drawImage(Graphics2D g, Rect bounds, BufferedImage image) {
        Rect rect = view(bounds);
        g.setColor(Color.WHITE);
        g.fill(rect.shape());
        if (image != null) {
            var transform = AffineTransform.getTranslateInstance(rect.x(), rect.y());
            transform.scale(rect.width() / image.getWidth(), rect.height() / image.getHeight());
            g.drawImage(image, transform, null);
        }
    }

    private void outline(Graphics2D g, Rect rect, Color color, int width) {
        g.setColor(color);
        g.setStroke(new BasicStroke(width));
        g.draw(view(rect).shape());
    }

    private void label(Graphics2D g, Rect rect, Box box) {
        Rect screen = view(rect);
        String label = boxLabel(box);
        float x = (float) screen.x(), y = (float) screen.y();
        g.setColor(BOX_COLOR);
        g.fill(new Rect(x, y - 18, g.getFontMetrics().stringWidth(label) + 10, 18).shape());
        g.setColor(Color.BLACK);
        g.drawString(label, x + 5, y - 4);
    }

    private static String boxLabel(Box box) {
        return box.index() + ": " + box.name();
    }

    private Rect view(Rect rect) {
        return new Rect(rect.x() * zoom - offsetX, rect.y() * zoom - offsetY,
                rect.width() * zoom, rect.height() * zoom);
    }

    private Point2D document(Point point) {
        return new Point2D.Double((point.x + offsetX) / zoom, (point.y + offsetY) / zoom);
    }

    private Rect selectedBounds() {
        if (selected == null || cached() || selected.box >= boxes.size()) {
            return null;
        }
        Box box = boxes.get(selected.box);
        return selected.subtraction < 0 ? box.bounds() : box.subtractions().get(selected.subtraction);
    }

    private enum Handle {
        NW(0, 0, Cursor.NW_RESIZE_CURSOR), N(.5, 0, Cursor.N_RESIZE_CURSOR), NE(1, 0, Cursor.NE_RESIZE_CURSOR),
        W(0, .5, Cursor.W_RESIZE_CURSOR), E(1, .5, Cursor.E_RESIZE_CURSOR),
        SW(0, 1, Cursor.SW_RESIZE_CURSOR), S(.5, 1, Cursor.S_RESIZE_CURSOR), SE(1, 1, Cursor.SE_RESIZE_CURSOR);

        final double x, y;
        final int cursor;

        Handle(double x, double y, int cursor) {
            this.x = x;
            this.y = y;
            this.cursor = cursor;
        }

        Point2D point(Rect rect) {
            return new Point2D.Double(rect.x() + rect.width() * x, rect.y() + rect.height() * y);
        }

        Rect resize(Rect rect, Point2D point) {
            double left = x == 0 ? point.getX() : rect.x();
            double right = x == 1 ? point.getX() : rect.right();
            double top = y == 0 ? point.getY() : rect.y();
            double bottom = y == 1 ? point.getY() : rect.bottom();
            return new Rect(Math.min(left, right), Math.min(top, bottom),
                    Math.max(MIN_BOX, Math.abs(right - left)), Math.max(MIN_BOX, Math.abs(bottom - top)));
        }
    }

    private Handle handleAt(Point point) {
        Rect bounds = selectedBounds();
        if (bounds != null) {
            Rect screen = view(bounds);
            Handle closest = null;
            double distance = 10;
            for (Handle candidate : Handle.values()) {
                double d = candidate.point(screen).distance(point);
                if (d < distance) {
                    closest = candidate;
                    distance = d;
                }
            }
            return closest;
        }
        return null;
    }

    private Selection hit(Point2D point) {
        if (!cached()) {
            for (int i = boxes.size() - 1; i >= 0; i--) {
                List<Rect> subs = boxes.get(i).subtractions();
                for (int j = subs.size() - 1; j >= 0; j--) {
                    if (subs.get(j).shape().contains(point)) {
                        return new Selection(i, j);
                    }
                }
            }
        }
        for (int i = boxes.size() - 1; i >= 0; i--) {
            Box box = boxes.get(i);
            Rect rect = cached() ? cropLayout.get(box.index()) : box.bounds();
            if (rect != null && rect.shape().contains(point)) {
                return new Selection(i, -1);
            }
        }
        return null;
    }

    private void startDrag(MouseEvent event) {
        requestFocusInWindow();
        if (button != 0 || preview == null || event.getButton() > MouseEvent.BUTTON3) {
            return;
        }
        if (SwingUtilities.isMiddleMouseButton(event)) {
            button = event.getButton();
            anchor = event.getPoint();
            setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
            return;
        }
        if (SwingUtilities.isLeftMouseButton(event)) {
            handle = handleAt(event.getPoint());
            if (handle == null) {
                Selection hit = hit(document(event.getPoint()));
                editor.select(hit);
                if (hit != null) {
                    return;
                }
            }
        }
        if (!cached() && preview.pdfError() == null && !preview.pages().isEmpty()) {
            button = event.getButton();
            start = document(event.getPoint());
            if (handle == null) {
                setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
            }
        }
    }

    private void moveDrag(MouseEvent event) {
        if (button == MouseEvent.BUTTON2) {
            offsetX += anchor.x - event.getX();
            offsetY += anchor.y - event.getY();
            anchor = event.getPoint();
            refresh();
        } else if (button != 0) {
            Point2D point = document(event.getPoint());
            Rect previous = drag;
            Rect original = handle == null ? null : selectedBounds();
            if (handle != null && original == null) {
                clearGesture();
                repaint();
                return;
            }
            drag = original != null ? handle.resize(original, point) : new Rect(
                    Math.min(start.getX(), point.getX()), Math.min(start.getY(), point.getY()),
                    Math.abs(start.getX() - point.getX()), Math.abs(start.getY() - point.getY()));
            if (!drag.equals(previous)) {
                String label = original != null && selected.subtraction < 0 ? boxLabel(boxes.get(selected.box)) : "";
                Rectangle dirty = dragArea(drag, label);
                Rect old = previous == null ? original : previous;
                if (old != null) {
                    dirty.add(dragArea(old, label));
                }
                repaint(dirty);
            }
        }
    }

    private Rectangle dragArea(Rect bounds, String label) {
        Rect screen = view(bounds);
        Rectangle area = screen.shape().getBounds();
        if (!label.isEmpty()) {
            area.add(new Rectangle((int) Math.floor(screen.x()), (int) Math.floor(screen.y()) - 18,
                    getFontMetrics(getFont()).stringWidth(label) + 11, 19));
        }
        area.grow(6, 6);
        return area;
    }

    private void endDrag(MouseEvent event) {
        if (button == 0 || button != event.getButton()) {
            return;
        }
        if (button != MouseEvent.BUTTON2 && (drag != null || handle == null)) {
            moveDrag(event);
        }
        Rect bounds = drag;
        Handle resized = handle;
        boolean subtractive = button == MouseEvent.BUTTON3;
        clearGesture();
        if (bounds != null && bounds.width() >= MIN_BOX && bounds.height() >= MIN_BOX) {
            if (resized != null) {
                editor.resize(selected, bounds);
            } else {
                editor.draw(bounds, subtractive);
            }
        }
        repaint();
    }

    private void wheel(MouseWheelEvent event) {
        double steps = event.getPreciseWheelRotation();
        if (event.isControlDown()) {
            Point2D pivot = document(event.getPoint());
            zoom = Math.max(.15, Math.min(5, zoom * Math.pow(1.15, -steps)));
            offsetX = pivot.getX() * zoom - event.getX();
            offsetY = pivot.getY() * zoom - event.getY();
        } else if (event.isShiftDown()) {
            offsetX += 120 * steps;
        } else {
            offsetY += 120 * steps;
        }
        refresh();
    }
}
