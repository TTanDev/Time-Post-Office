package com.unseenletter.util;

import org.apache.commons.text.StringEscapeUtils;

public class XssUtil {

    public static String escape(String input) {
        if (input == null || input.isEmpty()) {
            return input;
        }
        return StringEscapeUtils.escapeHtml4(input);
    }

    public static String unescape(String input) {
        if (input == null || input.isEmpty()) {
            return input;
        }
        return StringEscapeUtils.unescapeHtml4(input);
    }

}
