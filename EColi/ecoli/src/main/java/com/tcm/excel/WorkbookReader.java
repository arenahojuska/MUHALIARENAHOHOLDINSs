package com.tcm.excel;

import org.apache.poi.ss.usermodel.*;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads an Excel workbook (.xlsx or .xls) into plain text rows using Apache POI.
 * Cell values are read as they are displayed in Excel (numbers, dates and formulas included).
 */
public class WorkbookReader {

    private final DataFormatter formatter = new DataFormatter();

    public List<SheetData> read(InputStream in) throws IOException {
        try (Workbook wb = WorkbookFactory.create(in)) {
            return read(wb);
        }
    }

    /** Reads an already open workbook (visible sheets only). */
    public List<SheetData> read(Workbook wb) {
        List<SheetData> sheets = new ArrayList<>();
        FormulaEvaluator ev = wb.getCreationHelper().createFormulaEvaluator();
        for (int i = 0; i < wb.getNumberOfSheets(); i++) {
            if (wb.isSheetHidden(i) || wb.isSheetVeryHidden(i)) continue;
            Sheet sheet = wb.getSheetAt(i);
            List<List<String>> rows = new ArrayList<>();
            for (int r = 0; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                List<String> values = new ArrayList<>();
                if (row != null) {
                    for (int c = 0; c < Math.max(row.getLastCellNum(), 0); c++) {
                        values.add(text(row.getCell(c), ev));
                    }
                }
                rows.add(values);
            }
            sheets.add(new SheetData(sheet.getSheetName(), rows));
        }
        return sheets;
    }

    private String text(Cell c, FormulaEvaluator ev) {
        if (c == null) return "";
        try {
            String s = formatter.formatCellValue(c, ev);
            return s == null ? "" : s;
        } catch (RuntimeException e) {
            // A formula Excel can't evaluate here: fall back to the cached value.
            try {
                return formatter.formatCellValue(c);
            } catch (RuntimeException ignored) {
                return "";
            }
        }
    }
}
