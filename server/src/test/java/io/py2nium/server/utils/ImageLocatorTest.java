package io.py2nium.server.utils;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ImageLocatorTest {
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void validateReadableFileRejectsMissingPath() {
        File missing = new File(temporaryFolder.getRoot(), "missing.png");
        RuntimeException ex = assertThrows(
                RuntimeException.class,
                () -> ImageLocator.validateReadableFile(missing.getAbsolutePath())
        );
        assertTrue(ex.getMessage().contains("does not exist"));
    }

    @Test
    public void validateReadableFileRejectsDirectory() {
        RuntimeException ex = assertThrows(
                RuntimeException.class,
                () -> ImageLocator.validateReadableFile(temporaryFolder.getRoot().getAbsolutePath())
        );
        assertTrue(ex.getMessage().contains("not a file"));
    }

    @Test
    public void listReadableImagesInFolderFiltersByExtension() throws Exception {
        File png = temporaryFolder.newFile("sample.png");
        File jpg = temporaryFolder.newFile("sample.JPG");
        temporaryFolder.newFile("notes.txt");

        String[] results = ImageLocator.listReadableImagesInFolder(temporaryFolder.getRoot().getAbsolutePath());
        assertEquals(2, results.length);
        assertTrue(results[0].equals(png.getAbsolutePath()) || results[1].equals(png.getAbsolutePath()));
        assertTrue(results[0].equals(jpg.getAbsolutePath()) || results[1].equals(jpg.getAbsolutePath()));
    }

    @Test
    public void validateAnyReadableFileThrowsWhenNoneExist() {
        File missing = new File(temporaryFolder.getRoot(), "absent.png");
        RuntimeException ex = assertThrows(
                RuntimeException.class,
                () -> ImageLocator.validateAnyReadableFile(new String[]{missing.getAbsolutePath()})
        );
        assertTrue(ex.getMessage().contains("No readable template images found"));
    }
}
