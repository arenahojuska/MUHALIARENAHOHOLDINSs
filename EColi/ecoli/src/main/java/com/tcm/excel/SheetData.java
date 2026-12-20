package com.tcm.excel;

import java.util.List;

/** One worksheet as plain text: rows of cell values ("" for empty cells). */
public record SheetData(String name, List<List<String>> rows) {

    public String cell(int row, Integer col) {
        if (col == null || row < 0 || row >= rows.size()) return "";
        List<String> r = rows.get(row);
        return col < r.size() && r.get(col) != null ? r.get(col) : "";
    }
}
