package com.osproject.fileshare.ui;

import com.osproject.fileshare.search.SearchEngine;
import com.osproject.fileshare.search.SearchHit;
import com.osproject.fileshare.search.SearchResult;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * Everything-style picker: every keystroke searches the whole PC, and the list narrows as you
 * type ("s", then "sk", ...). Depending on how it is opened, it selects a file or folder, or only a folder.
 */
public final class FolderPickerDialog {

    private static final int DEBOUNCE_MS = 150;

    private final JDialog dialog;
    private final JTextField searchField = new JTextField();
    private final JCheckBox foldersOnly = new JCheckBox("Folders only");
    private final HitTableModel model = new HitTableModel();
    private final JTable table = new JTable(model);
    private final JLabel status = new JLabel(" ");
    private final JButton selectButton = new JButton("Select");
    private final Supplier<String> indexStatus;
    private final boolean allowFiles;
    private final ExecutorService searchThread = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "picker-search");
        t.setDaemon(true);
        return t;
    });
    private final SearchController controller;
    private final IndexChangeWatch indexChanges;
    private String resultText = "Type to search every file and folder on this PC.";
    private Path chosen;

    private FolderPickerDialog(Component parent, String title, SearchEngine engine, Supplier<String> indexStatus,
                               boolean allowFiles) {
        this.indexStatus = indexStatus;
        this.allowFiles = allowFiles;
        foldersOnly.setSelected(!allowFiles); // a folder-only picker hides files from the start
        this.indexChanges = new IndexChangeWatch(engine::currentIndex);
        this.controller = new SearchController(engine, searchThread,
                result -> SwingUtilities.invokeLater(() -> show(result)));
        // getWindowAncestor starts at the parent's parent, so a JFrame parent must be used directly;
        // otherwise the dialog has no owner and can drop behind the main window.
        Window owner = parent instanceof Window w ? w : (parent == null ? null : SwingUtilities.getWindowAncestor(parent));
        dialog = new JDialog(owner, title, Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        dialog.setContentPane(buildContent());
        dialog.setSize(new Dimension(900, 560));
        dialog.setLocationRelativeTo(parent);
        wireEvents();
        updateStatus();
    }

    /** Shows the picker and returns the chosen folder, or empty if the user cancelled. */
    public static Optional<Path> pick(Component parent, String title, SearchEngine engine, Supplier<String> indexStatus) {
        return pick(parent, title, engine, indexStatus, false);
    }

    /**
     * Shows the picker and returns the chosen entry, or empty if the user cancelled.
     * With {@code allowFiles} a file or a folder can be chosen; otherwise only a folder.
     */
    public static Optional<Path> pick(Component parent, String title, SearchEngine engine, Supplier<String> indexStatus,
                                      boolean allowFiles) {
        FolderPickerDialog picker = new FolderPickerDialog(parent, title, engine, indexStatus, allowFiles);
        picker.dialog.setVisible(true); // blocks until the dialog closes
        return Optional.ofNullable(picker.chosen);
    }

    private JComponent buildContent() {
        JPanel top = new JPanel(new BorderLayout(8, 0));
        top.add(new JLabel("Search:"), BorderLayout.WEST);
        top.add(searchField, BorderLayout.CENTER);
        top.add(foldersOnly, BorderLayout.EAST);

        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        table.setRowHeight(Math.max(table.getRowHeight(), 22));
        table.getColumnModel().getColumn(0).setPreferredWidth(260);
        table.getColumnModel().getColumn(1).setPreferredWidth(520);
        table.getColumnModel().getColumn(2).setPreferredWidth(70);
        table.getColumnModel().getColumn(0).setCellRenderer(new NameRenderer());

        JButton cancel = new JButton("Cancel");
        cancel.addActionListener(e -> dialog.dispose());
        selectButton.setEnabled(false);
        selectButton.addActionListener(e -> chooseSelected());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.add(cancel);
        buttons.add(selectButton);

        JPanel bottom = new JPanel(new BorderLayout(8, 0));
        bottom.add(status, BorderLayout.CENTER);
        bottom.add(buttons, BorderLayout.EAST);

        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        content.add(top, BorderLayout.NORTH);
        content.add(new JScrollPane(table), BorderLayout.CENTER);
        content.add(bottom, BorderLayout.SOUTH);
        return content;
    }

    private void wireEvents() {
        Timer debounce = new Timer(DEBOUNCE_MS, e -> controller.queryChanged(searchField.getText(), foldersOnly.isSelected()));
        debounce.setRepeats(false);
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { debounce.restart(); }
            @Override public void removeUpdate(DocumentEvent e) { debounce.restart(); }
            @Override public void changedUpdate(DocumentEvent e) { debounce.restart(); }
        });
        foldersOnly.addActionListener(e -> debounce.restart());

        // The index may still be building: keep its status fresh while the dialog is open, and
        // re-run the current query once when the crawl swaps in a new index, so results appear.
        Timer statusRefresh = new Timer(1000, e -> {
            if (indexChanges.changedSinceLastCheck() && !searchField.getText().isBlank()) {
                controller.queryChanged(searchField.getText(), foldersOnly.isSelected());
            }
            updateStatus();
        });
        statusRefresh.start();

        table.getSelectionModel().addListSelectionListener(e -> selectButton.setEnabled(selectedEntry() != null));
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) chooseSelected();
            }
        });

        bind(table, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "choose", this::chooseSelected);
        bind(searchField, KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), "toTable", this::focusTable);
        bind(searchField, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "toTable", this::focusTable);
        bind((JComponent) dialog.getContentPane(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "cancel", dialog::dispose);

        dialog.addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                searchField.requestFocusInWindow();
            }

            @Override
            public void windowClosed(WindowEvent e) {
                debounce.stop();
                statusRefresh.stop();
                searchThread.shutdownNow();
            }
        });
    }

    private static void bind(JComponent c, KeyStroke key, String name, Runnable action) {
        int condition = c instanceof JTable || c instanceof JTextField
                ? JComponent.WHEN_FOCUSED : JComponent.WHEN_IN_FOCUSED_WINDOW;
        c.getInputMap(condition).put(key, name);
        c.getActionMap().put(name, new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                action.run();
            }
        });
    }

    private void focusTable() {
        if (model.getRowCount() == 0) return;
        table.requestFocusInWindow();
        if (table.getSelectedRow() < 0) table.setRowSelectionInterval(0, 0);
    }

    private void show(SearchResult result) {
        // Keep the user's selection if the same entry is still in the new results.
        int selectedRow = table.getSelectedRow();
        Path selected = selectedRow < 0 ? null : model.hit(table.convertRowIndexToModel(selectedRow)).path();
        model.setHits(result.hits());
        int row = rowOf(result.hits(), selected);
        if (row >= 0) {
            int viewRow = table.convertRowIndexToView(row);
            table.setRowSelectionInterval(viewRow, viewRow);
        }
        selectButton.setEnabled(selectedEntry() != null);
        if (searchField.getText().isBlank()) {
            resultText = "Type to search every file and folder on this PC.";
        } else {
            resultText = String.format("Showing %,d of %,d matches · %d ms",
                    result.hits().size(), result.totalMatches(), result.elapsedNanos() / 1_000_000);
        }
        updateStatus();
    }

    private void updateStatus() {
        status.setText(resultText + "   |   " + indexStatus.get());
    }

    /** The selected entry if this picker may choose it (any entry, or only a folder), else null. */
    private Path selectedEntry() {
        int row = table.getSelectedRow();
        if (row < 0) return null;
        SearchHit hit = model.hit(table.convertRowIndexToModel(row));
        return allowFiles || hit.directory() ? hit.path() : null;
    }

    private void chooseSelected() {
        Path entry = selectedEntry();
        if (entry == null) return;
        chosen = entry;
        dialog.dispose();
    }

    /** Row of {@code path} in {@code hits}, or -1. */
    static int rowOf(List<SearchHit> hits, Path path) {
        if (path == null) return -1;
        for (int i = 0; i < hits.size(); i++) {
            if (hits.get(i).path().equals(path)) return i;
        }
        return -1;
    }

    /** Rows: Name | In folder | Type. */
    private static final class HitTableModel extends AbstractTableModel {
        private static final String[] COLUMNS = {"Name", "In folder", "Type"};
        private List<SearchHit> hits = List.of();

        void setHits(List<SearchHit> newHits) {
            hits = newHits;
            fireTableDataChanged();
        }

        SearchHit hit(int row) {
            return hits.get(row);
        }

        @Override public int getRowCount() { return hits.size(); }
        @Override public int getColumnCount() { return COLUMNS.length; }
        @Override public String getColumnName(int column) { return COLUMNS[column]; }

        @Override
        public Object getValueAt(int row, int column) {
            SearchHit h = hits.get(row);
            return switch (column) {
                case 0 -> h;
                case 1 -> h.path().getParent() == null ? "" : h.path().getParent().toString();
                default -> h.directory() ? "Folder" : "File";
            };
        }
    }

    /** Name with a folder or file icon; uses the look and feel's icons, so no disk access per row. */
    private static final class NameRenderer extends DefaultTableCellRenderer {
        private final Icon folderIcon = UIManager.getIcon("FileView.directoryIcon");
        private final Icon fileIcon = UIManager.getIcon("FileView.fileIcon");

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                       boolean focused, int row, int column) {
            SearchHit h = (SearchHit) value;
            Path name = h.path().getFileName();
            super.getTableCellRendererComponent(table, name == null ? h.path().toString() : name.toString(),
                    selected, focused, row, column);
            setIcon(h.directory() ? folderIcon : fileIcon);
            return this;
        }
    }
}
