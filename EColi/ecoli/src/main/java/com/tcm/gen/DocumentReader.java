package com.tcm.gen;

import com.tcm.excel.HtmlTableReader;
import com.tcm.excel.SheetData;
import com.tcm.excel.WorkbookReader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.*;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/**
 * Turns uploaded documents into text for the AI: PDF, Word (.docx), Excel (.xlsx/.xls), text and API
 * specifications (.txt, .md, .json, .yaml, .xml, .csv, .html), and pictures (.png, .jpg, .gif, .bmp),
 * which are passed on as images for the vision model to read. A PDF without text (a scan) has its
 * first pages turned into pictures instead.
 */
public class DocumentReader {

    /** A document ready for the AI: its text, and/or pictures (JPEG, base64) for the vision model. */
    public record Read(String name, String kind, String text, List<String> images, String note) {}

    /** Longest side of a picture sent to the AI. Bigger screenshots are scaled down. */
    static final int MAX_IMAGE_SIDE = 1600;
    /** Pages of a scanned PDF that are read as pictures. */
    static final int SCANNED_PAGES = 4;

    public static final List<String> ACCEPTED = List.of("pdf", "docx", "xlsx", "xlsm", "xls", "png", "jpg", "jpeg",
            "gif", "bmp", "txt", "md", "json", "yaml", "yml", "xml", "csv", "html", "htm");

    public Read read(String fileName, byte[] bytes) throws IOException {
        String name = fileName == null ? "document" : fileName;
        String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
        if (!ACCEPTED.contains(ext)) {
            throw new IllegalArgumentException("\"" + name + "\" can't be read. Use PDF, Word (.docx), Excel, a picture "
                    + "(PNG, JPG), or a text / API file (.txt, .json, .yaml).");
        }
        if (bytes == null || bytes.length == 0) throw new IllegalArgumentException("\"" + name + "\" is empty.");
        return switch (ext) {
            case "pdf" -> pdf(name, bytes);
            case "docx" -> new Read(name, "word", docx(bytes), List.of(), null);
            case "xlsx", "xlsm", "xls" -> new Read(name, "excel", excel(bytes), List.of(), null);
            case "png", "jpg", "jpeg", "gif", "bmp" -> new Read(name, "image", "", List.of(picture(bytes, name)), null);
            case "html", "htm" -> new Read(name, "html", html(bytes), List.of(), null);
            case "json", "yaml", "yml", "xml" -> new Read(name, "api", text(bytes), List.of(), null);
            default -> new Read(name, "text", text(bytes), List.of(), null);
        };
    }

    // ------------------------------------------------------------------ formats

    private Read pdf(String name, byte[] bytes) throws IOException {
        try (PDDocument doc = PDDocument.load(bytes)) {
            if (doc.isEncrypted()) {
                throw new IllegalArgumentException("\"" + name + "\" is password-protected. Save it without a password and upload it again.");
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            String text = tidy(stripper.getText(doc));
            if (text.replaceAll("\\s", "").length() >= 200) return new Read(name, "pdf", text, List.of(), null);

            // Little or no text: probably a scan. Read the first pages as pictures.
            PDFRenderer renderer = new PDFRenderer(doc);
            List<String> pages = new ArrayList<>();
            int n = Math.min(SCANNED_PAGES, doc.getNumberOfPages());
            for (int i = 0; i < n; i++) pages.add(jpeg(renderer.renderImageWithDPI(i, 110)));
            String note = doc.getNumberOfPages() > n
                    ? "Scanned PDF: only the first " + n + " of " + doc.getNumberOfPages() + " pages were read."
                    : "Scanned PDF: read as pictures.";
            return new Read(name, "pdf", text, pages, note);
        }
    }

    private String docx(byte[] bytes) throws IOException {
        StringBuilder b = new StringBuilder();
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            for (IBodyElement el : doc.getBodyElements()) {
                if (el instanceof XWPFParagraph p) {
                    String t = p.getText();
                    if (t == null || t.isBlank()) continue;
                    String style = p.getStyle() == null ? "" : p.getStyle().toLowerCase(Locale.ROOT);
                    if (style.startsWith("heading") || style.startsWith("title")) b.append("\n## ").append(t.trim()).append('\n');
                    else if (p.getNumID() != null) b.append("- ").append(t.trim()).append('\n');
                    else b.append(t.trim()).append('\n');
                } else if (el instanceof XWPFTable t) {
                    for (XWPFTableRow row : t.getRows()) {
                        List<String> cells = new ArrayList<>();
                        for (XWPFTableCell c : row.getTableCells()) cells.add(c.getText().replace('\n', ' ').trim());
                        b.append("| ").append(String.join(" | ", cells)).append(" |\n");
                    }
                    b.append('\n');
                }
            }
        }
        return tidy(b.toString());
    }

    private String excel(byte[] bytes) throws IOException {
        StringBuilder b = new StringBuilder();
        for (SheetData sheet : new WorkbookReader().read(new ByteArrayInputStream(bytes))) {
            b.append("\n## Sheet: ").append(sheet.name()).append('\n');
            for (List<String> row : sheet.rows()) {
                if (row.stream().allMatch(c -> c == null || c.isBlank())) continue;
                b.append("| ").append(String.join(" | ", row.stream().map(c -> c == null ? "" : c.replace('\n', ' ').trim()).toList())).append(" |\n");
            }
        }
        return tidy(b.toString());
    }

    private String html(byte[] bytes) {
        String page = new String(bytes, StandardCharsets.UTF_8);
        StringBuilder b = new StringBuilder();
        // Tables keep their rows; the rest of the page is read as text
        for (SheetData sheet : new HtmlTableReader().read(bytes)) {
            for (List<String> row : sheet.rows()) b.append("| ").append(String.join(" | ", row.stream().map(c -> c.replace('\n', ' ')).toList())).append(" |\n");
            b.append('\n');
        }
        String body = page.replaceAll("(?is)<(script|style|table)\\b.*?</\\1\\s*>", " ");
        b.append(HtmlTableReader.textOf(body));
        return tidy(b.toString());
    }

    private String text(byte[] bytes) {
        String s = new String(bytes, StandardCharsets.UTF_8);
        if (s.startsWith("﻿")) s = s.substring(1);
        return tidy(s);
    }

    private String picture(byte[] bytes, String name) throws IOException {
        BufferedImage img;
        try {
            img = ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException | RuntimeException e) {
            img = null;
        }
        if (img == null) throw new IllegalArgumentException("\"" + name + "\" couldn't be read as a picture.");
        return jpeg(img);
    }

    /** Scales a picture down to MAX_IMAGE_SIDE and encodes it as a base64 JPEG. */
    static String jpeg(BufferedImage src) throws IOException {
        double scale = Math.min(1.0, MAX_IMAGE_SIDE / (double) Math.max(src.getWidth(), src.getHeight()));
        int w = Math.max(1, (int) Math.round(src.getWidth() * scale)), h = Math.max(1, (int) Math.round(src.getHeight() * scale));
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h); // transparent screenshots get a white background
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ImageWriteParam param = writer.getDefaultWriteParam();
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionQuality(0.85f);
        try (MemoryCacheImageOutputStream ios = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(ios);
            writer.write(null, new IIOImage(out, null, null), param);
        } finally {
            writer.dispose();
        }
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    /** Joins broken lines a little and drops runs of blank lines. */
    static String tidy(String s) {
        if (s == null) return "";
        return s.replace("\r\n", "\n").replace('\r', '\n').replace(' ', ' ')
                .replaceAll("[ \\t]+", " ").replaceAll("\\n\\s*\\n\\s*\\n+", "\n\n").trim();
    }
}
