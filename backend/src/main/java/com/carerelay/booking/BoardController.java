package com.carerelay.booking;

import com.carerelay.common.security.CurrentActor;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class BoardController {
    private final BoardQueryService board;

    public BoardController(BoardQueryService board) {
        this.board = board;
    }

    /** Doctor's own roster (alias, time and status only) or any doctor's for staff. */
    @GetMapping("/roster")
    @PreAuthorize("hasAnyRole('DOCTOR','ADMIN')")
    public BoardQueryService.Roster roster(@RequestParam(required = false) UUID doctorId,
                                           @RequestParam(required = false)
                                           @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return board.roster(CurrentActor.require(), doctorId, date);
    }

    /** Reception board: every slot of the day by doctor, with visits, holds, offers and openings. */
    @GetMapping("/admin/board")
    @PreAuthorize("hasRole('ADMIN')")
    public BoardQueryService.Board board(@RequestParam(required = false) UUID doctorId,
                                         @RequestParam(required = false)
                                         @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return board.board(CurrentActor.require(), date, doctorId);
    }
}
