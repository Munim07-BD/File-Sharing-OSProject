package com.osproject.fileshare.index;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.BitSet;
import java.util.Optional;

/**
 * Saves the index to disk so the next start can show results immediately, before the
 * background re-crawl finishes.
 *
 * <p>Format: magic {@code 0x46534958} ("FSIX"), version, entry count, then for each entry
 * its name, parent id and directory flag.
 */
public final class IndexStore {

    private static final int MAGIC = 0x46534958;
    private static final int VERSION = 1;
    /** Upper bound on entries accepted from disk, so a damaged count cannot exhaust memory. */
    private static final int MAX_ENTRIES = 50_000_000;

    private final Path file;

    public IndexStore(Path file) {
        this.file = file;
    }

    public static Path defaultFile() {
        return Path.of(System.getProperty("user.home"), ".fileshare", "index.bin");
    }

    /** Writes to a temporary file and renames it, so a crash never leaves a half-written index. */
    public void save(FileIndex index) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeInt(index.size());
            for (int i = 0; i < index.size(); i++) {
                out.writeUTF(index.name(i));
                out.writeInt(index.parent(i));
                out.writeBoolean(index.isDirectory(i));
            }
        }
        Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    /** The saved index, or empty if there is none or it is unreadable. */
    public Optional<FileIndex> load() {
        if (!Files.isRegularFile(file)) return Optional.empty();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            if (in.readInt() != MAGIC || in.readInt() != VERSION) return Optional.empty();
            int count = in.readInt();
            if (count < 0 || count > MAX_ENTRIES) return Optional.empty();
            String[] names = new String[count];
            int[] parents = new int[count];
            BitSet dirs = new BitSet(count);
            for (int i = 0; i < count; i++) {
                names[i] = in.readUTF();
                parents[i] = in.readInt();
                if (in.readBoolean()) dirs.set(i);
            }
            return Optional.of(new FileIndex(names, parents, dirs));
        } catch (IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
