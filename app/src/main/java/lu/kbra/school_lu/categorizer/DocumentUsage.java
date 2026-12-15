package lu.kbra.school_lu.categorizer;

import java.awt.BorderLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;

final class DocumentUsage extends JPanel {
	private static final long serialVersionUID = -2828124613649061045L;

	private record Row(String section, String subject) {
	}

	private final JLabel message = new JLabel("Select a PDF", SwingConstants.CENTER);
	private final JTable table = new JTable();
	private final JScrollPane scroll = new JScrollPane(this.table);
	private SwingWorker<List<ExamImport.Use>, Void> lookup;

	DocumentUsage(final Consumer<Path> delete) {
		super(new BorderLayout());
		this.setBorder(BorderFactory.createTitledBorder("✓ Same PDF    ✗ Different PDF"));
		this.table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
		this.table.getTableHeader().setReorderingAllowed(false);
		this.table.setRowHeight(Math.max(22, this.table.getRowHeight()));
		this.table.setToolTipText("Right-click a marked cell to manage its files");
		this.table.addMouseListener(new MouseAdapter() {
			@Override
			public void mousePressed(final MouseEvent event) {
				this.popup(event);
			}

			@Override
			public void mouseReleased(final MouseEvent event) {
				this.popup(event);
			}

			private void popup(final MouseEvent event) {
				if (!event.isPopupTrigger() || !DocumentUsage.this.isEnabled()) {
					return;
				}
				final int row = DocumentUsage.this.table.rowAtPoint(event.getPoint());
				final int column = DocumentUsage.this.table.columnAtPoint(event.getPoint());
				if (row < 0 || column < 2) {
					return;
				}
				final var menu = new JPopupMenu();
				for (final var use : ((UsageModel) DocumentUsage.this.table.getModel()).files(row, column)) {
					final var item = new JMenuItem("Delete " + (use.identical() ? "✓ " : "✗ ") + use.path().getFileName());
					item.setToolTipText(use.path().toString());
					item.addActionListener(action -> delete.accept(use.path()));
					menu.add(item);
				}
				if (menu.getComponentCount() > 0) {
					DocumentUsage.this.table.changeSelection(row, column, false, false);
					menu.show(DocumentUsage.this.table, event.getX(), event.getY());
				}
			}
		});
		this.add(this.message, BorderLayout.CENTER);
	}

	void clear() {
		if (this.lookup != null) {
			this.lookup.cancel(true);
			this.lookup = null;
		}
		this.remove(this.scroll);
		this.message.setText("Select a PDF");
		this.message.setToolTipText(null);
		this.add(this.message, BorderLayout.CENTER);
		this.revalidate();
		this.repaint();
	}

	void showUses(final ExamImport.Catalog catalog, final Path file, final ExamImport.Fields selection) {
		this.clear();
		this.message.setText("Checking for existing copies…");
		this.lookup = new SwingWorker<>() {
			@Override
			protected List<ExamImport.Use> doInBackground() throws IOException {
				return catalog.uses(file, selection);
			}

			@Override
			protected void done() {
				if (this.isCancelled() || this != DocumentUsage.this.lookup) {
					return;
				}
				try {
					final var matches = this.get();
					if (matches.isEmpty()) {
						DocumentUsage.this.message.setText("No matching copies found");
						return;
					}
					DocumentUsage.this.table.setModel(new UsageModel(matches, selection == null ? "" : selection.year().strip()));
					final var centered = new DefaultTableCellRenderer();
					centered.setHorizontalAlignment(SwingConstants.CENTER);
					for (int i = 0; i < DocumentUsage.this.table.getColumnCount(); i++) {
						final var column = DocumentUsage.this.table.getColumnModel().getColumn(i);
						column.setPreferredWidth(i == 0 ? 75
								: i == 1 ? 120
								: 56);
						if (i >= 2) {
							column.setCellRenderer(centered);
						}
					}
					DocumentUsage.this.remove(DocumentUsage.this.message);
					DocumentUsage.this.add(DocumentUsage.this.scroll, BorderLayout.CENTER);
					DocumentUsage.this.scroll.getViewport().setViewPosition(new java.awt.Point());
					DocumentUsage.this.revalidate();
					DocumentUsage.this.repaint();
				} catch (final InterruptedException ex) {
					Thread.currentThread().interrupt();
				} catch (final ExecutionException ex) {
					DocumentUsage.this.message.setText("Could not check existing copies");
					DocumentUsage.this.message.setToolTipText(ex.getCause().getMessage());
				}
			}
		};
		this.lookup.execute();
	}

	static UsageModel model(final List<ExamImport.Use> matches) {
		return new UsageModel(matches, "");
	}

	static final class UsageModel extends DefaultTableModel {
		private static final long serialVersionUID = 8957483339010171945L;
		private final List<Map<String, List<ExamImport.Use>>> rows;

		UsageModel(final List<ExamImport.Use> matches, final String selectedYear) {
			final var grouped = new TreeMap<Row, Map<String, List<ExamImport.Use>>>(
					Comparator.comparing(Row::section).thenComparing(Row::subject));
			for (final var match : matches) {
				final var fields = match.fields();
				final var key = new Row(fields.section(), fields.subject());
				grouped.computeIfAbsent(key, ignored -> new HashMap<>())
						.computeIfAbsent(fields.year(), ignored -> new ArrayList<>())
						.add(match);
			}
			this.rows = List.copyOf(grouped.values());
			this.addColumn("Section");
			this.addColumn("Subject");
			final var yearsFirst = Comparator.comparing((final String year) -> !year.equals(selectedYear))
					.thenComparing(Comparator.reverseOrder());
			matches.stream().map(match -> match.fields().year()).distinct().sorted(yearsFirst).forEach(this::addColumn);
			grouped.forEach((key, years) -> {
				final var cells = new Object[this.getColumnCount()];
				cells[0] = key.section;
				cells[1] = key.subject;
				for (int i = 2; i < cells.length; i++) {
					final var uses = years.getOrDefault(this.getColumnName(i), List.of());
					final boolean same = uses.stream().anyMatch(ExamImport.Use::identical);
					final boolean other = uses.stream().anyMatch(use -> !use.identical());
					cells[i] = (same ? "✓" : "") + (other ? "✗" : "");
				}
				this.addRow(cells);
			});
		}

		List<ExamImport.Use> files(final int row, final int column) {
			return this.rows.get(row).getOrDefault(this.getColumnName(column), List.of());
		}

		@Override
		public boolean isCellEditable(final int row, final int column) {
			return false;
		}
	}
}
