package lu.kbra.school_lu.categorizer;

import java.awt.GraphicsEnvironment;
import java.nio.file.Path;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.UnsupportedLookAndFeelException;

import lu.kbra.school_lu.ExamFiles;

public final class CategorizerMain {
    private CategorizerMain() {}

    public static void main(String[] args) {
        try {
            Path source = null;
            Path destination = null;
            for (int i = 0; i < args.length; i++) {
                String option = args[i];
                if (option.equals("--help") || option.equals("-h")) {
                    System.out.println("Usage: java -jar school-lu.jar [--source PATH] [--destination PATH]");
                    return;
                }
                if (!option.equals("--source") && !option.equals("--destination")) {
                    throw new IllegalArgumentException("Unknown option " + option);
                }
                if (++i == args.length) {
                    throw new IllegalArgumentException("Missing path for " + option);
                }
                if (option.equals("--source")) {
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
            } catch (IllegalArgumentException ex) {
                repositoryExams = null;
            }
            Path catalog = repositoryExams;
            Path initialSource = source;
            Path initialDestination = destination == null ? repositoryExams : destination;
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
