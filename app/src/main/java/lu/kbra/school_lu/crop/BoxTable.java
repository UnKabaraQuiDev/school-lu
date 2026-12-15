package lu.kbra.school_lu.crop;

import java.awt.Component;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

import javax.swing.AbstractAction;
import javax.swing.DefaultCellEditor;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.border.LineBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.text.AbstractDocument;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.DocumentFilter;

import lu.kbra.school_lu.common.Box;
import lu.kbra.school_lu.common.ExamFiles;

final class BoxTable extends JTable {
	private static final long serialVersionUID = 4865026744057524594L;

	interface Change {
		void apply(int box, int column, String value);
	}

	private final Rows rows;

	BoxTable(final Change change, final Supplier<List<String>> tags, final Runnable delete) {
		this.rows = new Rows(change);
		this.setModel(this.rows);
		this.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		this.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
		this.setFillsViewportHeight(true);
		this.putClientProperty("terminateEditOnFocusLost", true);
		final int[] widths = { 52, 170, 72, 72, 72, 72, 155 };
		for (int i = 0; i < widths.length; i++) {
			this.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
		}
		this.moveColumn(6, 2);
		final var editor = new FieldEditor(tags);
		final var field = editor.getComponent();
		field.setFont(this.getFont());
		this.setRowHeight(Math.max(this.getRowHeight(), field.getPreferredSize().height + this.getRowMargin()));
		this.setDefaultEditor(Object.class, editor);
		BoxTable.bind(this, KeyEvent.VK_DELETE, 0, delete);
		BoxTable.bindNavigation(this, KeyEvent.VK_TAB, 0, () -> this.navigate(1, false));
		BoxTable.bindNavigation(this, KeyEvent.VK_TAB, InputEvent.SHIFT_DOWN_MASK, () -> this.navigate(-1, false));
		BoxTable.bindNavigation(this, KeyEvent.VK_ENTER, 0, () -> this.navigate(1, true));
		BoxTable.bindNavigation(this, KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK, () -> this.navigate(-1, true));
	}

	void update(final List<Box> boxes) {
		this.rows.update(boxes);
	}

	void metadata(final List<Box> boxes, final int box, final int column) {
		this.rows.boxes = boxes;
		final int row = this.rowOf(new PdfCanvas.Selection(box, -1));
		this.rows.fireTableCellUpdated(row, column);
	}

	void geometry(final List<Box> boxes, final PdfCanvas.Selection selection) {
		this.rows.boxes = boxes;
		final int row = this.rowOf(selection);
		this.rows.fireTableRowsUpdated(row, row);
	}

	PdfCanvas.Selection selected() {
		final int row = this.getSelectedRow();
		return row < 0 || row >= this.rows.selections.size() ? null : this.rows.selections.get(row);
	}

	void select(final PdfCanvas.Selection selection) {
		final int row = this.rowOf(selection);
		if (row < 0) {
			this.clearSelection();
		} else {
			this.setRowSelectionInterval(row, row);
			this.scrollRectToVisible(this.getCellRect(row, Math.max(0, this.getSelectedColumn()), true));
		}
	}

	private int rowOf(final PdfCanvas.Selection selection) {
		return this.rows.selections.indexOf(selection);
	}

	void commit() {
		if (this.isEditing()) {
			this.getCellEditor().stopCellEditing();
		}
	}

	private void navigate(final int direction, final boolean vertical) {
		final int row = this.getSelectedRow();
		final int column = this.getSelectedColumn();
		if (row < 0 || column < 0) {
			return;
		}
		this.commit();
		final int modelColumn = this.convertColumnIndexToModel(column);
		final int slot = modelColumn == 1 ? 0
				: modelColumn == 6 ? 1
				: direction > 0 ? -1
				: 2;
		if (vertical && slot != 0 && slot != 1) {
			return;
		}
		final int start = row * 2 + slot;
		final int step = direction * (vertical ? 2 : 1);
		for (int target = start + step; target >= 0 && target < this.getRowCount() * 2; target += step) {
			final int targetRow = target / 2;
			final int targetCol = this.convertColumnIndexToView(target % 2 == 0 ? 1 : 6);
			if (this.isCellEditable(targetRow, targetCol)) {
				this.changeSelection(targetRow, targetCol, false, false);
				if (this.editCellAt(targetRow, targetCol) && this.getEditorComponent() instanceof final JTextField field) {
					field.requestFocusInWindow();
					field.selectAll();
				}
				return;
			}
		}
	}

	private static void bindNavigation(final JComponent component, final int key, final int modifiers, final Runnable handler) {
		component.setFocusTraversalKeysEnabled(false);
		BoxTable.bind(component, key, modifiers, handler);
	}

	private static void bind(final JComponent component, final int key, final int modifiers, final Runnable handler) {
		final String id = "crop-key-" + key + "-" + modifiers;
		final var stroke = KeyStroke.getKeyStroke(key, modifiers);
		component.getInputMap().put(stroke, id);
		component.getActionMap().put(id, new AbstractAction() {
			@Override
			public void actionPerformed(final ActionEvent event) {
				handler.run();
			}
		});
	}

	private static final class Rows extends AbstractTableModel {
		private static final long serialVersionUID = -7639876760500989204L;
		private List<Box> boxes = List.of();
		private final List<PdfCanvas.Selection> selections = new ArrayList<>();
		private final Change change;

		Rows(final Change change) {
			this.change = change;
		}

		void update(final List<Box> boxes) {
			this.boxes = boxes;
			this.selections.clear();
			for (int i = 0; i < boxes.size(); i++) {
				this.selections.add(new PdfCanvas.Selection(i, -1));
				for (int j = 0; j < boxes.get(i).subtractions().size(); j++) {
					this.selections.add(new PdfCanvas.Selection(i, j));
				}
			}
			this.fireTableDataChanged();
		}

		@Override
		public int getRowCount() {
			return this.selections.size();
		}

		@Override
		public int getColumnCount() {
			return ExamFiles.HEADERS.size();
		}

		@Override
		public String getColumnName(final int column) {
			return ExamFiles.HEADERS.get(column);
		}

		@Override
		public boolean isCellEditable(final int row, final int column) {
			return this.selections.get(row).subtraction() < 0 && (column == 1 || column == 6);
		}

		@Override
		public Object getValueAt(final int row, final int column) {
			final var selection = this.selections.get(row);
			final var box = this.boxes.get(selection.box());
			final int sub = selection.subtraction();
			final var rect = sub < 0 ? box.bounds() : box.subtractions().get(sub);
			return switch (column) {
			case 0 -> sub < 0 ? box.index() : -box.index();
			case 1 -> sub < 0 ? box.name() : "subtract " + (sub + 1);
			case 2 -> ExamFiles.number(rect.x());
			case 3 -> ExamFiles.number(rect.y());
			case 4 -> ExamFiles.number(rect.width());
			case 5 -> ExamFiles.number(rect.height());
			case 6 -> sub < 0 ? String.join(" ", box.tags()) : "";
			default -> throw new IndexOutOfBoundsException(column);
			};
		}

		@Override
		public void setValueAt(final Object value, final int row, final int column) {
			this.change.apply(this.selections.get(row).box(), column, value.toString());
		}
	}

	private final class FieldEditor extends DefaultCellEditor {
		private static final long serialVersionUID = 87018372774169509L;
		private final JTextField field;
		private final Supplier<List<String>> tags;
		private final JPopupMenu popup = new JPopupMenu();
		private final JList<String> suggestions = new JList<>();
		private boolean tagField;
		private String accepted;

		FieldEditor(final Supplier<List<String>> tags) {
			super(new JTextField());
			this.field = (JTextField) this.getComponent();
			this.tags = tags;
			this.popup.setFocusable(false);
			this.popup.setBorder(LineBorder.createGrayLineBorder());
			this.suggestions.setFocusable(false);
			this.suggestions.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
			final var scroll = new JScrollPane(this.suggestions);
			scroll.setFocusable(false);
			this.popup.add(scroll);
			this.suggestions.addMouseListener(new MouseAdapter() {
				@Override
				public void mousePressed(final MouseEvent event) {
					final int item = FieldEditor.this.suggestions.locationToIndex(event.getPoint());
					if (item >= 0) {
						FieldEditor.this.suggestions.setSelectedIndex(item);
						FieldEditor.this.acceptSuggestion();
					}
				}
			});
			BoxTable.bindNavigation(this.field, KeyEvent.VK_TAB, 0, () -> BoxTable.this.navigate(1, false));
			BoxTable.bindNavigation(this.field, KeyEvent.VK_TAB, InputEvent.SHIFT_DOWN_MASK, () -> BoxTable.this.navigate(-1, false));
			BoxTable.bind(this.field, KeyEvent.VK_ENTER, 0, () -> {
				if (this.popup.isVisible()) {
					this.acceptSuggestion();
				} else {
					BoxTable.this.navigate(1, true);
				}
			});
			BoxTable.bind(this.field, KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK, () -> BoxTable.this.navigate(-1, true));
			BoxTable.bind(this.field, KeyEvent.VK_DOWN, 0, () -> this.moveSuggestion(1));
			BoxTable.bind(this.field, KeyEvent.VK_UP, 0, () -> this.moveSuggestion(-1));
			BoxTable.bind(this.field, KeyEvent.VK_ESCAPE, 0, () -> {
				if (this.popup.isVisible()) {
					this.popup.setVisible(false);
				} else {
					this.cancelCellEditing();
				}
			});
			((AbstractDocument) this.field.getDocument()).setDocumentFilter(new DocumentFilter() {
				@Override
				public void
						replace(final FilterBypass bypass, final int offset, final int length, final String text, final AttributeSet attrs)
								throws BadLocationException {
					if (!FieldEditor.this.tagField || text == null || !text.contains(",")) {
						super.replace(bypass, offset, length, text, attrs);
					}
				}
			});
			this.field.getDocument().addDocumentListener(new DocumentListener() {
				@Override
				public void insertUpdate(final DocumentEvent event) {
					FieldEditor.this.suggestLater();
				}

				@Override
				public void removeUpdate(final DocumentEvent event) {
					FieldEditor.this.suggestLater();
				}

				@Override
				public void changedUpdate(final DocumentEvent event) {
					FieldEditor.this.suggestLater();
				}
			});
		}

		@Override
		public Component
				getTableCellEditorComponent(final JTable table, final Object value, final boolean selected, final int row, final int col) {
			this.tagField = BoxTable.this.convertColumnIndexToModel(col) == 6;
			this.accepted = value.toString();
			final Component editor = super.getTableCellEditorComponent(table, value, selected, row, col);
			SwingUtilities.invokeLater(this.field::selectAll);
			return editor;
		}

		@Override
		public boolean stopCellEditing() {
			this.popup.setVisible(false);
			return super.stopCellEditing();
		}

		@Override
		public void cancelCellEditing() {
			this.popup.setVisible(false);
			super.cancelCellEditing();
		}

		private void suggestLater() {
			if (this.tagField) {
				SwingUtilities.invokeLater(this::suggest);
			}
		}

		private void suggest() {
			if (!this.tagField || !this.field.isShowing() || !this.field.hasFocus()) {
				return;
			}
			final String text = this.field.getText();
			final int caret = this.field.getCaretPosition();
			final String prefix = text.substring(this.wordStart(text, caret), caret).toLowerCase(Locale.ROOT);
			if (text.equals(this.accepted) || prefix.isEmpty()) {
				this.popup.setVisible(false);
				return;
			}
			this.accepted = null;
			final var options = this.tags.get()
					.stream()
					.filter(tag -> tag.toLowerCase(Locale.ROOT).startsWith(prefix))
					.filter(tag -> !tag.equalsIgnoreCase(prefix))
					.toArray(String[]::new);
			if (options.length == 0) {
				this.popup.setVisible(false);
				return;
			}
			this.suggestions.setListData(options);
			this.suggestions.setVisibleRowCount(Math.min(6, options.length));
			this.suggestions.setSelectedIndex(0);
			this.popup.setPopupSize(Math.max(this.field.getWidth(), 150), this.suggestions.getPreferredScrollableViewportSize().height + 5);
			if (!this.popup.isVisible()) {
				this.popup.show(this.field, 0, this.field.getHeight());
			}
		}

		private void moveSuggestion(final int direction) {
			if (this.popup.isVisible()) {
				final int next = Math.max(0,
						Math.min(this.suggestions.getModel().getSize() - 1, this.suggestions.getSelectedIndex() + direction));
				this.suggestions.setSelectedIndex(next);
				this.suggestions.ensureIndexIsVisible(next);
			}
		}

		private void acceptSuggestion() {
			final String tag = this.suggestions.getSelectedValue();
			if (tag == null) {
				return;
			}
			final String text = this.field.getText();
			final int caret = this.field.getCaretPosition();
			final int start = this.wordStart(text, caret);
			int end = caret;
			while (end < text.length() && !Character.isWhitespace(text.charAt(end))) {
				end++;
			}
			this.accepted = text.substring(0, start) + tag + text.substring(end);
			this.field.setText(this.accepted);
			this.field.setCaretPosition(start + tag.length());
			this.popup.setVisible(false);
		}

		private int wordStart(final String text, int caret) {
			while (caret > 0 && !Character.isWhitespace(text.charAt(caret - 1))) {
				caret--;
			}
			return caret;
		}
	}
}
