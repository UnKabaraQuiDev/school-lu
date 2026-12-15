package lu.kbra.school_lu.categorizer;

import java.awt.BorderLayout;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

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
	private static final long serialVersionUID = 6951605810640463596L;
	private final JTextField text = new JTextField(16);
	private final JButton browse = new JButton("▾");
	private final JPopupMenu popup = new JPopupMenu();
	private final JList<String> suggestions = new JList<>();
	private final boolean multiple;
	private final UnaryOperator<String> normalizePrefix;
	private boolean filling;

	CompletionField(final String label, final Supplier<List<String>> choices, final Runnable changed) {
		this(label, choices, changed, false);
	}

	CompletionField(final String label, final Supplier<List<String>> choices, final Runnable changed, final boolean multiple) {
		this(label, choices, changed, multiple, value -> value.replace(' ', '_'));
	}

	CompletionField(
			final String label,
			final Supplier<List<String>> choices,
			final Runnable changed,
			final boolean multiple,
			final UnaryOperator<String> normalizePrefix) {
		super(new BorderLayout());
		this.normalizePrefix = normalizePrefix;
		this.multiple = multiple;
		this.text.getAccessibleContext().setAccessibleName(label);
		this.browse.getAccessibleContext().setAccessibleName("Show " + label.toLowerCase(Locale.ROOT) + " choices");
		this.browse.setFocusable(false);
		this.add(this.text, BorderLayout.CENTER);
		this.add(this.browse, BorderLayout.EAST);

		this.popup.setFocusable(false);
		this.suggestions.setFocusable(false);
		this.suggestions.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		final var scroll = new JScrollPane(this.suggestions);
		scroll.setFocusable(false);
		this.popup.add(scroll);
		this.suggestions.addMouseListener(new MouseAdapter() {
			@Override
			public void mousePressed(final MouseEvent event) {
				final int row = CompletionField.this.suggestions.locationToIndex(event.getPoint());
				if (row >= 0 && CompletionField.this.suggestions.getCellBounds(row, row).contains(event.getPoint())) {
					CompletionField.this.suggestions.setSelectedIndex(row);
					CompletionField.this.accept();
				}
			}
		});
		this.text.addFocusListener(new FocusAdapter() {
			@Override
			public void focusLost(final FocusEvent event) {
				CompletionField.this.popup.setVisible(false);
			}
		});
		this.browse.addActionListener(event -> {
			this.text.requestFocusInWindow();
			if (this.popup.isVisible()) {
				this.popup.setVisible(false);
			} else {
				this.showChoices(choices.get(), "");
			}
		});
		this.text.getDocument().addDocumentListener(new DocumentListener() {
			private void update() {
				changed.run();
				if (!CompletionField.this.filling && CompletionField.this.text.isFocusOwner()) {
					SwingUtilities.invokeLater(() -> {
						if (CompletionField.this.text.isFocusOwner() && CompletionField.this.text.isEnabled()) {
							CompletionField.this.showChoices(choices.get(),
									CompletionField.this.value().substring(CompletionField.this.tokenStart()).strip());
						}
					});
				}
			}

			@Override
			public void insertUpdate(final DocumentEvent event) {
				this.update();
			}

			@Override
			public void removeUpdate(final DocumentEvent event) {
				this.update();
			}

			@Override
			public void changedUpdate(final DocumentEvent event) {
				this.update();
			}
		});

		this.bind(KeyEvent.VK_DOWN, 0, () -> {
			if (this.popup.isVisible()) {
				this.move(1);
			} else {
				this.showChoices(choices.get(), "");
			}
		});
		this.bind(KeyEvent.VK_UP, 0, () -> this.move(-1));
		this.bind(KeyEvent.VK_ESCAPE, 0, () -> this.popup.setVisible(false));
		this.bind(KeyEvent.VK_ENTER, 0, () -> {
			if (this.popup.isVisible()) {
				this.accept();
			} else {
				this.text.transferFocus();
			}
		});
	}

	JTextField editor() {
		return this.text;
	}

	String value() {
		return this.text.getText();
	}

	void value(final String value) {
		this.filling = true;
		try {
			this.text.setText(value);
			this.popup.setVisible(false);
		} finally {
			this.filling = false;
		}
	}

	void editable(final boolean enabled) {
		this.text.setEnabled(enabled);
		this.browse.setEnabled(enabled);
		if (!enabled) {
			this.popup.setVisible(false);
		}
	}

	private void showChoices(final List<String> choices, final String prefix) {
		final String normalized = this.normalizePrefix.apply(prefix.toUpperCase(Locale.ROOT));
		final String[] matching = choices.stream().filter(value -> value.startsWith(normalized)).toArray(String[]::new);
		if (!this.isShowing() || matching.length == 0 || matching.length == 1 && matching[0].equalsIgnoreCase(prefix)) {
			this.popup.setVisible(false);
			return;
		}
		this.suggestions.setListData(matching);
		this.suggestions.setVisibleRowCount(Math.min(7, matching.length));
		this.suggestions.setSelectedIndex(0);
		this.popup.setPopupSize(this.getWidth(), this.suggestions.getPreferredScrollableViewportSize().height + 5);
		if (!this.popup.isVisible()) {
			this.popup.show(this, 0, this.getHeight());
		}
	}

	private void move(final int direction) {
		if (this.popup.isVisible()) {
			final int row = Math.max(0,
					Math.min(this.suggestions.getModel().getSize() - 1, this.suggestions.getSelectedIndex() + direction));
			this.suggestions.setSelectedIndex(row);
			this.suggestions.ensureIndexIsVisible(row);
		}
	}

	private int tokenStart() {
		return this.multiple ? this.value().lastIndexOf(',') + 1 : 0;
	}

	void accept() {
		if (this.popup.isVisible() && this.suggestions.getSelectedValue() != null) {
			this.value(this.value().substring(0, this.tokenStart()) + this.suggestions.getSelectedValue());
			this.text.setCaretPosition(this.value().length());
		}
	}

	private void bind(final int key, final int modifiers, final Runnable handler) {
		final String action = "completion-" + key + "-" + modifiers;
		this.text.getInputMap().put(KeyStroke.getKeyStroke(key, modifiers), action);
		this.text.getActionMap().put(action, new AbstractAction() {
			@Override
			public void actionPerformed(final ActionEvent event) {
				handler.run();
			}
		});
	}
}
