package lu.kbra.school_lu.categorizer;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.WindowConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import lu.kbra.school_lu.common.ExamDates;
import lu.kbra.school_lu.common.ExamFiles;
import lu.kbra.school_lu.common.ExamName;

final class CategorizerWindow extends JFrame {
	private static final long serialVersionUID = 4534824030236575028L;

	private enum Mode {
		CATEGORIZE("Categorize"),
		LANGUAGE("Rename VNONE"),
		DATE("Review dates");

		private final String label;

		Mode(final String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return this.label;
		}
	}

	private record Batch(
			Path source,
			Path destination,
			List<Path> pdfs,
			ExamImport.Catalog catalog,
			SortedList sorted,
			LanguageRenamer renamer) {
	}

	private final Path repositoryExams;
	private final JTextField sourcePath = new JTextField();
	private final JTextField destinationPath = new JTextField();
	private final JButton chooseSource = new JButton("Browse source…");
	private final JButton chooseDestination = new JButton("Browse destination…");
	private final JComboBox<Mode> mode = new JComboBox<>(Mode.values());
	private final JTextField date = new JTextField(10);
	private final Map<Path, String> dateDrafts = new HashMap<>();
	private final JLabel targetLabel = new JLabel("Copy to");
	private final JButton load = new JButton("Load PDFs");
	private final JLabel status = new JLabel("Select a source directory and load its PDFs.");
	private final JList<Path> documents = new JList<>();
	private final JTextField documentSearch = new JTextField();
	private final DocumentUsage usage = new DocumentUsage(this::delete);
	private final JCheckBox force = new JCheckBox("Force copy");
	private ExamImport.Fields shownFields;
	private final ExamPreview preview = new ExamPreview(this::rerun);
	private final JButton previous = new JButton("Previous document");
	private final JButton next = new JButton("Next document");
	private final JButton applyAll = new JButton("Apply to all");
	private DateRun dateRun;
	private final JButton copy = new JButton("Copy and next");
	private final JTextArea targetPath = new JTextArea(3, 15);
	private final Map<Path, ExamImport.Fields> drafts = new HashMap<>();

	private ExamImport.Catalog catalog = new ExamImport.Catalog();
	private final CompletionField section = new CompletionField("Sections", () -> this.catalog.sections(), this::update, true);
	private final CompletionField subject = new CompletionField("Subject",
			this::subjects,
			this::subjectChanged,
			false,
			ExamName::normalizePart);
	private final CompletionField year = new CompletionField("Year", () -> this.catalog.years(), this::update);
	private final CompletionField season = new CompletionField("Season", () -> this.catalog.seasons(), this::update);
	private final CompletionField name = new CompletionField("Name",
			() -> this.catalog.names(),
			this::update,
			false,
			ExamName::normalizePart);
	private final JComboBox<String> subtype = new JComboBox<>(new String[] { "Normal", "REP", "AJOU" });
	private final CompletionField language = new CompletionField("Language", () -> this.catalog.languages(), this::update, true);
	private final JComboBox<String> type = new JComboBox<>(ExamImport.TYPES.toArray(String[]::new));

	private final List<JComponent> tabOrder = List.of(this.section.editor(),
			this.subject.editor(),
			this.year.editor(),
			this.date,
			this.season.editor(),
			this.subtype,
			this.name.editor(),
			this.language.editor(),
			this.type,
			this.force,
			this.copy);

	private final Map<Path, ExamImport.Fields> defaults = new HashMap<>();
	private final JLabel progress = new JLabel();
	private OcrBatch ocr;
	private boolean reorder;
	private Batch batch;
	private String loadedSource;
	private String loadedDestination;
	private ExamImport.Fields last;
	private int current = -1;
	private boolean selecting;
	private boolean busy;

	CategorizerWindow(final Path repositoryExams, final Path source, final Path destination) {
		super("Exam Categorizer");
		this.repositoryExams = repositoryExams;
		if (source != null) {
			this.sourcePath.setText(source.toString());
		}
		if (destination != null) {
			this.destinationPath.setText(destination.toString());
		}
		this.build();
		this.connect();
		this.update();
		if (source != null && destination != null) {
			SwingUtilities.invokeLater(this::load);
		}
	}

	private void subjectChanged() {
		if (this.selecting) {
			return;
		}
		final String value = ExamImport.languageForSubject(this.subject.value(), this.language.value(), "");
		if (!value.equals(this.language.value())) {
			this.language.value(value);
		}
		this.update();
	}

	private List<String> subjects() {
		return this.catalog.subjects(this.section.value());
	}

	private void build() {
		final var directories = new JPanel(new GridBagLayout());
		directories.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));
		CategorizerWindow.directoryRow(directories, 0, "Source directory", this.sourcePath, this.chooseSource);
		CategorizerWindow.directoryRow(directories, 1, "Destination", this.destinationPath, this.chooseDestination);
		final GridBagConstraints loadPosition = CategorizerWindow.constraints(3, 0);
		directories.add(this.mode, CategorizerWindow.constraints(3, 1));
		directories.add(this.load, loadPosition);

		this.documents.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		this.documents.setCellRenderer(new DefaultListCellRenderer() {
			@Override
			public Component getListCellRendererComponent(
					final JList<?> list,
					final Object value,
					final int index,
					final boolean selected,
					final boolean focus) {
				super.getListCellRendererComponent(list, value, index, selected, focus);
				if (value instanceof final Path pdf && CategorizerWindow.this.batch != null) {
					final var sorted = CategorizerWindow.this.batch.sorted;
					final var scan = sorted == null ? null : sorted.result(pdf);
					final String recorded = CategorizerWindow.this.catalog.date(pdf, "");
					final String valueDate = recorded.isEmpty() && scan != null ? scan.date() : recorded;
					final String date = valueDate.isEmpty() ? "" : valueDate + "  ";
					this.setText(
							(CategorizerWindow.this.batch.sorted != null && CategorizerWindow.this.batch.sorted.contains(pdf) ? "✓  " : "")
									+ date + CategorizerWindow.this.batch.source.relativize(pdf));
					this.setToolTipText(scan == null ? pdf.toString() : scan.date() + "  " + scan.sections() + "  " + pdf);
				}
				return this;
			}
		});
		this.documents.setToolTipText("");
		final var sourceList = new JScrollPane(this.documents);
		final var searchPanel = new JPanel(new BorderLayout(6, 0));
		searchPanel.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
		final var searchLabel = new JLabel("Search");
		searchLabel.setLabelFor(this.documentSearch);
		this.documentSearch.setToolTipText("Find an exam by filename or path. Enter jumps to the next match; Ctrl+F focuses search.");
		searchPanel.add(searchLabel, BorderLayout.WEST);
		searchPanel.add(this.documentSearch, BorderLayout.CENTER);
		final var documentPanel = new JPanel(new BorderLayout());
		documentPanel.setPreferredSize(new Dimension(275, 650));
		documentPanel.add(searchPanel, BorderLayout.NORTH);
		documentPanel.add(sourceList, BorderLayout.CENTER);
		final var center = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, documentPanel, this.preview);
		center.setResizeWeight(0);

		final var fields = new JPanel(new GridBagLayout());
		fields.setBorder(BorderFactory.createEmptyBorder(5, 6, 8, 8));
		this.section.editor().setToolTipText("Separate sections with commas, e.g. GIN,GIG");
		CategorizerWindow.row(fields, 0, "Sections", this.section, this.section.editor());
		CategorizerWindow.row(fields, 1, "Subject", this.subject, this.subject.editor());
		CategorizerWindow.row(fields, 2, "Year", this.year, this.year.editor());
		this.date.setToolTipText("YYYY-MM-DD. Leave blank for an undated filename.");
		CategorizerWindow.row(fields, 3, "Date (optional)", this.date, this.date);
		CategorizerWindow.row(fields, 4, "Season", this.season, this.season.editor());
		CategorizerWindow.row(fields, 5, "Subtype", this.subtype, this.subtype);
		CategorizerWindow.row(fields, 6, "Name (optional)", this.name, this.name.editor());
		this.language.editor()
				.setToolTipText("Separate languages with commas, e.g. VFRENCH,VGERMAN. Use VNONE alone for an unknown language.");
		CategorizerWindow.row(fields, 7, "Language", this.language, this.language.editor());
		CategorizerWindow.row(fields, 8, "Document type", this.type, this.type);
		this.targetLabel.setLabelFor(this.targetPath);
		fields.add(this.targetLabel, CategorizerWindow.constraints(0, 9));
		this.targetPath.setEditable(false);
		this.targetPath.setLineWrap(true);
		this.targetPath.setBorder(new JTextField().getBorder());
		final var targetPosition = CategorizerWindow.constraints(0, 10);
		targetPosition.gridwidth = 2;
		targetPosition.fill = GridBagConstraints.HORIZONTAL;
		fields.add(new JScrollPane(this.targetPath), targetPosition);
		final var actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
		this.force.setToolTipText("Overwrite different files at the listed destinations for this copy only");
		actions.add(this.force);
		actions.add(this.copy);
		final var copyPosition = CategorizerWindow.constraints(0, 11);
		copyPosition.gridwidth = 2;
		copyPosition.fill = GridBagConstraints.HORIZONTAL;
		fields.add(actions, copyPosition);
		final var form = new JPanel(new BorderLayout());
		form.setPreferredSize(new Dimension(345, 420));
		form.setMinimumSize(new Dimension(280, 100));
		form.add(fields, BorderLayout.NORTH);
		form.add(this.usage, BorderLayout.CENTER);

		final var body = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, center, form);
		body.setResizeWeight(1);
		final var navigation = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
		navigation.add(this.previous);
		navigation.add(this.next);
		this.applyAll.setToolTipText("Rename undated PDFs with completed scans using each file’s reviewed or detected date.");
		navigation.add(this.applyAll);
		final var footer = new JPanel(new BorderLayout());
		footer.add(navigation, BorderLayout.WEST);
		footer.add(this.status, BorderLayout.CENTER);
		footer.add(this.progress, BorderLayout.EAST);
		this.add(directories, BorderLayout.NORTH);
		this.add(body, BorderLayout.CENTER);
		this.add(footer, BorderLayout.SOUTH);

		this.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
		this.setMinimumSize(new Dimension(895, 570));
		this.setSize(1360, 850);
		this.setLocationByPlatform(true);
	}

	private static GridBagConstraints constraints(final int x, final int y) {
		final var constraints = new GridBagConstraints();
		constraints.gridx = x;
		constraints.gridy = y;
		constraints.insets = new Insets(3, 4, 3, 4);
		constraints.anchor = GridBagConstraints.LINE_START;
		return constraints;
	}

	private static void row(final JPanel panel, final int index, final String title, final JComponent editor, final Component focus) {
		final var label = new JLabel(title);
		label.setLabelFor(focus);
		panel.add(label, CategorizerWindow.constraints(0, index));
		final var field = CategorizerWindow.constraints(1, index);
		field.weightx = 1;
		field.fill = GridBagConstraints.HORIZONTAL;
		panel.add(editor, field);
	}

	private static void
			directoryRow(final JPanel panel, final int index, final String title, final JTextField input, final JButton browse) {
		CategorizerWindow.row(panel, index, title, input, input);
		panel.add(browse, CategorizerWindow.constraints(2, index));
	}

	private void connect() {
		this.chooseSource.addActionListener(event -> this.choose(this.sourcePath, "Choose the source PDF directory"));
		this.chooseDestination.addActionListener(event -> this.choose(this.destinationPath, "Choose the exam destination directory"));
		this.mode.setToolTipText("Choose a task. Rename modes review existing destination PDFs in place.");
		this.mode.addActionListener(event -> this.changeMode());
		this.load.addActionListener(event -> this.load());
		this.sourcePath.addActionListener(event -> this.load());
		this.destinationPath.addActionListener(event -> this.load());
		final var directoryChanges = new DocumentListener() {
			@Override
			public void insertUpdate(final DocumentEvent event) {
				CategorizerWindow.this.update();
			}

			@Override
			public void removeUpdate(final DocumentEvent event) {
				CategorizerWindow.this.update();
			}

			@Override
			public void changedUpdate(final DocumentEvent event) {
				CategorizerWindow.this.update();
			}
		};
		this.date.getDocument().addDocumentListener(directoryChanges);
		this.sourcePath.getDocument().addDocumentListener(directoryChanges);
		this.destinationPath.getDocument().addDocumentListener(directoryChanges);
		this.documentSearch.getDocument().addDocumentListener(new DocumentListener() {
			@Override
			public void insertUpdate(final DocumentEvent event) {
				CategorizerWindow.this.searchDocuments(false);
			}

			@Override
			public void removeUpdate(final DocumentEvent event) {
				CategorizerWindow.this.searchDocuments(false);
			}

			@Override
			public void changedUpdate(final DocumentEvent event) {
				CategorizerWindow.this.searchDocuments(false);
			}
		});
		this.documentSearch.addActionListener(event -> this.searchDocuments(true));
		this.getRootPane()
				.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
				.put(KeyStroke.getKeyStroke(KeyEvent.VK_F, InputEvent.CTRL_DOWN_MASK), "findExam");
		this.getRootPane().getActionMap().put("findExam", new AbstractAction() {
			@Override
			public void actionPerformed(final ActionEvent event) {
				if (CategorizerWindow.this.documentSearch.isEnabled()) {
					CategorizerWindow.this.documentSearch.requestFocusInWindow();
					CategorizerWindow.this.documentSearch.selectAll();
				}
			}
		});
		this.documents.addListSelectionListener(event -> {
			if (!this.selecting && !event.getValueIsAdjusting()) {
				this.select(this.documents.getSelectedIndex());
			}
		});
		this.previous.addActionListener(event -> this.select(this.current - 1));
		this.next.addActionListener(event -> this.select(this.current + 1));
		this.copy.addActionListener(event -> this.copy());
		this.applyAll.addActionListener(event -> this.applyDates());
		this.subtype.addActionListener(event -> this.update());
		this.type.addActionListener(event -> this.update());
		this.copy.setToolTipText("Copy and next (Ctrl+Enter)");
		// Dispatch before focused controls (especially the usage table) handle Ctrl+Enter.
		final var focus = KeyboardFocusManager.getCurrentKeyboardFocusManager();
		final KeyEventDispatcher shortcut = event -> {
			if (!this.isFocused()) {
				return false;
			}
			if (event.getKeyCode() == KeyEvent.VK_TAB && event.getID() == KeyEvent.KEY_PRESSED
					&& (event.getModifiersEx() == 0 || event.getModifiersEx() == InputEvent.SHIFT_DOWN_MASK)) {
				return this.moveFieldFocus(event.isShiftDown());
			}
			if (event.getModifiersEx() != InputEvent.CTRL_DOWN_MASK) {
				return false;
			}
			if (event.getID() == KeyEvent.KEY_TYPED) {
				return event.getKeyChar() == '\n' || event.getKeyChar() == '\r';
			}
			if (event.getKeyCode() != KeyEvent.VK_ENTER) {
				return false;
			}
			if (event.getID() == KeyEvent.KEY_PRESSED && this.copy.isEnabled()) {
				this.copy.doClick(0);
			}
			return true;
		};
		this.addWindowListener(new WindowAdapter() {
			@Override
			public void windowOpened(final WindowEvent event) {
				focus.addKeyEventDispatcher(shortcut);
			}

			@Override
			public void windowClosed(final WindowEvent event) {
				focus.removeKeyEventDispatcher(shortcut);
			}

			@Override
			public void windowClosing(final WindowEvent event) {
				if (!CategorizerWindow.this.busy) {
					CategorizerWindow.this.usage.clear();
					CategorizerWindow.this.preview.close();
					if (CategorizerWindow.this.ocr != null) {
						CategorizerWindow.this.ocr.stop();
					}
					CategorizerWindow.this.dispose();
				}
			}
		});
	}

	private boolean moveFieldFocus(final boolean backward) {
		final Component owner = this.getFocusOwner();
		int index = this.tabOrder.indexOf(owner);
		if (index < 0) {
			return false;
		}
		if (owner.getParent() instanceof final CompletionField field && !backward) {
			field.accept();
		} else if (owner instanceof final JComboBox<?> combo) {
			combo.hidePopup();
		}
		for (int i = 0; i < this.tabOrder.size(); i++) {
			index = Math.floorMod(index + (backward ? -1 : 1), this.tabOrder.size());
			final JComponent next = this.tabOrder.get(index);
			if (next.isEnabled() && next.isShowing() && next.requestFocusInWindow()) {
				return true;
			}
		}
		return false;
	}

	private void choose(final JTextField field, final String title) {
		final var chooser = new JFileChooser();
		chooser.setDialogTitle(title);
		chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
		if (!field.getText().isBlank()) {
			chooser.setSelectedFile(new java.io.File(field.getText().strip()));
		}
		if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
			field.setText(chooser.getSelectedFile().getAbsolutePath());
			if (field == this.destinationPath && this.mode.getSelectedItem() != Mode.CATEGORIZE) {
				this.load();
			}
		}
	}

	private void changeMode() {
		if (this.ocr != null) {
			this.ocr.stop();
		}
		this.progress.setText("");
		if (this.current >= 0 && this.batch.renamer == null) {
			this.drafts.put(this.batch.pdfs.get(this.current), this.fields());
		}
		this.current = -1;
		this.batch = null;
		this.documentSearch.setText("");
		this.documents.setListData(new Path[0]);
		this.preview.document(null, List.of());
		this.usage.clear();
		final boolean renaming = this.mode.getSelectedItem() != Mode.CATEGORIZE;
		this.force.setSelected(false);
		this.force.setVisible(!renaming);
		this.targetLabel.setText(this.mode.getSelectedItem() == Mode.DATE ? "Save to"
				: renaming ? "Rename to"
				: "Copy to");
		this.copy.setText(this.mode.getSelectedItem() == Mode.DATE ? "Save date and next"
				: renaming ? "Rename and next"
				: "Copy and next");
		this.copy.setToolTipText(this.copy.getText() + " (Ctrl+Enter)");
		this.showStatus(renaming ? "Choose a destination to review existing PDFs." : "Select a source directory and load its PDFs.");
		this.update();
		this.load();
	}

	private void load() {
		if (!this.load.isEnabled()) {
			return;
		}
		final boolean renaming = this.mode.getSelectedItem() != Mode.CATEGORIZE;
		final boolean dates = this.mode.getSelectedItem() == Mode.DATE;
		final String from = this.sourcePath.getText().strip();
		final String to = this.destinationPath.getText().strip();
		Path source;
		Path destination;
		try {
			source = Path.of(renaming ? to : from).toAbsolutePath().normalize();
			destination = Path.of(to).toAbsolutePath().normalize();
		} catch (final IllegalArgumentException ex) {
			this.showStatus("Invalid directory: " + ex.getMessage());
			return;
		}
		final OcrBatch previousScan = this.ocr;
		if (previousScan != null) {
			previousScan.stop();
		}
		this.reorder = false;
		this.progress.setText("");
		this.setBusy(true, "Scanning for PDFs and exam codes…");
		new SwingWorker<Batch, Void>() {
			@Override
			protected Batch doInBackground() throws IOException, InterruptedException {
				if (previousScan != null) {
					previousScan.awaitStop();
				}
				final Path root = source.toRealPath();
				if (Files.exists(destination) && !Files.isDirectory(destination)) {
					throw new IOException("Destination is not a directory: " + destination);
				}
				final Path output = ExamFiles.directoryLocation(destination);
				final var choices = new ExamImport.Catalog();
				choices.loadDates(output, ExamDates.read(output));
				if (renaming) {
					final var renamer = new LanguageRenamer();
					final var files = renamer.scan(output, choices, dates);
					final var cache = dates ? new SortedList(output, files) : null;
					return new Batch(output, output, files, choices, cache, renamer);
				}
				final List<Path> pdfs = new ArrayList<>(ExamImport.sources(root, output));
				if (CategorizerWindow.this.repositoryExams != null && Files.isDirectory(CategorizerWindow.this.repositoryExams)
						&& !Files.isSameFile(root, CategorizerWindow.this.repositoryExams)
						&& (!Files.exists(output) || !Files.isSameFile(output, CategorizerWindow.this.repositoryExams))) {
					choices.read(CategorizerWindow.this.repositoryExams);
				}
				if (!root.equals(output) && Files.isDirectory(output)) {
					choices.read(output);
				}
				if (Files.isRegularFile(root.resolve(ExamDates.FILE))) {
					choices.loadDates(root, ExamDates.read(root));
				}
				final boolean indexedSource = root.equals(output)
						|| CategorizerWindow.this.repositoryExams != null && Files.isDirectory(CategorizerWindow.this.repositoryExams)
								&& Files.isSameFile(root, CategorizerWindow.this.repositoryExams);
				for (final Path pdf : pdfs) {
					final var fields = ExamImport.parse(pdf.getFileName().toString());
					if (fields != null) {
						choices.add(fields);
						if (indexedSource) {
							choices.index(pdf);
						}
					}
				}
				final var sorted = new SortedList(root, output, pdfs, choices);
				OcrBatch.sort(pdfs, sorted);
				return new Batch(root, output, pdfs, choices, sorted, null);
			}

			@Override
			protected void done() {
				try {
					final Batch result = this.get();
					if (CategorizerWindow.this.current >= 0 && !renaming) {
						CategorizerWindow.this.drafts.put(CategorizerWindow.this.batch.pdfs.get(CategorizerWindow.this.current),
								CategorizerWindow.this.fields());
					}
					CategorizerWindow.this.batch = result;
					CategorizerWindow.this.startOcr();
					CategorizerWindow.this.catalog = result.catalog;
					CategorizerWindow.this.loadedSource = from;
					CategorizerWindow.this.loadedDestination = to;
					CategorizerWindow.this.selecting = true;
					CategorizerWindow.this.documents.setListData(result.pdfs.toArray(Path[]::new));
					CategorizerWindow.this.selecting = false;
					CategorizerWindow.this.current = -1;
					if (result.pdfs.isEmpty()) {
						CategorizerWindow.this.preview.document(null, List.of());
						CategorizerWindow.this.usage.clear();
						CategorizerWindow.this.setBusy(false,
								(dates ? "No exam PDFs under "
										: renaming ? "No VNONE PDFs under "
										: "No PDFs found under ") + result.source);
					} else {
						CategorizerWindow.this.setBusy(false, result.pdfs.size() + " PDFs found");
						CategorizerWindow.this.select(0);
						CategorizerWindow.this.searchDocuments(false);
					}
				} catch (final InterruptedException ex) {
					Thread.currentThread().interrupt();
					CategorizerWindow.this.setBusy(false, "Directory scan interrupted.");
				} catch (final ExecutionException ex) {
					CategorizerWindow.this.startOcr();
					CategorizerWindow.this.setBusy(false, "Could not load PDFs: " + ex.getCause().getMessage());
				}
			}
		}.execute();
	}

	private void startOcr() {
		if (this.batch == null || this.batch.sorted == null) {
			return;
		}
		this.ocr = new OcrBatch(this.batch.sorted, this::scanned);
		this.ocr.start(this.batch.pdfs);
		this.progress.setText(this.batch.pdfs.stream().anyMatch(file -> this.batch.sorted.result(file) == null) ? "Scanning headers…" : "");
	}

	private void rerun(final ExamOcr.Field field, final ExamOcr.Box box) {
		if (this.busy || this.current < 0 || this.batch.sorted == null) {
			return;
		}
		this.progress.setText("Reading selection…");
		this.ocr.rerun(this.batch.pdfs.get(this.current), field, box);
	}

	private void scanned(final OcrBatch.Update update) {
		final Path file = update.file();
		final boolean selected = this.current >= 0 && file.equals(this.batch.pdfs.get(this.current));
		final var result = update.result();
		this.progress.setText(update.message().length() > 45 ? update.message().substring(0, 42) + "…" : update.message());
		this.progress.setToolTipText(update.message());
		if (this.batch.renamer != null) {
			if (result != null) {
				if (!result.date().isEmpty() && update.field() == ExamOcr.Field.DATE) {
					this.dateDrafts.put(file, result.date());
					if (selected && this.dateRun == null) {
						this.date.setText(result.date());
					}
				}
				if (selected && this.dateRun == null) {
					this.preview.overlay.show(result, update.field());
					this.documentStatus(file, result);
				}
			}
			if (this.dateRun == null) {
				this.documents.repaint();
			}
			return;
		}
		if (result != null && (selected || this.drafts.containsKey(file))) {
			final var values = selected ? this.fields() : this.drafts.get(file);
			final var merged = this.merge(file, values, result, update.field());
			this.drafts.put(file, merged);
			if (selected) {
				this.selecting = true;
				try {
					if (!merged.section().equals(values.section())) {
						this.section.value(merged.section());
					}
					if (!merged.date().equals(values.date())) {
						this.date.setText(merged.date());
					}
					if (!merged.year().equals(values.year())) {
						this.year.value(merged.year());
					}
					if (!merged.season().equals(values.season())) {
						this.season.value(merged.season());
					}
					this.preview.overlay.show(result, update.field());
				} finally {
					this.selecting = false;
				}
				this.documentStatus(file, result);
				this.update();
			}
		}
		this.documents.repaint();
		if (update.finished()) {
			this.reorder = true;
			this.sortDocuments();
		}
	}

	private ExamImport.Fields
			merge(final Path file, final ExamImport.Fields values, final ExamOcr.Result result, final ExamOcr.Field field) {
		final var base = this.defaults.getOrDefault(file, values);
		final var suggested = result.apply(base, OcrBatch.season(file));
		this.defaults.put(file, suggested);
		return new ExamImport.Fields(
				field == ExamOcr.Field.SECTIONS || values.section().equals(base.section()) ? suggested.section() : values.section(),
				values.subject(),
				field == ExamOcr.Field.DATE || values.year().equals(base.year()) ? suggested.year() : values.year(),
				field == ExamOcr.Field.DATE || values.season().equals(base.season()) ? suggested.season() : values.season(),
				values.subtype(),
				values.name(),
				values.language(),
				values.type(),
				field == ExamOcr.Field.DATE || values.date().equals(base.date())
						&& this.catalog.date(file, ExamName.date(file.getFileName().toString())).isEmpty() ? suggested.date()
								: values.date());
	}

	private void sortDocuments() {
		if (!this.reorder || this.busy || this.current < 0) {
			return;
		}
		this.reorder = false;
		final Path file = this.batch.pdfs.get(this.current);
		OcrBatch.sort(this.batch.pdfs, this.batch.sorted);
		this.current = this.batch.pdfs.indexOf(file);
		this.selecting = true;
		try {
			this.documents.setListData(this.batch.pdfs.toArray(Path[]::new));
			this.documents.setSelectedIndex(this.current);
			this.documents.ensureIndexIsVisible(this.current);
		} finally {
			this.selecting = false;
		}
		this.documentStatus(file, this.batch.sorted.result(file));
		this.update();
	}

	private void documentStatus(final Path file, final ExamOcr.Result scan) {
		String details = "";
		if (scan != null) {
			details = " • OCR " + (scan.date().isEmpty() ? "no date" : scan.date()) + " • "
					+ (scan.sections().isEmpty() ? "no sections" : scan.sections());
			final String named = OcrBatch.season(file);
			if (!named.isEmpty() && !scan.season().isEmpty() && !named.equals(scan.season())) {
				details += " • Check season (filename differs)";
			}
		}
		this.showStatus(this.current + 1 + " / " + this.batch.pdfs.size() + details + " • " + file.getFileName());
	}

	private void searchDocuments(final boolean nextMatch) {
		final String query = this.documentSearch.getText().strip().toLowerCase(Locale.ROOT);
		if (this.batch == null || this.busy || query.isEmpty()) {
			return;
		}
		final List<String> terms = Arrays.asList(query.split("\\s+"));
		final int size = this.batch.pdfs.size();
		final int start = nextMatch ? this.current + 1 : 0;
		for (int offset = 0; offset < size; offset++) {
			final int index = (start + offset) % size;
			final Path file = this.batch.pdfs.get(index);
			final String path = this.batch.source.relativize(file).toString().toLowerCase(Locale.ROOT);
			if (terms.stream().allMatch(path::contains)) {
				if (index == this.current) {
					this.documentStatus(file, this.batch.sorted == null ? null : this.batch.sorted.result(file));
				} else {
					this.select(index);
				}
				this.documents.ensureIndexIsVisible(index);
				return;
			}
		}
		this.showStatus("No exams match " + this.documentSearch.getText().strip());
	}

	private void select(final int index) {
		this.select(index, false);
	}

	private void select(final int index, final boolean keepSections) {
		if (this.selecting || this.busy || this.batch == null || index < 0 || index >= this.batch.pdfs.size() || index == this.current) {
			return;
		}
		final boolean renaming = this.batch.renamer != null;
		if (this.current >= 0 && !renaming) {
			this.drafts.put(this.batch.pdfs.get(this.current), this.fields());
		}
		if (this.current >= 0 && this.mode.getSelectedItem() == Mode.DATE) {
			this.rememberDateDraft(this.batch.pdfs.get(this.current));
		}
		this.current = index;
		final Path file = this.batch.pdfs.get(index);
		var values = renaming ? null : this.drafts.get(file);
		if (values == null) {
			values = ExamImport.suggest(file, this.catalog, this.last);
		}
		final var scan = this.batch.sorted == null ? null : this.batch.sorted.result(file);
		if (!renaming) {
			if (!this.drafts.containsKey(file)) {
				if (keepSections && (scan == null || scan.sections().isEmpty())) {
					values = new ExamImport.Fields(this.section.value(),
							values.subject(),
							values.year(),
							values.season(),
							values.subtype(),
							values.name(),
							values.language(),
							values.type(),
							values.date());
				}
				this.defaults.put(file, values);
			}
			if (scan != null) {
				values = this.merge(file, values, scan, null);
			}
		}
		if (scan == null && this.batch.sorted != null) {
			this.ocr.prioritize(file);
		}
		this.selecting = true;
		try {
			this.documents.setSelectedIndex(index);
			this.documents.ensureIndexIsVisible(index);
			this.section.value(values.section());
			this.subject.value(values.subject());
			this.year.value(values.year());
			this.date.setText(this.mode.getSelectedItem() == Mode.DATE ? this.dateDrafts.getOrDefault(file, this.batch.renamer.date(file))
					: values.date());
			this.season.value(values.season());
			this.name.value(values.name());
			this.subtype.setSelectedItem(values.subtype().isEmpty() ? "Normal" : values.subtype());
			this.language.value(this.mode.getSelectedItem() == Mode.DATE ? values.language()
					: ExamImport.languageForSubject(values.subject(), this.language.value(), values.language()));
			this.type.setSelectedItem(values.type());
		} finally {
			this.selecting = false;
		}
		final var nearby = new ArrayList<Path>(2);
		if (index + 1 < this.batch.pdfs.size()) {
			nearby.add(this.batch.pdfs.get(index + 1));
		}
		if (index > 0) {
			nearby.add(this.batch.pdfs.get(index - 1));
		}
		this.preview.document(file, nearby);
		this.force.setSelected(false);
		this.shownFields = null;
		if (this.batch.sorted != null) {
			this.preview.overlay.show(scan == null ? ExamOcr.Result.EMPTY : scan, null);
		}
		this.documentStatus(file, scan);
		this.update();
		SwingUtilities.invokeLater(() -> {
			if (this.documentSearch.isFocusOwner()) {
				return;
			}
			final JTextField editor = this.mode.getSelectedItem() == Mode.DATE ? this.date
					: renaming ? this.language.editor()
					: this.section.editor();
			editor.requestFocusInWindow();
			editor.selectAll();
		});
	}

	private ExamImport.Fields fields() {
		return new ExamImport.Fields(this.section.value(),
				this.subject.value(),
				this.year.value(),
				this.season.value(),
				this.subtype.getSelectedIndex() == 0 ? "" : (String) this.subtype.getSelectedItem(),
				this.name.value(),
				this.language.value(),
				(String) this.type.getSelectedItem(),
				this.date.getText());
	}

	private void copy() {
		if (!this.copy.isEnabled()) {
			return;
		}
		final int index = this.current;
		final Path file = this.batch.pdfs.get(index);
		if (this.batch.renamer != null) {
			this.renameAndNext(index, file);
			return;
		}
		final Path output = this.batch.destination;
		final ExamImport.Fields values = this.fields();
		final List<Path> targets = values.relativePaths();
		final boolean overwrite = this.force.isSelected();
		this.force.setSelected(false);
		this.drafts.put(file, values);
		this.setBusy(true, "Copying " + file.getFileName() + "…");
		new SwingWorker<ExamImport.CopyResult, Void>() {
			@Override
			protected ExamImport.CopyResult doInBackground() throws IOException {
				final var result = ExamImport.copy(file, output, values, overwrite);
				CategorizerWindow.this.catalog.loadDates(output, ExamDates.read(output));
				for (final Path target : targets) {
					CategorizerWindow.this.catalog.index(output.resolve(target));
				}
				CategorizerWindow.this.batch.sorted.record(file, targets);
				return result;
			}

			@Override
			protected void done() {
				try {
					final ExamImport.CopyResult result = this.get();
					CategorizerWindow.this.last = values.normalized();
					CategorizerWindow.this.catalog.add(CategorizerWindow.this.last);
					CategorizerWindow.this.documents.repaint();
					CategorizerWindow.this.busy = false;
					for (int i = index + 1; i < CategorizerWindow.this.batch.pdfs.size(); i++) {
						if (!CategorizerWindow.this.batch.sorted.contains(CategorizerWindow.this.batch.pdfs.get(i))) {
							CategorizerWindow.this.select(i, true);
							break;
						}
					}
					if (CategorizerWindow.this.current == index) {
						CategorizerWindow.this.shownFields = null;
					}
					final String action = result == ExamImport.CopyResult.COPIED ? "Copied" : "Already present";
					final String summary = targets.size() == 1 ? targets.get(0).toString() : CategorizerWindow.this.last.section();
					CategorizerWindow.this.setBusy(false,
							action + " • " + summary + " • " + CategorizerWindow.this.batch.sorted.size() + " / "
									+ CategorizerWindow.this.batch.pdfs.size());
				} catch (final InterruptedException ex) {
					Thread.currentThread().interrupt();
					CategorizerWindow.this.setBusy(false, "Copy interrupted.");
				} catch (final ExecutionException ex) {
					CategorizerWindow.this.setBusy(false, "Could not copy: " + ex.getCause().getMessage());
				}
			}
		}.execute();
	}

	private Path renameTarget(final Path file) {
		if (this.mode.getSelectedItem() == Mode.DATE) {
			ExamDates.validate(this.date.getText().strip());
			return this.batch.destination.resolve(ExamDates.FILE);
		}
		return LanguageRenamer.target(file, this.language.value());
	}

	private void rememberDateDraft(final Path file) {
		final String value = this.date.getText().strip();
		if (value.equals(this.batch.renamer.date(file))) {
			this.dateDrafts.remove(file);
		} else {
			this.dateDrafts.put(file, value);
		}
	}

	private void applyDates() {
		if (this.dateRun != null) {
			this.dateRun.stopped = true;
			this.applyAll.setText("Stopping…");
			this.applyAll.setEnabled(false);
			return;
		}
		this.rememberDateDraft(this.batch.pdfs.get(this.current));
		final var changes = this.batch.renamer.readyDates(this.ocr.completed(this.batch.pdfs), this.batch.sorted, this.dateDrafts);
		if (changes.isEmpty()) {
			this.showStatus("No scanned, undated PDFs with a valid date are ready.");
			return;
		}
		this.dateRun = new DateRun(changes);
		this.applyAll.setText("Stop");
		this.setBusy(true, "Saving dates for " + changes.size() + " PDFs…");
		this.dateRun.execute();
	}

	private final class DateRun extends SwingWorker<Void, String> {
		private final Batch active = CategorizerWindow.this.batch;
		private final List<LanguageRenamer.DateChange> changes;
		private final Set<Path> saved = new HashSet<>();
		private int failures;
		private String lastError;
		private volatile boolean stopped;

		DateRun(final List<LanguageRenamer.DateChange> changes) {
			this.changes = changes;
		}

		@Override
		protected Void doInBackground() {
			for (final var change : this.changes) {
				if (this.stopped) {
					break;
				}
				this.publish("Saving " + (this.saved.size() + this.failures + 1) + " / " + this.changes.size() + " • "
						+ change.file().getFileName());
				try {
					this.active.renamer.saveDate(change.file(), change.date());
					this.saved.add(change.file());
				} catch (final IOException ex) {
					this.failures++;
					this.lastError = change.file().getFileName() + " • " + ex.getMessage();
				}
			}
			return null;
		}

		@Override
		protected void process(final List<String> messages) {
			if (CategorizerWindow.this.dateRun == this) {
				CategorizerWindow.this.showStatus(messages.get(messages.size() - 1));
			}
		}

		@Override
		protected void done() {
			String message = this.stopped ? "Stopped" : "Finished";
			try {
				this.get();
			} catch (final InterruptedException ex) {
				Thread.currentThread().interrupt();
				message = "Date save interrupted";
			} catch (final ExecutionException ex) {
				message = "Date save interrupted • " + ex.getCause().getMessage();
			}
			final Path selected = this.active.pdfs.get(CategorizerWindow.this.current);
			CategorizerWindow.this.dateDrafts.keySet().removeAll(this.saved);
			this.active.pdfs.removeIf(this.saved::contains);
			CategorizerWindow.this.dateRun = null;
			CategorizerWindow.this.applyAll.setText("Apply to all");
			CategorizerWindow.this.current = -1;
			CategorizerWindow.this.documents.setListData(this.active.pdfs.toArray(Path[]::new));
			CategorizerWindow.this.busy = false;
			if (this.active.pdfs.isEmpty()) {
				CategorizerWindow.this.preview.document(null, List.of());
				CategorizerWindow.this.usage.clear();
			} else {
				CategorizerWindow.this.select(Math.max(0, this.active.pdfs.indexOf(selected)));
			}
			CategorizerWindow.this.setBusy(false,
					message + " • " + this.saved.size() + " dates saved"
							+ (this.failures == 0 ? "" : " • " + this.failures + " failed • " + this.lastError));
		}
	}

	private void renameAndNext(final int index, final Path file) {
		final Path target = this.renameTarget(file);
		final Batch active = this.batch;
		final boolean savingDate = this.mode.getSelectedItem() == Mode.DATE;
		final String selectedDate = this.date.getText().strip();
		this.setBusy(true, (savingDate ? "Saving date for " : "Renaming ") + file.getFileName() + "…");
		new SwingWorker<Void, Void>() {
			@Override
			protected Void doInBackground() throws IOException {
				if (savingDate) {
					active.renamer.saveDate(file, selectedDate);
				} else {
					active.renamer.move(file, target);
				}
				return null;
			}

			@Override
			protected void done() {
				try {
					this.get();
					if (!savingDate) {
						active.catalog.renamed(file, target);
					}
					CategorizerWindow.this.dateDrafts.remove(file);
					active.pdfs.remove(index);
					CategorizerWindow.this.current = -1;
					CategorizerWindow.this.documents.setListData(active.pdfs.toArray(Path[]::new));
					if (active.pdfs.isEmpty()) {
						CategorizerWindow.this.preview.document(null, List.of());
						CategorizerWindow.this.usage.clear();
					}
					CategorizerWindow.this.setBusy(false,
							(savingDate ? "Date saved" : "Renamed to " + target.getFileName()) + " • " + active.pdfs.size() + " remaining");
					if (!active.pdfs.isEmpty()) {
						CategorizerWindow.this.select(Math.min(index, active.pdfs.size() - 1));
					}
				} catch (final InterruptedException ex) {
					Thread.currentThread().interrupt();
					CategorizerWindow.this.setBusy(false, "Rename interrupted.");
				} catch (final ExecutionException ex) {
					CategorizerWindow.this.setBusy(false,
							(savingDate ? "Could not save date: " : "Could not rename: ") + ex.getCause().getMessage());
				}
			}
		}.execute();
	}

	private void delete(final Path target) {
		if (this.busy || this.current < 0 || !this.usage.isEnabled()) {
			return;
		}
		final Path source = this.batch.pdfs.get(this.current);
		if (JOptionPane.showConfirmDialog(this,
				"Permanently delete this file?\n" + target,
				"Delete PDF",
				JOptionPane.YES_NO_OPTION,
				JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) {
			return;
		}
		this.setBusy(true, "Deleting " + target.getFileName() + "…");
		new SwingWorker<Void, Void>() {
			@Override
			protected Void doInBackground() throws IOException {
				CategorizerWindow.this.catalog.delete(source, target);
				CategorizerWindow.this.batch.sorted.deleted(target);
				return null;
			}

			@Override
			protected void done() {
				CategorizerWindow.this.shownFields = null;
				try {
					this.get();
					CategorizerWindow.this.documents.repaint();
					CategorizerWindow.this.setBusy(false, "Deleted " + target);
				} catch (final InterruptedException ex) {
					Thread.currentThread().interrupt();
					CategorizerWindow.this.setBusy(false, "Delete interrupted.");
				} catch (final ExecutionException ex) {
					CategorizerWindow.this.setBusy(false, "Could not delete: " + ex.getCause().getMessage());
				}
			}
		}.execute();
	}

	private void setBusy(final boolean busy, final String message) {
		this.busy = busy;
		this.sortDocuments();
		this.showStatus(message);
		this.update();
	}

	private void showStatus(final String message) {
		final String warning = this.batch == null || this.batch.sorted == null ? "" : this.batch.sorted.warning();
		final String text = warning.isEmpty() ? message : warning + " • " + message;
		this.status.setText(text);
		this.status.setToolTipText(text);
	}

	private void update() {
		if (this.selecting) {
			return;
		}
		final boolean selected = this.current >= 0;
		final boolean renaming = this.mode.getSelectedItem() != Mode.CATEGORIZE;
		this.applyAll.setVisible(this.mode.getSelectedItem() == Mode.DATE);
		this.applyAll.setEnabled(this.dateRun != null ? !this.dateRun.stopped
				: !this.busy && selected && Objects.equals(this.loadedDestination, this.destinationPath.getText().strip()));
		this.mode.setEnabled(!this.busy);
		this.sourcePath.setEnabled(!this.busy && !renaming);
		this.destinationPath.setEnabled(!this.busy);
		this.chooseSource.setEnabled(!this.busy && !renaming);
		this.chooseDestination.setEnabled(!this.busy);
		this.documents.setEnabled(!this.busy);
		this.documentSearch.setEnabled(!this.busy && this.batch != null && !this.batch.pdfs.isEmpty());
		this.load.setEnabled(!this.busy && (renaming || !this.sourcePath.getText().isBlank()) && !this.destinationPath.getText().isBlank());
		this.previous.setEnabled(!this.busy && this.current > 0);
		this.next.setEnabled(!this.busy && selected && this.current + 1 < this.batch.pdfs.size());
		for (final CompletionField input : List.of(this.section, this.subject, this.year, this.season, this.name, this.language)) {
			input.editable(selected && !this.busy && (!renaming || this.mode.getSelectedItem() == Mode.LANGUAGE && input == this.language));
		}
		this.date.setEnabled(selected && !this.busy && this.mode.getSelectedItem() != Mode.LANGUAGE);
		this.subtype.setEnabled(selected && !this.busy && !renaming);
		this.type.setEnabled(selected && !this.busy && !renaming);
		List<Path> targets = List.of();
		String explanation = null;
		if (selected) {
			if (!Objects.equals(this.loadedSource, this.sourcePath.getText().strip())
					|| !Objects.equals(this.loadedDestination, this.destinationPath.getText().strip())) {
				explanation = "Load PDFs to apply the selected directories.";
			} else {
				final var values = this.fields();
				if (!this.busy && !values.equals(this.shownFields)) {
					this.shownFields = values;
					this.usage.showUses(this.catalog, this.batch.pdfs.get(this.current), values);
				}
				try {
					targets = renaming ? List.of(this.batch.destination.relativize(this.renameTarget(this.batch.pdfs.get(this.current))))
							: values.relativePaths();
				} catch (final IllegalArgumentException ex) {
					explanation = ex.getMessage();
				}
			}
		}
		this.targetPath.setText(targets.isEmpty() ? explanation : String.join("\n", targets.stream().map(Path::toString).toList()));
		this.targetPath.setCaretPosition(0);
		this.targetPath.setToolTipText(targets.isEmpty() ? explanation
				: targets.size() == 1 ? this.batch.destination.resolve(targets.get(0)).toString()
				: targets.size() + " destinations under " + this.batch.destination);
		this.usage.setEnabled(
				!renaming && !this.busy && selected && Objects.equals(this.loadedDestination, this.destinationPath.getText().strip())
						&& Objects.equals(this.loadedSource, this.sourcePath.getText().strip()));
		this.force.setEnabled(!renaming && !this.busy && !targets.isEmpty());
		this.copy.setEnabled(!this.busy && !targets.isEmpty());
	}
}
