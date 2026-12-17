package com.carerelay.delivery;

import com.carerelay.common.inbox.InboxWriter;
import org.springframework.stereotype.Component;

/** The private simulated inbox (F37). Idempotent by (recipient, event key). */
@Component
class InboxChannel implements DeliveryChannel {
    private final InboxWriter inbox;

    InboxChannel(InboxWriter inbox) {
        this.inbox = inbox;
    }

    @Override
    public String name() {
        return "INBOX";
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public void deliver(Message m) {
        inbox.write(m.clinicId(), m.recipientUserId(), m.eventKey(),
                new InboxWriter.Message(m.kind(), m.title(), m.body(), m.link()));
    }
}
