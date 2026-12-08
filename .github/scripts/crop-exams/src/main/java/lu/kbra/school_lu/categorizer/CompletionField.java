package lu.kbra.school_lu.categorizer;

import java.awt.BorderLayout;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

import javax.swing.AbstractAction;
import javax.swing.JButton;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

final class CompletionField extends JPanel {
    private final JTextField text = new JTextField(16);
    private final JButton browse = new JButton("▾");
    private final JPopupMenu popup = new JPopupMenu();
    private final JList<String> suggestions = new JList<>();
    private boolean filling;

    CompletionField(String label, Supplier<List<String>> choices, Runnable changed) {
        super(new BorderLayout());
        text.getAccessibleContext().setAccessibleName(label);
        browse.getAccessibleContext().setAccessibleName("Show " + label.toLowerCase(Locale.ROOT) + " choices");
        browse.setFocusable(false);
        add(text, BorderLayout.CENTER);
        add(browse, BorderLayout.EAST);

        popup.setFocusable(false);
        suggestions.setFocusable(false);
        suggestions.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        var scroll = new JScrollPane(suggestions);
        scroll.setFocusable(false);
        popup.add(scroll);
        suggestions.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent event) {
                int row = suggestions.locationToIndex(event.getPoint());
                if (row >= 0 && suggestions.getCellBounds(row, row).contains(event.getPoint())) {
                    suggestions.setSelectedIndex(row);
                    accept();
                }
            }
        });
        text.addFocusListener(new FocusAdapter() {
            @Override public void focusLost(FocusEvent event) { popup.setVisible(false); }
        });
        browse.addActionListener(event -> {
            text.requestFocusInWindow();
            if (popup.isVisible()) {
                popup.setVisible(false);
            } else {
                showChoices(choices.get(), "");
            }
        });
        text.getDocument().addDocumentListener(new DocumentListener() {
            private void update() {
                changed.run();
                if (!filling && text.isFocusOwner()) {
                    SwingUtilities.invokeLater(() -> {
                        if (text.isFocusOwner() && text.isEnabled()) {
                            showChoices(choices.get(), value().strip());
                        }
                    });
                }
            }
            @Override public void insertUpdate(DocumentEvent event) { update(); }
            @Override public void removeUpdate(DocumentEvent event) { update(); }
            @Override public void changedUpdate(DocumentEvent event) { update(); }
        });

        bind(KeyEvent.VK_DOWN, 0, () -> {
            if (popup.isVisible()) move(1);
            else showChoices(choices.get(), "");
        });
        bind(KeyEvent.VK_UP, 0, () -> move(-1));
        bind(KeyEvent.VK_ESCAPE, 0, () -> popup.setVisible(false));
        bind(KeyEvent.VK_ENTER, 0, () -> {
            if (popup.isVisible()) accept();
            else text.transferFocus();
        });
        text.setFocusTraversalKeysEnabled(false);
        bind(KeyEvent.VK_TAB, 0, () -> {
            accept();
            text.transferFocus();
        });
        bind(KeyEvent.VK_TAB, InputEvent.SHIFT_DOWN_MASK, () -> {
            popup.setVisible(false);
            text.transferFocusBackward();
        });
    }

    JTextField editor() { return text; }
    String value() { return text.getText(); }

    void value(String value) {
        filling = true;
        try {
            text.setText(value);
            popup.setVisible(false);
        } finally {
            filling = false;
        }
    }

    void editable(boolean enabled) {
        text.setEnabled(enabled);
        browse.setEnabled(enabled);
        if (!enabled) {
            popup.setVisible(false);
        }
    }

    private void showChoices(List<String> choices, String prefix) {
        String normalized = prefix.toUpperCase(Locale.ROOT).replace(' ', '_');
        String[] matching = choices.stream().filter(value -> value.startsWith(normalized)).toArray(String[]::new);
        if (!isShowing() || matching.length == 0 || matching.length == 1 && matching[0].equalsIgnoreCase(prefix)) {
            popup.setVisible(false);
            return;
        }
        suggestions.setListData(matching);
        suggestions.setVisibleRowCount(Math.min(7, matching.length));
        suggestions.setSelectedIndex(0);
        popup.setPopupSize(getWidth(), suggestions.getPreferredScrollableViewportSize().height + 5);
        if (!popup.isVisible()) {
            popup.show(this, 0, getHeight());
        }
    }

    private void move(int direction) {
        if (popup.isVisible()) {
            int row = Math.max(0, Math.min(suggestions.getModel().getSize() - 1,
                    suggestions.getSelectedIndex() + direction));
            suggestions.setSelectedIndex(row);
            suggestions.ensureIndexIsVisible(row);
        }
    }

    private void accept() {
        if (popup.isVisible() && suggestions.getSelectedValue() != null) {
            value(suggestions.getSelectedValue());
            text.setCaretPosition(value().length());
        }
    }

    private void bind(int key, int modifiers, Runnable handler) {
        String action = "completion-" + key + "-" + modifiers;
        text.getInputMap().put(KeyStroke.getKeyStroke(key, modifiers), action);
        text.getActionMap().put(action, new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { handler.run(); }
        });
    }
}
