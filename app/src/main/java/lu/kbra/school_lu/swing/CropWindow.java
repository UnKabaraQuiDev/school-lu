package lu.kbra.school_lu.swing;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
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
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;

import lu.kbra.school_lu.Box;
import lu.kbra.school_lu.CropExport;
import lu.kbra.school_lu.ExamFiles;
import lu.kbra.school_lu.Rect;
import lu.kbra.school_lu.TagStore;

final class CropWindow extends JFrame implements PdfCanvas.Editor {
    private final Path exams;
    private final TagStore tagStore;
    private final ExecutorService saveWorkers = Executors.newFixedThreadPool(
            Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)));
    private final ExecutorService tagWorker = Executors.newSingleThreadExecutor();
    private final Set<Path> indexed = new HashSet<>();
    private final Map<Path, Path> outputKeys = new HashMap<>();
    private final Map<Path, Draft> drafts = new HashMap<>();
    private final Set<String> tags = new TreeSet<>(String.CASE_INSENSITIVE_ORDER.thenComparing(String::compareTo));

    private final JList<Path> documents = new JList<>();
    private final JList<String> tagList = new JList<>();
    private final PdfCanvas canvas = new PdfCanvas(this);
    private final BoxTable table = new BoxTable(this::metadata, () -> List.copyOf(tags), this::delete);
    private final PreviewLoader loader = new PreviewLoader(this::ready, canvas::pagesChanged);
    private final JCheckBox dataOnly = new JCheckBox("Export data only", true);
    private final JCheckBox cached = new JCheckBox("Load cached images", true);
    private final JButton previous = new JButton("Previous document");
    private final JButton next = new JButton("Next document");
    private final JButton save = new JButton("Save");
    private final JButton cancel = new JButton("Cancel");
    private final JButton delete = new JButton("Delete selected box");
    private final JButton removeTag = new JButton("Remove selected tag");
    private final JLabel status = new JLabel("Finding exam PDFs…");
    private final JProgressBar progress = new JProgressBar();

    private List<Path> pdfs = List.of();
    private int current = -1;
    private PdfCanvas.Selection selection;
    private boolean selecting;
    private int saving;
    private int tagJobs;

    CropWindow(Path exams) {
        super("Exam PDF Box Exporter");
        this.exams = exams;
        this.tagStore = new TagStore(exams);
        canvas.loader(loader);
        build();
        connect();
        updateControls();
        Thread discovery = new Thread(this::discover, "exam-discovery");
        discovery.setDaemon(true);
        discovery.start();
    }

    private void build() {
        var controls = new JPanel();
        controls.add(previous);
        controls.add(next);
        controls.add(dataOnly);
        controls.add(cached);
        controls.add(cancel);
        controls.add(save);

        var center = new JPanel(new BorderLayout());
        center.add(canvas, BorderLayout.CENTER);
        center.add(controls, BorderLayout.SOUTH);

        documents.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        documents.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(JList<?> list, Object value, int i,
                                                                   boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, i, selected, focus);
                Path path = (Path) value;
                if (path != null) {
                    String relative = exams.relativize(path).toString();
                    var draft = drafts.get(outputKeys.get(path));
                    String marker = draft != null && draft.failed != null ? "  [save failed]"
                            : draft != null && draft.active != null ? "  [saving]" : "";
                    setText(relative + marker);
                    setToolTipText(path.toString());
                    if (!selected) {
                        setForeground(indexed.contains(outputKeys.get(path))
                                ? new Color(0, 115, 59) : new Color(157, 36, 36));
                    }
                }
                return this;
            }
        });
        documents.setToolTipText("");
        var left = titled("PDF files", new JScrollPane(documents), null);
        left.setMinimumSize(new Dimension(115, 100));

        tagList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        var right = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                titled("Boxes", new JScrollPane(table), delete),
                titled("Tags cache", new JScrollPane(tagList), removeTag));
        right.setResizeWeight(.76);
        right.setMinimumSize(new Dimension(230, 160));
        right.setPreferredSize(new Dimension(430, 680));

        canvas.setPreferredSize(new Dimension(680, 720));
        var work = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, center, right);
        work.setResizeWeight(1);
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, work);
        split.setResizeWeight(0);
        split.setDividerLocation(230);

        progress.setIndeterminate(true);
        progress.setPreferredSize(new Dimension(140, 13));
        progress.setVisible(false);
        var footer = new JPanel(new BorderLayout(8, 0));
        footer.setBorder(BorderFactory.createEmptyBorder(5, 8, 6, 8));
        footer.add(status, BorderLayout.CENTER);
        footer.add(progress, BorderLayout.EAST);
        add(split, BorderLayout.CENTER);
        add(footer, BorderLayout.SOUTH);

        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setMinimumSize(new Dimension(900, 520));
        setSize(1470, 870);
        setLocationByPlatform(true);
    }

    private static JPanel titled(String title, JScrollPane body, JButton action) {
        var panel = new JPanel(new BorderLayout(0, 5));
        panel.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));
        panel.add(new JLabel(title), BorderLayout.NORTH);
        panel.add(body, BorderLayout.CENTER);
        if (action != null) {
            panel.add(action, BorderLayout.SOUTH);
        }
        return panel;
    }

    private void connect() {
        documents.addListSelectionListener(event -> {
            if (!selecting && !event.getValueIsAdjusting()) {
                open(documents.getSelectedIndex());
            }
        });
        table.getSelectionModel().addListSelectionListener(event -> {
            if (!selecting && !event.getValueIsAdjusting()) {
                selection = table.selected();
                canvas.select(selection, true);
                updateControls();
            }
        });
        previous.addActionListener(event -> open(current - 1));
        next.addActionListener(event -> open(current + 1));
        save.addActionListener(event -> saveCurrent());
        cancel.addActionListener(event -> discardCurrent());
        delete.addActionListener(event -> delete());
        cached.addActionListener(event -> {
            table.commit();
            showCurrent(false);
            canvas.select(selection, true);
        });
        removeTag.addActionListener(event -> {
            String tag = tagList.getSelectedValue();
            if (tag != null) {
                updateTags(Set.of(), tag);
            }
        });
        tagList.addListSelectionListener(event -> updateControls());
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent event) { closeEditor(); }
        });
    }

    private void discover() {
        try {
            List<Path> paths = ExamFiles.pdfs(exams);
            Map<Path, Path> outputs = new HashMap<>();
            Set<Path> existing = new HashSet<>();
            for (Path path : paths) {
                Path output = ExamFiles.output(path);
                try {
                    output = ExamFiles.directoryLocation(output);
                } catch (IOException ex) {
                    // Keep the PDF available in the editor even if its output cannot be resolved.
                    System.err.println("Could not resolve crop directory for " + path + ": " + ex.getMessage());
                }
                outputs.put(path, output);
                if (Files.isRegularFile(ExamFiles.index(path))) {
                    existing.add(output);
                }
            }
            List<String> stored;
            try {
                stored = tagStore.read();
            } catch (IOException ex) {
                stored = List.of();
                SwingUtilities.invokeLater(() -> error("Could not read the tags cache", ex));
            }
            List<String> available = stored;
            SwingUtilities.invokeLater(() -> {
                pdfs = paths;
                outputKeys.putAll(outputs);
                indexed.addAll(existing);
                tags.addAll(available);
                refreshTags();
                documents.setListData(paths.toArray(Path[]::new));
                if (paths.isEmpty()) {
                    status.setText("No PDFs found under " + exams);
                } else {
                    open(0);
                }
            });
        } catch (IOException | java.io.UncheckedIOException ex) {
            SwingUtilities.invokeLater(() -> {
                status.setText("Could not scan " + exams);
                error("Could not scan exam files", ex);
            });
        }
    }

    private Path pdf() { return current < 0 ? null : pdfs.get(current); }
    private Draft draft() { return drafts.get(outputKeys.get(pdf())); }

    private void open(int index) {
        if (index < 0 || index >= pdfs.size() || index == current) {
            return;
        }
        table.commit();
        Draft old = draft();
        if (old != null && old.dirty() && !outputKeys.get(pdf()).equals(outputKeys.get(pdfs.get(index)))) {
            int answer = JOptionPane.showOptionDialog(this,
                    "Save changes to " + pdf().getFileName() + " before switching documents?",
                    "Unsaved changes", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null,
                    new Object[]{"Save", "Discard", "Keep draft", "Cancel"}, "Save");
            if (answer == 0) {
                saveCurrent();
            } else if (answer == 1) {
                old.discard();
            } else if (answer != 2) {
                selectDocument(current);
                return;
            }
        }

        current = index;
        selection = null;
        selectDocument(index);
        documents.ensureIndexIsVisible(index);
        var nearby = new ArrayList<Path>();
        nearby.add(pdf());
        if (index + 1 < pdfs.size()) {
            nearby.add(pdfs.get(index + 1));
        }
        if (index > 0) {
            nearby.add(pdfs.get(index - 1));
        }
        loader.prefetch(nearby);
        Draft loaded = draft();
        if (loaded != null && loaded.failed != null) {
            dataOnly.setSelected(!loaded.failed.images());
        }
        showCurrent(true);
    }

    private void selectDocument(int index) {
        selecting = true;
        try {
            documents.setSelectedIndex(index);
        } finally {
            selecting = false;
        }
    }

    private void ready(Path path, Exception error) {
        if (path.equals(pdf())) {
            table.commit();
            showCurrent(false);
            if (error != null) {
                error("Could not load " + path.getFileName(), error);
            }
        }
    }

    private void showCurrent(boolean reset) {
        Path path = pdf();
        var preview = loader.get(path);
        if (preview != null) {
            drafts.computeIfAbsent(outputKeys.get(path), key -> new Draft(preview.boxes()));
        }
        Draft draft = draft();
        List<Box> boxes = draft == null ? List.of() : draft.boxes;
        canvas.show(path, preview, boxes, cached.isSelected(), reset);
        refreshTable(boxes);
        updateControls();
    }

    private void refreshTable(List<Box> boxes) {
        selecting = true;
        try {
            table.update(boxes);
            table.select(selection);
            canvas.select(selection, false);
        } finally {
            selecting = false;
        }
    }

    @Override
    public void select(PdfCanvas.Selection selection) {
        table.commit();
        this.selection = selection;
        selecting = true;
        try {
            table.select(selection);
        } finally {
            selecting = false;
        }
        canvas.select(selection, false);
        updateControls();
    }

    @Override
    public void draw(Rect bounds, boolean subtractive) {
        table.commit();
        Draft draft = draft();
        if (draft == null) {
            return;
        }
        var boxes = new ArrayList<>(draft.boxes);
        if (subtractive) {
            int parent = -1;
            double largest = 0;
            for (int i = 0; i < boxes.size(); i++) {
                double area = boxes.get(i).bounds().intersect(bounds).area();
                if (area > largest) {
                    parent = i;
                    largest = area;
                }
            }
            if (parent < 0) {
                JOptionPane.showMessageDialog(this, "Draw the subtractive box across part of an existing box.",
                        "Subtractive box", JOptionPane.WARNING_MESSAGE);
                return;
            }
            Box box = boxes.get(parent);
            var subs = new ArrayList<>(box.subtractions());
            subs.add(bounds);
            boxes.set(parent, new Box(box.index(), box.name(), box.bounds(), box.tags(), subs));
            apply(boxes, new PdfCanvas.Selection(parent, subs.size() - 1));
        } else {
            boxes.add(Box.next(boxes, bounds));
            apply(boxes, new PdfCanvas.Selection(boxes.size() - 1, -1));
        }
    }

    @Override
    public void resize(PdfCanvas.Selection target, Rect bounds) {
        var draft = draft();
        var boxes = new ArrayList<>(draft.boxes);
        boxes.set(target.box(), boxes.get(target.box()).withBounds(bounds, target.subtraction()));
        draft.boxes = List.copyOf(boxes);
        canvas.updateBoxes(draft.boxes, cached.isSelected());
        table.geometry(draft.boxes, target);
        updateControls();
    }

    @Override
    public void delete() {
        table.commit();
        Draft draft = draft();
        if (selection == null || draft == null) {
            return;
        }
        var boxes = new ArrayList<>(draft.boxes);
        int position = selection.box();
        int sub = selection.subtraction();
        Box box = boxes.get(position);
        String description = sub < 0 ? "box " + box.index() + " (" + box.name() + ")"
                : "subtractive box " + (sub + 1) + " from " + box.name();
        if (JOptionPane.showConfirmDialog(this, "Delete " + description + "?", "Delete box",
                JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
            return;
        }
        if (sub < 0) {
            boxes.remove(position);
            for (int i = 0; i < boxes.size(); i++) {
                Box remaining = boxes.get(i);
                boxes.set(i, new Box(i + 1, remaining.name(), remaining.bounds(),
                        remaining.tags(), remaining.subtractions()));
            }
        } else {
            var subs = new ArrayList<>(box.subtractions());
            subs.remove(sub);
            boxes.set(position, new Box(box.index(), box.name(), box.bounds(), box.tags(), subs));
        }
        apply(boxes, null);
    }

    private void apply(List<Box> boxes, PdfCanvas.Selection selected) {
        draft().boxes = List.copyOf(boxes);
        selection = selected;
        canvas.select(null, false);
        canvas.updateBoxes(boxes, cached.isSelected());
        refreshTable(boxes);
        updateControls();
    }

    private void metadata(int position, int column, String value) {
        Draft draft = draft();
        if (draft == null) {
            return;
        }
        Box box = draft.boxes.get(position);
        Box updated = column == 1 ? new Box(box.index(), value.strip(), box.bounds(), box.tags(), box.subtractions())
                : new Box(box.index(), box.name(), box.bounds(), ExamFiles.tags(value), box.subtractions());
        if (!box.equals(updated)) {
            var boxes = new ArrayList<>(draft.boxes);
            boxes.set(position, updated);
            draft.boxes = List.copyOf(boxes);
            canvas.updateBoxes(boxes, cached.isSelected());
            table.metadata(boxes, position, column);
            if (column == 6) {
                updateTags(Set.copyOf(updated.tags()), null);
            }
            updateControls();
        }
    }

    private void discardCurrent() {
        table.commit();
        Draft draft = draft();
        if (draft != null && draft.dirty()) {
            draft.discard();
            apply(draft.boxes, null);
        }
    }

    private void saveCurrent() {
        table.commit();
        Draft draft = draft();
        if (draft == null) {
            return;
        }
        var request = new Draft.Save(pdf(), draft.boxes, !dataOnly.isSelected());
        if (draft.active == null) {
            draft.active = request;
            draft.failed = null;
            startSave(draft);
        } else if (!request.equals(draft.queued == null ? draft.active : draft.queued)) {
            draft.queued = request;
        }
        updateControls();
    }

    private void startSave(Draft draft) {
        Draft.Save snapshot = draft.active;
        Path path = snapshot.pdf();
        saving++;
        saveWorkers.execute(() -> {
            Exception failure = null;
            try {
                CropExport.save(path, snapshot.boxes(), snapshot.images(), true);
            } catch (Exception ex) {
                failure = ex;
            } catch (LinkageError ex) {
                failure = new IOException("Image encoder could not be loaded", ex);
            }
            Exception result = failure;
            SwingUtilities.invokeLater(() -> finishSave(path, draft, snapshot, result));
        });
    }

    private void finishSave(Path path, Draft draft, Draft.Save snapshot, Exception failure) {
        saving--;
        draft.complete(failure == null);
        if (failure == null) {
            indexed.add(outputKeys.get(path));
            updateTags(snapshot.boxes().stream().flatMap(box -> box.tags().stream())
                    .collect(java.util.stream.Collectors.toSet()), null);
        }
        if (draft.active != null) {
            startSave(draft);
        } else if (draft.refreshImages) {
            draft.refreshImages = false;
            Path output = outputKeys.get(path);
            outputKeys.forEach((alias, key) -> {
                if (output.equals(key)) {
                    loader.invalidate(alias);
                }
            });
        }
        updateControls();
        if (failure != null && draft.active == null) {
            error("Could not save " + path.getFileName() + ". Your draft is still available.", failure);
        }
    }

    private void updateTags(Set<String> additions, String removal) {
        if (removal == null && tags.containsAll(additions)) {
            return;
        }
        tags.addAll(additions);
        if (removal != null) {
            tags.remove(removal);
        }
        refreshTags();
        tagJobs++;
        tagWorker.execute(() -> {
            IOException failure = null;
            List<String> stored = null;
            try {
                tagStore.update(additions, removal);
            } catch (IOException ex) {
                failure = ex;
            }
            try {
                stored = tagStore.read();
            } catch (IOException ex) {
                if (failure == null) {
                    failure = ex;
                } else {
                    failure.addSuppressed(ex);
                }
            }
            IOException result = failure;
            List<String> persisted = stored;
            SwingUtilities.invokeLater(() -> {
                tagJobs--;
                if (tagJobs == 0 && persisted != null) {
                    tags.clear();
                    tags.addAll(persisted);
                    refreshTags();
                }
                updateControls();
                if (result != null) {
                    error("Could not save the tags cache", result);
                }
            });
        });
        updateControls();
    }

    private void refreshTags() { tagList.setListData(tags.toArray(String[]::new)); }

    private void updateControls() {
        Path path = pdf();
        Draft draft = draft();
        boolean loaded = draft != null;
        boolean busy = loaded && draft.active != null;
        previous.setEnabled(current > 0);
        next.setEnabled(current >= 0 && current + 1 < pdfs.size());
        save.setEnabled(loaded);
        save.setText(loaded && draft.failed != null ? "Retry save" : "Save");
        cancel.setEnabled(loaded && draft.dirty());
        delete.setEnabled(loaded && selection != null);
        removeTag.setEnabled(tagList.getSelectedValue() != null);
        documents.repaint();
        progress.setVisible(saving > 0 || tagJobs > 0);
        if (path == null) {
            return;
        }
        var preview = loader.get(path);
        String state;
        if (loader.error(path) != null) {
            state = "Could not load document";
        } else if (preview == null) {
            state = "Loading preview…";
        } else if (!canvas.cached() && preview.pdfError() != null) {
            state = "Could not open PDF: " + preview.pdfError().getMessage();
        } else {
            state = (canvas.cached() ? "Exported images" : "PDF") + " • " + draft.boxes.size() + " boxes";
        }
        if (busy) {
            state += " • Saving…";
        } else if (loaded && draft.failed != null) {
            state += " • Save failed";
        } else if (loaded && draft.dirty()) {
            state += " • Unsaved changes";
        }
        if (saving > (busy ? 1 : 0)) {
            state += " • Saving other documents";
        }
        status.setText(path.getFileName() + "   " + state);
        status.setToolTipText(path + "   " + state);
    }

    private void error(String title, Exception ex) {
        JOptionPane.showMessageDialog(this, ex.getMessage(), title, JOptionPane.ERROR_MESSAGE);
        ex.printStackTrace(System.err);
    }

    private void closeEditor() {
        table.commit();
        if (saving > 0 || tagJobs > 0) {
            JOptionPane.showMessageDialog(this, "A background save is still running. Wait for it to finish.",
                    "Saving", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        long unsaved = drafts.values().stream().filter(Draft::dirty).count();
        if (unsaved > 0 && JOptionPane.showConfirmDialog(this,
                "Close with unsaved changes in " + unsaved + " document(s)?",
                "Unsaved changes", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
            return;
        }
        loader.close();
        tagWorker.shutdown();
        saveWorkers.shutdown();
        dispose();
    }
}
