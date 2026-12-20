package com.tcm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tcm.excel.SheetData;
import com.tcm.excel.TestCaseExtractor;
import com.tcm.model.Screenshot;
import com.tcm.model.Suite;
import com.tcm.model.TestCase;
import com.tcm.service.SuiteService;
import com.tcm.word.WordExporter;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.*;

/** Screenshots added per step in the test runner. Run with: mvn test */
class ScreenshotTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private static byte[] png(int w, int h) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static TestCaseExtractor.Result oneTestWithTwoSteps() {
        List<List<String>> rows = List.of(
                List.of("ID", "Title", "Test Steps", "Expected Result"),
                List.of("TC-1", "Login works", "1. Open the site\n2. Sign in", "1. Page opens\n2. Dashboard opens"),
                List.of("TC-2", "No steps here", "", "Something happens"));
        return new TestCaseExtractor().extract(List.of(new SheetData("S", rows)));
    }

    private static <T extends Throwable> T expect(Class<T> type, ThrowingRunnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) return type.cast(t);
            throw new AssertionError("expected " + type.getSimpleName() + " but got " + t);
        }
        throw new AssertionError("expected " + type.getSimpleName());
    }

    interface ThrowingRunnable { void run() throws Exception; }

    @Test
    void addViewDelete_andOnlyTheOwnerCanSeeThem() throws Exception {
        Path dir = Files.createTempDirectory("testflow");
        SuiteService svc = new SuiteService(mapper, dir.toString(), "u1");
        Suite suite = svc.importParsed("u1", "Login.xlsx", oneTestWithTwoSteps());
        String id = suite.getId();

        TestCase tc = svc.addScreenshot("u1", id, 1, 1, png(1920, 1080), "Arenaho Muhali");
        Screenshot shot = tc.getSteps().get(1).getScreenshots().get(0);
        assertEquals("png", shot.getFormat());
        assertEquals(1920, shot.getWidth());
        assertEquals("Arenaho Muhali", shot.getAddedBy());
        assertTrue(tc.getSteps().get(0).getScreenshots().isEmpty());

        // The image is on disk, and only its owner can get it
        assertTrue(svc.screenshot("u1", id, shot.getId()).isPresent());
        assertTrue(svc.screenshot("u2", id, shot.getId()).isEmpty());
        expect(NoSuchElementException.class, () -> svc.addScreenshot("u2", id, 1, 0, png(10, 10), "Maria Doe"));
        expect(NoSuchElementException.class, () -> svc.deleteScreenshot("u2", id, 1, shot.getId()));

        // Survives a restart
        SuiteService again = new SuiteService(mapper, dir.toString(), "u1");
        assertEquals(shot.getId(), again.get(id, "u1").get().getTestCases().get(0).getSteps().get(1).getScreenshots().get(0).getId());

        // A test without steps takes screenshots on the test case itself
        TestCase noSteps = svc.addScreenshot("u1", id, 2, null, png(800, 600), "Arenaho Muhali");
        assertEquals(1, noSteps.getScreenshots().size());

        // Delete removes it from the test and from disk
        Path file = svc.screenshot("u1", id, shot.getId()).get().path();
        svc.deleteScreenshot("u1", id, 1, shot.getId());
        assertFalse(Files.exists(file));
        assertTrue(svc.get(id, "u1").get().getTestCases().get(0).getSteps().get(1).getScreenshots().isEmpty());

        // Deleting the suite removes its screenshots folder
        svc.delete("u1", id);
        assertFalse(Files.exists(dir.resolve("screenshots").resolve(id)));
    }

    @Test
    void rejectsFilesThatAreNotImages_andStepsThatDontExist() throws Exception {
        Path dir = Files.createTempDirectory("testflow");
        SuiteService svc = new SuiteService(mapper, dir.toString(), "u1");
        String id = svc.importParsed("u1", "Login.xlsx", oneTestWithTwoSteps()).getId();

        expect(IllegalArgumentException.class, () -> svc.addScreenshot("u1", id, 1, 0, "<html>hi</html>".getBytes(), "A"));
        expect(IllegalArgumentException.class, () -> svc.addScreenshot("u1", id, 1, 0, new byte[0], "A"));
        expect(IllegalArgumentException.class, () -> svc.addScreenshot("u1", id, 1, 5, png(10, 10), "A"));
        // Looks like a PNG at the start, but isn't one
        byte[] fake = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};
        expect(IllegalArgumentException.class, () -> svc.addScreenshot("u1", id, 1, 0, fake, "A"));
        assertTrue(svc.get(id, "u1").get().getTestCases().get(0).getSteps().get(0).getScreenshots().isEmpty());
    }

    @Test
    void wordDocument_putsEachScreenshotInItsStepsBox() throws Exception {
        Path dir = Files.createTempDirectory("testflow");
        SuiteService svc = new SuiteService(mapper, dir.toString(), "u1");
        Suite suite = svc.importParsed("u1", "Login.xlsx", oneTestWithTwoSteps());
        String id = suite.getId();
        svc.addScreenshot("u1", id, 1, 0, png(1920, 1080), "A");
        svc.addScreenshot("u1", id, 1, 0, png(400, 300), "A");
        svc.addScreenshot("u1", id, 2, null, png(600, 400), "A");
        Suite s = svc.get(id, "u1").get();

        WordExporter word = new WordExporter(sh -> svc.screenshotBytes(id, sh));
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(word.document(s, s.getTestCases().get(0))))) {
            // tables: details, step 1 box, step 2 box
            assertEquals(3, doc.getTables().size());
            String step1 = doc.getTables().get(1).getRow(0).getCell(0).getText();
            assertFalse(step1.contains("Paste"), "step 1 box holds the screenshots, not the hint");
            assertEquals(2, doc.getAllPictures().size());
            assertTrue(doc.getTables().get(2).getRow(0).getCell(0).getText().contains("Paste the screenshot for step 2"));
            // A full-HD screenshot is scaled down to fit the page (15.5 cm wide at most)
            long cx = doc.getTables().get(1).getRow(0).getCell(0).getParagraphs().get(0).getRuns().get(0)
                    .getEmbeddedPictures().get(0).getCTPicture().getSpPr().getXfrm().getExt().getCx();
            assertTrue(Math.abs(Math.round(15.5 * 360000) - cx) < 2000, "width was " + cx);
        }
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(word.document(s, s.getTestCases().get(1))))) {
            assertEquals(1, doc.getAllPictures().size());
        }
        // Without a screenshot source the document still works, with empty boxes
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(new WordExporter().document(s, s.getTestCases().get(0))))) {
            assertEquals(0, doc.getAllPictures().size());
        }
    }
}
