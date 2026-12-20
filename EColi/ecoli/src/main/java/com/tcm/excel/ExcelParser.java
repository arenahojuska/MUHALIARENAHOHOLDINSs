package com.tcm.excel;

import java.io.IOException;
import java.io.InputStream;

/** Reads an uploaded Excel file and extracts its test cases. */
public class ExcelParser {

    public TestCaseExtractor.Result parse(InputStream in) throws IOException {
        return new TestCaseExtractor().extract(new WorkbookReader().read(in));
    }
}
