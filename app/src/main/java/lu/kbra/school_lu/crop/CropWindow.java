package lu.kbra.school_lu.crop;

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
import javax.swing.WindowConstants;

import lu.kbra.school_lu.common.Box;
import lu.kbra.school_lu.common.ExamFiles;
import lu.kbra.school_lu.common.Rect;

final class CropWindow extends JFrame implements PdfCanvas.Editor {
	private static final long serialVersionUID = -411383271466335577L;
	private final Path exams;
	private final TagStore tagStore;
	private final ExecutorService saveWorkers = Executors
			.newFixedThreadPool(Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)));
	private final ExecutorService tagWorker = Executors.newSingleThreadExecutor();
	private final Set<Path> indexed = new HashSet<>();
	private final Map<Path, Path> outputKeys = new HashMap<>();
	private final Map<Path, Draft> drafts = new HashMap<>();
	private final Set<String> tags = new TreeSet<>(String.CASE_INSENSITIVE_ORDER.thenComparing(String::compareTo));

	private final JList<Path> documents = new JList<>();
	private final JList<String> tagList = new JList<>();
	private final PdfCanvas canvas = new PdfCanvas(this);
	private final BoxTable table = new BoxTable(this::metadata, () -> List.copyOf(this.tags), this::delete);
	private final PreviewLoader loader = new PreviewLoader(this::ready, this.canvas::pagesChanged);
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

	CropWindow(final Path exams) {
		super("Exam PDF Box Exporter");
		this.exams = exams;
		this.tagStore = new TagStore(exams);
		this.canvas.loader(this.loader);
		this.build();
		this.connect();
		this.updateControls();
		final Thread discovery = new Thread(this::discover, "exam-discovery");
		discovery.setDaemon(true);
		discovery.start();
	}

	private void build() {
		final var controls = new JPanel();
		controls.add(this.previous);
		controls.add(this.next);
		controls.add(this.dataOnly);
		controls.add(this.cached);
		controls.add(this.cancel);
		controls.add(this.save);

		final var center = new JPanel(new BorderLayout());
		center.add(this.canvas, BorderLayout.CENTER);
		center.add(controls, BorderLayout.SOUTH);

		this.documents.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		this.documents.setCellRenderer(new DefaultListCellRenderer() {
			@Override
			public java.awt.Component getListCellRendererComponent(
					final JList<?> list,
					final Object value,
					final int i,
					final boolean selected,
					final boolean focus) {
				super.getListCellRendererComponent(list, value, i, selected, focus);
				final Path path = (Path) value;
				if (path != null) {
					final String relative = CropWindow.this.exams.relativize(path).toString();
					final var draft = CropWindow.this.drafts.get(CropWindow.this.outputKeys.get(path));
					final String marker = draft != null && draft.failed != null ? "  [save failed]"
							: draft != null && draft.active != null ? "  [saving]"
							: "";
					this.setText(relative + marker);
					this.setToolTipText(path.toString());
					if (!selected) {
						this.setForeground(CropWindow.this.indexed.contains(CropWindow.this.outputKeys.get(path)) ? new Color(0, 115, 59)
								: new Color(157, 36, 36));
					}
				}
				return this;
			}
		});
		this.documents.setToolTipText("");
		final var left = CropWindow.titled("PDF files", new JScrollPane(this.documents), null);
		left.setMinimumSize(new Dimension(115, 100));

		this.tagList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		final var right = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
				CropWindow.titled("Boxes", new JScrollPane(this.table), this.delete),
				CropWindow.titled("Tags cache", new JScrollPane(this.tagList), this.removeTag));
		right.setResizeWeight(.76);
		right.setMinimumSize(new Dimension(230, 160));
		right.setPreferredSize(new Dimension(430, 680));

		this.canvas.setPreferredSize(new Dimension(680, 720));
		final var work = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, center, right);
		work.setResizeWeight(1);
		final var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, work);
		split.setResizeWeight(0);
		split.setDividerLocation(230);

		this.progress.setIndeterminate(true);
		this.progress.setPreferredSize(new Dimension(140, 13));
		this.progress.setVisible(false);
		final var footer = new JPanel(new BorderLayout(8, 0));
		footer.setBorder(BorderFactory.createEmptyBorder(5, 8, 6, 8));
		footer.add(this.status, BorderLayout.CENTER);
		footer.add(this.progress, BorderLayout.EAST);
		this.add(split, BorderLayout.CENTER);
		this.add(footer, BorderLayout.SOUTH);

		this.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
		this.setMinimumSize(new Dimension(900, 520));
		this.setSize(1470, 870);
		this.setLocationByPlatform(true);
	}

	private static JPanel titled(final String title, final JScrollPane body, final JButton action) {
		final var panel = new JPanel(new BorderLayout(0, 5));
		panel.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));
		panel.add(new JLabel(title), BorderLayout.NORTH);
		panel.add(body, BorderLayout.CENTER);
		if (action != null) {
			panel.add(action, BorderLayout.SOUTH);
		}
		return panel;
	}

	private void connect() {
		this.documents.addListSelectionListener(event -> {
			if (!this.selecting && !event.getValueIsAdjusting()) {
				this.open(this.documents.getSelectedIndex());
			}
		});
		this.table.getSelectionModel().addListSelectionListener(event -> {
			if (!this.selecting && !event.getValueIsAdjusting()) {
				this.selection = this.table.selected();
				this.canvas.select(this.selection, true);
				this.updateControls();
			}
		});
		this.previous.addActionListener(event -> this.open(this.current - 1));
		this.next.addActionListener(event -> this.open(this.current + 1));
		this.save.addActionListener(event -> this.saveCurrent());
		this.cancel.addActionListener(event -> this.discardCurrent());
		this.delete.addActionListener(event -> this.delete());
		this.cached.addActionListener(event -> {
			this.table.commit();
			this.showCurrent(false);
			this.canvas.select(this.selection, true);
		});
		this.removeTag.addActionListener(event -> {
			final String tag = this.tagList.getSelectedValue();
			if (tag != null) {
				this.updateTags(Set.of(), tag);
			}
		});
		this.tagList.addListSelectionListener(event -> this.updateControls());
		this.addWindowListener(new WindowAdapter() {
			@Override
			public void windowClosing(final WindowEvent event) {
				CropWindow.this.closeEditor();
			}
		});
	}

	private void discover() {
		try {
			final List<Path> paths = ExamFiles.pdfs(this.exams);
			final Map<Path, Path> outputs = new HashMap<>();
			final Set<Path> existing = new HashSet<>();
			for (final Path path : paths) {
				Path output = ExamFiles.output(path);
				try {
					output = ExamFiles.directoryLocation(output);
				} catch (final IOException ex) {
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
				stored = this.tagStore.read();
			} catch (final IOException ex) {
				stored = List.of();
				SwingUtilities.invokeLater(() -> this.error("Could not read the tags cache", ex));
			}
			final List<String> available = stored;
			SwingUtilities.invokeLater(() -> {
				this.pdfs = paths;
				this.outputKeys.putAll(outputs);
				this.indexed.addAll(existing);
				this.tags.addAll(available);
				this.refreshTags();
				this.documents.setListData(paths.toArray(Path[]::new));
				if (paths.isEmpty()) {
					this.status.setText("No PDFs found under " + this.exams);
				} else {
					this.open(0);
				}
			});
		} catch (IOException | java.io.UncheckedIOException ex) {
			SwingUtilities.invokeLater(() -> {
				this.status.setText("Could not scan " + this.exams);
				this.error("Could not scan exam files", ex);
			});
		}
	}

	private Path pdf() {
		return this.current < 0 ? null : this.pdfs.get(this.current);
	}

	private Draft draft() {
		return this.drafts.get(this.outputKeys.get(this.pdf()));
	}

	private void open(final int index) {
		if (index < 0 || index >= this.pdfs.size() || index == this.current) {
			return;
		}
		this.table.commit();
		final Draft old = this.draft();
		if (old != null && old.dirty() && !this.outputKeys.get(this.pdf()).equals(this.outputKeys.get(this.pdfs.get(index)))) {
			final int answer = JOptionPane.showOptionDialog(this,
					"Save changes to " + this.pdf().getFileName() + " before switching documents?",
					"Unsaved changes",
					JOptionPane.DEFAULT_OPTION,
					JOptionPane.QUESTION_MESSAGE,
					null,
					new Object[] { "Save", "Discard", "Keep draft", "Cancel" },
					"Save");
			if (answer == 0) {
				this.saveCurrent();
			} else if (answer == 1) {
				old.discard();
			} else if (answer != 2) {
				this.selectDocument(this.current);
				return;
			}
		}

		this.current = index;
		this.selection = null;
		this.selectDocument(index);
		this.documents.ensureIndexIsVisible(index);
		final var nearby = new ArrayList<Path>();
		nearby.add(this.pdf());
		if (index + 1 < this.pdfs.size()) {
			nearby.add(this.pdfs.get(index + 1));
		}
		if (index > 0) {
			nearby.add(this.pdfs.get(index - 1));
		}
		this.loader.prefetch(nearby);
		final Draft loaded = this.draft();
		if (loaded != null && loaded.failed != null) {
			this.dataOnly.setSelected(!loaded.failed.images());
		}
		this.showCurrent(true);
	}

	private void selectDocument(final int index) {
		this.selecting = true;
		try {
			this.documents.setSelectedIndex(index);
		} finally {
			this.selecting = false;
		}
	}

	private void ready(final Path path, final Exception error) {
		if (path.equals(this.pdf())) {
			this.table.commit();
			this.showCurrent(false);
			if (error != null) {
				this.error("Could not load " + path.getFileName(), error);
			}
		}
	}

	private void showCurrent(final boolean reset) {
		final Path path = this.pdf();
		final var preview = this.loader.get(path);
		if (preview != null) {
			this.drafts.computeIfAbsent(this.outputKeys.get(path), key -> new Draft(preview.boxes()));
		}
		final Draft draft = this.draft();
		final List<Box> boxes = draft == null ? List.of() : draft.boxes;
		this.canvas.show(path, preview, boxes, this.cached.isSelected(), reset);
		this.refreshTable(boxes);
		this.updateControls();
	}

	private void refreshTable(final List<Box> boxes) {
		this.selecting = true;
		try {
			this.table.update(boxes);
			this.table.select(this.selection);
			this.canvas.select(this.selection, false);
		} finally {
			this.selecting = false;
		}
	}

	@Override
	public void select(final PdfCanvas.Selection selection) {
		this.table.commit();
		this.selection = selection;
		this.selecting = true;
		try {
			this.table.select(selection);
		} finally {
			this.selecting = false;
		}
		this.canvas.select(selection, false);
		this.updateControls();
	}

	@Override
	public void draw(final Rect bounds, final boolean subtractive) {
		this.table.commit();
		final Draft draft = this.draft();
		if (draft == null) {
			return;
		}
		final var boxes = new ArrayList<>(draft.boxes);
		if (subtractive) {
			int parent = -1;
			double largest = 0;
			for (int i = 0; i < boxes.size(); i++) {
				final double area = boxes.get(i).bounds().intersect(bounds).area();
				if (area > largest) {
					parent = i;
					largest = area;
				}
			}
			if (parent < 0) {
				JOptionPane.showMessageDialog(this,
						"Draw the subtractive box across part of an existing box.",
						"Subtractive box",
						JOptionPane.WARNING_MESSAGE);
				return;
			}
			final Box box = boxes.get(parent);
			final var subs = new ArrayList<>(box.subtractions());
			subs.add(bounds);
			boxes.set(parent, new Box(box.index(), box.name(), box.bounds(), box.tags(), subs));
			this.apply(boxes, new PdfCanvas.Selection(parent, subs.size() - 1));
		} else {
			boxes.add(Box.next(boxes, bounds));
			this.apply(boxes, new PdfCanvas.Selection(boxes.size() - 1, -1));
		}
	}

	@Override
	public void resize(final PdfCanvas.Selection target, final Rect bounds) {
		final var draft = this.draft();
		final var boxes = new ArrayList<>(draft.boxes);
		boxes.set(target.box(), boxes.get(target.box()).withBounds(bounds, target.subtraction()));
		draft.boxes = List.copyOf(boxes);
		this.canvas.updateBoxes(draft.boxes, this.cached.isSelected());
		this.table.geometry(draft.boxes, target);
		this.updateControls();
	}

	@Override
	public void delete() {
		this.table.commit();
		final Draft draft = this.draft();
		if (this.selection == null || draft == null) {
			return;
		}
		final var boxes = new ArrayList<>(draft.boxes);
		final int position = this.selection.box();
		final int sub = this.selection.subtraction();
		final Box box = boxes.get(position);
		final String description = sub < 0 ? "box " + box.index() + " (" + box.name() + ")"
				: "subtractive box " + (sub + 1) + " from " + box.name();
		if (JOptionPane.showConfirmDialog(this,
				"Delete " + description + "?",
				"Delete box",
				JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
			return;
		}
		if (sub < 0) {
			boxes.remove(position);
			for (int i = 0; i < boxes.size(); i++) {
				final Box remaining = boxes.get(i);
				boxes.set(i, new Box(i + 1, remaining.name(), remaining.bounds(), remaining.tags(), remaining.subtractions()));
			}
		} else {
			final var subs = new ArrayList<>(box.subtractions());
			subs.remove(sub);
			boxes.set(position, new Box(box.index(), box.name(), box.bounds(), box.tags(), subs));
		}
		this.apply(boxes, null);
	}

	private void apply(final List<Box> boxes, final PdfCanvas.Selection selected) {
		this.draft().boxes = List.copyOf(boxes);
		this.selection = selected;
		this.canvas.select(null, false);
		this.canvas.updateBoxes(boxes, this.cached.isSelected());
		this.refreshTable(boxes);
		this.updateControls();
	}

	private void metadata(final int position, final int column, final String value) {
		final Draft draft = this.draft();
		if (draft == null) {
			return;
		}
		final Box box = draft.boxes.get(position);
		final Box updated = column == 1 ? new Box(box.index(), value.strip(), box.bounds(), box.tags(), box.subtractions())
				: new Box(box.index(), box.name(), box.bounds(), ExamFiles.tags(value), box.subtractions());
		if (!box.equals(updated)) {
			final var boxes = new ArrayList<>(draft.boxes);
			boxes.set(position, updated);
			draft.boxes = List.copyOf(boxes);
			this.canvas.updateBoxes(boxes, this.cached.isSelected());
			this.table.metadata(boxes, position, column);
			if (column == 6) {
				this.updateTags(Set.copyOf(updated.tags()), null);
			}
			this.updateControls();
		}
	}

	private void discardCurrent() {
		this.table.commit();
		final Draft draft = this.draft();
		if (draft != null && draft.dirty()) {
			draft.discard();
			this.apply(draft.boxes, null);
		}
	}

	private void saveCurrent() {
		this.table.commit();
		final Draft draft = this.draft();
		if (draft == null) {
			return;
		}
		final var request = new Draft.Save(this.pdf(), draft.boxes, !this.dataOnly.isSelected());
		if (draft.active == null) {
			draft.active = request;
			draft.failed = null;
			this.startSave(draft);
		} else if (!request.equals(draft.queued == null ? draft.active : draft.queued)) {
			draft.queued = request;
		}
		this.updateControls();
	}

	private void startSave(final Draft draft) {
		final Draft.Save snapshot = draft.active;
		final Path path = snapshot.pdf();
		this.saving++;
		this.saveWorkers.execute(() -> {
			Exception failure = null;
			try {
				CropExport.save(path, snapshot.boxes(), snapshot.images(), true);
			} catch (final Exception ex) {
				failure = ex;
			} catch (final LinkageError ex) {
				failure = new IOException("Image encoder could not be loaded", ex);
			}
			final Exception result = failure;
			SwingUtilities.invokeLater(() -> this.finishSave(path, draft, snapshot, result));
		});
	}

	private void finishSave(final Path path, final Draft draft, final Draft.Save snapshot, final Exception failure) {
		this.saving--;
		draft.complete(failure == null);
		if (failure == null) {
			this.indexed.add(this.outputKeys.get(path));
			this.updateTags(snapshot.boxes().stream().flatMap(box -> box.tags().stream()).collect(java.util.stream.Collectors.toSet()),
					null);
		}
		if (draft.active != null) {
			this.startSave(draft);
		} else if (draft.refreshImages) {
			draft.refreshImages = false;
			final Path output = this.outputKeys.get(path);
			this.outputKeys.forEach((alias, key) -> {
				if (output.equals(key)) {
					this.loader.invalidate(alias);
				}
			});
		}
		this.updateControls();
		if (failure != null && draft.active == null) {
			this.error("Could not save " + path.getFileName() + ". Your draft is still available.", failure);
		}
	}

	private void updateTags(final Set<String> additions, final String removal) {
		if (removal == null && this.tags.containsAll(additions)) {
			return;
		}
		this.tags.addAll(additions);
		if (removal != null) {
			this.tags.remove(removal);
		}
		this.refreshTags();
		this.tagJobs++;
		this.tagWorker.execute(() -> {
			IOException failure = null;
			List<String> stored = null;
			try {
				this.tagStore.update(additions, removal);
			} catch (final IOException ex) {
				failure = ex;
			}
			try {
				stored = this.tagStore.read();
			} catch (final IOException ex) {
				if (failure == null) {
					failure = ex;
				} else {
					failure.addSuppressed(ex);
				}
			}
			final IOException result = failure;
			final List<String> persisted = stored;
			SwingUtilities.invokeLater(() -> {
				this.tagJobs--;
				if (this.tagJobs == 0 && persisted != null) {
					this.tags.clear();
					this.tags.addAll(persisted);
					this.refreshTags();
				}
				this.updateControls();
				if (result != null) {
					this.error("Could not save the tags cache", result);
				}
			});
		});
		this.updateControls();
	}

	private void refreshTags() {
		this.tagList.setListData(this.tags.toArray(String[]::new));
	}

	private void updateControls() {
		final Path path = this.pdf();
		final Draft draft = this.draft();
		final boolean loaded = draft != null;
		final boolean busy = loaded && draft.active != null;
		this.previous.setEnabled(this.current > 0);
		this.next.setEnabled(this.current >= 0 && this.current + 1 < this.pdfs.size());
		this.save.setEnabled(loaded);
		this.save.setText(loaded && draft.failed != null ? "Retry save" : "Save");
		this.cancel.setEnabled(loaded && draft.dirty());
		this.delete.setEnabled(loaded && this.selection != null);
		this.removeTag.setEnabled(this.tagList.getSelectedValue() != null);
		this.documents.repaint();
		this.progress.setVisible(this.saving > 0 || this.tagJobs > 0);
		if (path == null) {
			return;
		}
		final var preview = this.loader.get(path);
		String state;
		if (this.loader.error(path) != null) {
			state = "Could not load document";
		} else if (preview == null) {
			state = "Loading preview…";
		} else if (!this.canvas.cached() && preview.pdfError() != null) {
			state = "Could not open PDF: " + preview.pdfError().getMessage();
		} else {
			state = (this.canvas.cached() ? "Exported images" : "PDF") + " • " + draft.boxes.size() + " boxes";
		}
		if (busy) {
			state += " • Saving…";
		} else if (loaded && draft.failed != null) {
			state += " • Save failed";
		} else if (loaded && draft.dirty()) {
			state += " • Unsaved changes";
		}
		if (this.saving > (busy ? 1 : 0)) {
			state += " • Saving other documents";
		}
		this.status.setText(path.getFileName() + "   " + state);
		this.status.setToolTipText(path + "   " + state);
	}

	private void error(final String title, final Exception ex) {
		JOptionPane.showMessageDialog(this, ex.getMessage(), title, JOptionPane.ERROR_MESSAGE);
		ex.printStackTrace(System.err);
	}

	private void closeEditor() {
		this.table.commit();
		if (this.saving > 0 || this.tagJobs > 0) {
			JOptionPane.showMessageDialog(this,
					"A background save is still running. Wait for it to finish.",
					"Saving",
					JOptionPane.INFORMATION_MESSAGE);
			return;
		}
		final long unsaved = this.drafts.values().stream().filter(Draft::dirty).count();
		if (unsaved > 0 && JOptionPane.showConfirmDialog(this,
				"Close with unsaved changes in " + unsaved + " document(s)?",
				"Unsaved changes",
				JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
			return;
		}
		this.loader.close();
		this.tagWorker.shutdown();
		this.saveWorkers.shutdown();
		this.dispose();
	}
}
