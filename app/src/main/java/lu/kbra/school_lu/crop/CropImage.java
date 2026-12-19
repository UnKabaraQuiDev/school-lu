package lu.kbra.school_lu.crop;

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

import lu.kbra.school_lu.common.Box;
import lu.kbra.school_lu.common.Rect;

public final class CropImage {
	public static final Color CUT_COLOR = Color.MAGENTA;

	private CropImage() {
	}

	@FunctionalInterface
	interface PageImage {
		BufferedImage get(int page) throws IOException;
	}

	static BufferedImage render(final Box box, final List<Rect> pages, final float scale, final PageImage pageImage) throws IOException {
		final Rect bounds = box.bounds();
		final int width = Math.max(1, CropImage.pixel(bounds.width(), scale));
		final int height = Math.max(1, CropImage.pixel(bounds.height(), scale));
		final BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		final var horizontal = new ArrayList<Range>();
		final var vertical = new ArrayList<Range>();
		final var graphics = image.createGraphics();
		try {
			// Use white paper for transparent PDF areas, page gaps and interior cuts.
			graphics.setColor(Color.WHITE);
			graphics.fillRect(0, 0, width, height);
			for (int i = 0; i < pages.size(); i++) {
				final Rect page = pages.get(i);
				if (bounds.intersect(page).area() > 0) {
					graphics.drawImage(pageImage.get(i),
							AffineTransform.getTranslateInstance((page.x() - bounds.x()) * scale, (page.y() - bounds.y()) * scale),
							null);
				}
			}
			for (final Rect subtraction : box.subtractions()) {
				final Rect clip = subtraction.intersect(bounds);
				if (clip.area() <= 0) {
					continue;
				}
				final int left = CropImage.pixel(clip.x() - bounds.x(), scale);
				final int top = CropImage.pixel(clip.y() - bounds.y(), scale);
				final int right = CropImage.pixel(clip.right() - bounds.x(), scale);
				final int bottom = CropImage.pixel(clip.bottom() - bounds.y(), scale);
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
		return horizontal.isEmpty() && vertical.isEmpty() ? image : CropImage.compact(image, vertical, horizontal);
	}

	private static int pixel(final double value, final double scale) {
		return Math.toIntExact((long) Math.rint(value * scale));
	}

	private record Range(int start, int end) {
		int length() {
			return this.end - this.start;
		}
	}

	private static BufferedImage compact(final BufferedImage source, final List<Range> vertical, final List<Range> horizontal)
			throws IOException {
		final var keptX = CropImage.keptRanges(source.getWidth(), vertical);
		final var keptY = CropImage.keptRanges(source.getHeight(), horizontal);
		final int width = keptX.stream().mapToInt(Range::length).sum();
		final int height = keptY.stream().mapToInt(Range::length).sum();
		if (width == 0 || height == 0) {
			throw new IOException("Subtractive boxes remove the entire crop");
		}

		final BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		final Graphics2D graphics = result.createGraphics();
		try {
			int y = 0;
			for (final Range rows : keptY) {
				int x = 0;
				for (final Range columns : keptX) {
					graphics.drawImage(source,
							x,
							y,
							x + columns.length(),
							y + rows.length(),
							columns.start(),
							rows.start(),
							columns.end(),
							rows.end(),
							null);
					x += columns.length();
				}
				y += rows.length();
			}
			graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			graphics.setColor(CropImage.CUT_COLOR);
			graphics.setStroke(CropImage.dottedStroke(1.5f));
			int x = 0;
			for (int i = 0; i < keptX.size(); i++) {
				final Range columns = keptX.get(i);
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
				final Range rows = keptY.get(i);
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

	private static List<Range> keptRanges(final int size, final List<Range> cuts) {
		cuts.sort(Comparator.comparingInt(Range::start));
		final List<Range> kept = new ArrayList<>();
		int cursor = 0;
		for (final Range cut : cuts) {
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

	public static BasicStroke dottedStroke(final float width) {
		return new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 10, new float[] { 1, 5 }, 0);
	}
}
