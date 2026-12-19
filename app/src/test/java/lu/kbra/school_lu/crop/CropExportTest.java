package lu.kbra.school_lu.crop;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import javax.imageio.ImageIO;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import lu.kbra.school_lu.common.Box;
import lu.kbra.school_lu.common.ExamFiles;
import lu.kbra.school_lu.common.PdfPages;
import lu.kbra.school_lu.common.Rect;

class CropExportTest {
	@TempDir
	Path temp;

	@Test
	void rendersTransparentPagePixelsOnWhitePaper() throws IOException {
		var bounds = new Rect(0, 0, 3, 1);
		var page = new BufferedImage(3, 1, BufferedImage.TYPE_INT_ARGB);
		page.setRGB(1, 0, new Color(0, 0, 0, 128).getRGB());
		page.setRGB(2, 0, Color.BLACK.getRGB());
		var image = CropImage.render(box(bounds), List.of(bounds), 1, ignored -> page);

		assertFalse(image.getColorModel().hasAlpha());
		assertEquals(Color.WHITE.getRGB(), image.getRGB(0, 0));
		assertEquals(new Color(127, 127, 127).getRGB(), image.getRGB(1, 0));
		assertEquals(Color.BLACK.getRGB(), image.getRGB(2, 0));
	}

	@Test
	void compactsOverlappingCutsAndLeavesDotsAtBothSeams() throws IOException {
		var bounds = new Rect(0, 0, 40, 30);
		var box = box(bounds, new Rect(-2, 8, 44, 5), new Rect(0, 10, 40, 6), new Rect(10, -1, 5, 32), new Rect(19, 20, 3, 5));
		var image = CropImage.render(box, List.of(bounds), 1, page -> solid(40, 30, Color.WHITE));

		assertEquals(35, image.getWidth());
		assertEquals(22, image.getHeight());
		assertFalse(image.getColorModel().hasAlpha());
		assertEquals(Color.WHITE.getRGB(), image.getRGB(15, 13));
		assertDotted(image, true, 8);
		assertDotted(image, false, 10);
	}

	private static void assertDotted(BufferedImage image, boolean horizontal, int seam) {
		int dots = 0, gaps = 0;
		int length = horizontal ? image.getWidth() : image.getHeight();
		for (int i = 0; i < length; i++) {
			var color = new Color(horizontal ? image.getRGB(i, seam) : image.getRGB(seam, i), true);
			if (color.getRed() > 200 && color.getGreen() < 150 && color.getBlue() > 200) {
				dots++;
			} else if (color.equals(Color.WHITE)) {
				gaps++;
			}
		}
		assertTrue(dots > 2);
		assertTrue(gaps > 2);
	}

	@Test
	void legacyIndexUsesPdfCoordinatesAcrossTheInterPageGap() throws IOException {
		Path pdf = temp.resolve("example.pdf");
		createPages(pdf);
		Files.createDirectory(ExamFiles.output(pdf));
		var legacy = "Index,Name,PosX,PosY,Width,Height\r\n" + "1,\"Question, continued\",5,15,12,30\r\n" + "-1,,8,16,3,2\r\n";
		Files.writeString(ExamFiles.index(pdf), legacy);
		var boxes = ExamFiles.readBoxes(pdf);
		assertEquals("Question, continued", boxes.get(0).name());
		assertEquals(List.of(), boxes.get(0).tags());
		assertEquals(List.of(new Rect(8, 16, 3, 2)), boxes.get(0).subtractions());

		Files.writeString(ExamFiles.output(pdf).resolve("99.webp"), "stale");
		CropExport.save(pdf, boxes, true, false);
		assertEquals(legacy, Files.readString(ExamFiles.index(pdf)));
		assertFalse(Files.exists(ExamFiles.output(pdf).resolve("99.webp")));
		var webp = ImageIO.read(ExamFiles.output(pdf).resolve("1.webp").toFile());
		assertEquals(24, webp.getWidth());
		assertEquals(60, webp.getHeight());
		assertWhite(webp, 10, 15);
		assertWhite(webp, 9, 4);
		assertTrue(new Color(webp.getRGB(12, 0)).getRed() > 200);
		assertTrue(new Color(webp.getRGB(12, 55)).getBlue() > 200);
	}

	private static void assertWhite(BufferedImage webp, int x, int y) {
		var color = new Color(webp.getRGB(x, y), true);
		assertEquals(255, color.getAlpha());
		// Lossy WebP can shift the color slightly near a cut edge.
		assertTrue(color.getRed() >= 245 && color.getGreen() >= 245 && color.getBlue() >= 245, color::toString);
	}

	@Test
	void failedExportLeavesThePreviousIndexAndImagesAvailable() throws IOException {
		Path pdf = temp.resolve("example.pdf");
		createPages(pdf);
		var bounds = new Rect(5, 5, 15, 15);
		CropExport.save(pdf, List.of(box(bounds)), true, true);
		Path previous = ExamFiles.output(pdf).resolve("1.webp");
		byte[] image = Files.readAllBytes(previous);
		byte[] index = Files.readAllBytes(ExamFiles.index(pdf));

		var validFirst = new Box(2, "Another question", bounds, List.of(), List.of());
		assertThrows(IOException.class, () -> CropExport.save(pdf, List.of(validFirst, box(bounds, bounds)), true, true));

		assertArrayEquals(image, Files.readAllBytes(previous));
		assertArrayEquals(index, Files.readAllBytes(ExamFiles.index(pdf)));
		assertFalse(Files.exists(ExamFiles.output(pdf).resolve("2.webp")));
	}

	@Test
	void fullPageScanUsesItsNativeScale() throws IOException {
		Path pdf = temp.resolve("scan.pdf");
		try (var doc = new PDDocument()) {
			var page = new PDPage(new PDRectangle(120, 80));
			page.setRotation(90);
			doc.addPage(page);
			try (var content = new PDPageContentStream(doc, page)) {
				content.drawImage(LosslessFactory.createFromImage(doc, solid(210, 140, Color.WHITE)), 0, 0, 120, 80);
			}
			doc.save(pdf.toFile());
		}
		try (var pages = new PdfPages(pdf)) {
			assertEquals(new Rect(0, 0, 80, 120), pages.layout().get(0));
			assertEquals(1.75f, pages.outputScale());
		}
	}

	@Test
	void incrementsTheLastNumberAndPreservesPadding() {
		var bounds = new Rect(0, 0, 10, 10);
		var previous = new Box(10, "Part 2, Question 009 (bonus)", bounds, List.of(), List.of());
		var next = Box.next(List.of(previous), bounds);
		assertEquals(11, next.index());
		assertEquals("Part 2, Question 010 (bonus)", next.name());
		assertEquals("Question 1", Box.next(List.of(), bounds).name());
	}

	private static Box box(Rect bounds, Rect... subtractions) {
		return new Box(1, "Question 1", bounds, List.of(), List.of(subtractions));
	}

	private static void createPages(Path path) throws IOException {
		try (var doc = new PDDocument()) {
			for (Color color : List.of(Color.RED, Color.BLUE)) {
				var page = new PDPage(new PDRectangle(50, 20));
				doc.addPage(page);
				try (var paint = new PDPageContentStream(doc, page)) {
					paint.setNonStrokingColor(color);
					paint.addRect(0, 0, 50, 20);
					paint.fill();
				}
			}
			doc.save(path.toFile());
		}
	}

	private static BufferedImage solid(int width, int height, Color color) {
		var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		var g = image.createGraphics();
		try {
			g.setColor(color);
			g.fillRect(0, 0, width, height);
		} finally {
			g.dispose();
		}
		return image;
	}
}
