package lu.kbra.school_lu.swing;

import java.awt.GraphicsEnvironment;
import java.util.Arrays;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;

import lu.kbra.school_lu.CropOptions;

public final class SwingMain {
    private SwingMain() {}

    public static void main(String[] args) {
        if (Arrays.asList(args).contains("--help")) {
            System.out.println("Usage: java -jar school-lu.jar [--exams-dir PATH]");
            return;
        }
        try {
            var options = CropOptions.parse(args, false);
            if (GraphicsEnvironment.isHeadless()) {
                throw new IllegalStateException("Swing requires a display. Build with -Pheadless for batch exports.");
            }
            SwingUtilities.invokeLater(() -> {
                try {
                    UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
                } catch (ReflectiveOperationException | javax.swing.UnsupportedLookAndFeelException ex) {
                    System.err.println("Using the default Swing look and feel: " + ex.getMessage());
                }
                new CropWindow(options.exams()).setVisible(true);
            });
        } catch (IllegalArgumentException | IllegalStateException ex) {
            System.err.println(ex.getMessage());
            System.exit(1);
        }
    }
}
