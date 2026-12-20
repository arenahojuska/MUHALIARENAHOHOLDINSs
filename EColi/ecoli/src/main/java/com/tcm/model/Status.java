package com.tcm.model;

/** The outcome of a test case or a step. NOT_RUN is shown as "Active" (not executed yet). */
public enum Status {
    NOT_RUN, PASS, FAIL, BLOCKED, NOT_APPLICABLE;

    /** Reads a status written in a spreadsheet cell ("Passed", "fail", "Blocked", "N/A"...). */
    public static Status fromText(String text) {
        if (text == null) return NOT_RUN;
        String t = text.trim().toLowerCase();
        if (t.startsWith("pass")) return PASS;
        if (t.startsWith("fail")) return FAIL;
        if (t.startsWith("block")) return BLOCKED;
        if (t.equals("n/a") || t.equals("na") || t.startsWith("not applicable")) return NOT_APPLICABLE;
        return NOT_RUN;
    }

    public String label() {
        return switch (this) {
            case NOT_RUN -> "Active";
            case PASS -> "Passed";
            case FAIL -> "Failed";
            case BLOCKED -> "Blocked";
            case NOT_APPLICABLE -> "Not applicable";
        };
    }
}
