package lu.kbra.school_lu.categorizer;

import java.awt.GraphicsEnvironment;
import java.nio.file.Path;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.UnsupportedLookAndFeelException;

import lu.kbra.school_lu.common.ExamFiles;

public final class CategorizerMain {
	private CategorizerMain() {
	}

	public static void main(final String[] args) {
		try {
			Path source = null;
			Path destination = null;
			for (int i = 0; i < args.length; i++) {
				final String option = args[i];
				if ("--help".equals(option) || "-h".equals(option)) {
					System.out.println("Usage: java -jar school-lu.jar [--source PATH] [--destination PATH]");
					return;
				}
				if (!"--source".equals(option) && !"--destination".equals(option)) {
					throw new IllegalArgumentException("Unknown option " + option);
				}
				if (++i == args.length) {
					throw new IllegalArgumentException("Missing path for " + option);
				}
				if ("--source".equals(option)) {
					source = Path.of(args[i]);
				} else {
					destination = Path.of(args[i]);
				}
			}
			if (GraphicsEnvironment.isHeadless()) {
				throw new IllegalStateException("The exam categorizer requires a graphical display.");
			}
			Path repositoryExams;
			try {
				repositoryExams = ExamFiles.examsDirectory(null);
			} catch (final IllegalArgumentException ex) {
				repositoryExams = null;
			}
			final Path catalog = repositoryExams;
			final Path initialSource = source;
			final Path initialDestination = destination == null ? repositoryExams : destination;
			SwingUtilities.invokeLater(() -> {
				try {
					UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
				} catch (ReflectiveOperationException | UnsupportedLookAndFeelException ex) {
					System.err.println("Using the default Swing look and feel: " + ex.getMessage());
				}
				new CategorizerWindow(catalog, initialSource, initialDestination).setVisible(true);
			});
		} catch (IllegalArgumentException | IllegalStateException ex) {
			System.err.println(ex.getMessage());
			System.exit(1);
		}
	}
}
