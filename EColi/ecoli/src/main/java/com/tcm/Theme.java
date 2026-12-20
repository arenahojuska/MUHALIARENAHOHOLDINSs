package com.tcm;

/**
 * The TestFlow theme colours for files the app writes (Word, Excel), which can't read the pages' styles. Hex without '#'.
 */
public final class Theme {

    private Theme() {}

    public static final String BLUE = "0078D4";
    public static final String BLUE_DARK = "005A9E";
    public static final String BLUE_TINT = "DEECF9";
    public static final String BLUE_LIGHTEST = "EFF6FC";
    public static final String TEXT = "201F1E";
    public static final String TEXT_MUTED = "605E5C";
    public static final String BORDER = "E1DFDD";
    public static final String BORDER_STRONG = "C8C6C4";
    public static final String SURFACE = "FFFFFF";
    public static final String SUCCESS = "107C10", SUCCESS_BG = "DFF6DD";
    public static final String ERROR = "A4262C", ERROR_BG = "FDE7E9", ERROR_BRIGHT = "D13438";
    public static final String NEUTRAL = "605E5C", NEUTRAL_BG = "F3F2F1";
    public static final String NA = "00666E", NA_BG = "DDF2F1";

    /** A hex colour as the three bytes Excel wants. */
    public static byte[] rgb(String hex) {
        return new byte[]{(byte) Integer.parseInt(hex.substring(0, 2), 16), (byte) Integer.parseInt(hex.substring(2, 4), 16),
                (byte) Integer.parseInt(hex.substring(4, 6), 16)};
    }
}
