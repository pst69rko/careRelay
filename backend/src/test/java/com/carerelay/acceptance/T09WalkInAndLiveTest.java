package com.carerelay.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

import com.carerelay.support.FlowTest;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * T09 (BR10, P1): assigning a walk-in to a slot someone else is holding fails and the walk-in stays queued;
 * live updates are only hints, so a reconnecting client recovers by reading the authoritative state.
 */
class T09WalkInAndLiveTest extends FlowTest {
    Auth staff;
    UUID lastSlot;

    @BeforeEach
    void setUp() throws Exception {
        baseClinic();
        lastSlot = slot(ist(2027, 6, 10, 11, 0));
        staff = login(c.id(), "reception");
    }

    @Test
    void walkInStaysQueuedWhenTheLastSlotIsHeld() throws Exception {
        MvcResult added = postJson(staff, "/api/v1/admin/walkins", key(),
                "{\"alias\":\"WALK1\",\"doctorId\":\"%s\"}".formatted(rao.profileId()));
        assertThat(status(added)).as(body(added)).isEqualTo(201);
        UUID walkIn = uuid(added, "$.id");

        fx.patient(c, "P001");
        MvcResult hold = postJson(login(c.id(), "P001"), "/api/v1/holds", key(),
                "{\"slotId\":\"%s\"}".formatted(lastSlot));
        assertThat(status(hold)).isEqualTo(201);

        MvcResult assign = postJson(staff, "/api/v1/admin/walkins/" + walkIn + "/assign", key(),
                "{\"slotId\":\"%s\"}".formatted(lastSlot));
        assertThat(status(assign)).isEqualTo(409);
        assertThat(jdbc.sql("SELECT status FROM walk_in WHERE id = ?").param(walkIn).query(String.class).single())
                .isEqualTo("WAITING");
        MvcResult queue = getJson(staff, "/api/v1/admin/walkins");
        assertThat((Integer) read(queue, "$.items.length()")).isEqualTo(1);

        // once the hold is released the same assignment works and records a WALK_IN visit
        mvcDelete(login(c.id(), "P001"), "/api/v1/holds/" + read(hold, "$.holdId"));
        MvcResult ok = postJson(staff, "/api/v1/admin/walkins/" + walkIn + "/assign", key(),
                "{\"slotId\":\"%s\"}".formatted(lastSlot));
        assertThat(status(ok)).as(body(ok)).isEqualTo(200);
        assertThat(count("SELECT count(*) FROM appointment WHERE slot_id = ? AND booking_channel = 'WALK_IN'",
                lastSlot)).isEqualTo(1);
        assertIntegrity(staff);
    }

    void mvcDelete(Auth auth, String url) throws Exception {
        call(auth, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(url), key(), null);
    }

    @Test
    void liveStreamOpensAndRefreshReadsAuthoritativeState() throws Exception {
        mvc.perform(get("/api/v1/events").with(staff)).andExpect(request().asyncStarted());
        // "disconnect": whatever hints were missed, the board read is the source of truth
        fx.patient(c, "P001");
        book(login(c.id(), "P001"), lastSlot, null);
        MvcResult board = getJson(staff, "/api/v1/admin/board?date=2027-06-10");
        assertThat(status(board)).as(body(board)).isEqualTo(200);
        assertThat(body(board)).contains(lastSlot.toString()).contains("BOOKED");
        // the stream is staff/patient scoped: no token, no stream
        assertThat(mvc.perform(get("/api/v1/events")).andReturn().getResponse().getStatus()).isEqualTo(401);
    }
}
