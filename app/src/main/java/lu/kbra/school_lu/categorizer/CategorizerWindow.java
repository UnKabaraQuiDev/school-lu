package lu.kbra.school_lu.categorizer;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import lu.kbra.school_lu.ExamFiles;

final class CategorizerWindow extends JFrame {
    private record Batch(Path source, Path destination, List<Path> pdfs, ExamImport.Catalog catalog) {}

    private final Path repositoryExams;
    private final JTextField sourcePath = new JTextField();
    private final JTextField destinationPath = new JTextField();
    private final JButton chooseSource = new JButton("Browse source…");
    private final JButton chooseDestination = new JButton("Browse destination…");
    private final JButton load = new JButton("Load PDFs");
    private final JLabel status = new JLabel("Select a source directory and load its PDFs.");
    private final JList<Path> documents = new JList<>();
    private final ExamPreview preview = new ExamPreview();
    private final JButton previous = new JButton("Previous document");
    private final JButton next = new JButton("Next document");
    private final JButton copy = new JButton("Copy and next");
    private final JTextArea targetPath = new JTextArea(3, 15);
    private final Map<Path, ExamImport.Fields> drafts = new HashMap<>();
    private final Set<Path> copied = new HashSet<>();

    private ExamImport.Catalog catalog = new ExamImport.Catalog();
    private final CompletionField section = new CompletionField("Section", () -> catalog.sections(), this::update);
    private final CompletionField subject = new CompletionField("Subject", this::subjects, this::update);
    private final CompletionField year = new CompletionField("Year", () -> catalog.years(), this::update);
    private final CompletionField season = new CompletionField("Season", () -> catalog.seasons(), this::update);
    private final CompletionField name = new CompletionField("Name", () -> catalog.names(), this::update);
    private final JComboBox<String> subtype = new JComboBox<>(new String[]{"Normal", "REP", "AJOU"});
    private final JComboBox<String> version = new JComboBox<>(new String[]{"None", "VD", "VF"});
    private final JComboBox<String> type = new JComboBox<>(ExamImport.TYPES.toArray(String[]::new));

    private Batch batch;
    private String loadedSource;
    private String loadedDestination;
    private ExamImport.Fields last;
    private int current = -1;
    private boolean selecting;
    private boolean busy;

    CategorizerWindow(Path repositoryExams, Path source, Path destination) {
        super("Exam Categorizer");
        this.repositoryExams = repositoryExams;
        if (source != null) {
            sourcePath.setText(source.toString());
        }
        if (destination != null) {
            destinationPath.setText(destination.toString());
        }
        build();
        connect();
        update();
        if (source != null && destination != null) {
            SwingUtilities.invokeLater(this::load);
        }
    }

    private List<String> subjects() { return catalog.subjects(section.value()); }

    private void build() {
        var directories = new JPanel(new GridBagLayout());
        directories.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));
        directoryRow(directories, 0, "Source directory", sourcePath, chooseSource);
        directoryRow(directories, 1, "Destination", destinationPath, chooseDestination);
        GridBagConstraints loadPosition = constraints(3, 0);
        loadPosition.gridheight = 2;
        directories.add(load, loadPosition);

        documents.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        documents.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                          boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                if (value instanceof Path pdf && batch != null) {
                    setText((copied.contains(pdf) ? "✓  " : "") + batch.source.relativize(pdf));
                    setToolTipText(pdf.toString());
                }
                return this;
            }
        });
        documents.setToolTipText("");
        var sourceList = new JScrollPane(documents);
        sourceList.setPreferredSize(new Dimension(275, 650));
        var center = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, sourceList, preview);
        center.setResizeWeight(0);

        var fields = new JPanel(new GridBagLayout());
        fields.setBorder(BorderFactory.createEmptyBorder(5, 6, 8, 8));
        row(fields, 0, "Section", section, section.editor());
        row(fields, 1, "Subject", subject, subject.editor());
        row(fields, 2, "Year", year, year.editor());
        row(fields, 3, "Season", season, season.editor());
        row(fields, 4, "Subtype", subtype, subtype);
        row(fields, 5, "Name (optional)", name, name.editor());
        row(fields, 6, "Version", version, version);
        row(fields, 7, "Document type", type, type);
        var targetLabel = new JLabel("Copy to");
        targetLabel.setLabelFor(targetPath);
        fields.add(targetLabel, constraints(0, 8));
        targetPath.setEditable(false);
        targetPath.setLineWrap(true);
        targetPath.setBorder(new JTextField().getBorder());
        var targetPosition = constraints(0, 9);
        targetPosition.gridwidth = 2;
        targetPosition.fill = GridBagConstraints.HORIZONTAL;
        fields.add(targetPath, targetPosition);
        var actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        actions.add(copy);
        var copyPosition = constraints(0, 10);
        copyPosition.gridwidth = 2;
        copyPosition.fill = GridBagConstraints.HORIZONTAL;
        fields.add(actions, copyPosition);
        var form = new JPanel(new BorderLayout());
        form.setPreferredSize(new Dimension(345, 420));
        form.setMinimumSize(new Dimension(280, 100));
        form.add(fields, BorderLayout.NORTH);

        var body = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, center, form);
        body.setResizeWeight(1);
        var navigation = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
        navigation.add(previous);
        navigation.add(next);
        var footer = new JPanel(new BorderLayout());
        footer.add(navigation, BorderLayout.WEST);
        footer.add(status, BorderLayout.CENTER);
        add(directories, BorderLayout.NORTH);
        add(body, BorderLayout.CENTER);
        add(footer, BorderLayout.SOUTH);

        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setMinimumSize(new Dimension(895, 570));
        setSize(1360, 850);
        setLocationByPlatform(true);
    }

    private static GridBagConstraints constraints(int x, int y) {
        var constraints = new GridBagConstraints();
        constraints.gridx = x;
        constraints.gridy = y;
        constraints.insets = new Insets(3, 4, 3, 4);
        constraints.anchor = GridBagConstraints.LINE_START;
        return constraints;
    }

    private static void row(JPanel panel, int index, String title, JComponent editor, Component focus) {
        var label = new JLabel(title);
        label.setLabelFor(focus);
        panel.add(label, constraints(0, index));
        var field = constraints(1, index);
        field.weightx = 1;
        field.fill = GridBagConstraints.HORIZONTAL;
        panel.add(editor, field);
    }

    private static void directoryRow(JPanel panel, int index, String title, JTextField input, JButton browse) {
        row(panel, index, title, input, input);
        panel.add(browse, constraints(2, index));
    }

    private void connect() {
        chooseSource.addActionListener(event -> choose(sourcePath, "Choose the source PDF directory"));
        chooseDestination.addActionListener(event -> choose(destinationPath, "Choose the exam destination directory"));
        load.addActionListener(event -> load());
        sourcePath.addActionListener(event -> load());
        destinationPath.addActionListener(event -> load());
        var directoryChanges = new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { update(); }
            @Override public void removeUpdate(DocumentEvent event) { update(); }
            @Override public void changedUpdate(DocumentEvent event) { update(); }
        };
        sourcePath.getDocument().addDocumentListener(directoryChanges);
        destinationPath.getDocument().addDocumentListener(directoryChanges);
        documents.addListSelectionListener(event -> {
            if (!selecting && !event.getValueIsAdjusting()) {
                select(documents.getSelectedIndex());
            }
        });
        previous.addActionListener(event -> select(current - 1));
        next.addActionListener(event -> select(current + 1));
        copy.addActionListener(event -> copy());
        subtype.addActionListener(event -> update());
        version.addActionListener(event -> update());
        type.addActionListener(event -> update());
        getRootPane().registerKeyboardAction(event -> copy(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent event) {
                if (!busy) {
                    preview.close();
                    dispose();
                }
            }
        });
    }

    private void choose(JTextField field, String title) {
        var chooser = new JFileChooser();
        chooser.setDialogTitle(title);
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (!field.getText().isBlank()) {
            chooser.setSelectedFile(new java.io.File(field.getText().strip()));
        }
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            field.setText(chooser.getSelectedFile().getAbsolutePath());
        }
    }

    private void load() {
        if (!load.isEnabled()) {
            return;
        }
        String from = sourcePath.getText().strip();
        String to = destinationPath.getText().strip();
        Path source;
        Path destination;
        try {
            source = Path.of(from).toAbsolutePath().normalize();
            destination = Path.of(to).toAbsolutePath().normalize();
        } catch (IllegalArgumentException ex) {
            showStatus("Invalid directory: " + ex.getMessage());
            return;
        }
        setBusy(true, "Scanning for PDFs and exam codes…");
        new SwingWorker<Batch, Void>() {
            @Override protected Batch doInBackground() throws IOException {
                Path root = source.toRealPath();
                if (Files.exists(destination) && !Files.isDirectory(destination)) {
                    throw new IOException("Destination is not a directory: " + destination);
                }
                Path output = ExamFiles.directoryLocation(destination);
                List<Path> pdfs = ExamImport.sources(root, output);
                var choices = new ExamImport.Catalog();
                if (repositoryExams != null && Files.isDirectory(repositoryExams) && !Files.isSameFile(root, repositoryExams)
                        && (!Files.exists(output) || !Files.isSameFile(output, repositoryExams))) {
                    choices.read(repositoryExams);
                }
                if (!root.equals(output) && Files.isDirectory(output)) {
                    choices.read(output);
                }
                for (Path pdf : pdfs) {
                    var fields = ExamImport.parse(pdf.getFileName().toString());
                    if (fields != null) {
                        choices.add(fields);
                    }
                }
                return new Batch(root, output, pdfs, choices);
            }

            @Override protected void done() {
                try {
                    Batch result = get();
                    if (current >= 0) {
                        drafts.put(batch.pdfs.get(current), fields());
                    }
                    if (batch == null || !batch.destination.equals(result.destination)) {
                        copied.clear();
                    }
                    batch = result;
                    catalog = result.catalog;
                    loadedSource = from;
                    loadedDestination = to;
                    selecting = true;
                    documents.setListData(result.pdfs.toArray(Path[]::new));
                    selecting = false;
                    current = -1;
                    if (result.pdfs.isEmpty()) {
                        preview.document(null, List.of());
                        setBusy(false, "No PDFs found under " + result.source);
                    } else {
                        setBusy(false, result.pdfs.size() + " PDFs found");
                        select(0);
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    setBusy(false, "Directory scan interrupted.");
                } catch (ExecutionException ex) {
                    setBusy(false, "Could not load PDFs: " + ex.getCause().getMessage());
                }
            }
        }.execute();
    }

    private void select(int index) {
        if (selecting || busy || batch == null || index < 0 || index >= batch.pdfs.size() || index == current) {
            return;
        }
        if (current >= 0) {
            drafts.put(batch.pdfs.get(current), fields());
        }
        current = index;
        Path file = batch.pdfs.get(index);
        var values = drafts.get(file);
        if (values == null) {
            values = ExamImport.suggest(file, catalog, last);
        }
        selecting = true;
        try {
            documents.setSelectedIndex(index);
            documents.ensureIndexIsVisible(index);
            section.value(values.section());
            subject.value(values.subject());
            year.value(values.year());
            season.value(values.season());
            name.value(values.name());
            subtype.setSelectedItem(values.subtype().isEmpty() ? "Normal" : values.subtype());
            version.setSelectedItem(values.version().isEmpty() ? "None" : values.version());
            type.setSelectedItem(values.type());
        } finally {
            selecting = false;
        }
        var nearby = new ArrayList<Path>(2);
        if (index + 1 < batch.pdfs.size()) nearby.add(batch.pdfs.get(index + 1));
        if (index > 0) nearby.add(batch.pdfs.get(index - 1));
        preview.document(file, nearby);
        showStatus(index + 1 + " / " + batch.pdfs.size() + " • " + file.getFileName());
        update();
    }

    private ExamImport.Fields fields() {
        return new ExamImport.Fields(section.value(), subject.value(), year.value(), season.value(),
                subtype.getSelectedIndex() == 0 ? "" : (String) subtype.getSelectedItem(), name.value(),
                version.getSelectedIndex() == 0 ? "" : (String) version.getSelectedItem(),
                (String) type.getSelectedItem());
    }

    private void copy() {
        if (!copy.isEnabled()) {
            return;
        }
        int index = current;
        Path file = batch.pdfs.get(index);
        Path output = batch.destination;
        ExamImport.Fields values = fields();
        Path target = values.relativePath();
        drafts.put(file, values);
        setBusy(true, "Copying " + file.getFileName() + "…");
        new SwingWorker<ExamImport.CopyResult, Void>() {
            @Override protected ExamImport.CopyResult doInBackground() throws IOException {
                return ExamImport.copy(file, output, values);
            }

            @Override protected void done() {
                try {
                    ExamImport.CopyResult result = get();
                    last = ExamImport.parse(target.getFileName().toString());
                    catalog.add(last);
                    copied.add(file);
                    documents.repaint();
                    busy = false;
                    for (int i = index + 1; i < batch.pdfs.size(); i++) {
                        if (!copied.contains(batch.pdfs.get(i))) {
                            select(i);
                            break;
                        }
                    }
                    String action = result == ExamImport.CopyResult.COPIED ? "Copied" : "Already present";
                    setBusy(false, action + " • " + target + " • " + copied.size() + " / " + batch.pdfs.size());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    setBusy(false, "Copy interrupted.");
                } catch (ExecutionException ex) {
                    setBusy(false, "Could not copy: " + ex.getCause().getMessage());
                }
            }
        }.execute();
    }

    private void setBusy(boolean busy, String message) {
        this.busy = busy;
        showStatus(message);
        update();
    }

    private void showStatus(String message) {
        status.setText(message);
        status.setToolTipText(message);
    }

    private void update() {
        if (selecting) {
            return;
        }
        boolean selected = current >= 0;
        sourcePath.setEnabled(!busy);
        destinationPath.setEnabled(!busy);
        chooseSource.setEnabled(!busy);
        chooseDestination.setEnabled(!busy);
        documents.setEnabled(!busy);
        load.setEnabled(!busy && !sourcePath.getText().isBlank() && !destinationPath.getText().isBlank());
        previous.setEnabled(!busy && current > 0);
        next.setEnabled(!busy && selected && current + 1 < batch.pdfs.size());
        for (CompletionField input : List.of(section, subject, year, season, name)) {
            input.editable(selected && !busy);
        }
        subtype.setEnabled(selected && !busy);
        version.setEnabled(selected && !busy);
        type.setEnabled(selected && !busy);
        Path target = null;
        String explanation = null;
        if (selected) {
            if (!Objects.equals(loadedSource, sourcePath.getText().strip())
                    || !Objects.equals(loadedDestination, destinationPath.getText().strip())) {
                explanation = "Load PDFs to apply the selected directories.";
            } else {
                try {
                    target = fields().relativePath();
                } catch (IllegalArgumentException ex) {
                    explanation = ex.getMessage();
                }
            }
        }
        targetPath.setText(target == null ? explanation : target.toString());
        targetPath.setCaretPosition(0);
        targetPath.setToolTipText(target == null ? explanation : batch.destination.resolve(target).toString());
        copy.setEnabled(!busy && target != null);
    }
}
