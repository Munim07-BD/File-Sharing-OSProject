package com.osproject.fileshare.ui;

import com.osproject.fileshare.copy.ConflictPolicy;
import com.osproject.fileshare.copy.ShareService;
import com.osproject.fileshare.metrics.MetricsLog;
import com.osproject.fileshare.sched.JobSnapshot;
import com.osproject.fileshare.sched.JobState;
import com.osproject.fileshare.sched.SchedulingPolicy;
import com.osproject.fileshare.sched.TransferScheduler;
import com.osproject.fileshare.search.SearchEngine;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.WindowConstants;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The main screen: pick a source folder and a destination folder with the search picker,
 * then Share. Every share becomes a job in the scheduler's queue, shown in the table.
 */
public final class MainWindow {

    private final JFrame frame = new JFrame("File Share — CSE 323");
    private final SearchEngine engine;
    private final Supplier<String> indexStatus;
    private final Runnable onExit;
    private final TransferScheduler scheduler;

    private final JTextField sourceField = pathField("Type or paste the file or folder to share, or use Search…");
    private final JTextField destField = pathField("Type or paste the folder to copy into, or use Search…");
    private final JComboBox<ConflictChoice> conflictBox = new JComboBox<>(ConflictChoice.values());
    private final JComboBox<PolicyChoice> policyBox = new JComboBox<>(PolicyChoice.values());
    private final JCheckBox pauseBox = new JCheckBox("Pause queue");
    private final JButton shareButton = new JButton("Share");
    private final JButton cancelButton = new JButton("Cancel selected job");
    private final JobTableModel jobs = new JobTableModel();
    private final JTable jobTable = new JTable(jobs);
    private final JLabel status = new JLabel(" ");
    private Path source;
    private Path destination;
    private boolean preparing;

    public MainWindow(SearchEngine engine, Supplier<String> indexStatus, Runnable onExit) {
        this.engine = engine;
        this.indexStatus = indexStatus;
        this.onExit = onExit;
        this.scheduler = new TransferScheduler(SchedulingPolicy.FCFS, TransferScheduler.DEFAULT_QUANTUM,
                snap -> SwingUtilities.invokeLater(this::refresh));
        scheduler.start();
        frame.setContentPane(buildContent());
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                exit();
            }
        });
        frame.setSize(new Dimension(1100, 620));
        frame.setLocationRelativeTo(null);
        new Timer(1000, e -> refresh()).start(); // waiting times grow even when nothing else changes
        updateShareButton();
        refresh();
    }

    public void show() {
        frame.setVisible(true);
    }

    // ---------------------------------------------------------------- layout

    private JPanel buildContent() {
        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 4, 4, 4);
        c.fill = GridBagConstraints.HORIZONTAL;

        JButton pickSource = new JButton("Search…");
        pickSource.addActionListener(e -> pickSource());
        JButton pickDest = new JButton("Search…");
        pickDest.addActionListener(e -> pickDestination());
        addRow(form, c, 0, "Source:", sourceField, pickSource);
        addRow(form, c, 1, "Destination:", destField, pickDest);
        watchPathFields();

        JPanel options = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        options.add(new JLabel("If file exists:"));
        options.add(conflictBox);
        options.add(new JLabel("   Scheduling:"));
        options.add(policyBox);
        options.add(pauseBox);
        c.gridx = 1;
        c.gridy = 2;
        c.gridwidth = 2;
        form.add(options, c);

        JButton export = new JButton("Export metrics…");
        export.addActionListener(e -> exportMetrics());
        shareButton.addActionListener(e -> share());
        cancelButton.addActionListener(e -> cancelSelected());
        cancelButton.setEnabled(false);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.add(cancelButton);
        actions.add(export);
        actions.add(shareButton);

        policyBox.addActionListener(e -> scheduler.setPolicy(((PolicyChoice) policyBox.getSelectedItem()).policy));
        pauseBox.addActionListener(e -> {
            if (pauseBox.isSelected()) scheduler.pause();
            else scheduler.start();
            refresh();
        });

        jobTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        jobTable.setRowHeight(Math.max(jobTable.getRowHeight(), 22));
        jobTable.getColumnModel().getColumn(JobTableModel.PROGRESS).setCellRenderer(new ProgressRenderer());
        jobTable.getColumnModel().getColumn(0).setPreferredWidth(30);
        jobTable.getColumnModel().getColumn(1).setPreferredWidth(260);
        jobTable.getColumnModel().getColumn(2).setPreferredWidth(260);
        jobTable.getSelectionModel().addListSelectionListener(e -> updateCancelButton());
        jobTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) showFailures();
            }
        });

        JPanel north = new JPanel(new BorderLayout());
        north.add(form, BorderLayout.CENTER);
        north.add(actions, BorderLayout.SOUTH);

        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        content.add(north, BorderLayout.NORTH);
        content.add(new JScrollPane(jobTable), BorderLayout.CENTER);
        content.add(status, BorderLayout.SOUTH);
        return content;
    }

    private static void addRow(JPanel form, GridBagConstraints c, int row, String label, JTextField field, JButton button) {
        c.gridy = row;
        c.gridwidth = 1;
        c.gridx = 0;
        c.weightx = 0;
        form.add(new JLabel(label), c);
        c.gridx = 1;
        c.weightx = 1;
        form.add(field, c);
        c.gridx = 2;
        c.weightx = 0;
        form.add(button, c);
    }

    private static JTextField pathField(String tip) {
        JTextField f = new JTextField();
        f.setToolTipText(tip);
        return f;
    }

    /** Keeps source and destination in step with the fields, whether typed, pasted, erased or picked. */
    private void watchPathFields() {
        onEdit(sourceField, () -> source = TypedPath.parse(sourceField.getText()).orElse(null));
        onEdit(destField, () -> destination = TypedPath.parse(destField.getText()).orElse(null));
    }

    private void onEdit(JTextField field, Runnable update) {
        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { changed(); }
            @Override public void removeUpdate(DocumentEvent e) { changed(); }
            @Override public void changedUpdate(DocumentEvent e) { changed(); }

            private void changed() {
                update.run();
                updateShareButton();
            }
        });
    }

    // ---------------------------------------------------------------- actions

    private void pickSource() {
        FolderPickerDialog.pick(frame, "Choose the file or folder to share", engine, indexStatus, true)
                .ifPresent(p -> sourceField.setText(p.toString()));
    }

    private void pickDestination() {
        FolderPickerDialog.pick(frame, "Choose where to copy it", engine, indexStatus)
                .ifPresent(p -> destField.setText(p.toString()));
    }

    /** Checks and plans off the UI thread (a big folder takes a while to walk), then queues the job. */
    private void share() {
        Path src = source;
        Path dst = destination;
        ConflictPolicy conflict = ((ConflictChoice) conflictBox.getSelectedItem()).policy;
        long reserved = reservedBytesOnDriveOf(dst);
        preparing = true;
        updateShareButton();
        new SwingWorker<ShareService.Prepared, Void>() {
            @Override
            protected ShareService.Prepared doInBackground() {
                return ShareService.prepare(src, dst, conflict, ShareService::usableSpace, reserved);
            }

            @Override
            protected void done() {
                preparing = false;
                updateShareButton();
                try {
                    ShareService.Prepared prepared = get();
                    if (!prepared.ok()) {
                        JOptionPane.showMessageDialog(frame, String.join("\n", prepared.errors()),
                                "Cannot share", JOptionPane.ERROR_MESSAGE);
                        return;
                    }
                    Optional<String> busy = scheduler.conflictWith(prepared.plan());
                    if (busy.isPresent()) {
                        JOptionPane.showMessageDialog(frame, busy.get(), "Cannot share", JOptionPane.ERROR_MESSAGE);
                        return;
                    }
                    scheduler.submit(prepared.plan());
                    refresh();
                } catch (Exception e) {
                    JOptionPane.showMessageDialog(frame, "Share failed: " + e.getMessage(),
                            "Cannot share", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    /** Bytes that queued or running jobs still have to write on the same drive as {@code folder}. */
    private long reservedBytesOnDriveOf(Path folder) {
        Path root = folder.getRoot();
        return scheduler.jobs().stream()
                .filter(j -> j.state() == JobState.QUEUED || j.state() == JobState.RUNNING)
                .filter(j -> root != null && root.equals(j.targetRoot().getRoot()))
                .mapToLong(j -> Math.max(0, j.totalBytes() - j.copiedBytes()))
                .sum();
    }

    private void cancelSelected() {
        JobSnapshot job = selectedJob();
        if (job != null) scheduler.cancel(job.id());
    }

    private void showFailures() {
        JobSnapshot job = selectedJob();
        if (job == null || job.failures().isEmpty()) return;
        JList<String> list = new JList<>(job.failures().toArray(String[]::new));
        JScrollPane scroll = new JScrollPane(list);
        scroll.setPreferredSize(new Dimension(700, 300));
        JOptionPane.showMessageDialog(frame, scroll, "Files that could not be copied (job " + job.id() + ")",
                JOptionPane.WARNING_MESSAGE);
    }

    private void exportMetrics() {
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File("scheduling-metrics.csv"));
        if (chooser.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) return;
        try {
            MetricsLog.writeCsv(chooser.getSelectedFile().toPath(), scheduler.jobs(),
                    scheduler.contextSwitches());
        } catch (IOException e) {
            JOptionPane.showMessageDialog(frame, "Could not write the file: " + e.getMessage(),
                    "Export failed", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void exit() {
        boolean busy = scheduler.jobs().stream()
                .anyMatch(j -> j.state() == JobState.QUEUED || j.state() == JobState.RUNNING);
        if (busy && JOptionPane.showConfirmDialog(frame, "Copies are still running. Cancel them and exit?",
                "Exit", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
            return;
        }
        scheduler.close();
        frame.dispose();
        onExit.run();
    }

    // ---------------------------------------------------------------- state → widgets

    private void refresh() {
        int selected = jobTable.getSelectedRow();
        jobs.setJobs(scheduler.jobs());
        if (selected >= 0 && selected < jobs.getRowCount()) jobTable.setRowSelectionInterval(selected, selected);
        updateCancelButton();
        status.setText(indexStatus.get() + "   |   Policy: " + ((PolicyChoice) policyBox.getSelectedItem()).label
                + "   |   Context switches: " + scheduler.contextSwitches()
                + (pauseBox.isSelected() ? "   |   Queue paused" : ""));
    }

    private void updateShareButton() {
        shareButton.setEnabled(!preparing && source != null && destination != null);
        shareButton.setText(preparing ? "Checking…" : "Share");
    }

    private void updateCancelButton() {
        JobSnapshot job = selectedJob();
        cancelButton.setEnabled(job != null && (job.state() == JobState.QUEUED || job.state() == JobState.RUNNING));
    }

    private JobSnapshot selectedJob() {
        int row = jobTable.getSelectedRow();
        return row < 0 ? null : jobs.job(jobTable.convertRowIndexToModel(row));
    }

    static String humanSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        String[] units = {"KB", "MB", "GB", "TB"};
        double v = bytes;
        int u = -1;
        do {
            v /= 1024;
            u++;
        } while (v >= 1024 && u < units.length - 1);
        return String.format(Locale.ROOT, "%.1f %s", v, units[u]);
    }

    // ---------------------------------------------------------------- table

    private enum ConflictChoice {
        SKIP("Skip", ConflictPolicy.SKIP),
        OVERWRITE("Overwrite", ConflictPolicy.OVERWRITE),
        KEEP_BOTH("Keep both", ConflictPolicy.KEEP_BOTH);

        final String label;
        final ConflictPolicy policy;

        ConflictChoice(String label, ConflictPolicy policy) {
            this.label = label;
            this.policy = policy;
        }

        @Override public String toString() { return label; }
    }

    private enum PolicyChoice {
        FCFS("FCFS", SchedulingPolicy.FCFS),
        SJF("SJF", SchedulingPolicy.SJF),
        RR("Round Robin", SchedulingPolicy.ROUND_ROBIN);

        final String label;
        final SchedulingPolicy policy;

        PolicyChoice(String label, SchedulingPolicy policy) {
            this.label = label;
            this.policy = policy;
        }

        @Override public String toString() { return label; }
    }

    private static final class JobTableModel extends AbstractTableModel {
        static final int PROGRESS = 4;
        private static final String[] COLUMNS =
                {"#", "Source", "Destination", "Size", "Progress", "State", "Wait (ms)", "Turnaround (ms)", "Failed"};
        private List<JobSnapshot> rows = List.of();

        void setJobs(List<JobSnapshot> jobs) {
            rows = jobs;
            fireTableDataChanged();
        }

        JobSnapshot job(int row) {
            return rows.get(row);
        }

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return COLUMNS.length; }
        @Override public String getColumnName(int column) { return COLUMNS[column]; }

        @Override
        public Object getValueAt(int row, int column) {
            JobSnapshot j = rows.get(row);
            return switch (column) {
                case 0 -> j.id();
                case 1 -> j.source().toString();
                case 2 -> j.targetRoot().toString();
                case 3 -> humanSize(j.totalBytes());
                case PROGRESS -> j.totalBytes() == 0
                        ? (j.state() == JobState.DONE ? 100 : 0)
                        : (int) Math.min(100, j.copiedBytes() * 100 / j.totalBytes());
                case 5 -> switch (j.state()) {
                    case QUEUED -> "Ready";
                    case RUNNING -> "Running";
                    case DONE -> "Done";
                    case CANCELLED -> "Cancelled";
                };
                case 6 -> j.waitingMillis();
                case 7 -> j.state() == JobState.DONE || j.state() == JobState.CANCELLED ? j.turnaroundMillis() : "";
                default -> j.failures().isEmpty() ? "" : j.failures().size() + " (double-click)";
            };
        }
    }

    private static final class ProgressRenderer implements TableCellRenderer {
        private final JProgressBar bar = new JProgressBar(0, 100);

        ProgressRenderer() {
            bar.setStringPainted(true);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                       boolean focused, int row, int column) {
            bar.setValue((Integer) value);
            return bar;
        }
    }
}
