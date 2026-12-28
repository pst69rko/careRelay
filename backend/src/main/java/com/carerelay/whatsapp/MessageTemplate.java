package com.carerelay.whatsapp;

import java.util.List;

/**
 * The messages a patient can get. Meta approves each text once under its name; after that only the numbered values
 * change. The same text renders the simulated screen, so what is tested is what is sent. No message names an illness,
 * a specialty or the purpose of the visit.
 */
enum MessageTemplate {
    VISIT_BOOKED("Hello from {{1}}. Your visit with {{2}} is booked for {{3}} at {{4}}. Reference {{5}}. "
            + "To change it, please call the clinic."),
    VISIT_MOVED("Hello from {{1}}. Your visit with {{2}} is now on {{3}} at {{4}}. Reference {{5}}. "
            + "The old time is released."),
    VISIT_CANCELLED("Hello from {{1}}. Your visit with {{2}} on {{3}} is cancelled. Reference {{4}}. "
            + "To book again, please call the clinic."),
    VISIT_REMINDER("Reminder from {{1}}. Your visit with {{2}} is in one hour: {{3}} at {{4}}. Reference {{5}}. "
            + "If you cannot come, please call the clinic."),
    VISIT_COMPLETED("Hello from {{1}}. Your visit with {{2}} is completed. Thank you for coming. "
            + "If you need another visit, please call us."),
    VISIT_NEEDS_NEW_TIME("Hello from {{1}}. {{2}} cannot see you on {{3}}. We are sorry. "
            + "The clinic will contact you with another time."),
    TIME_OFFERED("Hello from {{1}}. You are on the waiting list, and a time with {{2}} is free: {{3}}. Can you come? "
            + "Please answer by {{4}}. Any visit you already have stays until you accept.",
            Button.ACCEPT, Button.DECLINE),
    OFFER_ENDED("Hello from {{1}}. The time with {{2}} on {{3}} is no longer available. "
            + "You are still on the waiting list, and any visit you have is unchanged."),
    NEW_TIME_SUGGESTED("Hello from {{1}}. {{2}} can see you on {{3}} instead. We hold this time until {{4}}. "
            + "Does it suit you?", Button.ACCEPT, Button.CALL_ME);

    final String text;
    final List<Button> buttons;

    MessageTemplate(String text, Button... buttons) {
        this.text = text;
        this.buttons = List.of(buttons);
    }

    /** The name registered with Meta. */
    String providerName() {
        return "carerelay_" + name().toLowerCase(java.util.Locale.ROOT);
    }

    String render(List<String> params) {
        String out = text;
        for (int i = 0; i < params.size(); i++) out = out.replace("{{" + (i + 1) + "}}", params.get(i));
        return out;
    }

    enum Button {
        ACCEPT("Yes, I can come"), DECLINE("No, I cannot"), CALL_ME("Call me");

        final String label;

        Button(String label) {
            this.label = label;
        }
    }
}
