package com.tcm.gen;

import com.tcm.gen.ProjectDesignService.Matrix;
import com.tcm.gen.ProjectDesignService.MatrixCase;
import com.tcm.gen.ProjectDesignService.MatrixRow;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** The project's traceability matrix and flow diagram as PDF. The font is the one that comes with PDFBox, so it works on any PC. */
public class DesignPdf {

    private static final float MARGIN = 36, SIZE = 8.5f, LINE = 11, PAD = 4;
    private static final float[] WIDTHS = {62, 250, 110, 250, 98}; // A4 on its side, less the margins
    private static final String[] HEADS = {"ID", "Requirement", "Source", "Test cases (latest run)", "Coverage"};

    public byte[] matrix(String projectName, Matrix m) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDFont font = font(doc);
            PDRectangle paper = new PDRectangle(PDRectangle.A4.getHeight(), PDRectangle.A4.getWidth());
            float top = paper.getHeight() - MARGIN;
            PDPageContentStream cs = null;
            float y = 0;
            try {
                cs = page(doc, paper);
                write(cs, font, 15, MARGIN, top - 12, fits(font, "Traceability matrix – " + projectName, 15, 770));
                write(cs, font, 10, MARGIN, top - 30, "Version " + m.version() + " · " + m.covered() + " of " + m.requirements() + " requirements covered (" + m.coveragePercent() + "%)");
                y = row(cs, font, top - 44, heads(), true, false);
                for (MatrixRow r : m.rows()) {
                    List<String> cases = new ArrayList<>();
                    for (MatrixCase c : r.testCases()) cases.add((c.id() == null ? "TC " + c.number() : c.id()) + " " + c.title() + " – " + c.status());
                    String covered = r.notApplicable() ? "Not applicable" : r.covered() ? "Covered (" + r.testCases().size() + ")" : "Not covered";
                    List<List<String>> cells = new ArrayList<>(List.of(wrap(font, r.requirementId(), WIDTHS[0]), wrap(font, r.title(), WIDTHS[1]), wrap(font, r.source(), WIDTHS[2]),
                            cases.stream().flatMap(c -> split(font, c, WIDTHS[3]).stream()).toList(), wrap(font, covered, WIDTHS[4])));
                    // A requirement with many test cases goes on over the page
                    while (true) {
                        int room = (int) ((y - MARGIN - 2 * PAD) / LINE), need = cells.stream().mapToInt(List::size).max().orElse(1);
                        if (need > room && (room < 3 || need * LINE < paper.getHeight() - 2 * MARGIN - 40)) {
                            cs.close();
                            cs = page(doc, paper);
                            y = row(cs, font, top, heads(), true, false);
                            continue;
                        }
                        int now = Math.min(room, need);
                        List<List<String>> part = cells.stream().map(c -> c.subList(0, Math.min(now, c.size()))).toList();
                        y = row(cs, font, y, part, false, !r.notApplicable() && !r.covered());
                        if (need <= now) break;
                        cells = new ArrayList<>(cells.stream().map(c -> c.subList(Math.min(now, c.size()), c.size())).toList());
                    }
                }
            } finally {
                if (cs != null) cs.close();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    /** The diagram as drawn in the browser, on one page that fits it. */
    public byte[] picture(String title, byte[] png) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDImageXObject img;
            try {
                img = PDImageXObject.createFromByteArray(doc, png, "flow.png");
            } catch (IOException | IllegalArgumentException e) {
                throw new IllegalArgumentException("The diagram picture couldn't be read. Open the Business process flow tab and try again.");
            }
            boolean wide = img.getWidth() > img.getHeight();
            PDRectangle paper = wide ? new PDRectangle(PDRectangle.A4.getHeight(), PDRectangle.A4.getWidth()) : PDRectangle.A4;
            float w = paper.getWidth() - 2 * MARGIN, h = paper.getHeight() - 2 * MARGIN - 30;
            float scale = Math.min(w / img.getWidth(), h / img.getHeight());
            try (PDPageContentStream cs = page(doc, paper)) {
                PDFont font = font(doc);
                write(cs, font, 15, MARGIN, paper.getHeight() - MARGIN - 12, fits(font, title, 15, w));
                float iw = img.getWidth() * scale, ih = img.getHeight() * scale;
                cs.drawImage(img, MARGIN + (w - iw) / 2, MARGIN + h - ih, iw, ih);
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    // ------------------------------------------------------------------ helpers

    private static PDFont font(PDDocument doc) throws IOException {
        try (InputStream in = PDDocument.class.getResourceAsStream("/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            return PDType0Font.load(doc, in);
        }
    }

    private static PDPageContentStream page(PDDocument doc, PDRectangle paper) throws IOException {
        PDPage p = new PDPage(paper);
        doc.addPage(p);
        return new PDPageContentStream(doc, p);
    }

    private static List<List<String>> heads() {
        List<List<String>> out = new ArrayList<>();
        for (String s : HEADS) out.add(List.of(s));
        return out;
    }

    /** Draws one table row from y down and returns the y under it. */
    private static float row(PDPageContentStream cs, PDFont font, float y, List<List<String>> cells, boolean head, boolean missing) throws IOException {
        int lines = Math.max(1, cells.stream().mapToInt(List::size).max().orElse(1));
        float h = lines * LINE + 2 * PAD, x = MARGIN;
        for (int i = 0; i < WIDTHS.length; i++) {
            if (head) cs.setNonStrokingColor(0.89f, 0.93f, 0.98f);
            else if (missing) cs.setNonStrokingColor(0.98f, 0.89f, 0.89f);
            else cs.setNonStrokingColor(1f, 1f, 1f);
            cs.setStrokingColor(0.78f, 0.82f, 0.86f);
            cs.addRect(x, y - h, WIDTHS[i], h);
            cs.fillAndStroke();
            cs.setNonStrokingColor(0.04f, 0.1f, 0.2f);
            for (int l = 0; l < cells.get(i).size(); l++) write(cs, font, SIZE, x + PAD, y - PAD - SIZE - l * LINE, cells.get(i).get(l));
            x += WIDTHS[i];
        }
        return y - h;
    }

    private static void write(PDPageContentStream cs, PDFont font, float size, float x, float y, String text) throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(known(font, text));
        cs.endText();
    }

    /** Characters the font doesn't have become "?" instead of stopping the download. */
    private static String known(PDFont font, String text) {
        StringBuilder b = new StringBuilder();
        (text == null ? "" : text).replaceAll("\\s+", " ").codePoints().forEach(c -> {
            String s = new String(Character.toChars(c));
            try {
                font.encode(s);
                b.append(s);
            } catch (IOException | IllegalArgumentException e) {
                b.append('?');
            }
        });
        return b.toString();
    }

    private static float width(PDFont font, String s, float size) {
        try {
            return font.getStringWidth(s) / 1000 * size;
        } catch (IOException e) {
            return s.length() * size / 2;
        }
    }

    private static String fits(PDFont font, String text, float size, float max) {
        String s = known(font, text);
        if (width(font, s, size) <= max) return s;
        while (!s.isEmpty() && width(font, s + "…", size) > max) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    private static List<String> wrap(PDFont font, String text, float column) {
        return split(font, text == null || text.isBlank() ? "–" : text, column);
    }

    private static List<String> split(PDFont font, String text, float column) {
        float max = column - 2 * PAD;
        List<String> out = new ArrayList<>();
        String line = "";
        for (String word : known(font, text).trim().split(" ")) {
            while (width(font, word, SIZE) > max) { // a word longer than the column
                int n = word.length() - 1;
                while (n > 1 && width(font, word.substring(0, n), SIZE) > max) n--;
                if (!line.isEmpty()) { out.add(line); line = ""; }
                out.add(word.substring(0, n));
                word = word.substring(n);
            }
            String longer = line.isEmpty() ? word : line + " " + word;
            if (width(font, longer, SIZE) > max) { out.add(line); line = word; } else line = longer;
        }
        if (!line.isEmpty()) out.add(line);
        return out;
    }
}
