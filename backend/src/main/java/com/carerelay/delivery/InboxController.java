package com.carerelay.delivery;

import com.carerelay.common.error.ApiException;
import com.carerelay.common.security.Actor;
import com.carerelay.common.security.CurrentActor;
import com.carerelay.common.time.ClinicTime;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The private simulated inbox (F37): every user sees only their own items, newest first. */
@RestController
@RequestMapping("/api/v1/inbox")
public class InboxController {
    private final JdbcClient jdbc;
    private final ClinicTime time;

    public InboxController(JdbcClient jdbc, ClinicTime time) {
        this.jdbc = jdbc;
        this.time = time;
    }

    public record Item(UUID id, String kind, String title, String body, String linkPath, OffsetDateTime createdAt,
                       boolean read) {}

    public record Inbox(List<Item> items, int unreadCount, OffsetDateTime serverNow) {}

    @GetMapping
    public Inbox list() {
        Actor actor = CurrentActor.require();
        List<Item> items = jdbc.sql("""
                SELECT id, kind, title, body, link_path, created_at, read_at IS NOT NULL FROM inbox_item
                WHERE recipient_id = ? ORDER BY created_at DESC, id DESC LIMIT 100""").param(actor.userId())
                .query((rs, n) -> new Item(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), time.local(rs.getTimestamp(6).toInstant()), rs.getBoolean(7)))
                .list();
        int unread = jdbc.sql("SELECT count(*) FROM inbox_item WHERE recipient_id = ? AND read_at IS NULL")
                .param(actor.userId()).query(Integer.class).single();
        return new Inbox(items, unread, time.serverNow());
    }

    @PostMapping("/{id}/read")
    public ResponseEntity<Void> read(@PathVariable UUID id) {
        Actor actor = CurrentActor.require();
        int n = jdbc.sql("UPDATE inbox_item SET read_at = COALESCE(read_at, ?) WHERE id = ? AND recipient_id = ?")
                .params(Timestamp.from(time.now()), id, actor.userId()).update();
        if (n == 0) throw ApiException.notFound();
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/read-all")
    public ResponseEntity<Void> readAll() {
        Actor actor = CurrentActor.require();
        jdbc.sql("UPDATE inbox_item SET read_at = ? WHERE recipient_id = ? AND read_at IS NULL")
                .params(Timestamp.from(time.now()), actor.userId()).update();
        return ResponseEntity.noContent().build();
    }
}
