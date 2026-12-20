package com.tcm.word;

import com.tcm.model.Screenshot;
import com.tcm.model.Status;
import com.tcm.model.Step;
import com.tcm.model.Suite;
import com.tcm.model.TestCase;
import org.apache.poi.xwpf.usermodel.*;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTFonts;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTStyle;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STStyleType;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Creates test evidence Word documents (.docx) with Apache POI.
 *
 * Each document has:
 *   - a heading "N. Title"
 *   - a details table (suite, test case ID, scenario, priority, preconditions, test data,
 *     and outcome / tested by / date, filled in if the test has been run, otherwise left blank)
 *   - every step with its expected result, followed by a box to paste that step's screenshot
 *   - the overall expected result, if the sheet gives one
 * A test case without steps gets one large "Evidence" box instead.
 * Screenshots added in the test runner are placed inside the matching box; empty boxes keep a
 * "paste here" hint so screenshots can still be pasted in Word.
 */
public class WordExporter {

    /** Gives the image bytes of a screenshot (null when it can't be found). */
    private final Function<Screenshot, byte[]> images;

    public WordExporter() {
        this(s -> null);
    }

    public WordExporter(Function<Screenshot, byte[]> images) {
        this.images = images;
    }

    /** Widest a screenshot is drawn: 15.5 cm, which fits inside the box on an A4 page. */
    private static final double MAX_WIDTH_CM = 15.5;
    /** Tallest a screenshot is drawn, so a tall capture still fits on one page. */
    private static final double MAX_HEIGHT_CM = 20;

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    // TestFlow theme colours (com.tcm.Theme)
    private static final String BRAND = com.tcm.Theme.BLUE_DARK;      // headings, step labels
    private static final String BRAND_DEEP = com.tcm.Theme.BLUE_DARK; // sub-headings
    private static final String BODY = com.tcm.Theme.TEXT;            // body text
    private static final String MUTED = com.tcm.Theme.TEXT_MUTED;
    private static final String LABEL_FILL = com.tcm.Theme.BLUE_TINT; // label cells
    private static final String LINE = com.tcm.Theme.BORDER;          // borders
    private static final String BOX_BORDER = com.tcm.Theme.BORDER_STRONG; // a little stronger, so the screenshot boxes stand out
    /** Screenshot box minimum height in twentieths of a point (about 6 cm). It grows when a picture is pasted. */
    private static final int BOX_HEIGHT = 3400;
    /** Full text width of an A4 page with 2.54 cm margins, in twentieths of a point. */
    private static final int TEXT_WIDTH = 9026;

    /** One Word document for one test case. */
    public byte[] document(Suite suite, TestCase tc) throws IOException {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            setUpStyles(doc);
            write(doc, suite, tc);
            doc.write(out);
            return out.toByteArray();
        }
    }

    /** A zip with one Word document per test case. */
    public byte[] zip(Suite suite, List<TestCase> testCases) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            Set<String> used = new HashSet<>();
            for (TestCase tc : testCases) {
                String name = fileName(tc);
                String unique = name;
                for (int i = 2; !used.add(unique.toLowerCase(Locale.ROOT)); i++) {
                    unique = name.substring(0, name.length() - 5) + " (" + i + ").docx";
                }
                zip.putNextEntry(new ZipEntry(unique));
                zip.write(document(suite, tc));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    /** "N. Title.docx", with characters Windows doesn't allow in file names removed. */
    public static String fileName(TestCase tc) {
        return safe(tc.getNumber() + ". " + tc.getTitle(), 150) + ".docx";
    }

    /** "Suite name - Test Evidence.zip". */
    public static String zipName(Suite suite) {
        return safe(suite.getName(), 120) + " - Test Evidence.zip";
    }

    static String safe(String s, int max) {
        String n = (s == null ? "" : s)
                .replaceAll("[\\t\\r\\n]+", " ")
                .replaceAll("[\\\\/]", "-")
                .replaceAll("[:*?\"<>|]", "")
                .replaceAll("[\\p{Cntrl}]", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (n.length() > max) n = n.substring(0, max).trim();
        n = n.replaceAll("[. ]+$", ""); // Windows drops trailing dots and spaces
        return n.isEmpty() ? "Test case" : n;
    }

    // ------------------------------------------------------------------ content

    private void write(XWPFDocument doc, Suite suite, TestCase tc) {
        heading(doc, "Heading1", tc.getNumber() + ". " + tc.getTitle());

        // Details table: only rows that have something, plus the result rows (blank until the test is run)
        List<String[]> rows = new ArrayList<>();
        add(rows, "Test suite", suite == null ? null : suite.getName());
        add(rows, "Test case ID", tc.getExternalId());
        add(rows, "Scenario", tc.getScenario());
        add(rows, "Priority", tc.getPriority());
        add(rows, "Preconditions", tc.getPreconditions());
        add(rows, "Test data", tc.getTestData());
        boolean run = tc.getStatus() != null && tc.getStatus() != Status.NOT_RUN;
        rows.add(new String[]{"Outcome", run ? tc.getStatus().label() : ""});
        rows.add(new String[]{"Tested by", run && tc.getExecutedBy() != null ? tc.getExecutedBy() : ""});
        rows.add(new String[]{"Date", run && tc.getExecutedAt() != null ? TIME.format(tc.getExecutedAt()) : ""});
        detailsTable(doc, rows);

        if (tc.getSteps().isEmpty()) {
            heading(doc, "Heading2", "Evidence");
            if (tc.getExpectedResult() != null) labelled(doc, "Expected result: ", tc.getExpectedResult());
            screenshotBox(doc, "Paste screenshots here", tc.getScreenshots());
        } else {
            heading(doc, "Heading2", "Test steps");
            for (Step step : tc.getSteps()) {
                XWPFParagraph p = doc.createParagraph();
                p.setSpacingBefore(240);
                p.setSpacingAfter(60);
                p.setKeepNext(true);
                XWPFRun n = p.createRun();
                n.setText("Step " + step.getNumber() + ": ");
                n.setBold(true);
                n.setColor(BRAND);
                textRun(p, step.getAction() == null ? "" : step.getAction(), false);

                if (step.getExpected() != null) labelled(doc, "Expected result: ", step.getExpected());
                screenshotBox(doc, "Paste the screenshot for step " + step.getNumber() + " here", step.getScreenshots());
            }
            if (tc.getExpectedResult() != null) {
                heading(doc, "Heading2", "Expected result");
                XWPFParagraph p = doc.createParagraph();
                textRun(p, tc.getExpectedResult(), false);
            }
            if (!tc.getScreenshots().isEmpty()) {
                heading(doc, "Heading2", "Other evidence");
                screenshotBox(doc, "", tc.getScreenshots());
            }
        }

        heading(doc, "Heading2", "Comments");
        XWPFParagraph c = doc.createParagraph();
        if (tc.getActualResult() != null) {
            XWPFRun l = c.createRun();
            l.setText("Actual result: ");
            l.setBold(true);
            textRun(c, tc.getActualResult(), false);
            c = doc.createParagraph();
        }
        if (tc.getComment() != null) textRun(c, tc.getComment(), false);
    }

    private static void add(List<String[]> rows, String label, String value) {
        if (value != null && !value.isBlank()) rows.add(new String[]{label, value});
    }

    private void heading(XWPFDocument doc, String style, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setStyle(style);
        p.setKeepNext(true);
        p.createRun().setText(text);
    }

    private void labelled(XWPFDocument doc, String label, String value) {
        XWPFParagraph p = doc.createParagraph();
        p.setSpacingAfter(80);
        p.setKeepNext(true);
        XWPFRun l = p.createRun();
        l.setText(label);
        l.setBold(true);
        l.setColor(MUTED);
        textRun(p, value, false);
    }

    /** Adds text to a paragraph, turning line breaks in the spreadsheet cell into line breaks in Word. */
    private void textRun(XWPFParagraph p, String text, boolean italic) {
        XWPFRun r = p.createRun();
        r.setItalic(italic);
        String[] lines = text.replace("\r\n", "\n").split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) r.addBreak();
            r.setText(lines[i], i);
        }
    }

    private void detailsTable(XWPFDocument doc, List<String[]> rows) {
        XWPFTable t = doc.createTable(rows.size(), 2);
        t.setWidth(TEXT_WIDTH);
        t.setCellMargins(60, 100, 60, 100);
        borders(t, LINE);
        for (int i = 0; i < rows.size(); i++) {
            XWPFTableRow row = t.getRow(i);
            XWPFTableCell label = row.getCell(0);
            XWPFTableCell value = row.getCell(1);
            label.setWidth("2400");
            value.setWidth(String.valueOf(TEXT_WIDTH - 2400));
            label.setColor(LABEL_FILL);
            setCell(label, rows.get(i)[0], true);
            setCell(value, rows.get(i)[1], false);
        }
        doc.createParagraph().setSpacingAfter(0);
    }

    private void setCell(XWPFTableCell cell, String text, boolean bold) {
        XWPFParagraph p = cell.getParagraphs().get(0);
        p.setSpacingAfter(0);
        XWPFRun r = p.createRun();
        r.setBold(bold);
        String[] lines = (text == null ? "" : text).replace("\r\n", "\n").split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) r.addBreak();
            r.setText(lines[i], i);
        }
    }

    /**
     * A bordered box, about 6 cm high, holding the screenshots added in the app. With none, it shows a hint
     * and grows when a screenshot is pasted into it in Word.
     */
    private void screenshotBox(XWPFDocument doc, String hint, List<Screenshot> shots) {
        XWPFTable t = doc.createTable(1, 1);
        t.setWidth(TEXT_WIDTH);
        borders(t, BOX_BORDER);
        XWPFTableRow row = t.getRow(0);
        row.setHeight(BOX_HEIGHT);
        row.getCtRow().getTrPr().getTrHeightArray(0).setHRule(
                org.openxmlformats.schemas.wordprocessingml.x2006.main.STHeightRule.AT_LEAST);
        XWPFTableCell cell = row.getCell(0);
        cell.setVerticalAlignment(XWPFTableCell.XWPFVertAlign.CENTER);
        XWPFParagraph p = cell.getParagraphs().get(0);
        p.setAlignment(ParagraphAlignment.CENTER);
        p.setSpacingAfter(0);

        int placed = 0;
        for (Screenshot s : shots == null ? List.<Screenshot>of() : shots) {
            byte[] bytes = images.apply(s);
            if (bytes == null || s.getWidth() <= 0 || s.getHeight() <= 0) continue;
            if (placed > 0) {
                p = cell.addParagraph();
                p.setAlignment(ParagraphAlignment.CENTER);
                p.setSpacingBefore(120);
                p.setSpacingAfter(0);
            }
            if (picture(p.createRun(), s, bytes)) placed++;
        }
        if (placed == 0) {
            XWPFRun r = p.createRun();
            r.setText(hint);
            r.setItalic(true);
            r.setColor(MUTED);
        }
        doc.createParagraph().setSpacingAfter(0);
    }

    /** Adds the picture scaled to fit the box, keeping its proportions. */
    private boolean picture(XWPFRun run, Screenshot s, byte[] bytes) {
        // Screenshots are usually 96 pixels per inch; scale down (never up) to fit the box.
        double widthCm = s.getWidth() / 96.0 * 2.54;
        double heightCm = s.getHeight() / 96.0 * 2.54;
        double scale = Math.min(1, Math.min(MAX_WIDTH_CM / widthCm, MAX_HEIGHT_CM / heightCm));
        int type = switch (s.getFormat()) {
            case "jpg" -> Document.PICTURE_TYPE_JPEG;
            case "gif" -> Document.PICTURE_TYPE_GIF;
            default -> Document.PICTURE_TYPE_PNG;
        };
        try (java.io.InputStream in = new java.io.ByteArrayInputStream(bytes)) {
            run.addPicture(in, type, s.fileName(),
                    (int) Math.round(widthCm * scale * org.apache.poi.util.Units.EMU_PER_CENTIMETER),
                    (int) Math.round(heightCm * scale * org.apache.poi.util.Units.EMU_PER_CENTIMETER));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void borders(XWPFTable t, String color) {
        t.setTopBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, color);
        t.setBottomBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, color);
        t.setLeftBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, color);
        t.setRightBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, color);
        t.setInsideHBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, color);
        t.setInsideVBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, color);
    }

    // ------------------------------------------------------------------ styles

    /** Calibri 11 body text, and real Heading 1 / Heading 2 styles so Word's navigation pane works. */
    private void setUpStyles(XWPFDocument doc) {
        XWPFStyles styles = doc.createStyles();
        CTFonts fonts = CTFonts.Factory.newInstance();
        fonts.setAscii("Calibri");
        fonts.setHAnsi("Calibri");
        fonts.setCs("Calibri");
        fonts.setEastAsia("Calibri");
        styles.setDefaultFonts(fonts);
        styles.addStyle(normalStyle());
        styles.addStyle(headingStyle("Heading1", "heading 1", 0, 32, BRAND));
        styles.addStyle(headingStyle("Heading2", "heading 2", 1, 26, BRAND_DEEP));
    }

    /** The default paragraph style: Calibri 11pt with a little space after each paragraph. */
    private XWPFStyle normalStyle() {
        CTStyle s = CTStyle.Factory.newInstance();
        s.setStyleId("Normal");
        s.setType(STStyleType.PARAGRAPH);
        s.setDefault(true);
        s.addNewName().setVal("Normal");
        s.addNewQFormat();
        s.addNewPPr().addNewSpacing().setAfter(BigInteger.valueOf(120));
        var rpr = s.addNewRPr();
        rpr.addNewSz().setVal(BigInteger.valueOf(22));
        rpr.addNewColor().setVal(BODY);
        XWPFStyle style = new XWPFStyle(s);
        style.setType(STStyleType.PARAGRAPH);
        return style;
    }

    private XWPFStyle headingStyle(String id, String name, int level, int halfPoints, String color) {
        CTStyle s = CTStyle.Factory.newInstance();
        s.setStyleId(id);
        s.setType(STStyleType.PARAGRAPH);
        s.addNewName().setVal(name);
        s.addNewBasedOn().setVal("Normal");
        s.addNewNext().setVal("Normal");
        s.addNewUiPriority().setVal(BigInteger.valueOf(9));
        s.addNewQFormat();
        var ppr = s.addNewPPr();
        ppr.addNewKeepNext();
        var sp = ppr.addNewSpacing();
        sp.setBefore(BigInteger.valueOf(level == 0 ? 0 : 360));
        sp.setAfter(BigInteger.valueOf(120));
        ppr.addNewOutlineLvl().setVal(BigInteger.valueOf(level));
        var rpr = s.addNewRPr();
        rpr.addNewB();
        rpr.addNewSz().setVal(BigInteger.valueOf(halfPoints));
        rpr.addNewColor().setVal(color);
        XWPFStyle style = new XWPFStyle(s);
        style.setType(STStyleType.PARAGRAPH);
        return style;
    }
}
