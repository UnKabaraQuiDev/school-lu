package lu.kbra.school_lu.swing;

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
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.DocumentFilter;

import lu.kbra.school_lu.Box;
import lu.kbra.school_lu.ExamFiles;

import javax.swing.text.AbstractDocument;

final class BoxTable extends JTable {
    interface Change {
        void apply(int box, int column, String value);
    }

    private final Rows rows;

    BoxTable(Change change, Supplier<List<String>> tags, Runnable delete) {
        rows = new Rows(change);
        setModel(rows);
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        setAutoResizeMode(AUTO_RESIZE_OFF);
        setFillsViewportHeight(true);
        putClientProperty("terminateEditOnFocusLost", true);
        int[] widths = {52, 170, 72, 72, 72, 72, 155};
        for (int i = 0; i < widths.length; i++) {
            getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }
        moveColumn(6, 2);
        var editor = new FieldEditor(tags);
        var field = editor.getComponent();
        field.setFont(getFont());
        setRowHeight(Math.max(getRowHeight(), field.getPreferredSize().height + getRowMargin()));
        setDefaultEditor(Object.class, editor);
        bind(this, KeyEvent.VK_DELETE, 0, delete);
        bindNavigation(this, KeyEvent.VK_TAB, 0, () -> navigate(1, false));
        bindNavigation(this, KeyEvent.VK_TAB, InputEvent.SHIFT_DOWN_MASK, () -> navigate(-1, false));
        bindNavigation(this, KeyEvent.VK_ENTER, 0, () -> navigate(1, true));
        bindNavigation(this, KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK, () -> navigate(-1, true));
    }

    void update(List<Box> boxes) { rows.update(boxes); }

    void metadata(List<Box> boxes, int box, int column) {
        rows.boxes = boxes;
        int row = rowOf(new PdfCanvas.Selection(box, -1));
        rows.fireTableCellUpdated(row, column);
    }

    void geometry(List<Box> boxes, PdfCanvas.Selection selection) {
        rows.boxes = boxes;
        int row = rowOf(selection);
        rows.fireTableRowsUpdated(row, row);
    }

    PdfCanvas.Selection selected() {
        int row = getSelectedRow();
        return row < 0 || row >= rows.selections.size() ? null : rows.selections.get(row);
    }

    void select(PdfCanvas.Selection selection) {
        int row = rowOf(selection);
        if (row < 0) {
            clearSelection();
        } else {
            setRowSelectionInterval(row, row);
            scrollRectToVisible(getCellRect(row, Math.max(0, getSelectedColumn()), true));
        }
    }

    private int rowOf(PdfCanvas.Selection selection) {
        return rows.selections.indexOf(selection);
    }

    void commit() {
        if (isEditing()) {
            getCellEditor().stopCellEditing();
        }
    }

    private void navigate(int direction, boolean vertical) {
        int row = getSelectedRow();
        int column = getSelectedColumn();
        if (row < 0 || column < 0) {
            return;
        }
        commit();
        int modelColumn = convertColumnIndexToModel(column);
        int slot = modelColumn == 1 ? 0 : modelColumn == 6 ? 1 : direction > 0 ? -1 : 2;
        if (vertical && slot != 0 && slot != 1) {
            return;
        }
        int start = row * 2 + slot;
        int step = direction * (vertical ? 2 : 1);
        for (int target = start + step; target >= 0 && target < getRowCount() * 2; target += step) {
            int targetRow = target / 2;
            int targetCol = convertColumnIndexToView(target % 2 == 0 ? 1 : 6);
            if (isCellEditable(targetRow, targetCol)) {
                changeSelection(targetRow, targetCol, false, false);
                if (editCellAt(targetRow, targetCol) && getEditorComponent() instanceof JTextField field) {
                    field.requestFocusInWindow();
                    field.selectAll();
                }
                return;
            }
        }
    }

    private static void bindNavigation(JComponent component, int key, int modifiers, Runnable handler) {
        component.setFocusTraversalKeysEnabled(false);
        bind(component, key, modifiers, handler);
    }

    private static void bind(JComponent component, int key, int modifiers, Runnable handler) {
        String id = "crop-key-" + key + "-" + modifiers;
        var stroke = KeyStroke.getKeyStroke(key, modifiers);
        component.getInputMap().put(stroke, id);
        component.getActionMap().put(id, new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { handler.run(); }
        });
    }

    private static final class Rows extends AbstractTableModel {
        private List<Box> boxes = List.of();
        private final List<PdfCanvas.Selection> selections = new ArrayList<>();
        private final Change change;

        Rows(Change change) { this.change = change; }

        void update(List<Box> boxes) {
            this.boxes = boxes;
            selections.clear();
            for (int i = 0; i < boxes.size(); i++) {
                selections.add(new PdfCanvas.Selection(i, -1));
                for (int j = 0; j < boxes.get(i).subtractions().size(); j++) {
                    selections.add(new PdfCanvas.Selection(i, j));
                }
            }
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return selections.size(); }
        @Override public int getColumnCount() { return ExamFiles.HEADERS.size(); }
        @Override public String getColumnName(int column) { return ExamFiles.HEADERS.get(column); }
        @Override public boolean isCellEditable(int row, int column) {
            return selections.get(row).subtraction() < 0 && (column == 1 || column == 6);
        }

        @Override
        public Object getValueAt(int row, int column) {
            var selection = selections.get(row);
            var box = boxes.get(selection.box());
            int sub = selection.subtraction();
            var rect = sub < 0 ? box.bounds() : box.subtractions().get(sub);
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

        @Override public void setValueAt(Object value, int row, int column) {
            change.apply(selections.get(row).box(), column, value.toString());
        }
    }

    private final class FieldEditor extends DefaultCellEditor {
        private final JTextField field;
        private final Supplier<List<String>> tags;
        private final JPopupMenu popup = new JPopupMenu();
        private final JList<String> suggestions = new JList<>();
        private boolean tagField;
        private String accepted;

        FieldEditor(Supplier<List<String>> tags) {
            super(new JTextField());
            this.field = (JTextField) getComponent();
            this.tags = tags;
            popup.setFocusable(false);
            popup.setBorder(LineBorder.createGrayLineBorder());
            suggestions.setFocusable(false);
            suggestions.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            var scroll = new JScrollPane(suggestions);
            scroll.setFocusable(false);
            popup.add(scroll);
            suggestions.addMouseListener(new MouseAdapter() {
                @Override public void mousePressed(MouseEvent event) {
                    int item = suggestions.locationToIndex(event.getPoint());
                    if (item >= 0) {
                        suggestions.setSelectedIndex(item);
                        acceptSuggestion();
                    }
                }
            });
            bindNavigation(field, KeyEvent.VK_TAB, 0, () -> navigate(1, false));
            bindNavigation(field, KeyEvent.VK_TAB, InputEvent.SHIFT_DOWN_MASK, () -> navigate(-1, false));
            bind(field, KeyEvent.VK_ENTER, 0, () -> {
                if (popup.isVisible()) {
                    acceptSuggestion();
                } else {
                    navigate(1, true);
                }
            });
            bind(field, KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK, () -> navigate(-1, true));
            bind(field, KeyEvent.VK_DOWN, 0, () -> moveSuggestion(1));
            bind(field, KeyEvent.VK_UP, 0, () -> moveSuggestion(-1));
            bind(field, KeyEvent.VK_ESCAPE, 0, () -> {
                if (popup.isVisible()) {
                    popup.setVisible(false);
                } else {
                    cancelCellEditing();
                }
            });
            ((AbstractDocument) field.getDocument()).setDocumentFilter(new DocumentFilter() {
                @Override public void replace(FilterBypass bypass, int offset, int length, String text,
                                              AttributeSet attrs) throws BadLocationException {
                    if (!tagField || text == null || !text.contains(",")) {
                        super.replace(bypass, offset, length, text, attrs);
                    }
                }
            });
            field.getDocument().addDocumentListener(new DocumentListener() {
                @Override public void insertUpdate(DocumentEvent event) { suggestLater(); }
                @Override public void removeUpdate(DocumentEvent event) { suggestLater(); }
                @Override public void changedUpdate(DocumentEvent event) { suggestLater(); }
            });
        }

        @Override
        public Component getTableCellEditorComponent(JTable table, Object value, boolean selected, int row, int col) {
            tagField = convertColumnIndexToModel(col) == 6;
            accepted = value.toString();
            Component editor = super.getTableCellEditorComponent(table, value, selected, row, col);
            SwingUtilities.invokeLater(field::selectAll);
            return editor;
        }

        @Override public boolean stopCellEditing() {
            popup.setVisible(false);
            return super.stopCellEditing();
        }

        @Override public void cancelCellEditing() {
            popup.setVisible(false);
            super.cancelCellEditing();
        }

        private void suggestLater() {
            if (tagField) {
                SwingUtilities.invokeLater(this::suggest);
            }
        }

        private void suggest() {
            if (!tagField || !field.isShowing() || !field.hasFocus()) {
                return;
            }
            String text = field.getText();
            int caret = field.getCaretPosition();
            String prefix = text.substring(wordStart(text, caret), caret).toLowerCase(Locale.ROOT);
            if (text.equals(accepted) || prefix.isEmpty()) {
                popup.setVisible(false);
                return;
            }
            accepted = null;
            var options = tags.get().stream().filter(tag -> tag.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .filter(tag -> !tag.equalsIgnoreCase(prefix)).toArray(String[]::new);
            if (options.length == 0) {
                popup.setVisible(false);
                return;
            }
            suggestions.setListData(options);
            suggestions.setVisibleRowCount(Math.min(6, options.length));
            suggestions.setSelectedIndex(0);
            popup.setPopupSize(Math.max(field.getWidth(), 150),
                    suggestions.getPreferredScrollableViewportSize().height + 5);
            if (!popup.isVisible()) {
                popup.show(field, 0, field.getHeight());
            }
        }

        private void moveSuggestion(int direction) {
            if (popup.isVisible()) {
                int next = Math.max(0, Math.min(suggestions.getModel().getSize() - 1,
                        suggestions.getSelectedIndex() + direction));
                suggestions.setSelectedIndex(next);
                suggestions.ensureIndexIsVisible(next);
            }
        }

        private void acceptSuggestion() {
            String tag = suggestions.getSelectedValue();
            if (tag == null) {
                return;
            }
            String text = field.getText();
            int caret = field.getCaretPosition();
            int start = wordStart(text, caret);
            int end = caret;
            while (end < text.length() && !Character.isWhitespace(text.charAt(end))) {
                end++;
            }
            accepted = text.substring(0, start) + tag + text.substring(end);
            field.setText(accepted);
            field.setCaretPosition(start + tag.length());
            popup.setVisible(false);
        }

        private int wordStart(String text, int caret) {
            while (caret > 0 && !Character.isWhitespace(text.charAt(caret - 1))) {
                caret--;
            }
            return caret;
        }
    }
}
