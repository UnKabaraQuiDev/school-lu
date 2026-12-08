package lu.kbra.school_lu;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class CropImage {
    public static final Color CUT_COLOR = Color.MAGENTA;

    private CropImage() {}

    @FunctionalInterface
    interface PageImage {
        BufferedImage get(int page) throws IOException;
    }

    static BufferedImage render(Box box, List<Rect> pages, float scale, PageImage pageImage) throws IOException {
        Rect bounds = box.bounds();
        int width = Math.max(1, pixel(bounds.width(), scale));
        int height = Math.max(1, pixel(bounds.height(), scale));
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        var horizontal = new ArrayList<Range>();
        var vertical = new ArrayList<Range>();
        var graphics = image.createGraphics();
        try {
            for (int i = 0; i < pages.size(); i++) {
                Rect page = pages.get(i);
                if (bounds.intersect(page).area() > 0) {
                    graphics.drawImage(pageImage.get(i), AffineTransform.getTranslateInstance(
                            (page.x() - bounds.x()) * scale, (page.y() - bounds.y()) * scale), null);
                }
            }
            graphics.setComposite(AlphaComposite.Clear);
            for (Rect subtraction : box.subtractions()) {
                Rect clip = subtraction.intersect(bounds);
                if (clip.area() <= 0) {
                    continue;
                }
                int left = pixel(clip.x() - bounds.x(), scale);
                int top = pixel(clip.y() - bounds.y(), scale);
                int right = pixel(clip.right() - bounds.x(), scale);
                int bottom = pixel(clip.bottom() - bounds.y(), scale);
                graphics.fillRect(left, top, right - left, bottom - top);
                if (clip.crossesWidth(bounds) && bottom > top) {
                    horizontal.add(new Range(top, bottom));
                }
                if (clip.crossesHeight(bounds) && right > left) {
                    vertical.add(new Range(left, right));
                }
            }
        } finally {
            graphics.dispose();
        }
        return horizontal.isEmpty() && vertical.isEmpty() ? image : compact(image, vertical, horizontal);
    }

    private static int pixel(double value, double scale) {
        return Math.toIntExact((long) Math.rint(value * scale));
    }

    private record Range(int start, int end) {
        int length() { return end - start; }
    }

    private static BufferedImage compact(BufferedImage source, List<Range> vertical, List<Range> horizontal)
            throws IOException {
        var keptX = keptRanges(source.getWidth(), vertical);
        var keptY = keptRanges(source.getHeight(), horizontal);
        int width = keptX.stream().mapToInt(Range::length).sum();
        int height = keptY.stream().mapToInt(Range::length).sum();
        if (width == 0 || height == 0) {
            throw new IOException("Subtractive boxes remove the entire crop");
        }

        BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = result.createGraphics();
        try {
            int y = 0;
            for (Range rows : keptY) {
                int x = 0;
                for (Range columns : keptX) {
                    graphics.drawImage(source, x, y, x + columns.length(), y + rows.length(),
                            columns.start(), rows.start(), columns.end(), rows.end(), null);
                    x += columns.length();
                }
                y += rows.length();
            }
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setColor(CUT_COLOR);
            graphics.setStroke(dottedStroke(1.5f));
            int x = 0;
            for (int i = 0; i < keptX.size(); i++) {
                Range columns = keptX.get(i);
                if (i > 0 || columns.start() > 0) {
                    graphics.drawLine(x, 0, x, height - 1);
                }
                x += columns.length();
            }
            if (keptX.get(keptX.size() - 1).end() < source.getWidth()) {
                graphics.drawLine(width - 1, 0, width - 1, height - 1);
            }
            y = 0;
            for (int i = 0; i < keptY.size(); i++) {
                Range rows = keptY.get(i);
                if (i > 0 || rows.start() > 0) {
                    graphics.drawLine(0, y, width - 1, y);
                }
                y += rows.length();
            }
            if (keptY.get(keptY.size() - 1).end() < source.getHeight()) {
                graphics.drawLine(0, height - 1, width - 1, height - 1);
            }
        } finally {
            graphics.dispose();
        }
        return result;
    }

    private static List<Range> keptRanges(int size, List<Range> cuts) {
        cuts.sort(Comparator.comparingInt(Range::start));
        List<Range> kept = new ArrayList<>();
        int cursor = 0;
        for (Range cut : cuts) {
            if (cut.start() > cursor) {
                kept.add(new Range(cursor, cut.start()));
            }
            cursor = Math.max(cursor, cut.end());
        }
        if (cursor < size) {
            kept.add(new Range(cursor, size));
        }
        return kept;
    }

    public static BasicStroke dottedStroke(float width) {
        return new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 10,
                new float[]{1, 5}, 0);
    }
}
