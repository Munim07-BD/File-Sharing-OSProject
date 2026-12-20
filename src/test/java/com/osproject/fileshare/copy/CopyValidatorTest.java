package com.osproject.fileshare.copy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class CopyValidatorTest {

    @TempDir Path tmp;

    private Path dir(String name) throws IOException {
        return Files.createDirectories(tmp.resolve(name));
    }

    @Test void validFoldersPass() throws IOException {
        assertEquals(List.of(), CopyValidator.validate(dir("src"), dir("dst")));
    }

    @Test void rejectsMissingSource() throws IOException {
        assertEquals(List.of("Source file or folder does not exist."), CopyValidator.validate(tmp.resolve("nope"), dir("dst")));
    }

    @Test void acceptsFileAsSource() throws IOException {
        Path f = Files.writeString(tmp.resolve("f.txt"), "x");
        assertEquals(List.of(), CopyValidator.validate(f, dir("dst")));
    }

    @Test void rejectsFileIntoItsOwnFolder() throws IOException {
        Path folder = dir("docs");
        Path f = Files.writeString(folder.resolve("f.txt"), "x");
        assertEquals(List.of("The file is already in the destination folder."), CopyValidator.validate(f, folder));
    }

    @Test void rejectsWholeDriveAsSource() throws IOException {
        assertTrue(CopyValidator.validate(tmp.getRoot(), dir("dst")).contains("Pick a folder, not a whole drive."));
    }

    @Test void rejectsMissingDestination() throws IOException {
        assertEquals(List.of("Destination folder does not exist."), CopyValidator.validate(dir("src"), tmp.resolve("nope")));
    }

    @Test void rejectsFileAsDestination() throws IOException {
        Path f = Files.writeString(tmp.resolve("f.txt"), "x");
        assertEquals(List.of("Destination must be a folder."), CopyValidator.validate(dir("src"), f));
    }

    @Test void rejectsSameFolder() throws IOException {
        Path src = dir("src");
        assertEquals(List.of("Source and destination are the same folder."), CopyValidator.validate(src, src));
    }

    @Test void rejectsDestinationInsideSource() throws IOException {
        Path src = dir("src");
        Path inside = dir("src/backup");
        assertEquals(List.of("Destination is inside the source folder."), CopyValidator.validate(src, inside));
    }

    @Test void rejectsParentOfSourceAsDestination() throws IOException {
        // Copying Photos\2020 into Photos would target Photos\2020: the source itself.
        Path parent = dir("Photos");
        Path src = dir("Photos/2020");
        assertEquals(List.of("Destination already contains the source folder."), CopyValidator.validate(src, parent));
    }

    @Test void rejectsDestinationWhoseTargetContainsSource() throws IOException {
        // Copying X\P\P into X targets X\P, which contains the source: files would land inside it.
        Path x = dir("X");
        Path src = dir("X/P/P");
        assertEquals(List.of("Destination already contains the source folder."), CopyValidator.validate(src, x));
    }

    @Test void siblingWithSharedPrefixIsNotInside() throws IOException {
        // "src2" starts with "src" as text but is not inside it.
        assertEquals(List.of(), CopyValidator.validate(dir("src"), dir("src2")));
    }

    @Test void sameFolderDifferentCaseIsSame() throws IOException {
        assumeTrue(System.getProperty("os.name").toLowerCase().contains("win"));
        Path src = dir("src");
        assertEquals(List.of("Source and destination are the same folder."),
                CopyValidator.validate(src, tmp.resolve("SRC")));
    }

    @Test void checkSpaceRejectsWhenTooSmall() {
        assertEquals(Optional.of("Not enough space: need 10 MB, 1 MB free."),
                CopyValidator.checkSpace(10_485_760, 1_048_576));
    }

    @Test void checkSpaceRoundsNeededUp() {
        assertEquals(Optional.of("Not enough space: need 2 MB, 1 MB free."),
                CopyValidator.checkSpace(1_048_577, 1_048_576));
    }

    @Test void checkSpaceAcceptsWhenEnough() {
        assertEquals(Optional.empty(), CopyValidator.checkSpace(1_048_576, 1_048_576));
    }
}
