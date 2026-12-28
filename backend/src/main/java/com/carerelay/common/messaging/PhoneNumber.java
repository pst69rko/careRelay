package com.carerelay.common.messaging;

import com.carerelay.common.error.ApiException;

/**
 * Value object: a WhatsApp number in international (E.164) form. People type numbers in many ways; everything after
 * this point sees exactly one, so lookups and the sender check on replies compare like with like.
 */
public record PhoneNumber(String value) {

    public static PhoneNumber parse(String field, String typed) {
        String s = typed == null ? "" : typed.replaceAll("[\\s().-]", "");
        if (s.startsWith("00")) s = "+" + s.substring(2);
        if (s.matches("0[6-9]\\d{9}")) s = s.substring(1);
        if (s.matches("[6-9]\\d{9}")) s = "+91" + s; // a bare Indian mobile number
        else if (s.matches("91[6-9]\\d{9}")) s = "+" + s;
        if (!s.matches("\\+[1-9]\\d{7,14}")) {
            throw ApiException.invalid(field, "enter a WhatsApp number, for example 98765 43210");
        }
        return new PhoneNumber(s);
    }

    /** WhatsApp sends and expects the number without the plus sign. */
    public static PhoneNumber fromProvider(String digits) {
        return new PhoneNumber("+" + digits);
    }

    public String digits() {
        return value.substring(1);
    }
}
