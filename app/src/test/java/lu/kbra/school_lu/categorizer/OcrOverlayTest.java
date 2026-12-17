package lu.kbra.school_lu.categorizer;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;

import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

class OcrOverlayTest {
	@Test
	void drawsMovesAndResizesAcrossZoomAndPageChanges() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			final var sheet = new JPanel();
			final var scans = new ArrayList<ExamOcr.Box>();
			final var overlay = new OcrOverlay(sheet, (field, box) -> {
				assertEquals(ExamOcr.Field.DATE, field);
				scans.add(box);
			});
			final var rerun = (JButton) overlay.controls.getComponent(1);
			overlay.show(ExamOcr.Result.EMPTY, null);
			overlay.page(1);
			final var g = new BufferedImage(300, 300, BufferedImage.TYPE_INT_RGB).createGraphics();
			try {
				overlay.paint(g, new Rectangle(10, 10, 100, 100));
				drag(sheet, 20, 20, 50, 40);
				rerun.doClick(0);
				assertEquals(new ExamOcr.Box(1, .1, .1, .3, .2), scans.get(0));
				overlay.paint(g, new Rectangle(10, 10, 200, 200));
				drag(sheet, 40, 40, 60, 60);
				drag(sheet, 110, 90, 150, 110);
				rerun.doClick(0);
				assertEquals(new ExamOcr.Box(1, .2, .2, .5, .3), scans.get(1));
				overlay.page(0);
				assertFalse(rerun.isEnabled());
			} finally {
				g.dispose();
			}
		});
	}

	private static void drag(final JPanel sheet, final int x, final int y, final int endX, final int endY) {
		sheet.dispatchEvent(new MouseEvent(sheet, MouseEvent.MOUSE_PRESSED, 0, 0, x, y, 1, false));
		sheet.dispatchEvent(new MouseEvent(sheet, MouseEvent.MOUSE_DRAGGED, 0, 0, endX, endY, 1, false));
		sheet.dispatchEvent(new MouseEvent(sheet, MouseEvent.MOUSE_RELEASED, 0, 0, endX, endY, 1, false));
	}
}
